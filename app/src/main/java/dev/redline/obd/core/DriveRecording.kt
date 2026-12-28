package dev.redline.obd.core

import dev.redline.obd.core.data.SessionStore
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.transport.ConnectTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Is the car answering? [OFF]: silent, and it was standing still. [LOST]: silent, but it was moving. */
enum class CarStatus { ANSWERING, OFF, LOST }

/**
 * Decides when a drive starts, pauses and ends, and writes it to the drive log.
 *
 * A drive ends when the car is switched off. All we can see is that the car stopped answering, and
 * the car's speed at that moment says which it was:
 *
 *  - **Standing still: switched off** ([CarStatus.OFF]). Recording pauses at once. After [endAfterMs]
 *    the drive is saved as ending when the silence began. A shorter silence (a stall and restart)
 *    carries on in the same drive.
 *  - **Moving: signal lost** ([CarStatus.LOST]). Nobody switches off at speed. The drive goes on, even
 *    across a reconnect, with GPS and the other phone sensors still recorded. It is only saved if
 *    nothing comes back for [giveUpAfterMs].
 *
 * [ObdManager] reports what happens on the connection by calling the functions below. They are
 * synchronized because it does so from the poll loop, the watchdog and the main thread.
 * The files themselves are written by [SessionStore].
 */
