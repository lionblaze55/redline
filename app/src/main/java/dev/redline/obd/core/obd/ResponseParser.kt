package dev.redline.obd.core.obd

/**
 * The OBD-II protocols an ELM327 understands. [elm] is the character used with ATSP / reported by
 * ATDPN; [canIdBits] is 11 or 29 for CAN protocols and 0 otherwise.
 *
 * Rough guide to which cars use what:
 *  - CAN 11/500: almost every car sold in the US from 2008 and the EU from ~2004 (petrol).
 *  - CAN 29/500: some GM, Mazda and other makes.
 *  - ISO 9141-2: many European and Asian cars from 1996 to the mid-2000s (K-line, 5-baud init).
 *  - KWP2000 (ISO 14230): similar era to 9141, on K-line, with 5-baud or fast init.
 *  - J1850 PWM: Ford, 1996-2003. J1850 VPW: GM and Chrysler, 1996-2007.
 *  - J1939: heavy-duty diesel trucks and buses.
 */
enum class ObdProtocol(val elm: Char, val label: String, val isCan: Boolean, val canIdBits: Int) {
    AUTO('0', "Automatic", false, 0),
    J1850_PWM('1', "SAE J1850 PWM (41.6 kbaud)", false, 0),
    J1850_VPW('2', "SAE J1850 VPW (10.4 kbaud)", false, 0),
    ISO_9141('3', "ISO 9141-2 (5 baud init)", false, 0),
    KWP_SLOW('4', "ISO 14230-4 KWP (5 baud init)", false, 0),
    KWP_FAST('5', "ISO 14230-4 KWP (fast init)", false, 0),
    CAN_11_500('6', "ISO 15765-4 CAN (11 bit, 500 kbaud)", true, 11),
    CAN_29_500('7', "ISO 15765-4 CAN (29 bit, 500 kbaud)", true, 29),
    CAN_11_250('8', "ISO 15765-4 CAN (11 bit, 250 kbaud)", true, 11),
    CAN_29_250('9', "ISO 15765-4 CAN (29 bit, 250 kbaud)", true, 29),
    J1939('A', "SAE J1939 CAN (29 bit, 250 kbaud)", true, 29),
    USER1('B', "User1 CAN (11 bit, 125 kbaud)", true, 11),
    USER2('C', "User2 CAN (11 bit, 50 kbaud)", true, 11);

    /** Not CAN: K-line or J1850. Replies have 3-byte headers and a checksum, and the bus is much slower. */
    val isLegacy get() = !isCan && this != AUTO
    /** K-line and J1850 cars are slow; give them longer timeouts. */
    val isSlow get() = this == ISO_9141 || this == KWP_SLOW || this == KWP_FAST

    companion object {
        fun fromElm(c: Char): ObdProtocol? = entries.firstOrNull { it.elm == c.uppercaseChar() }

        /** Parse ATDPN output: "6", "A6", "A3"... */
        fun fromDpn(s: String): ObdProtocol? {
            val t = s.trim().uppercase().replace(" ", "")
            if (t.isEmpty()) return null
            return fromElm(t.last())
        }

        /** Fallback order when automatic search fails: most common first. */
        val SEARCH_ORDER = listOf(CAN_11_500, CAN_29_500, ISO_9141, KWP_FAST, KWP_SLOW, J1850_VPW, J1850_PWM, CAN_11_250, CAN_29_250)
    }
}

/**
 * One reassembled reply from one ECU. [ecu] is the CAN id ("7E8"), the K-line/J1850 source
 * address ("10"), or "?" when headers are off. [data] starts at the service byte (0x41 for a
 * Mode 01 reply) and has had ISO-TP framing, headers and checksums removed.
 */
class EcuMessage(val ecu: String, val data: IntArray) {
    override fun toString() = "$ecu: " + data.joinToString(" ") { "%02X".format(it) }
}

/**
 * Either the messages in a reply, or why there were none ("NO DATA", "CAN ERROR", "?" for an unknown
 * command...).
 */
sealed class ParseResult {
    /** At least one ECU answered. */
    data class Ok(val messages: List<EcuMessage>) : ParseResult()
    /** No usable answer. [kind] is the adapter's own word for it, such as "NO DATA". */
    data class Error(val kind: String, val raw: String) : ParseResult()
}

