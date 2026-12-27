package dev.redline.obd.core

import dev.redline.obd.core.can.CanFrame
import dev.redline.obd.core.can.Dbc
import dev.redline.obd.core.data.AlertRule
import dev.redline.obd.core.data.AppSettings
import dev.redline.obd.core.data.CustomPid
import dev.redline.obd.core.data.History
import dev.redline.obd.core.data.SessionData
import dev.redline.obd.core.data.SessionStore
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.elm.ElmConnection
import dev.redline.obd.core.obd.AdapterInfo
import dev.redline.obd.core.obd.Calculated
import dev.redline.obd.core.obd.Dtc
import dev.redline.obd.core.obd.Expression
import dev.redline.obd.core.obd.FreezeFrame
import dev.redline.obd.core.obd.InitOptions
import dev.redline.obd.core.obd.ObdSession
import dev.redline.obd.core.obd.Pids
import dev.redline.obd.core.obd.Readiness
import dev.redline.obd.core.obd.TestResult
import dev.redline.obd.core.obd.VehicleInfo
import dev.redline.obd.core.perf.DriveAnalysis
import dev.redline.obd.core.perf.LiveTerrain
import dev.redline.obd.core.perf.SpeedDensity
import dev.redline.obd.core.perf.SpeedometerError
import dev.redline.obd.core.perf.SpikeFilter
import dev.redline.obd.core.transport.ConnectTarget
import dev.redline.obd.core.transport.Transport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Connection lifecycle as the UI sees it. Exactly one of these is current at any time.
 *
 *  - [Disconnected]: idle, nothing open.
 *  - [Connecting]: opening the link or running the adapter init. [step] is the human-readable
 *    stage ("Opening link", "Detecting protocol"...); [reconnecting] is true when we are recovering
 *    from a dropped link rather than a fresh connect, so the UI can say "retrying" instead.
 *  - [Connected]: init finished and the poll loop is running.
 *  - [Failed]: gave up. [message] is user-facing and explains what to check.
 *  - [Replaying]: no adapter; a recorded session is being played back through the live pipeline.
 */
sealed class ConnState {
    data object Disconnected : ConnState()
    data class Connecting(val target: ConnectTarget, val step: String, val reconnecting: Boolean = false) : ConnState()
    data class Connected(val target: ConnectTarget, val info: AdapterInfo, val transport: String) : ConnState()
    data class Failed(val target: ConnectTarget, val message: String) : ConnState()
    data class Replaying(val title: String, val progress: Float, val speed: Float) : ConnState()
}

/**
 * One line of the adapter log shown in the console screen and shared from "Share log".
 * TX/RX lines are only produced while traffic logging is on, because they are very chatty.
 */
data class LogLine(val time: Long, val text: String, val kind: Kind = Kind.INFO) {
    enum class Kind { INFO, TX, RX, ERROR }
    val clock: String get() = CLOCK.get()!!.format(Date(time))

    private companion object {
        // SimpleDateFormat is costly to create and not thread-safe; keep one per thread.
        val CLOCK = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue() = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        }
    }
}

/** Fired when a value crosses an alert threshold. */
data class AlertEvent(val rule: AlertRule, val value: Double, val time: Long)

/**
 * Live view of one CAN identifier for the bus monitor screen.
 * [hz] is the average rate since the id was first seen; [changedMask] has bit n set when byte n
 * differed from the previous frame, so the UI can highlight bytes that are moving.
 */
data class SniffedId(val id: Long, val data: IntArray, val count: Int, val hz: Float, val changedMask: Int)

/** Is the car answering? [OFF]: silent, and it was standing still. [LOST]: silent, but it was moving. */
enum class CarStatus { ANSWERING, OFF, LOST }

/**
 * App-wide owner of the adapter connection, and the single source of truth for live values.
 *
 * How data flows:
 *  1. Screens call [subscribe] with the metric keys they display ("01.0C" for RPM, "calc.boost", ...).
 *  2. [pollLoop] merges every subscription into a [PollPlan], the sensors wanted right now, and
 *     [PollScheduler] picks what each request asks for.
 *  3. Requests are batched (up to six PIDs per request on CAN when the adapter allows it),
 *     decoded through [Pids], and handed to [publish].
 *  4. [publish] updates [values] and per-key [History], feeds the session recorder and checks alerts.
 *  5. [derive] then computes calculated values (boost, AFR, power, fuel economy, trip, range)
 *     from whatever raw values are current.
 *
 * Everything is in canonical units (km/h, °C, kPa, L, g/s); conversion to the user's units
 * happens only at display time in UnitFormatter.
 *
 * Three things can replace normal polling while active: [consoleMode] (the user is typing raw
 * commands), [sniffing] (the CAN bus monitor is open) and DBC listening (a subscribed "can." key
 * on a CAN car). All three are checked between requests so they take effect quickly.
 *
 * Dependencies are passed as lambdas rather than objects so the manager always reads the current
 * settings/profile/rules without needing change notifications, and so tests can inject fakes.
 */