class DriveRecording(
    private val sessions: SessionStore,
    /** The car selected in the app, which the drive is filed under. */
    private val car: () -> VehicleProfile,
    /** Whether drives should be recorded at all (Settings › Record every drive). */
    private val enabled: () -> Boolean,
    private val log: (String) -> Unit,
) {
    /** What a drive is labelled with, known once a connection is up. */
    class Label(val adapter: String, val protocol: String, val target: ConnectTarget)

    private val _status = MutableStateFlow(CarStatus.ANSWERING)
    /** Whether the car is answering, and if not, what that most likely means. */
    val status: StateFlow<CarStatus> = _status.asStateFlow()

    private val _active = MutableStateFlow(false)
    /** True while a drive is being written: not while it's paused because the car is off. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    /** How long a car that's switched off has to stay silent before the drive is saved. Tests shorten it. */
    @Volatile internal var endAfterMs = 30_000L
    /** How long to wait for a signal lost on the move. Tests shorten it. */
    @Volatile internal var giveUpAfterMs = 300_000L

    @Volatile private var recorder: SessionStore.Recorder? = null
    @Volatile private var silentSince = 0L
    private var label: Label? = null
    private var vin = ""
    // Trip totals when this drive started, so its log holds only its own distance and fuel.
    private var kmAtStart = 0.0
    private var fuelAtStart = 0.0

    /** True if a drive is open, whether it's being written, paused or waiting for a lost signal. */
    val open: Boolean get() = recorder != null

    /** The id of the open drive, or null. */
    val id: String? get() = recorder?.id

    /** A connection is up and the car is answering. Carries on with a waiting drive, or starts one. */
    @Synchronized fun connected(label: Label, tripKm: Double, tripFuelL: Double) {
        this.label = label
        vin = ""
        _status.value = CarStatus.ANSWERING
        silentSince = 0
        if (recorder != null) log("Back again: the drive carries on")
        else if (enabled()) start(tripKm, tripFuelL)
    }

    /** The car has stopped answering. [moving] decides what that means, see the class comment. */
    @Synchronized fun carWentSilent(moving: Boolean) {
        silentSince = System.currentTimeMillis()
        _status.value = if (moving) CarStatus.LOST else CarStatus.OFF
        _active.value = recorder != null && moving
    }

    /** It looked switched off, but the phone is on the move, so the signal was lost after all. */
    @Synchronized fun movingAfterAll() {
        _status.value = CarStatus.LOST
        _active.value = recorder != null
    }

    /** The car is answering again on the same connection. */
    @Synchronized fun carIsBack(tripKm: Double, tripFuelL: Double) {
        _status.value = CarStatus.ANSWERING
        silentSince = 0
        // Back in time: same drive. Too late: the last one has been saved, so start another.
        if (recorder != null) _active.value = true
        else if (enabled()) { start(tripKm, tripFuelL); log("Recording a new drive") }
    }

    /**
     * The connection broke. Returns true if the open drive should wait for the next one, which is the
     * case when the car was [moving] and we [willRetry]. Otherwise the drive is saved.
     */
    @Synchronized fun connectionLost(willRetry: Boolean, moving: Boolean): Boolean {
        val now = System.currentTimeMillis()
        val waits = willRetry && recorder != null && (_status.value == CarStatus.LOST || moving) &&
            (silentSince == 0L || now - silentSince < giveUpAfterMs)
        if (waits) {
            if (silentSince == 0L) silentSince = now
            _status.value = CarStatus.LOST
            label = null
        } else disconnected()
        return waits
    }

    /** The connection was closed on purpose: save the drive. */
    @Synchronized fun disconnected() {
        finish()
        _status.value = CarStatus.ANSWERING
        label = null
    }

    /** Save the drive if the car has been silent for too long. Called about once a second. */
    @Synchronized fun endIfOver() {
        if (recorder == null || silentSince == 0L) return
        val limit = if (_status.value == CarStatus.LOST) giveUpAfterMs else endAfterMs
        if (System.currentTimeMillis() - silentSince <= limit) return
        finish()
        _status.value = CarStatus.OFF
        log("Nothing from the car for ${limit / 1000} s: drive saved. A new one starts when it answers again.")
    }

    /** Write one reading, unless there is no drive or it's paused. */
    fun write(timeMs: Long, key: String, value: Double) {
        if (_status.value != CarStatus.OFF) recorder?.record(timeMs, key, value)
    }

    /** Keep the drive's totals up to date. [speedKmh] is the car's speed, if it's being read. */
    @Synchronized fun updateTotals(tripKm: Double, tripFuelL: Double, speedKmh: Double?) {
        val r = recorder ?: return
        r.distanceKm = tripKm - kmAtStart
        r.fuelL = tripFuelL - fuelAtStart
        if (speedKmh != null && speedKmh > r.maxSpeed) r.maxSpeed = speedKmh
    }

    /** The trip computer is about to be zeroed. The drive keeps its own totals, so shift its start back. */
    @Synchronized fun tripWillReset(tripKm: Double, tripFuelL: Double) {
        kmAtStart -= tripKm
        fuelAtStart -= tripFuelL
    }

    /** The car's VIN, read just after connecting. */
    @Synchronized fun setVin(vin: String?) {
        this.vin = vin ?: ""
        recorder?.vehicle = this.vin
    }

    /** The selected car has changed or been renamed: the open drive follows it. */
    @Synchronized fun carChanged() {
        val before = recorder?.carId
        fileUnderCar()
        recorder?.let { if (before != null && before != it.carId) log("This drive is now filed under ${it.carName}") }
    }

    private fun start(tripKm: Double, tripFuelL: Double) {
        val l = label ?: return
        silentSince = 0
        recorder = sessions.startRecording().also { it.adapter = l.adapter; it.protocol = l.protocol; it.vehicle = vin }
        kmAtStart = tripKm
        fuelAtStart = tripFuelL
        fileUnderCar()
        _active.value = true
    }

    /** Save the open drive. If the car is off, it ended when the silence began. */
    private fun finish() {
        recorder?.let { if (_status.value == CarStatus.OFF && silentSince > 0) it.finish(silentSince) else it.finish() }
        recorder = null
        silentSince = 0
        _active.value = false
    }

    private fun fileUnderCar() {
        val r = recorder ?: return
        if ((label ?: return).target is ConnectTarget.Demo) { r.carId = SessionStore.SIMULATOR; r.carName = "Simulator" }
        else car().let { r.carId = it.id; r.carName = it.name }
    }
}