/**
 * Turns raw ELM327 output into per-ECU [EcuMessage]s, and decodes the common services.
 *
 * Input looks like this (11-bit CAN, headers on, spaces off):
 *     7E8064100BE3FA813
 *     7E906410098180001
 * i.e. CAN id, then the ISO-TP PCI byte (06 = single frame of 6 bytes), then the data.
 *
 * Handles:
 *  - headers on/off, spaces on/off (clones often ignore ATS0)
 *  - CAN 11-bit and 29-bit headers, ISO-TP single/first/consecutive frames
 *  - CAN multi-frame without headers ("014" length line + "0:" "1:" indexed lines)
 *  - J1850/ISO 9141/KWP 3-byte (and KWP 4-byte) headers with trailing checksum
 *  - status noise: SEARCHING..., BUS INIT: ...OK, response-pending (7F xx 78)
 *  - truncated multi-frame replies when a clone's buffer overflows (we keep what arrived)
 *
 * Pure Kotlin with no Android dependencies, so it is covered by plain JVM unit tests (ParserTest).
 */
object ResponseParser {

    private val ERRORS = listOf(
        "NO DATA", "UNABLE TO CONNECT", "CAN ERROR", "BUS ERROR", "BUS BUSY", "FB ERROR",
        "DATA ERROR", "BUFFER FULL", "RX ERROR", "LV RESET", "ACT ALERT", "STOPPED", "ERROR",
    )

    private val HEX = Regex("^[0-9A-F]+$")
    private val INDEXED = Regex("^([0-9A-F]):([0-9A-F]*)$")

    /**
     * Split [raw] into lines, drop status noise, and reassemble per-ECU messages. [headers] must match
     * the adapter's ATH setting; [protocol] decides how long the header is.
     */
    fun parse(raw: String, protocol: ObdProtocol, headers: Boolean): ParseResult {
        val lines = raw.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val data = mutableListOf<String>()
        var error: String? = null
        for (l in lines) {
            val u = l.uppercase()
            if (u.startsWith("SEARCHING")) continue
            if (u.startsWith("BUS INIT")) {
                if (u.contains("ERROR")) error = "BUS INIT ERROR"
                continue
            }
            if (u == "OK" || u == ">") continue
            val compact = u.replace(" ", "")
            if (compact == "?") { error = "?"; continue }
            if (HEX.matches(compact) || INDEXED.matches(compact)) { data += compact; continue }
            // Some clones prefix data with junk like "<DATA ERROR"; record the first error we see.
            val e = ERRORS.firstOrNull { u.contains(it) }
            if (e != null) { if (error == null) error = e; continue }
        }
        if (data.isEmpty()) return ParseResult.Error(error ?: "NO DATA", raw)

        val messages = when {
            headers -> parseWithHeaders(data, protocol)
            else -> parseNoHeaders(data, protocol)
        }.filterNot { isResponsePending(it) }
        return if (messages.isEmpty()) ParseResult.Error(error ?: "NO DATA", raw) else ParseResult.Ok(messages)
    }

    /**
     * 7F <service> 78 means "busy, answer coming"; the real reply follows in the same output, so ignore this
     * one.
     */
    private fun isResponsePending(m: EcuMessage) = m.data.size >= 3 && m.data[0] == 0x7F && m.data[2] == 0x78

    private fun bytes(hex: String): IntArray {
        val n = hex.length / 2
        return IntArray(n) { hex.substring(it * 2, it * 2 + 2).toInt(16) }
    }

    /**
     * Header length in hex characters. CAN: 3 (11-bit) or 8 (29-bit). In AUTO before the protocol is
     * known we guess from the line itself: odd length means an 11-bit CAN id, 18DA/18DB means 29-bit.
     * Returns 0 for legacy (K-line/J1850) framing, which is parsed separately.
     */
    private fun canHeaderLength(line: String, protocol: ObdProtocol): Int = when {
        protocol.isCan -> if (protocol.canIdBits == 29) 8 else 3
        line.length % 2 == 1 -> 3
        line.startsWith("18DA") || line.startsWith("18DB") -> 8
        else -> 0 // legacy
    }