class ObdManager(
    private val scope: CoroutineScope,
    private val transportFactory: (ConnectTarget, (String) -> Unit) -> Transport,
    private val settings: () -> AppSettings,
    private val customPids: () -> List<CustomPid>,
    val sessions: SessionStore,
    private val profile: () -> VehicleProfile = { VehicleProfile("default", "My car") },
    private val alertRules: () -> List<AlertRule> = { emptyList() },
    private val dbc: () -> Dbc? = { null },
    private val onLinkChanged: (connected: Boolean, label: String) -> Unit = { _, _ -> },
    /** Called once per connection when the sensor list and (if the car reports one) the VIN are known. */
    private val onCarIdentified: (vin: String?, supported: Set<Int>, target: ConnectTarget) -> Unit = { _, _, _ -> },
) {
    private val _state = MutableStateFlow<ConnState>(ConnState.Disconnected)
    val state: StateFlow<ConnState> = _state.asStateFlow()

    private val _values = MutableStateFlow<Map<String, Double>>(emptyMap())
    /** Latest values in canonical units, keyed by metric key. */
    val values: StateFlow<Map<String, Double>> = _values.asStateFlow()

    private val histories = ConcurrentHashMap<String, History>()
    fun history(key: String): History = histories.getOrPut(key) { History() }

    private val _log = MutableStateFlow<List<LogLine>>(emptyList())
    val log: StateFlow<List<LogLine>> = _log.asStateFlow()

    private val _recording = MutableStateFlow(false)
    /** True while a drive is actually being written: not while paused because the car is off. */
    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    private val _carStatus = MutableStateFlow(CarStatus.ANSWERING)
    /** Whether the car is answering, and if not, what that most likely means. Shown in the status bar. */
    val carStatus: StateFlow<CarStatus> = _carStatus.asStateFlow()

    private val _vehicle = MutableStateFlow<VehicleInfo?>(null)
    val vehicle: StateFlow<VehicleInfo?> = _vehicle.asStateFlow()

    private val _alerts = MutableSharedFlow<AlertEvent>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val alerts: SharedFlow<AlertEvent> = _alerts.asSharedFlow()

    private val _sniff = MutableStateFlow<Map<Long, SniffedId>>(emptyMap())
    val sniffed: StateFlow<Map<Long, SniffedId>> = _sniff.asStateFlow()

    /** The adapter console is open: polling pauses so the user's commands have the link to themselves. */
    @Volatile var consoleMode = false
    /** Log every command and reply (TX/RX). Off by default because it floods the log. */
    @Volatile var logTraffic = false
    /** Raw bus monitor screen is open: stream everything instead of polling. */
    @Volatile var sniffing = false

    // owner id (usually a screen name) -> metric keys that owner wants right now
    private val subscriptions = ConcurrentHashMap<String, Set<String>>()
    private var job: Job? = null
    private var transport: Transport? = null
    private var session: ObdSession? = null
    @Volatile private var recorder: SessionStore.Recorder? = null
    // A drive ends when the car is switched off. What we can see is that the car stopped answering
    // ([silentSince]), and the car's speed at that moment says which it was:
    //  - Standing still: switched off. Recording pauses at once, and after [driveEndMs] the drive is
    //    saved as ending when the silence began. A shorter silence (a stall and restart) carries on in
    //    the same drive.
    //  - Moving: nobody switches off at speed, so the signal was lost. The adapter is reset, and if that
    //    doesn't help the whole connection is made again. The drive goes on through all of it, with GPS
    //    and the other phone sensors still recorded, and is only saved if nothing comes back for
    //    [lostEndMs].
    @Volatile private var silentSince = 0L
    @Volatile internal var driveEndMs = 30_000L
    @Volatile internal var lostEndMs = 300_000L
    @Volatile internal var recoverEveryMs = 10_000L
    private val liveRecorder get() = recorder.takeIf { _carStatus.value != CarStatus.OFF }
    // What a new recording needs to be labelled, kept from when the connection came up.
    private var recordingLabel: Triple<String, String, ConnectTarget>? = null
    // Set when the user asks to disconnect (or a new connect replaces this one). Every loop checks it
    // so we stop promptly and never auto-reconnect against the user's wishes.
    @Volatile private var userDisconnect = false

    // trip computer
    private var tripDistance = 0.0
    private var tripFuel = 0.0
    private var tripTime = 0.0
    private var lastTick = 0L

    // Standard PIDs the poll loop is requesting right now, or null when everything is broadcast
    // (J1939). A reading stays in [values] after its PID stops being polled, so [derive] uses this to
    // avoid adding up distance and fuel from a frozen number.
    @Volatile private var livePids: Set<Int>? = emptySet()

    // When the car (or truck bus) last answered anything. [staleWatch] clears the gauges if this gets
    // old while we're connected, whatever the reason: a code scan holding the link, the console, a
    // Bluetooth stall. A frozen number that looks live is worse than a dash.
    @Volatile private var lastCarMs = 0L
    /**
     * How long the car may say nothing before its readings are treated as out of date. Long enough to
     * sit through an old K-line car re-starting its session (about 5 s). Tests shorten it.
     */
    @Volatile internal var staleMs = 8_000L
    @Volatile private var stalled = false
    // When the car's speed was last read, for the speedometer error.
    @Volatile private var obdSpeedMs = 0L
    @Volatile private var lastCarSpeed = 0.0
    private val speedometer = SpeedometerError()
    private val scheduler = PollScheduler()
    // Estimated boost with one-sample airflow spikes taken out.
    private val boostEst = SpikeFilter()

    // Grade and climb from phone altitude (barometer preferred, GPS otherwise).
    private val terrain = LiveTerrain()
    // Barometer altitude before it's anchored to GPS (NaN without a barometer). Climb and grade use
    // this one, because the anchoring moves the level and would look like a hill.
    @Volatile private var baroRaw = Double.NaN

    // alert state: rule id -> currently tripped
    // Alerts are checked from the poll loop and from phone-sensor callbacks, so this must be thread-safe.
    private val tripped = ConcurrentHashMap<String, Boolean>()

    val connected get() = _state.value is ConnState.Connected
    val adapterInfo: AdapterInfo? get() = (_state.value as? ConnState.Connected)?.info
    val isJ1939: Boolean get() = session?.isJ1939 == true

    /** Appends to the in-memory log, trimming the oldest 150 lines once it passes 600. */
    fun log(text: String, kind: LogLine.Kind = LogLine.Kind.INFO) {
        val line = LogLine(System.currentTimeMillis(), text, kind)
        _log.update { l -> (if (l.size > 600) l.drop(150) else l) + line }
    }

    /**
     * Declare the metric keys [owner] currently shows. Replaces that owner's previous set; the poll
     * loop picks up the change on its next cycle. Call [unsubscribe] when the screen goes away,
     * otherwise its PIDs keep being polled and slow everything else down.
     */
    fun subscribe(owner: String, keys: Set<String>) { subscriptions[owner] = keys }
    fun unsubscribe(owner: String) { subscriptions.remove(owner) }

    /**
     * Zero the trip computer (distance, fuel used, time, climb). Trip figures otherwise survive
     * reconnects. Synchronized with [derive], which adds to the same totals from the poll loop.
     */
    @Synchronized fun resetTrip() {
        // A drive being recorded keeps its own totals, so move its starting point back by what's cleared.
        recorderTripBase -= tripDistance; recorderFuelBase -= tripFuel
        tripDistance = 0.0; tripFuel = 0.0; tripTime = 0.0
        terrain.restart()
        // Averages are derived from the totals, so clear them too rather than leave stale values on screen.
        _values.update { it - setOf(Calculated.TRIP_ECONOMY.key, Calculated.TRIP_AVG_SPEED.key) }
        publish(mapOf(Calculated.TRIP_DISTANCE.key to 0.0, Calculated.TRIP_FUEL.key to 0.0, Calculated.TRIP_TIME.key to 0.0,
            Calculated.TRIP_CLIMB.key to 0.0, Calculated.TRIP_DESCENT.key to 0.0))
        log("Trip reset")
    }

    /** Values from the phone itself (GPS, accelerometer). Recorded like everything else. */
    fun publishExternal(update: Map<String, Double>) {
        if (_state.value is ConnState.Replaying) return
        publish(update)
        update[Calculated.GPS_SPEED.key]?.let { speedError(it) }
        // Between connections the poll loop isn't there to do this, and a drive may be waiting.
        if (session == null && recorder != null) derive()
    }

    /** Compare the car's speed with a new GPS speed; see [SpeedometerError]. */
    private fun speedError(gps: Double) {
        val obd = _values.value["01.0D"]?.takeIf { System.currentTimeMillis() - obdSpeedMs < 2_000 }
        val e = speedometer.update(gps, obd)
        if (e != null) publish(mapOf(Calculated.SPEED_ERROR.key to e))
        else if (obd == null) _values.update { if (Calculated.SPEED_ERROR.key in it) it - Calculated.SPEED_ERROR.key else it }
    }

    /**
     * Barometer altitude in metres before GPS anchoring, or NaN when the barometer stops. Used for
     * climb and grade, and recorded as "baro.raw" so the drive viewer can do the same.
     */
    fun setBaroRaw(altM: Double) {
        baroRaw = altM
        if (!altM.isNaN()) record(mapOf(DriveAnalysis.BARO_RAW to altM))
    }

    /** Record-only values (GPS coordinates) that don't belong on gauges. */
    fun record(update: Map<String, Double>) {
        val t = System.currentTimeMillis()
        liveRecorder?.let { r -> update.forEach { (k, v) -> r.record(t, k, v) } }
    }

    // ------------------------------------------------------------------ connection lifecycle

    /**
     * Connect to [target] and keep the connection alive.
     *
     * Runs in a loop: a successful connection stays inside [runConnection] until the link drops. If it
     * drops after having worked at least once and auto-reconnect is on, we retry six times with a
     * growing back-off (1.5 s, 3 s, 4.5 s ...), which covers an adapter rebooting while the engine
     * cranks. After that the adapter has probably gone to sleep or lost power because the car is
     * parked, so we let go of GPS and the foreground service and keep trying slowly: every
     * [slowRetryMs] for the first twenty tries, then four times less often, until it answers or
     * the user cancels. [wake] cuts the wait short, e.g. when the app is brought to the front.
     * A connection that never worked is not retried: the user is probably pointing at the wrong
     * adapter, so we show the error instead.
     */
    @Volatile internal var slowRetryMs = 15_000L
    @Volatile internal var retryStepMs = 1_500L
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    /** If we're waiting to retry a lost connection, try now. Called when the app comes to the front. */
    fun wake() { wakeSignal.trySend(Unit) }

    fun connect(target: ConnectTarget) {
        stopReplay()
        disconnect(silent = true)
        userDisconnect = false
        job = scope.launch {
            var attempt = 0
            var everConnected = false
            var linkUp = false
            while (isActive && !userDisconnect) {
                val reconnecting = everConnected || attempt > 0
                try {
                    runConnection(target, reconnecting) { everConnected = true; attempt = 0; linkUp = true }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("Connection error: ${e.message}", LogLine.Kind.ERROR)
                    val canRetry = settings().autoReconnect && everConnected && !userDisconnect
                    // Lost on the move: the drive waits for the connection to come back, up to [lostEndMs].
                    val goesOn = canRetry && recorder != null && (_carStatus.value == CarStatus.LOST || moving()) &&
                        (silentSince == 0L || System.currentTimeMillis() - silentSince < lostEndMs)
                    cleanup(keepDrive = goesOn)
                    if (!canRetry) {
                        _state.value = ConnState.Failed(target, e.message ?: "Connection failed")
                        onLinkChanged(false, target.label)
                        return@launch
                    }
                    attempt++
                    if (attempt <= 6) {
                        _state.value = ConnState.Connecting(target, "Connection lost · retrying ($attempt)", reconnecting = true)
                        // Cranking the engine browns out most adapters; give them time to boot.
                        delay(retryStepMs * attempt)
                    } else {
                        if (attempt == 7) log("Adapter not reachable (asleep or unpowered?). Trying again from time to time.")
                        // Lets GPS and the other phone sensors stop, unless a drive still needs them.
                        if (!goesOn && linkUp) { linkUp = false; onLinkChanged(false, target.label) }
                        val often = attempt <= 26
                        _state.value = ConnState.Connecting(target,
                            "Waiting for the adapter · trying again every ${if (often) "${slowRetryMs / 1000} s" else "${slowRetryMs * 4 / 60_000} min"}", reconnecting = true)
                        while (wakeSignal.tryReceive().isSuccess) { /* drop a stale nudge */ }
                        withTimeoutOrNull(if (often) slowRetryMs else slowRetryMs * 4) { wakeSignal.receive() }
                    }
                }
            }
        }
    }

    /**
     * Stop everything and close the link. [silent] skips the state change, for internal use when a
     * new connection or a replay is about to set its own state.
     */
    fun disconnect(silent: Boolean = false) {
        userDisconnect = true
        job?.cancel()
        job = null
        cleanup()
        if (!silent) _state.value = ConnState.Disconnected
        onLinkChanged(false, "")
    }

    /**
     * Finish the session recording (saving its distance and fuel), close the transport and drop
     * live readings. Trip figures are kept so a brief link loss doesn't reset the trip computer.
     * With [keepDrive] the recording stays open for the next connection to carry on with.
     */
    private fun cleanup(keepDrive: Boolean = false) {
        if (keepDrive) {
            if (silentSince == 0L) silentSince = System.currentTimeMillis()
            _carStatus.value = CarStatus.LOST
        } else {
            finishRecording()
            _carStatus.value = CarStatus.ANSWERING
        }
        recordingLabel = null
        runCatching { transport?.close() }
        transport = null
        session = null
        tripped.clear()
        // Don't leave stale live readings on gauges; trip figures survive reconnects.
        _values.update { v -> v.filterKeys { it.startsWith("trip.") } }
    }

    /** Save the drive being recorded, if any. It ends when the car went quiet, if it has. */
    @Synchronized private fun finishRecording() {
        recorder?.let { r ->
            r.distanceKm = tripDistance - recorderTripBase
            r.fuelL = tripFuel - recorderFuelBase
            if (_carStatus.value == CarStatus.OFF && silentSince > 0) r.finish(silentSince) else r.finish()
        }
        recorder = null
        silentSince = 0
        _recording.value = false
    }

    /** Start recording a drive on the current connection. */
    @Synchronized private fun startRecording() {
        val (adapter, protocol, target) = recordingLabel ?: return
        silentSince = 0
        recorder = sessions.startRecording().also {
            it.adapter = adapter
            it.protocol = protocol
            it.vehicle = _vehicle.value?.vin ?: ""
        }
        recorderTripBase = tripDistance
        recorderFuelBase = tripFuel
        _recording.value = true
        tagRecording(target)
    }

    // Trip counters at the moment the current recording started, so each log stores only its own
    // distance/fuel.
    private var recorderTripBase = 0.0
    private var recorderFuelBase = 0.0

    /**
     * One complete connection: open the transport, initialise the adapter and car, start recording,
     * read the VIN, then poll until the link fails or the user disconnects. Any exception escapes to
     * [connect], which decides whether to retry.
     */
    private suspend fun runConnection(target: ConnectTarget, reconnecting: Boolean, onUp: () -> Unit) {
        val s = settings()
        _vehicle.value = null // the last car's VIN mustn't be mistaken for this one's
        _state.value = ConnState.Connecting(target, "Opening link", reconnecting)
        val t = transportFactory(target) { log(it) }
        transport = t
        t.connect()
        val elm = ElmConnection(t) { log(it, LogLine.Kind.ERROR) }
        elm.traffic = { tx, rx ->
            if (logTraffic) { log(tx, LogLine.Kind.TX); log(rx, LogLine.Kind.RX) }
        }
        val sess = ObdSession(elm) { log(it) }
        val opts = InitOptions(
            protocol = s.protocol,
            adaptiveTiming = s.adaptiveTiming,
            multiPid = s.multiPid,
            targetEngine = s.targetEngine,
            fastResponses = s.fastResponses,
            customInit = s.customInit.split(';', '\n').map { it.trim() }.filter { it.isNotEmpty() },
            slowAdapter = s.slowAdapter,
        )
        val info = sess.initialize(opts) { step -> _state.value = ConnState.Connecting(target, step, reconnecting) }
        session = sess
        _state.value = ConnState.Connected(target, info, t.description)
        info.voltage?.let { publish(mapOf(Calculated.VOLTAGE.key to it)) }
        onUp()
        onLinkChanged(true, target.label)

        recordingLabel = Triple(info.chipLabel + " · " + t.description, info.protocol.label + " · ${info.supportedPids.size} sensors" +
            (if (info.timing.isEmpty()) "" else " · ${info.timing}"), target)
        _carStatus.value = CarStatus.ANSWERING
        silentSince = 0
        if (recorder != null) log("Back again: the drive carries on")
        else if (s.recordSessions) startRecording()
        runCatching { sess.readVehicleInfo() }.getOrNull()?.let {
            _vehicle.value = it
            recorder?.vehicle = it.vin ?: ""
        }
        onCarIdentified(_vehicle.value?.vin, info.supportedPids, target)
        tagRecording(target) // recognising the car by its VIN may just have switched vehicles
        coroutineScope {
            val watch = launch { staleWatch() }
            try { pollLoop(sess) } finally { watch.cancel() }
        }
    }

    /**
     * Runs beside [pollLoop]. If nothing has come back from the car for [staleMs] the readings on
     * screen are old, so clear them until it answers again. The poll loop's own "three unanswered
     * requests" check only sees requests that fail; this also covers the loop being held up, for
     * example while a trouble-code scan or the console has the link, or the Bluetooth link hangs
     * without closing.
     */
    private suspend fun staleWatch() {
        while (currentCoroutineContext().isActive) {
            delay(1_000)
            val lost = _carStatus.value == CarStatus.LOST
            val limit = if (lost) lostEndMs else driveEndMs
            if (silentSince > 0 && recorder != null && System.currentTimeMillis() - silentSince > limit) {
                finishRecording()
                _carStatus.value = CarStatus.OFF
                log("Nothing from the car for ${limit / 1000} s: drive saved. A new one starts when it answers again.")
            }
            if (!stalled && System.currentTimeMillis() - lastCarMs > staleMs) {
                stalled = true
                log("Nothing from the car for ${staleMs / 1000} s; gauges cleared until it answers")
                clearCarValues()
            }
        }
    }

    // ------------------------------------------------------------------ polling

    /**
     * The main loop while connected. Each cycle:
     *  - hands control to the console, bus monitor or DBC listener if one of those is active;
     *  - for J1939 trucks, reads the broadcast PGNs instead of request/response PIDs;
     *  - otherwise sends the one request [PollScheduler] says is due next;
     *  - reads battery voltage from the adapter every 4 s;
     *  - runs [derive] for calculated values.
     * If three requests in a row go unanswered the car has gone silent ([carWentQuiet]): engine values
     * are cleared, the adapter is set up again every [recoverEveryMs], and in between one probe sensor
     * is asked for, until the car answers.
     * A dead link is detected either by an exception from the session or by the transport reporting
     * it is closed, and both end the loop with an exception so [connect] can reconnect.
     */
    private suspend fun pollLoop(sess: ObdSession) {
        var idle = false
        var halfPair = false
        var lastVoltage = 0L
        lastTick = System.currentTimeMillis()
        lastCarMs = lastTick; stalled = false
        scheduler.reset()
        // Requests in a row the car hasn't answered, and whether we've decided it has gone quiet
        // (ignition off). While quiet, only one sensor is asked for per cycle, as a probe.
        var unanswered = 0
        var quiet = false
        var lastRecover = 0L
        fun answered(ok: Boolean) {
            if (ok) {
                lastCarMs = System.currentTimeMillis(); stalled = false
                unanswered = 0
                if (quiet) {
                    quiet = false
                    _carStatus.value = CarStatus.ANSWERING
                    log("The car is answering again")
                    // Back within the grace period: same drive. After it: the last one was saved, start another.
                    if (recorder != null) { silentSince = 0; _recording.value = true }
                    else if (settings().recordSessions) { startRecording(); log("Recording a new drive") }
                }
            } else if (++unanswered >= 3 && !quiet) {
                quiet = true
                lastRecover = 0L
                stalled = true // already cleared and logged here; the watchdog needn't say it again
                carWentQuiet(sess.lastFailure)
            }
        }
        while (currentCoroutineContext().isActive && !userDisconnect) {
            if (consoleMode) { delay(200); continue }
            if (sniffing) { sniffLoop(sess); continue }
            val keys = subscriptions.values.flatten().toSet()

            // Listening to broadcast CAN signals from a DBC replaces polling while they're on screen.
            val canKeys = keys.filter { it.startsWith("can.") }
            val d = dbc()
            if (canKeys.isNotEmpty() && d != null && sess.adapterIsCan()) {
                livePids = emptySet()
                listenLoop(sess, d, canKeys.toSet())
                continue
            }

            val now0 = System.currentTimeMillis()
            // It looked switched off, but the phone says we're driving: the signal was lost after all.
            if (quiet && _carStatus.value == CarStatus.OFF && (_values.value[Calculated.GPS_SPEED.key] ?: 0.0) > DRIVING_KMH) {
                _carStatus.value = CarStatus.LOST
                _recording.value = recorder != null
                lastRecover = 0
                log("GPS says the car is moving, so it isn't switched off")
            }
            if (quiet && now0 - lastRecover > recoverEveryMs) {
                // Set the adapter up afresh, in case the fault is there and not a car that's switched off.
                val back = sess.recover()
                lastRecover = System.currentTimeMillis()
                if (back) { log("The adapter was set up again and the car answered"); answered(true) }
                // On the move the car is certainly there, so make the whole connection again.
                else if (_carStatus.value == CarStatus.LOST && settings().autoReconnect) throw IllegalStateException("The car still isn't answering")
            }
            if (sess.isJ1939) {
                livePids = null
                val got = sess.pollJ1939()
                if (got.isNotEmpty()) publish(got)
                answered(got.isNotEmpty())
            } else {
                val plan = PollPlan.of(keys, sess.supported, customPids(), alertRules(), recording = recorder != null)
                livePids = plan.pids
                // While quiet, one sensor is asked for as a probe, whatever is on screen, so a parked car
                // is noticed when it starts.
                val req = if (quiet) PollRequest(listOf(PollScheduler.LEAD.firstOrNull { it in sess.supported } ?: 0x0C))
                    else scheduler.next(plan, if (sess.multiPid) sess.maxBatch else 1)
                idle = req == null
                halfPair = req?.halfPair == true
                if (req == null) lastCarMs = now0 // nothing to ask for: silence is expected, not a stall
                else if (req.custom != null) {
                    val data = sess.queryCustom(req.custom.request, req.custom.header)
                    val v = data?.let { runCatching { Expression.cached(req.custom.equation).eval(it) }.getOrNull() }
                    if (data != null) lastCarMs = System.currentTimeMillis()
                    scheduler.result(req.custom.key, v)
                    if (v != null) publish(mapOf(req.custom.key to v))
                } else {
                    val res = sess.queryPids(req.pids)
                    answered(res.isNotEmpty())
                    val out = HashMap<String, Double>()
                    for (pid in req.pids) {
                        val v = res[pid]?.let { data -> runCatching { Pids.byPid[pid]?.decode(data) }.getOrNull() }
                        scheduler.result(PollScheduler.key(pid), v)
                        if (v != null) out[PollScheduler.key(pid)] = v
                    }
                    if (out.isNotEmpty() && !quiet) publish(out)
                }
                // A sensor that's no longer being asked for would otherwise sit in [values] at its last
                // reading for ever, on gauges, in the broadcast and on the widget.
                if (!quiet) dropUnpolled(livePids)
            }
            if (!sess.isJ1939 && now0 - lastVoltage > 4_000) {
                sess.readVoltage()?.let { publish(mapOf(Calculated.VOLTAGE.key to it)) }
                lastVoltage = now0
            }
            if (!halfPair) derive()

            if (!(transport?.isOpen ?: false)) throw IllegalStateException("Link closed")

            // Otherwise go straight on to the next request: the adapter is the bottleneck. Parked with the
            // drive saved, ask only every few seconds, to go easy on both batteries.
            if (quiet && recorder == null) delay(3_000) else if (quiet || idle) delay(250)
        }
    }

    /**
     * The car has stopped answering. Decide from its speed whether it was switched off or the signal
     * was lost, see [silentSince]. Either way, clear everything that came from the engine so gauges show "—" instead of the last reading, and so
     * [derive] stops adding fuel and distance from it. Phone sensors, battery voltage and trip totals stay.
     */
    private fun carWentQuiet(reason: String) {
        val moving = moving()
        silentSince = System.currentTimeMillis()
        _carStatus.value = if (moving) CarStatus.LOST else CarStatus.OFF
        _recording.value = recorder != null && moving
        log("The car has stopped answering ($reason). " + if (moving) "It was moving, so this is a lost signal; the drive goes on."
            else "It was standing still, so it was probably switched off.", LogLine.Kind.ERROR)
        clearCarValues()
    }

    /** Was the car moving when last heard from, or is the phone moving now? */
    private fun moving(): Boolean {
        // [staleWatch] may already have cleared the car's speed from the gauges, so it's kept separately.
        val carSpeed = lastCarSpeed.takeIf { System.currentTimeMillis() - obdSpeedMs < 30_000 } ?: 0.0
        return maxOf(carSpeed, _values.value[Calculated.GPS_SPEED.key] ?: 0.0) > MOVING_KMH
    }

    /** Drop every reading that came from the car, and everything worked out from them. */
    private fun clearCarValues() {
        _values.update { v -> v.filterKeys { k -> !(k.startsWith("01.") || k.startsWith("custom.") || k.startsWith("j1939.") || k.startsWith("can.") || k in ENGINE_DERIVED || k == Calculated.SPEED_ERROR.key) } }
    }

    /** Remove standard-PID readings that aren't in [live] (the PIDs being polled). Null means keep all. */
    private fun dropUnpolled(live: Set<Int>?) {
        if (live == null) return
        fun stale(k: String) = k.startsWith("01.") && k.substring(3).toIntOrNull(16) !in live
        _values.update { v -> if (v.keys.none(::stale)) v else v.filterKeys { !stale(it) } }
    }

    private fun ObdSession.adapterIsCan() = protocol.isCan && !isJ1939

    /**
     * DBC mode: instead of polling, put the adapter into CAN monitor mode filtered to the message ids
     * that carry the subscribed signals, and decode frames as they arrive. Returns when the set of
     * subscribed "can." keys changes so the filter can be rebuilt.
     */
    private suspend fun listenLoop(sess: ObdSession, d: Dbc, keys: Set<String>) {
        val signals = keys.mapNotNull { d.signal(it) }
        if (signals.isEmpty()) { delay(250); return }
        val byId = signals.groupBy { it.messageId }
        log("Listening to ${byId.size} CAN message(s) for ${signals.size} signal(s)")
        var lastDerive = 0L
        sess.monitorCan(byId.keys, until = {
            userDisconnect || consoleMode || sniffing || subscriptions.values.flatten().toSet().filter { it.startsWith("can.") }.toSet() != keys
        }) { f ->
            val sigs = byId[f.id] ?: return@monitorCan
            val out = HashMap<String, Double>()
            for (s in sigs) s.decode(f.data)?.let { out[s.key] = it }
            publish(out)
            val now = System.currentTimeMillis()
            lastCarMs = now; stalled = false
            if (now - lastDerive > 250) { derive(); lastDerive = now }
        }
    }

    /**
     * Bus monitor mode: stream every frame on the bus and keep per-id statistics. The UI is updated at
     * most every 200 ms because a busy bus can carry several thousand frames per second.
     */
    private suspend fun sniffLoop(sess: ObdSession) {
        if (!sess.adapterIsCan()) { delay(300); return }
        val stats = HashMap<Long, SniffedId>()
        val first = HashMap<Long, Long>()
        var lastPush = 0L
        sess.monitorCan(null, until = { !sniffing || userDisconnect }) { f: CanFrame ->
            val now = System.currentTimeMillis()
            val prev = stats[f.id]
            val count = (prev?.count ?: 0) + 1
            val start = first.getOrPut(f.id) { now }
            var changed = 0
            if (prev != null) for (i in f.data.indices) if (i < prev.data.size && prev.data[i] != f.data[i]) changed = changed or (1 shl i)
            stats[f.id] = SniffedId(f.id, f.data, count, if (now > start) count * 1000f / (now - start) else 0f, changed)
            if (now - lastPush > 200) { _sniff.value = HashMap(stats); lastPush = now }
        }
        _sniff.value = HashMap(stats)
    }

    /**
     * Store new values: update [values], append to each key's rolling [History], record them in the
     * current session and check alert rules. All live values go through here.
     */
    private fun publish(update: Map<String, Double>, time: Long = System.currentTimeMillis()) {
        if (update.isEmpty()) return
        for ((k, v) in update) {
            history(k).add(time, v.toFloat())
            liveRecorder?.record(time, k, v)
        }
        update["01.0D"]?.let { obdSpeedMs = time; lastCarSpeed = it }
        // publish() runs on the poll loop and on the main thread (phone sensors). update {} makes the
        // read-modify-write atomic, so one thread can't overwrite values the other just added.
        _values.update { old -> HashMap(old).apply { putAll(update) } }
        checkAlerts(update, time)
    }

    /**
     * Fire an [AlertEvent] when a value crosses a rule's threshold. Each rule fires once on crossing,
     * then stays quiet until the value has come back 2% past the threshold, so a value hovering around
     * the limit doesn't beep continuously.
     */
    private fun checkAlerts(update: Map<String, Double>, time: Long) {
        val rules = alertRules()
        if (rules.isEmpty()) return
        for (r in rules) {
            if (!r.enabled) continue
            val v = update[r.key] ?: continue
            if (v.isNaN()) continue
            val over = if (r.above) v >= r.threshold else v <= r.threshold
            // Hysteresis: re-arm only once the value has moved back 2% past the threshold.
            val clear = if (r.above) v < r.threshold - kotlin.math.abs(r.threshold) * 0.02 else v > r.threshold + kotlin.math.abs(r.threshold) * 0.02
            val was = tripped[r.id] == true
            if (over && !was) { tripped[r.id] = true; _alerts.tryEmit(AlertEvent(r, v, time)) }
            else if (clear && was) tripped[r.id] = false
        }
    }

    /**
     * Compute calculated values from the current raw readings.
     *
     *  - Boost: manifold pressure minus barometric pressure (101.3 kPa if the car doesn't report it).
     *  - AFR: lambda × the fuel's stoichiometric ratio from the vehicle profile.
     *  - Airflow: the MAF sensor, or a speed-density estimate from RPM, MAP, intake temp and the
     *    profile's engine size and volumetric efficiency.
     *  - Power: about 1.32 hp per g/s of air at stoichiometric petrol; a rough rule of thumb that is
     *    fine for comparisons but not a dyno figure.
     *  - Fuel rate: the fuel-rate PID, or airflow ÷ stoich ÷ fuel density.
     *  - Trip distance/fuel/time are integrated over the time since the previous call (capped at 2 s
     *    so a stall in polling can't add a big jump). Only sensors being polled right now are used;
     *    see [livePids].
     *  - Range: remaining fuel at this trip's average consumption, or 10 L/100 km before 2 km of data.
     */
    @Synchronized private fun derive() {
        val live = livePids
        val v = _values.value.let { all ->
            if (live == null) all
            else all.filterKeys { k -> !k.startsWith("01.") || k.substring(3).toIntOrNull(16) in live }
        }
        val p = profile()
        val fuel = p.fuelType
        val now = System.currentTimeMillis()
        val dt = ((now - lastTick) / 1000.0).coerceIn(0.0, 2.0)
        lastTick = now
        val out = HashMap<String, Double>()

        // Boost is measured against the air outside. Many cars (the S70 among them) don't report
        // barometric pressure, so fall back on the phone's barometer, then GPS altitude, then sea level.
        // At 1,500 m the difference from sea level is 2.3 psi, which would otherwise show as missing boost.
        val outside = v["01.33"] ?: (baroRaw.takeIf { !it.isNaN() } ?: v[Calculated.GPS_ALT.key])?.let { SpeedDensity.airPressureKpa(it) } ?: 101.3
        v["01.0B"]?.let { map -> out[Calculated.BOOST.key] = map - outside }
        // No manifold pressure sensor: turn airflow back into the pressure that would produce it
        // (speed-density run backwards).
        if (v["01.0B"] == null && (p.turbo || subscriptions.values.any { Calculated.BOOST_EST.key in it })) {
            val air = v["01.10"]; val rpm = v["01.0C"]
            if (air != null && rpm != null && rpm > 400 && p.displacementL > 0) {
                // The filter drops the one-sample burst a snapped-open throttle gives; see SpikeFilter.
                val mid = boostEst.add(air to rpm, now) { SpeedDensity.mapKpa(air, rpm, v["01.0F"] ?: 25.0, p) - outside }
                // Without a turbo the manifold can't go above outside air pressure.
                out[Calculated.BOOST_EST.key] = if (p.turbo) mid else mid.coerceAtMost(0.0)
            } else boostEst.clear()
        } else boostEst.clear()
        val lambda = v["01.44"] ?: v["01.24"]
        lambda?.let { out[Calculated.AFR.key] = it * fuel.stoich }

        // Airflow: the MAF sensor if the car has one, otherwise speed-density from MAP/RPM/IAT.
        // The ignition can be on with the engine stopped (just switched off, or stalled). The airflow
        // sensor still reads a little then, which isn't fuel being burned or power being made.
        val stopped = v["01.0C"]?.let { it < 50 } == true
        val maf = v["01.10"] ?: run {
            val rpm = v["01.0C"]; val map = v["01.0B"]
            if (rpm != null && map != null) SpeedDensity.mafGs(rpm, map, v["01.0F"] ?: 25.0, p).also { out[Calculated.MAF_EST.key] = it } else null
        }
        // ~1.32 hp per g/s of air on petrol (stoichiometric, typical BSFC); 1 hp = 0.7457 kW
        maf?.let { out[Calculated.POWER.key] = if (stopped) 0.0 else it * 1.32 * 0.7457 * (14.7 / fuel.stoich).coerceAtMost(1.6) }
        val pct = v["01.62"]; val ref = v["01.63"]
        if (pct != null && ref != null) out[Calculated.TORQUE_EST.key] = pct / 100 * ref

        val fuelRate = v["01.5E"] ?: maf?.let { if (stopped) 0.0 else it * 3600.0 / (fuel.stoich * fuel.densityGL) }
        val speed = v["01.0D"]
        if (fuelRate != null) {
            out[Calculated.FUEL_RATE.key] = fuelRate
            if (speed != null) out[Calculated.ECONOMY.key] = if (speed > 3) fuelRate / speed * 100 else Double.NaN
        }
        // While the car's signal is lost, GPS keeps the distance going.
        (speed ?: v[Calculated.GPS_SPEED.key]?.takeIf { _carStatus.value == CarStatus.LOST })?.let { tripDistance += it * dt / 3600.0 }
        if (speed != null) {
            recorder?.let { if (speed > it.maxSpeed) it.maxSpeed = speed }
        }
        if (fuelRate != null) tripFuel += fuelRate * dt / 3600.0
        tripTime += dt
        out[Calculated.TRIP_DISTANCE.key] = tripDistance
        out[Calculated.TRIP_FUEL.key] = tripFuel
        out[Calculated.TRIP_TIME.key] = tripTime
        // Grade and climb from the phone's altitude; see LiveTerrain.
        terrain.update(now, baroRaw.takeIf { !it.isNaN() }, v[Calculated.GPS_ALT.key],
            (v["01.0D"] ?: v[Calculated.GPS_SPEED.key])?.div(3.6) ?: Double.NaN, tripDistance * 1000)
        if (terrain.active) {
            if (terrain.gradeValid) out[Calculated.GRADE.key] = terrain.gradePct
            out[Calculated.TRIP_CLIMB.key] = terrain.climbM
            out[Calculated.TRIP_DESCENT.key] = terrain.descentM
        }
        val tripL100 = if (tripDistance > 0.1) tripFuel / tripDistance * 100 else null
        tripL100?.let { out[Calculated.TRIP_ECONOMY.key] = it }
        if (tripTime > 5) out[Calculated.TRIP_AVG_SPEED.key] = tripDistance / tripTime * 3600
        // Range: remaining fuel at this trip's consumption (or a conservative 10 L/100 km before there's
        // data).
        v["01.2F"]?.let { level ->
            val l100 = tripL100?.takeIf { tripDistance > 2 } ?: 10.0
            out[Calculated.RANGE.key] = level / 100 * p.tankL / l100 * 100
        }
        recorder?.let { it.distanceKm = tripDistance - recorderTripBase; it.fuelL = tripFuel - recorderFuelBase }

        for ((k, x) in out) {
            if (!x.isNaN() && !k.startsWith("trip.")) {
                history(k).add(now, x.toFloat())
                liveRecorder?.record(now, k, x)
            }
        }
        // Calculated values whose inputs have gone (sensor no longer polled, engine off) go too.
        val gone = if (live == null) emptySet() else ENGINE_DERIVED - out.keys
        _values.update { old -> HashMap(old).apply { keys.removeAll(gone); putAll(out) } }
        checkAlerts(out, now)
    }

    private companion object {
        /** Faster than this, a car that stops answering wasn't switched off. Above GPS jitter at a standstill. */
        const val MOVING_KMH = 8.0
        /** GPS above this means driving, not somebody walking off with the phone. */
        const val DRIVING_KMH = 20.0
        /** Values [derive] works out from engine sensors; they disappear when their inputs do. */
        val ENGINE_DERIVED = setOf(
            Calculated.BOOST.key, Calculated.BOOST_EST.key, Calculated.AFR.key, Calculated.MAF_EST.key, Calculated.POWER.key,
            Calculated.TORQUE_EST.key, Calculated.FUEL_RATE.key, Calculated.ECONOMY.key, Calculated.RANGE.key,
        )
    }

    /** Label the drive being recorded with the vehicle it belongs to (the active one, or the simulator). */
    private fun tagRecording(target: ConnectTarget) {
        val r = recorder ?: return
        if (target is ConnectTarget.Demo) { r.carId = SessionStore.SIMULATOR; r.carName = "Simulator" }
        else profile().let { r.carId = it.id; r.carName = it.name }
    }

    /** The selected car has changed (or been renamed) mid-connection: the drive being recorded follows it. */
    fun retagRecording() {
        val target = recordingLabel?.third ?: return
        val before = recorder?.carId
        tagRecording(target)
        recorder?.let { if (before != null && before != it.carId) log("This drive is now filed under ${it.carName}") }
    }

    /** The id of the drive being recorded right now, or null. The Logs screen won't delete this one. */
    val recordingId: String? get() = recorder?.id

    // ------------------------------------------------------------------ replay

    private var replayJob: Job? = null

    /**
     * Play a recorded drive back through [publish], so dashboards, graphs and alerts behave exactly as
     * they did live. Timestamps are scaled by [speed] (2f plays twice as fast). GPS coordinates are
     * skipped because they aren't gauge values. Any live connection is closed first.
     */
    fun startReplay(data: SessionData, speed: Float = 1f) {
        disconnect(silent = true)
        stopReplay()
        val events = data.series.flatMap { (k, s) -> s.first.indices.map { Triple(s.first[it], k, s.second[it].toDouble()) } }
            .filter { !it.second.startsWith("gps.lat") && !it.second.startsWith("gps.lon") && it.second != DriveAnalysis.BARO_RAW }
            .sortedBy { it.first }
        if (events.isEmpty()) return
        val end = events.last().first.coerceAtLeast(1)
        replayJob = scope.launch {
            _state.value = ConnState.Replaying(data.summary.title, 0f, speed)
            var i = 0
            val wall0 = System.currentTimeMillis()
            while (isActive && i < events.size) {
                val target = ((System.currentTimeMillis() - wall0) * speed).toLong()
                val batch = HashMap<String, Double>()
                while (i < events.size && events[i].first <= target) { batch[events[i].second] = events[i].third; i++ }
                if (batch.isNotEmpty()) publish(batch)
                _state.value = ConnState.Replaying(data.summary.title, (target.toFloat() / end).coerceIn(0f, 1f), speed)
                delay(50)
            }
            _state.value = ConnState.Disconnected
            _values.value = emptyMap()
        }
    }

    fun stopReplay() {
        if (replayJob == null) return
        replayJob?.cancel(); replayJob = null
        _state.value = ConnState.Disconnected
        _values.value = emptyMap()
    }

    // ------------------------------------------------------------------ on-demand operations

    // On-demand operations below are called from screens (Diagnose, console...) and need an active
    // connection.
    private fun requireSession(): ObdSession = session ?: throw IllegalStateException("Not connected")

    suspend fun readDtcs(): List<Dtc> = requireSession().readDtcs().also { log("Read ${it.size} trouble code(s)") }
    suspend fun clearDtcs(): Boolean = requireSession().clearDtcs().also { log(if (it) "Trouble codes cleared" else "Clear codes: no confirmation from ECU") }
    suspend fun readReadiness(): Readiness? = requireSession().readReadiness()
    suspend fun readFreezeFrame(): FreezeFrame? = requireSession().readFreezeFrame()
    suspend fun readVehicleInfo(): VehicleInfo = requireSession().readVehicleInfo().also { _vehicle.value = it }
    suspend fun readMode06(progress: (String) -> Unit = {}): List<TestResult> = requireSession().readMode06(progress)
    suspend fun readMode05(progress: (String) -> Unit = {}): List<TestResult> = requireSession().readMode05(progress)
    suspend fun readEmissionsInfo(): ObdSession.EmissionsInfo = requireSession().readEmissionsInfo()
    suspend fun scanModules(progress: (Int, Int, Int) -> Unit): List<ObdSession.Module> = requireSession().scanModules(progress)
    suspend fun clearModule(m: ObdSession.Module): Boolean = requireSession().clearModule(m).also { log("Clear module %03X: %s".format(m.requestId, if (it) "ok" else "no confirmation")) }

    /** Send a raw command from the adapter console and return the reply. Both sides are logged. */
    suspend fun console(cmd: String): String {
        val s = requireSession()
        log(cmd, LogLine.Kind.TX)
        val r = s.raw(cmd)
        log(r, LogLine.Kind.RX)
        return r
    }

    /** Run a custom PID once and describe the result, for the "Test" button in the custom PID editor. */
    suspend fun testCustom(c: CustomPid): String {
        val s = requireSession()
        val data = s.queryCustom(c.request, c.header) ?: return "No response"
        val hex = data.joinToString(" ") { "%02X".format(it) }
        val v = runCatching { Expression.cached(c.equation).eval(data) }
        return v.fold({ "Bytes: $hex → %.3f".format(it) }, { "Bytes: $hex · equation error: ${it.message}" })
    }
}
