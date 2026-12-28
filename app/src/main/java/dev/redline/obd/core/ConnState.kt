package dev.redline.obd.core

import dev.redline.obd.core.obd.AdapterInfo
import dev.redline.obd.core.transport.ConnectTarget
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The small types ObdManager publishes for the screens to show.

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
    /** Nothing open. */
    data object Disconnected : ConnState()
    /** [step] is the stage to show, such as "Detecting protocol". */
    data class Connecting(val target: ConnectTarget, val step: String, val reconnecting: Boolean = false) : ConnState()
    /** [transport] describes the link, such as "Bluetooth (OBDII)". */
    data class Connected(val target: ConnectTarget, val info: AdapterInfo, val transport: String) : ConnState()
    /** [message] says what to check. */
    data class Failed(val target: ConnectTarget, val message: String) : ConnState()
    /** [progress] runs from 0 to 1. */
    data class Replaying(val title: String, val progress: Float, val speed: Float) : ConnState()
}

/**
 * One line of the adapter log shown in the console screen and shared from "Share log".
 * TX/RX lines are only produced while traffic logging is on, because they are very chatty.
 */
data class LogLine(val time: Long, val text: String, val kind: Kind = Kind.INFO) {
    /** Sent to the adapter (TX), received (RX), something that went wrong, or anything else. */
    enum class Kind { INFO, TX, RX, ERROR }
    val clock: String get() = CLOCK.get()!!.format(Date(time))

    private companion object {
        // SimpleDateFormat is costly to create and not thread-safe; keep one per thread.
        val CLOCK = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue() = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        }
    }
}

/**
 * Live view of one CAN identifier for the bus monitor screen.
 * [hz] is the average rate since the id was first seen; [changedMask] has bit n set when byte n
 * differed from the previous frame, so the UI can highlight bytes that are moving.
 */
data class SniffedId(val id: Long, val data: IntArray, val count: Int, val hz: Float, val changedMask: Int)