    private fun parseWithHeaders(lines: List<String>, protocol: ObdProtocol): List<EcuMessage> {
        val out = mutableListOf<EcuMessage>()
        // ISO-TP reassembly state per ECU
        val partial = LinkedHashMap<String, MutableList<Int>>()
        val expected = HashMap<String, Int>()

        for (line in lines) {
            if (INDEXED.matches(line)) continue
            val hl = canHeaderLength(line, protocol)
            if (hl == 0) {
                // Legacy: [hdr x3 (or x4 for KWP with separate length byte)] data... [checksum]
                if (line.length % 2 != 0 || line.length < 10) continue
                val b = bytes(line)
                // KWP2000 format byte 0x80 with length 0 means a separate length byte follows, making the
                // header 4 bytes.
                val hdrLen = if ((b[0] and 0xC0) == 0x80 && (b[0] and 0x3F) == 0) 4 else 3
                if (b.size <= hdrLen + 1) continue
                val ecu = "%02X".format(b[2])
                out += EcuMessage(ecu, b.copyOfRange(hdrLen, b.size - 1))
                continue
            }
            if (line.length <= hl + 2) continue
            val header = line.substring(0, hl)
            val payloadHex = line.substring(hl)
            if (payloadHex.length % 2 != 0) continue
            val b = bytes(payloadHex)
            val pci = b[0]
            when (pci shr 4) {
                0x0 -> {
                    val len = pci and 0x0F
                    if (len == 0 || len > b.size - 1) {
                        // CAN with CAF0 or odd clone output: no PCI. Take the frame as-is.
                        out += EcuMessage(header, b)
                    } else out += EcuMessage(header, b.copyOfRange(1, 1 + len))
                }
                // First frame: 12-bit total length, then the first 6 data bytes.
                0x1 -> {
                    if (b.size < 2) continue
                    expected[header] = ((pci and 0x0F) shl 8) or b[1]
                    partial[header] = b.copyOfRange(2, b.size).toMutableList()
                }
                // Consecutive frame: sequence nibble, then up to 7 more bytes. Done once we have the full
                // length.
                0x2 -> {
                    val p = partial[header] ?: continue
                    p.addAll(b.copyOfRange(1, b.size).toList())
                    val want = expected[header] ?: continue
                    if (p.size >= want) {
                        out += EcuMessage(header, p.take(want).toIntArray())
                        partial.remove(header); expected.remove(header)
                    }
                }
                0x3 -> {} // flow control
                else -> out += EcuMessage(header, b)
            }
        }
        // Truncated multi-frame (adapter buffer overflow): keep what we have.
        for ((h, p) in partial) if (p.isNotEmpty()) out += EcuMessage(h, p.toIntArray())
        return out
    }

    /**
     * Headers off. Single frames are just hex. Multi-frame replies come as a 3-digit length line
     * followed by "0:", "1:", ... indexed lines. Without headers we can't tell ECUs apart, so every
     * message is attributed to "?".
     */
    private fun parseNoHeaders(lines: List<String>, protocol: ObdProtocol): List<EcuMessage> {
        val indexed = lines.filter { INDEXED.matches(it) }
        if (indexed.isNotEmpty()) {
            val lenLine = lines.firstOrNull { !INDEXED.matches(it) && it.length == 3 }
            val total = lenLine?.toIntOrNull(16)
            val sb = StringBuilder()
            for (l in indexed) sb.append(INDEXED.find(l)!!.groupValues[2])
            var b = bytes(sb.toString())
            if (total != null && b.size > total) b = b.copyOf(total)
            val others = lines.filter { !INDEXED.matches(it) && it != lenLine && it.length % 2 == 0 }
            return listOf(EcuMessage("?", b)) + others.map { EcuMessage("?", bytes(it)) }
        }
        return lines.filter { it.length % 2 == 0 && it.length >= 2 }.map { EcuMessage("?", bytes(it)) }
    }

    // ------------------------------------------------------------------ service decoders

