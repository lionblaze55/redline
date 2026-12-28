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
import dev.redline.obd.core.perf.SpeedometerError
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
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns the adapter connection, and is the single source of truth for live values.
 *
 * How a reading gets from the car to a gauge:
 *  1. Screens call [subscribe] with the value keys they display ("01.0C" for RPM, "calc.boost", ...).
 *  2. [pollLoop] works out which sensors that needs ([PollPlan]), and [PollScheduler] picks what each
 *     request asks for.
 *  3. [askCar] sends the request, decodes the reply through [Pids], and hands the values to [publish].
 *  4. [publish] updates [values] and each key's [History], writes the drive log and checks alerts.
 *  5. [calculate] has [DriveComputer] work out boost, fuel economy, the trip and so on from them.
 *
 * What it leaves to others, one file each: when a drive starts and ends ([DriveRecording]), the
 * calculations ([DriveComputer]), the polling order ([PollScheduler]), alerts ([AlertWatch]) and
 * replay ([DriveReplay]).
 *
 * The file is in this order: state the screens read, functions the screens call, connecting,
 * polling, a silent car, broadcast CAN, publishing, replay, one-off requests such as trouble codes.
 *
 * Everything is in metric units (km/h, °C, kPa, L, g/s). Conversion to the user's units happens only
 * at display time, in UnitFormatter.
 *
 * Settings, the car profile and so on are passed in as functions rather than values, so the manager
 * always reads the current ones without needing to be told about changes, and tests can pass fakes.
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
    /** Connected, connecting, failed... See [ConnState]. */
    val state: StateFlow<ConnState> = _state.asStateFlow()

    private val _values = MutableStateFlow<Map<String, Double>>(emptyMap())
    /** The latest value of everything, in metric units, by value key. */
    val values: StateFlow<Map<String, Double>> = _values.asStateFlow()

    private val histories = ConcurrentHashMap<String, History>()
    /** The last minute or so of readings for [key], for graphs. */
    fun history(key: String): History = histories.getOrPut(key) { History() }

    private val _log = MutableStateFlow<List<LogLine>>(emptyList())
    /** The adapter log, shown in More › Adapter console. */
    val log: StateFlow<List<LogLine>> = _log.asStateFlow()

    /** When drives start, pause and end. */
    internal val drives = DriveRecording(sessions, profile, enabled = { settings().recordSessions }, log = { log(it) })
    /** True while a drive is actually being written: not while paused because the car is off. */
    val recording: StateFlow<Boolean> = drives.active
    /** Whether the car is answering, and if not, what that most likely means. Shown in the status bar. */
    val carStatus: StateFlow<CarStatus> = drives.status
    /** The id of the drive being recorded right now, or null. The Logs screen won't delete this one. */
    val recordingId: String? get() = drives.id

    private val _vehicle = MutableStateFlow<VehicleInfo?>(null)
    /** The connected car's VIN and part numbers, once read. */
    val vehicle: StateFlow<VehicleInfo?> = _vehicle.asStateFlow()

    private val _alerts = MutableSharedFlow<AlertEvent>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Alerts as they go off. */
    val alerts: SharedFlow<AlertEvent> = _alerts.asSharedFlow()

    private val _sniff = MutableStateFlow<Map<Long, SniffedId>>(emptyMap())
    /** What the bus monitor has seen so far, by CAN id. */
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
    // Set when the user asks to disconnect (or a new connect replaces this one). Every loop checks it
    // so we stop promptly and never auto-reconnect against the user's wishes.
    @Volatile private var userDisconnect = false

    // Standard PIDs the poll loop is requesting right now, or null when everything is broadcast
    // (J1939). A reading stays in [values] after its PID stops being polled, so [calculate] uses this to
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
    private val scheduler = PollScheduler()
    private val computer = DriveComputer()
    private val alertWatch = AlertWatch()

    /** True while the adapter is connected, whether or not the car is answering. */
    val connected get() = _state.value is ConnState.Connected
    /** What was learned about the adapter and car at connect, or null when not connected. */
    val adapterInfo: AdapterInfo? get() = (_state.value as? ConnState.Connected)?.info
    /** True when connected to a truck or bus that broadcasts its data instead of answering requests. */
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
    /** [owner] no longer shows anything. */
    fun unsubscribe(owner: String) { subscriptions.remove(owner) }

    /**
     * Zero the trip computer (distance, fuel used, time, climb). Trip figures otherwise survive
     * reconnects. Synchronized with [calculate], which adds to the same totals from the poll loop.
     */
    @Synchronized fun resetTrip() {
        drives.tripWillReset(computer.distanceKm, computer.fuelL)
        computer.resetTrip()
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
        if (session == null && drives.open) calculate()
    }

    /** Compare the car's speed with a new GPS speed; see SpeedometerError. */
    private fun speedError(gps: Double) {
        val obd = _values.value["01.0D"]?.takeIf { System.currentTimeMillis() - obdSpeedMs < 2_000 }
        val e = computer.speedometerError(gps, obd)
        if (e != null) publish(mapOf(Calculated.SPEED_ERROR.key to e))
        else if (obd == null) _values.update { if (Calculated.SPEED_ERROR.key in it) it - Calculated.SPEED_ERROR.key else it }
    }

    /**
     * Barometer altitude in metres before GPS anchoring, or NaN when the barometer stops. Used for
     * climb and grade, and recorded as "baro.raw" so the drive viewer can do the same.
     */
    fun setBaroRaw(altM: Double) {
        computer.barometerM = altM
        if (!altM.isNaN()) record(mapOf(DriveAnalysis.BARO_RAW to altM))
    }

    /** Record-only values (GPS coordinates) that don't belong on gauges. */
    fun record(update: Map<String, Double>) {
        val t = System.currentTimeMillis()
        update.forEach { (k, v) -> drives.write(t, k, v) }
    }

    // ------------------------------------------------------------------ connection lifecycle

    /** How often to try again once an adapter seems to be asleep. Tests shorten it. */
    @Volatile internal var slowRetryMs = 15_000L
    /** The first wait after a lost connection; each further one is this much longer. Tests shorten it. */
    @Volatile internal var retryStepMs = 1_500L
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    /** If we're waiting to retry a lost connection, try now. Called when the app comes to the front. */
    fun wake() { wakeSignal.trySend(Unit) }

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
                    // Lost on the move, the drive waits for the connection to come back.
                    val driveWaits = drives.connectionLost(willRetry = canRetry, moving = moving())
                    closeLink()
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
                        if (!driveWaits && linkUp) { linkUp = false; onLinkChanged(false, target.label) }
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
        drives.disconnected()
        closeLink()
        if (!silent) _state.value = ConnState.Disconnected
        onLinkChanged(false, "")
    }

    /** Close the transport and drop live readings. Trip figures are kept, so a brief link loss doesn't reset them. */
    private fun closeLink() {
        runCatching { transport?.close() }
        transport = null
        session = null
        alertWatch.reset()
        _values.update { v -> v.filterKeys { it.startsWith("trip.") } }
    }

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

        val protocol = "${info.protocol.label} · ${info.supportedPids.size} sensors" + if (info.timing.isEmpty()) "" else " · ${info.timing}"
        drives.connected(DriveRecording.Label(info.chipLabel + " · " + t.description, protocol, target), computer.distanceKm, computer.fuelL)
        _vehicle.value = runCatching { sess.readVehicleInfo() }.getOrNull()
        drives.setVin(_vehicle.value?.vin)
        onCarIdentified(_vehicle.value?.vin, info.supportedPids, target)
        drives.carChanged() // recognising the car by its VIN may just have switched vehicles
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
            drives.endIfOver()
            if (!stalled && System.currentTimeMillis() - lastCarMs > staleMs) {
                stalled = true
                log("Nothing from the car for ${staleMs / 1000} s; gauges cleared until it answers")
                clearCarValues()
            }
        }
    }

    // ------------------------------------------------------------------ polling

    /** What [askCar] did with its turn. */
    private enum class Asked { NOTHING, HALF_A_PAIR, DONE }

    // Whether the car is answering, as [pollLoop] sees it. Three requests in a row without an answer
    // make it quiet, which lasts until it answers something.
    private var unanswered = 0
    private var quiet = false
    private var lastRecovery = 0L

    /**
     * The main loop while connected. Each turn sends one request, then works out the calculated values.
     *
     * Three things can take over from normal polling while active: [consoleMode] (the user is typing
     * raw commands), [sniffing] (the CAN bus monitor is open) and broadcast CAN signals on screen. All
     * three are checked between requests, so they take effect quickly.
     *
     * A dead link shows up as an exception from the session or as a transport that says it's closed.
     * Both end the loop with an exception, so that [connect] can reconnect.
     */
    private suspend fun pollLoop(sess: ObdSession) {
        val started = System.currentTimeMillis()
        computer.startClock(started)
        lastCarMs = started; stalled = false
        scheduler.reset()
        unanswered = 0; quiet = false
        var lastVoltage = 0L
        while (currentCoroutineContext().isActive && !userDisconnect) {
            if (consoleMode) { delay(200); continue }
            if (sniffing) { sniffLoop(sess); continue }
            val keys = subscriptions.values.flatten().toSet()
            if (listenIfWanted(sess, keys)) continue

            if (quiet) tryToRecover(sess)
            val asked = if (sess.isJ1939) readTruck(sess) else askCar(sess, keys)

            val now = System.currentTimeMillis()
            if (!sess.isJ1939 && now - lastVoltage > VOLTAGE_EVERY_MS) {
                sess.readVoltage()?.let { publish(mapOf(Calculated.VOLTAGE.key to it)) }
                lastVoltage = now
            }
            if (asked != Asked.HALF_A_PAIR) calculate()
            if (transport?.isOpen != true) throw IllegalStateException("Link closed")

            // Normally go straight on to the next request: the adapter is the bottleneck.
            if (quiet && !drives.open) delay(3_000) // parked, drive saved: go easy on both batteries
            else if (quiet || asked == Asked.NOTHING) delay(250)
        }
    }

    /** Send the next request to the car and publish what comes back. */
    private suspend fun askCar(sess: ObdSession, keys: Set<String>): Asked {
        val plan = PollPlan.of(keys, sess.supported, customPids(), alertRules(), recording = drives.open)
        livePids = plan.pids
        // While the car is quiet, ask for one sensor as a probe, whatever is on screen, so that we
        // notice when it starts.
        val request = if (quiet) PollRequest(listOf(PollScheduler.LEAD.firstOrNull { it in sess.supported } ?: 0x0C))
            else scheduler.next(plan, if (sess.multiPid) sess.maxBatch else 1)
        when {
            request == null -> lastCarMs = System.currentTimeMillis() // nothing to ask for, so silence is expected
            request.custom != null -> askCustom(sess, request.custom)
            else -> {
                val replies = sess.queryPids(request.pids)
                val out = HashMap<String, Double>()
                for (pid in request.pids) {
                    val value = replies[pid]?.let { data -> runCatching { Pids.byPid[pid]?.decode(data) }.getOrNull() }
                    scheduler.result(PollScheduler.key(pid), value)
                    if (value != null) out[PollScheduler.key(pid)] = value
                }
                heard(sess, replies.isNotEmpty())
                publish(out)
            }
        }
        // A sensor that's no longer being asked for would otherwise sit in [values] at its last reading
        // for ever, on gauges, in the broadcast and on the widget.
        if (!quiet) dropUnpolled(plan.pids)
        return if (request == null) Asked.NOTHING else if (request.halfPair) Asked.HALF_A_PAIR else Asked.DONE
    }

    /** Read one custom PID and work out its equation. */
    private suspend fun askCustom(sess: ObdSession, custom: CustomPid) {
        val data = sess.queryCustom(custom.request, custom.header)
        val value = data?.let { runCatching { Expression.cached(custom.equation).eval(it) }.getOrNull() }
        if (data != null) lastCarMs = System.currentTimeMillis()
        scheduler.result(custom.key, value)
        if (value != null) publish(mapOf(custom.key to value))
    }

    /** J1939 trucks broadcast their readings all the time, so listen for a moment instead of asking. */
    private suspend fun readTruck(sess: ObdSession): Asked {
        livePids = null
        val got = sess.pollJ1939()
        publish(got)
        heard(sess, got.isNotEmpty())
        return Asked.DONE
    }

    // ------------------------------------------------------------------ a silent car

    /** Note whether the car [answered] the last request, and act when it falls silent or comes back. */
    private fun heard(sess: ObdSession, answered: Boolean) {
        if (answered) {
            lastCarMs = System.currentTimeMillis(); stalled = false
            unanswered = 0
            if (quiet) {
                quiet = false
                log("The car is answering again")
                drives.carIsBack(computer.distanceKm, computer.fuelL)
            }
        } else if (++unanswered >= 3 && !quiet) {
            quiet = true
            lastRecovery = 0L
            stalled = true // cleared and logged here, so the watchdog needn't say it again
            val moving = moving()
            drives.carWentSilent(moving)
            log("The car has stopped answering (${sess.lastFailure}). " + if (moving) "It was moving, so this is a lost signal; the drive goes on."
                else "It was standing still, so it was probably switched off.", LogLine.Kind.ERROR)
            clearCarValues()
        }
    }

    /**
     * While the car is silent, set the adapter up again every [RECOVER_EVERY_MS], in case the fault is
     * there and not a car that's switched off. If that doesn't help and we're on the move, the car is
     * certainly there, so throw to have [connect] make the whole connection again.
     */
    private suspend fun tryToRecover(sess: ObdSession) {
        if (carStatus.value == CarStatus.OFF && (_values.value[Calculated.GPS_SPEED.key] ?: 0.0) > DRIVING_KMH) {
            drives.movingAfterAll()
            lastRecovery = 0L
            log("GPS says the car is moving, so it isn't switched off")
        }
        if (System.currentTimeMillis() - lastRecovery < RECOVER_EVERY_MS) return
        val back = sess.recover()
        lastRecovery = System.currentTimeMillis()
        if (back) {
            log("The adapter was set up again and the car answered")
            heard(sess, true)
        } else if (carStatus.value == CarStatus.LOST && settings().autoReconnect) {
            throw IllegalStateException("The car still isn't answering")
        }
    }

    /** Was the car moving when last heard from, or is the phone moving now? */
    private fun moving(): Boolean {
        // [staleWatch] may already have cleared the car's speed from the gauges, so it's kept separately.
        val carSpeed = lastCarSpeed.takeIf { System.currentTimeMillis() - obdSpeedMs < 30_000 } ?: 0.0
        return maxOf(carSpeed, _values.value[Calculated.GPS_SPEED.key] ?: 0.0) > MOVING_KMH
    }

    /** Drop every reading that came from the car, and everything worked out from them. */
    private fun clearCarValues() {
        _values.update { v -> v.filterKeys { k -> !(k.startsWith("01.") || k.startsWith("custom.") || k.startsWith("j1939.") || k.startsWith("can.") ||
            k in DriveComputer.FROM_ENGINE || k == Calculated.SPEED_ERROR.key) } }
    }

    /** Remove standard-PID readings that aren't in [live] (the PIDs being polled). Null means keep all. */
    private fun dropUnpolled(live: Set<Int>?) {
        if (live == null) return
        fun stale(k: String) = k.startsWith("01.") && k.substring(3).toIntOrNull(16) !in live
        _values.update { v -> if (v.keys.none(::stale)) v else v.filterKeys { !stale(it) } }
    }

    // ------------------------------------------------------------------ broadcast CAN

    private fun ObdSession.adapterIsCan() = protocol.isCan && !isJ1939

    /**
     * If signals from the loaded DBC file are on screen, listen for them instead of polling. Returns
     * false if there are none, so polling should go ahead.
     */
    private suspend fun listenIfWanted(sess: ObdSession, keys: Set<String>): Boolean {
        val signals = keys.filter { it.startsWith("can.") }.toSet()
        val file = dbc()
        if (signals.isEmpty() || file == null || !sess.adapterIsCan()) return false
        livePids = emptySet()
        listenLoop(sess, file, signals)
        return true
    }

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
        var lastCalculated = 0L
        sess.monitorCan(byId.keys, until = {
            userDisconnect || consoleMode || sniffing || subscriptions.values.flatten().toSet().filter { it.startsWith("can.") }.toSet() != keys
        }) { f ->
            val sigs = byId[f.id] ?: return@monitorCan
            val out = HashMap<String, Double>()
            for (s in sigs) s.decode(f.data)?.let { out[s.key] = it }
            publish(out)
            val now = System.currentTimeMillis()
            lastCarMs = now; stalled = false
            if (now - lastCalculated > 250) { calculate(); lastCalculated = now }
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

    // ------------------------------------------------------------------ publishing values

    /**
     * Store new values: update [values], append to each key's rolling [History], record them in the
     * current session and check alert rules. All live values go through here.
     */
    private fun publish(update: Map<String, Double>, time: Long = System.currentTimeMillis()) {
        if (update.isEmpty()) return
        for ((k, v) in update) {
            history(k).add(time, v.toFloat())
            drives.write(time, k, v)
        }
        update["01.0D"]?.let { obdSpeedMs = time; lastCarSpeed = it }
        // publish() runs on the poll loop and on the main thread (phone sensors). update {} makes the
        // read-modify-write atomic, so one thread can't overwrite values the other just added.
        _values.update { old -> HashMap(old).apply { putAll(update) } }
        alertWatch.check(alertRules(), update, time).forEach { _alerts.tryEmit(it) }
    }

    /**
     * Have [DriveComputer] work out the calculated values from the current readings, and put them with
     * the rest. Only sensors being read right now are used, see [livePids].
     */
    @Synchronized private fun calculate() {
        val live = livePids
        val current = _values.value.let { all ->
            if (live == null) all
            else all.filterKeys { k -> !k.startsWith("01.") || k.substring(3).toIntOrNull(16) in live }
        }
        val now = System.currentTimeMillis()
        val out = computer.calculate(
            current, profile(), now,
            estimateBoost = subscriptions.values.any { Calculated.BOOST_EST.key in it },
            useGpsSpeed = carStatus.value == CarStatus.LOST,
        )
        drives.updateTotals(computer.distanceKm, computer.fuelL, current["01.0D"])
        for ((k, x) in out) if (!x.isNaN() && !k.startsWith("trip.")) {
            history(k).add(now, x.toFloat())
            drives.write(now, k, x)
        }
        // Calculated values whose inputs have gone (sensor no longer polled, engine off) go too.
        val gone = if (live == null) emptySet() else DriveComputer.FROM_ENGINE - out.keys
        _values.update { old -> HashMap(old).apply { keys.removeAll(gone); putAll(out) } }
        alertWatch.check(alertRules(), out, now).forEach { _alerts.tryEmit(it) }
    }

    private companion object {
        /** Faster than this, a car that stops answering wasn't switched off. Above GPS jitter at a standstill. */
        const val MOVING_KMH = 8.0
        /** GPS above this means driving, not somebody walking off with the phone. */
        const val DRIVING_KMH = 20.0
        const val VOLTAGE_EVERY_MS = 4_000L
        const val RECOVER_EVERY_MS = 10_000L
    }

    /** The selected car has changed (or been renamed) mid-connection: the drive being recorded follows it. */
    fun retagRecording() = drives.carChanged()

    // ------------------------------------------------------------------ replay

    private var replayJob: Job? = null

    /** Play a recorded drive back on the gauges; see [DriveReplay]. Any live connection is closed first. */
    fun startReplay(data: SessionData, speed: Float = 1f) {
        disconnect(silent = true)
        stopReplay()
        val replay = DriveReplay(data, speed)
        if (replay.isEmpty) return
        val title = data.summary.title
        replayJob = scope.launch {
            _state.value = ConnState.Replaying(title, 0f, speed)
            replay.play(publish = { publish(it) }, progress = { _state.value = ConnState.Replaying(title, it, speed) })
            _state.value = ConnState.Disconnected
            _values.value = emptyMap()
        }
    }

    /** Stop a replay and clear the gauges. Does nothing if none is playing. */
    fun stopReplay() {
        if (replayJob == null) return
        replayJob?.cancel(); replayJob = null
        _state.value = ConnState.Disconnected
        _values.value = emptyMap()
    }

    // ------------------------------------------------------------------ on-demand operations

    // Called from screens (Diagnose, the console...). Each needs an active connection. The details are
    // described where they're implemented, in [ObdSession].
    private fun requireSession(): ObdSession = session ?: throw IllegalStateException("Not connected")

    /** Stored, pending and permanent trouble codes. */
    suspend fun readDtcs(): List<Dtc> = requireSession().readDtcs().also { log("Read ${it.size} trouble code(s)") }
    /** Clear trouble codes. True if the car confirmed it. */
    suspend fun clearDtcs(): Boolean = requireSession().clearDtcs().also { log(if (it) "Trouble codes cleared" else "Clear codes: no confirmation from ECU") }
    /** The warning light and the emissions self-tests. */
    suspend fun readReadiness(): Readiness? = requireSession().readReadiness()
    /** The readings stored when a code was set. */
    suspend fun readFreezeFrame(): FreezeFrame? = requireSession().readFreezeFrame()
    /** VIN and part numbers. */
    suspend fun readVehicleInfo(): VehicleInfo = requireSession().readVehicleInfo().also { _vehicle.value = it }
    /** On-board monitoring test results. */
    suspend fun readMode06(progress: (String) -> Unit = {}): List<TestResult> = requireSession().readMode06(progress)
    /** Oxygen sensor test results, on older cars. */
    suspend fun readMode05(progress: (String) -> Unit = {}): List<TestResult> = requireSession().readMode05(progress)
    /** How often each self-test has run. */
    suspend fun readEmissionsInfo(): ObdSession.EmissionsInfo = requireSession().readEmissionsInfo()
    /** Look for every computer in the car, and its codes. */
    suspend fun scanModules(progress: (Int, Int, Int) -> Unit): List<ObdSession.Module> = requireSession().scanModules(progress)
    /** Clear the codes of one computer found by [scanModules]. */
    suspend fun clearModule(m: ObdSession.Module): Boolean =
        requireSession().clearModule(m).also { log("Clear module %03X: %s".format(m.requestId, if (it) "ok" else "no confirmation")) }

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
