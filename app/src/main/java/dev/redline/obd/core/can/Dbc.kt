package dev.redline.obd.core.can

import dev.redline.obd.core.obd.Metric
import dev.redline.obd.core.obd.Quantity

/**
 * Minimal DBC reader for decoding raw CAN broadcast traffic, e.g. with the MIT-licensed opendbc
 * files from comma.ai. Supports Intel (little-endian) and Motorola (big-endian) signals, signed
 * values, factor/offset and units. Multiplexed signals are skipped, and so are value tables,
 * comments and attributes (BA_, VAL_, CM_), which aren't needed for decoding.
 *
 * Only BO_ (message) and SG_ (signal) lines are read, for example:
 *     BO_ 464 WHEEL_SPEEDS: 8 VSA
 *      SG_ WHEEL_SPEED_FL : 7|15@0+ (0.01,0) [0|250] "kph" EON
 */
class Dbc(val name: String, val messages: Map<Long, Message>) {

    /** One message: its CAN id, name, length in bytes ([dlc]) and the signals packed into it. */
    data class Message(val id: Long, val name: String, val dlc: Int, val signals: List<Signal>)

    /**
     * One value inside a message: where its bits are, and how to turn them into a number: raw ×
     * [factor] + [offset].
     */
    data class Signal(
        val message: String,
        val messageId: Long,
        val name: String,
        val startBit: Int,
        val length: Int,
        val littleEndian: Boolean,
        val signed: Boolean,
        val factor: Double,
        val offset: Double,
        val min: Double,
        val max: Double,
        val unit: String,
    ) {
        /** Metric key, e.g. "can.1D0.WHEEL_SPEED_FL". Stable as long as the DBC keeps the id and name. */
        val key: String get() = "can.%X.%s".format(messageId, name)

        /** Physical value from a frame's data bytes, or null if the frame is too short for this signal. */
        fun decode(data: IntArray): Double? {
            if (length <= 0 || length > 64) return null
            var raw = 0L
            if (littleEndian) {
                for (i in 0 until length) {
                    val bit = startBit + i
                    val byte = bit / 8
                    if (byte >= data.size) return null
                    if ((data[byte] shr (bit % 8)) and 1 == 1) raw = raw or (1L shl i)
                }
            } else {
                // Motorola: start bit is the MSB in DBC "sawtooth" numbering.
                var pos = startBit
                for (i in 0 until length) {
                    val byte = pos / 8
                    if (byte >= data.size) return null
                    raw = (raw shl 1) or ((data[byte] shr (pos % 8)) and 1).toLong()
                    pos = if (pos % 8 == 0) pos + 15 else pos - 1
                }
            }
            if (signed && length < 64 && (raw and (1L shl (length - 1))) != 0L) raw -= (1L shl length)
            return raw * factor + offset
        }

        /**
         * Expose the signal as a gauge metric. Uses the DBC's [min, max] range when it's set, otherwise the
         * signal's full raw range (capped at 16 bits so gauges stay readable).
         */
        fun metric(): Metric {
            val lo = if (min < max) min else 0.0
            val hi = if (min < max) max else (1 shl minOf(length, 16)) * factor + offset
            return Metric(key, "$name ($message)", name.take(12), Quantity.NONE, lo, hi,
                if (factor >= 1) 0 else if (factor >= 0.1) 1 else 2, unitLabel = unit, category = "CAN bus")
        }
    }

    /** Find a signal by its metric key, or null if the key isn't a "can." key from this file. */
    fun signal(key: String): Signal? {
        val parts = key.split('.', limit = 3)
        if (parts.size != 3 || parts[0] != "can") return null
        val id = parts[1].toLongOrNull(16) ?: return null
        return messages[id]?.signals?.firstOrNull { it.name == parts[2] }
    }

    val allSignals: List<Signal> get() = messages.values.flatMap { it.signals }

    companion object {
        private val BO = Regex("""^BO_\s+(\d+)\s+(\w+)\s*:\s*(\d+)""")
        private val SG = Regex(
            """^SG_\s+(\w+)\s*(M|m\d+)?\s*:\s*(\d+)\|(\d+)@([01])([+-])\s*\(\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*\)\s*\[\s*([-+0-9.eE]*)\s*\|\s*([-+0-9.eE]*)\s*]\s*"([^"]*)"""",
        )

        /** Parse DBC [text]. Never throws; lines it doesn't understand are ignored. */
        fun parse(name: String, text: String): Dbc {
            val msgs = LinkedHashMap<Long, Message>()
            var cur: Message? = null
            val sigs = mutableListOf<Signal>()
            fun flush() { cur?.let { msgs[it.id] = it.copy(signals = sigs.toList()) }; sigs.clear() }
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                val bo = BO.find(line)
                if (bo != null) {
                    flush()
                    // Extended IDs have bit 31 set in DBC files.
                    val id = bo.groupValues[1].toLong() and 0x1FFFFFFF
                    cur = Message(id, bo.groupValues[2], bo.groupValues[3].toInt(), emptyList())
                    continue
                }
                val sg = SG.find(line)
                if (sg != null && cur != null) {
                    if (sg.groupValues[2].isNotEmpty()) continue // multiplexed
                    sigs += Signal(
                        message = cur.name, messageId = cur.id, name = sg.groupValues[1],
                        startBit = sg.groupValues[3].toInt(), length = sg.groupValues[4].toInt(),
                        littleEndian = sg.groupValues[5] == "1", signed = sg.groupValues[6] == "-",
                        factor = sg.groupValues[7].toDouble(), offset = sg.groupValues[8].toDouble(),
                        min = sg.groupValues[9].toDoubleOrNull() ?: 0.0, max = sg.groupValues[10].toDoubleOrNull() ?: 0.0,
                        unit = sg.groupValues[11],
                    )
                }
            }
            flush()
            return Dbc(name, msgs)
        }
    }
}

/** A raw frame from the adapter's monitor mode. */
data class CanFrame(val id: Long, val data: IntArray, val extended: Boolean)

/** Helpers for the adapter's CAN monitor mode (ATMA). */
object CanMonitor {
    /** "1A0 11 22 33" / "1A0112233" (11-bit) or "18FEF100 ..." (29-bit). */
    fun parse(line: String): CanFrame? {
        val c = line.replace(" ", "").uppercase()
        if (c.isEmpty() || !c.all { it in '0'..'9' || it in 'A'..'F' }) return null
        val ext = c.length >= 10 && c.length % 2 == 0
        val hl = if (ext) 8 else 3
        if (c.length < hl || (c.length - hl) % 2 != 0) return null
        val id = c.substring(0, hl).toLongOrNull(16) ?: return null
        val body = c.substring(hl)
        return CanFrame(id, IntArray(body.length / 2) { body.substring(it * 2, it * 2 + 2).toInt(16) }, ext)
    }

    /**
     * Hardware filter that lets the wanted IDs through (and as few others as possible), so cheap
     * adapters don't overflow on a busy bus. Returns (filter, mask) for ATCF/ATCM: the mask keeps only
     * the bits that are equal in every wanted id, and the filter is those bits' values. With ids that
     * differ in many bits the filter gets loose, but it never blocks a wanted id.
     */
    fun filterFor(ids: Collection<Long>, extended: Boolean): Pair<Long, Long>? {
        if (ids.isEmpty()) return null
        val full = if (extended) 0x1FFFFFFFL else 0x7FFL
        var mask = full
        val first = ids.first()
        for (id in ids) mask = mask and (first xor id).inv() and full
        return (first and mask) to mask
    }
}