    /**
     * Mode 01 (or Mode 02 freeze frame) replies: returns PID -> data bytes. A multi-PID reply carries
     * several PID/data pairs in one message, so we walk it using each PID's known data length.
     * Replies from [preferEcu] win when several ECUs answer the same PID. Freeze frame replies have an
     * extra frame-number byte after each PID.
     */
    fun decodePidReplies(messages: List<EcuMessage>, service: Int, preferEcu: String?, freezeFrame: Boolean = false): Map<Int, IntArray> {
        val ordered = if (preferEcu != null) messages.sortedBy { if (it.ecu == preferEcu) 0 else 1 } else messages
        val out = LinkedHashMap<Int, IntArray>()
        for (m in ordered) {
            if (m.data.isEmpty() || m.data[0] != service + 0x40) continue
            var i = 1
            while (i < m.data.size) {
                val pid = m.data[i]
                i += 1
                if (freezeFrame) i += 1 // frame number
                val len = Pids.dataLength(pid) ?: (m.data.size - i) // unknown PID: assume it's the only one
                if (i + len > m.data.size) break
                if (!out.containsKey(pid)) out[pid] = m.data.copyOfRange(i, i + len)
                i += len
            }
        }
        return out
    }

    /**
     * Supported-PID bitmaps from a 0100/0120/... reply, per ECU. Each reply has 4 bytes = 32 bits; bit 7
     * of the first byte is PID base+1. The last bit (base+0x20) says whether the next bitmap exists.
     */
    fun decodeSupported(messages: List<EcuMessage>, basePid: Int, service: Int = 0x01): Map<String, Set<Int>> {
        val out = LinkedHashMap<String, MutableSet<Int>>()
        for (m in messages) {
            val d = m.data
            val off = if (service == 0x02) 3 else 2
            if (d.size < off + 4 || d[0] != service + 0x40 || d[1] != basePid) continue
            val set = out.getOrPut(m.ecu) { mutableSetOf() }
            for (byteIdx in 0 until 4) for (bit in 0 until 8) {
                if (d[off + byteIdx] and (0x80 shr bit) != 0) set += basePid + byteIdx * 8 + bit + 1
            }
        }
        return out
    }

    /**
     * Mode 03/07/0A trouble codes as (ecu, "P0301") pairs. CAN replies carry a count byte after the
     * service byte; legacy ones don't, and pad with 00 00, which we skip.
     */
    fun decodeDtcs(messages: List<EcuMessage>, service: Int, protocol: ObdProtocol): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (m in messages) {
            val d = m.data
            if (d.isEmpty() || d[0] != service + 0x40) continue
            val start = if (protocol.isCan || (d.size % 2 == 0 && protocol == ObdProtocol.AUTO)) 2 else 1
            var i = start
            while (i + 1 < d.size) {
                val a = d[i]; val b = d[i + 1]
                i += 2
                if (a == 0 && b == 0) continue
                out += m.ecu to Dtc.format(a, b)
            }
        }
        return out.distinct()
    }

    /** Mode 09 payloads (after service, PID and count/sequence bytes), reassembling legacy multi-message replies. */
    fun decodeInfoBytes(messages: List<EcuMessage>, pid: Int, protocol: ObdProtocol): Map<String, List<Int>> {
        val byEcu = messages.filter { it.data.size >= 3 && it.data[0] == 0x49 && it.data[1] == pid }.groupBy { it.ecu }
        val out = LinkedHashMap<String, List<Int>>()
        for ((ecu, msgs) in byEcu) {
            out[ecu] = if (protocol.isCan || msgs.size == 1 && msgs[0].data.size > 7) {
                msgs.flatMap { it.data.drop(3) }
            } else {
                msgs.sortedBy { it.data[2] }.flatMap { it.data.drop(3) }
            }
        }
        return out
    }

    /** Mode 09 string info (VIN, CALID, ECU name). */
    fun decodeInfoString(messages: List<EcuMessage>, pid: Int, protocol: ObdProtocol): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((ecu, bytes) in decodeInfoBytes(messages, pid, protocol)) {
            val s = bytes.map { it.toChar() }.filter { it.code in 0x20..0x7E }.joinToString("").trim()
            if (s.isNotEmpty()) out[ecu] = s
        }
        return out
    }
}
