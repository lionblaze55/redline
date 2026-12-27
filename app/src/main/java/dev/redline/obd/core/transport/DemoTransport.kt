package dev.redline.obd.core.transport

import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * A software ELM327 v1.5 talking to a simulated car. It honours ATE/ATL/ATS/ATH and the other AT
 * commands the app uses, and produces byte-accurate CAN (ISO-TP) or ISO 9141-2 K-line frames, so
 * the entire stack above it (init, protocol detection, parsing, multi-PID batching, DTCs, VIN,
 * module scan, monitoring) runs for real. It's also what the unit tests drive.
 *
 * The simulated car:
 *  - A turbo petrol car on a 45-second loop: 5 s idle, 12 s full-throttle acceleration to
 *    115 km/h through five gears, 15 s cruise, 13 s coast down. Coolant warms up from 38 °C to 91 °C.
 *  - Stored codes P0420 and P0171, pending P0300; Mode 04 clears them.
 *  - Modules for the all-module scan: ABS (C0035-11), body control (U0140), instrument cluster
 *    (B1502, KWP2000 only), plus engine and transmission.
 *  - Mode 06 results including per-cylinder misfire counts (cylinder 4 is the bad one), Mode 05
 *    O2 tests in K-line mode, and a manufacturer PID 22 1940 (transmission fluid temperature) on 7E1.
 *  - CAN broadcast traffic matching assets/redline-demo.dbc (wheel speeds, steering angle,
 *    gear and brake) for the bus monitor.
 *  - In J1939 mode, a diesel truck broadcasting engine, speed, temperature, fuel and DM1 frames.
 *
 * [realisticTiming] adds real-world delays (K-line bus init, searching); tests turn it off.
 */
class DemoTransport(
    private val legacyKLine: Boolean = false,
    private val realisticTiming: Boolean = true,
    /** A heavy-duty diesel truck that only speaks J1939 broadcast. */
    private val j1939: Boolean = false,
) : Transport {

    override val description get() = when {
        j1939 -> "Simulator · J1939 truck"
        legacyKLine -> "Simulator · ISO 9141-2"
        else -> "Simulator · CAN 11/500"
    }
    /** Set false to simulate switching the ignition off: the adapter stays up but the car stops answering. */
    @Volatile var ignitionOn = true
    /** For tests: the car stands still. */
    @Volatile internal var parked = false
    /** For tests: the adapter has lost its place and passes nothing on from the car until it's reset. */
    @Volatile internal var confused = false
    /** For tests: this many replies holding several sensors arrive with only the first one. */
    @Volatile internal var damagedReplies = 0
    private val bg = CoroutineScope(Dispatchers.Default + SupervisorJob())
    @Volatile private var monitor: Job? = null
    private var header: Int? = null
    private var j1939Selected = false
    override val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    override val isOpen get() = open

    private var open = false
    private val line = StringBuilder()
    private var echo = true
    private var linefeeds = true
    private var spaces = true
    private var headers = false
    private var busUp = false
    private var protocolAuto = true
    private val t0 = System.currentTimeMillis()
    private var dtcs = mutableListOf(0x0420, 0x0171)
    private var pending = mutableListOf(0x0300)
    private var distanceSinceClear = 1874

    override suspend fun connect() {
        if (realisticTiming) delay(400)
        open = true
    }

    override fun close() { open = false; monitor?.cancel(); incoming.close() }

    /** Bytes from the app. Commands are buffered until CR, like a real adapter. */
    override suspend fun write(data: ByteArray) {
        // Any byte stops monitor mode, like a real ELM327.
        monitor?.let { job ->
            job.cancel(); job.join(); monitor = null
            emit("\r\r>")
            return
        }
        for (b in data) {
            val c = b.toInt().toChar()
            if (c == '\r') {
                val cmd = line.toString()
                line.clear()
                handle(cmd)
            } else if (c != '\n') line.append(c)
        }
    }

    /** Run one command and emit the reply, then the > prompt. */
    private suspend fun handle(raw: String) {
        val out = StringBuilder()
        if (echo) out.append(raw).append('\r')
        val cmd = raw.replace(" ", "").uppercase()
        val body: String = when {
            cmd.isEmpty() -> ""
            cmd.startsWith("AT") -> at(cmd.substring(2))
            cmd.startsWith("ST") -> "?"
            cmd.all { it.isHexDigit() } && cmd.length % 2 == 0 -> obd(cmd, out)
            cmd.all { it.isHexDigit() } && cmd.length % 2 == 1 -> obd(cmd.dropLast(1), out) // response-count suffix
            else -> "?"
        }
        if (body == MONITORING) {
            if (echo) emit(out.toString())
            startMonitor()
            return
        }
        if (body.isNotEmpty()) out.append(body).append('\r')
        out.append('\r').append('>')
        if (realisticTiming) delay(if (legacyKLine) 70 else 25)
        emit(out.toString())
    }

    private fun emit(text: String) {
        var s = text
        if (linefeeds) s = s.replace("\r", "\r\n")
        // Real adapters dribble bytes out in pieces; make sure the reader handles fragmentation.
        val bytes = s.toByteArray()
        var i = 0
        while (i < bytes.size) {
            val n = min(bytes.size - i, 7 + (i % 13))
            incoming.trySend(bytes.copyOfRange(i, i + n))
            i += n
        }
    }

    private fun Char.isHexDigit() = this in '0'..'9' || this in 'A'..'F'

    /**
     * AT commands (adapter configuration). ST commands get "?", like a genuine ELM327 rather
     * than an STN chip.
     */
    private suspend fun at(c: String): String = when {
        c == "MA" || c.startsWith("MP") -> if (legacyKLine && !j1939Selected) "?" else MONITORING
        c.startsWith("SH") -> { header = c.substring(2).toIntOrNull(16)?.takeIf { it != 0x7DF }; "OK" }
        c == "Z" || c == "WS" || c == "D" -> {
            echo = true; linefeeds = true; spaces = true; headers = false; busUp = false; header = null
            confused = false
            if (realisticTiming) delay(300)
            "\rELM327 v1.5"
        }
        c == "I" -> "ELM327 v1.5"
        c == "@1" -> "OBDII to RS232 Interpreter"
        c == "E0" -> { echo = false; "OK" }
        c == "E1" -> { echo = true; "OK" }
        c == "L0" -> { linefeeds = false; "OK" }
        c == "L1" -> { linefeeds = true; "OK" }
        c == "S0" -> { spaces = false; "OK" }
        c == "S1" -> { spaces = true; "OK" }
        c == "H0" -> { headers = false; "OK" }
        c == "H1" -> { headers = true; "OK" }
        c == "RV" -> String.format(Locale.US, "%.1fV", if (engineRunning()) 14.1 else 12.5)
        c == "DPN" -> if (!busUp) "0" else (if (protocolAuto) "A" else "") + (if (legacyKLine) "3" else "6")
        c == "DP" -> if (legacyKLine) "AUTO, ISO 9141-2" else "AUTO, ISO 15765-4 (CAN 11/500)"
        c.startsWith("SP") || c.startsWith("TP") -> {
            j1939Selected = c.substring(2) == "A"
            if (j1939) {
                if (!j1939Selected) forcedWrong = true
                "OK"
            } else {
                val p = c.substring(2).removePrefix("A")
                protocolAuto = c.substring(2).startsWith("A") || p == "0"
                val want = if (legacyKLine) "3" else "6"
                if (p != "0" && p != want) busUp = false
                if (p != "0" && p != want) forcedWrong = true
                "OK"
            }
        }
        c.startsWith("AT") || c.startsWith("ST") || c.startsWith("SH") || c.startsWith("CRA") ||
            c == "PC" || c.startsWith("CAF") || c.startsWith("CFC") || c.startsWith("FC") || c == "AR" ||
            c.startsWith("CF") || c.startsWith("CM") -> "OK"
        else -> "?"
    }

    private var forcedWrong = false

    // ---------------------------------------------------------------- OBD

    /**
     * An OBD request. The first request triggers the bus start-up a real adapter shows (BUS INIT on
     * K-line, SEARCHING in auto mode). A header other than the engine's (7E0) routes the request to
     * one of the simulated modules instead.
     */
    private suspend fun obd(cmd: String, out: StringBuilder): String {
        if (j1939) { if (realisticTiming) delay(150); return if (j1939Selected) "NO DATA" else "UNABLE TO CONNECT" }
        if (forcedWrong) { forcedWrong = false; return "UNABLE TO CONNECT" }
        if (confused) return "CAN ERROR"
        if (!ignitionOn) { if (realisticTiming) delay(if (legacyKLine) 600 else 200); return "NO DATA" }
        if (!busUp) {
            if (legacyKLine) {
                out.append("BUS INIT: ")
                if (realisticTiming) delay(2_500)
                out.append("...OK\r")
            } else if (protocolAuto) {
                out.append("SEARCHING...\r")
                if (realisticTiming) delay(900)
            }
            busUp = true
        }
        val bytes = cmd.chunked(2).map { it.toInt(16) }
        val mode = bytes[0]
        val args = bytes.drop(1)
        val h = header
        if (!legacyKLine && h != null && h != 0x7E0) {
            val m = MODULES.firstOrNull { it.id == h } ?: return "NO DATA"
            val reply = module(m, bytes) ?: (if (mode == 0x22) mode22(args).firstOrNull()?.second else null) ?: return "NO DATA"
            return format(m.id + 8, reply)
        }
        val replies: List<Pair<Int, List<Int>>> = when (mode) {
            0x01 -> mode01(args)
            0x02 -> mode02(args)
            0x03 -> listOf(ENGINE to dtcPayload(0x43, dtcs))
            0x07 -> listOf(ENGINE to dtcPayload(0x47, pending))
            0x0A -> if (legacyKLine) emptyList() else listOf(ENGINE to dtcPayload(0x4A, emptyList()))
            0x04 -> { dtcs.clear(); pending.clear(); distanceSinceClear = 0; listOf(ENGINE to listOf(0x44)) }
            0x09 -> mode09(args)
            0x22 -> mode22(args)
            0x05 -> mode05(args)
            0x06 -> mode06(args)
            0x19, 0x14 -> if (!legacyKLine) listOfNotNull(module(MODULES.first { it.id == 0x7E0 }, bytes)?.let { ENGINE to it }) else emptyList()
            else -> emptyList()
        }
        if (replies.isEmpty()) return "NO DATA"
        return replies.joinToString("\r") { (ecu, payload) -> format(ecu, payload) }
    }

    /**
     * Frame [payload] as the adapter would print it, honouring the header/space settings and splitting long
     * replies into ISO-TP frames (CAN) or several messages (K-line).
     */
    private fun format(ecu: Int, payload: List<Int>): String {
        fun hex(v: List<Int>) = v.joinToString(if (spaces) " " else "") { "%02X".format(it) }
        val sep = if (spaces) " " else ""
        if (legacyKLine) {
            // ISO 9141 VIN etc. arrive as several 7-byte messages; split anything long.
            val msgs = if (payload.size <= 7) listOf(payload) else legacySplit(payload)
            return msgs.joinToString("\r") { m ->
                if (headers) {
                    val hdr = listOf(0x48, 0x6B, if (ecu == TRANS) 0x18 else 0x10)
                    val cs = (hdr + m).sum() and 0xFF
                    hex(hdr + m + cs)
                } else hex(m)
            }
        }
        val header = "%03X".format(ecu)
        if (payload.size <= 7) {
            return if (headers) header + sep + hex(listOf(payload.size) + payload) else hex(payload)
        }
        // ISO-TP multi-frame
        val frames = mutableListOf<List<Int>>()
        frames += listOf(0x10 or (payload.size shr 8), payload.size and 0xFF) + payload.take(6)
        var idx = 6
        var seq = 1
        while (idx < payload.size) {
            frames += listOf(0x20 or (seq and 0x0F)) + payload.subList(idx, min(payload.size, idx + 7))
            idx += 7; seq++
        }
        return if (headers) {
            frames.joinToString("\r") { header + sep + hex(it) }
        } else {
            val sb = StringBuilder("%03X".format(payload.size))
            frames.forEachIndexed { i, f ->
                val data = if (i == 0) f.drop(2) else f.drop(1)
                sb.append('\r').append("%X:".format(i and 0xF)).append(sep).append(hex(data))
            }
            sb.toString()
        }
    }

    /** Mode 09 legacy style: each message carries service, PID and a sequence number. */
    private fun legacySplit(payload: List<Int>): List<List<Int>> {
        val svc = payload[0]; val pid = payload[1]
        val data = payload.drop(3) // skip count byte
        return data.chunked(4).mapIndexed { i, c -> listOf(svc, pid, i + 1) + c + List(4 - c.size) { 0 } }
    }

    private fun dtcPayload(svc: Int, codes: List<Int>): List<Int> {
        val p = mutableListOf(svc)
        if (!legacyKLine) p += codes.size
        codes.forEach { p += (it shr 8) and 0xFF; p += it and 0xFF }
        if (legacyKLine) while (p.size < 7) p += 0
        return p
    }

    /** For tests: this many replies to "which sensors do you have" arrive cut short. */
    @Volatile internal var shortSensorLists = 0

    private fun mode01(pids: List<Int>): List<Pair<Int, List<Int>>> {
        if (pids.isEmpty()) return emptyList()
        if (pids[0] == 0x00 && shortSensorLists > 0) { shortSensorLists--; return listOf(ENGINE to listOf(0x41, 0x00, 0xBE)) }
        // K-line ECUs only answer one PID per request.
        val damaged = pids.size > 1 && damagedReplies > 0
        if (damaged) damagedReplies--
        val wanted = if (legacyKLine || damaged) pids.take(1) else pids.take(6)
        val engine = mutableListOf(0x41)
        for (pid in wanted) {
            val data = pidData(pid) ?: continue
            engine += pid; engine += data
        }
        val out = mutableListOf<Pair<Int, List<Int>>>()
        if (engine.size > 1) out += ENGINE to engine
        if (!legacyKLine && wanted.contains(0x00)) out += TRANS to listOf(0x41, 0x00, 0x98, 0x18, 0x00, 0x01)
        return out
    }

    private fun mode02(args: List<Int>): List<Pair<Int, List<Int>>> {
        if (args.isEmpty()) return emptyList()
        val pid = args[0]
        if (dtcs.isEmpty()) return emptyList()
        val data: List<Int> = when (pid) {
            0x02 -> listOf(0x04, 0x20)
            else -> FREEZE[pid] ?: pidData(pid) ?: return emptyList()
        }
        return listOf(ENGINE to listOf(0x42, pid, 0x00) + data)
    }

    private val FREEZE = mapOf(
        0x00 to listOf(0x5E, 0x38, 0x00, 0x00),
        0x04 to listOf(0x6A), 0x05 to listOf(0x7D), 0x0C to listOf(0x0B, 0xB8), 0x0D to listOf(0x48),
        0x06 to listOf(0x8A), 0x07 to listOf(0x84), 0x0B to listOf(0x5A),
    )

    private fun mode09(args: List<Int>): List<Pair<Int, List<Int>>> {
        val pid = args.firstOrNull() ?: return emptyList()
        return when (pid) {
            0x00 -> listOf(ENGINE to listOf(0x49, 0x00, 0x55, 0x40, 0x00, 0x00))
            0x06 -> listOf(ENGINE to listOf(0x49, 0x06, 0x01, 0x5A, 0x3C, 0x91, 0xE2))
            0x08 -> listOf(ENGINE to listOf(0x49, 0x08, 0x14) + listOf(0x42, 0x153, 0x31, 0x42, 0, 0, 0x3A, 0x42, 0, 0, 0x2E, 0x42, 0, 0, 0x28, 0x42, 0x0F, 0x42, 0, 0)
                .flatMap { listOf(it shr 8, it and 0xFF) })
            0x02 -> listOf(ENGINE to listOf(0x49, 0x02, 0x01) + VIN.map { it.code })
            0x04 -> listOf(ENGINE to listOf(0x49, 0x04, 0x01) + "RDL-SIM-CAL-0001".padEnd(16, '\u0000').map { it.code })
            0x0A -> listOf(ENGINE to listOf(0x49, 0x0A, 0x01) + "ECM\u0000-EngineControl".padEnd(20, '\u0000').map { it.code })
            else -> emptyList()
        }
    }

    private fun mode22(args: List<Int>): List<Pair<Int, List<Int>>> {
        if (args.size < 2) return emptyList()
        // Example manufacturer PID 22 1940: transmission fluid temperature, A - 40.
        return if (args[0] == 0x19 && args[1] == 0x40) listOf(TRANS to listOf(0x62, 0x19, 0x40, (82 + 40))) else emptyList()
    }

    // ---------------------------------------------------------------- monitoring, modules, test results

    /** ATMA: stream broadcast frames every 20 ms until any byte arrives. */
    private fun startMonitor() {
        monitor = bg.launch {
            var n = 0L
            while (isActive) {
                val frames = if (j1939) j1939Frames(n) else canFrames(n)
                for (f in frames) emit(f + "\r")
                n++
                delay(if (realisticTiming) 20 else 2)
            }
        }
    }

    private fun hexBytes(v: List<Int>) = v.joinToString(if (spaces) " " else "") { "%02X".format(it and 0xFF) }
    private fun le16(v: Int) = listOf(v and 0xFF, (v shr 8) and 0xFF)

    /** Broadcast traffic of a modern car; matches assets/redline-demo.dbc. */
    private fun canFrames(n: Long): List<String> {
        val sep = if (spaces) " " else ""
        val v = (speedKmh() * 100).roundToInt()
        val steer = (sin(t() * 0.7) * 900).roundToInt() // 0.1° units, signed, big-endian
        val out = mutableListOf("0B4" + sep + hexBytes(le16(v) + le16(v + 3) + le16(v - 2) + le16(v + 1)))
        if (n % 2 == 0L) out += "025" + sep + hexBytes(listOf((steer shr 8) and 0xFF, steer and 0xFF, 0, 0, 0, 0, 0, 0))
        if (n % 5 == 0L) {
            val gear = when { speedKmh() < 1 -> 0; speedKmh() < 25 -> 1; speedKmh() < 50 -> 2; speedKmh() < 75 -> 3; speedKmh() < 100 -> 4; else -> 5 }
            val braking = !accelerating() && speedKmh() in 1.0..110.0 && (t() % 45.0) > 32
            out += "3B7" + sep + hexBytes(listOf(gear, if (braking) 1 else 0, 0, 0))
        }
        return out
    }

    private fun j1939Frames(n: Long): List<String> {
        val sep = if (spaces) " " else ""
        fun f(id: String, d: List<Int>) = id + sep + hexBytes(d)
        val r = rpm().coerceAtMost(2100.0) * 0.6 + 300
        val out = mutableListOf(f("0CF00400", listOf(0xF0, 0x7D, (125 + throttle() * 0.8).roundToInt(), *le16((r / 0.125).roundToInt()).toTypedArray(), 0xFF, 0xFF, 0xFF)))
        if (n % 5 == 0L) out += f("18FEF100", listOf(0xFF, *le16((speedKmh() * 0.85 * 256).roundToInt()).toTypedArray(), 0xFF, 0xFF, 0xFF, 0xFF, 0xFF))
        if (n % 5 == 1L) out += f("18FEF600", listOf(0xFF, (if (accelerating()) 95 else 20), 45 + 40, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF))
        if (n % 10 == 2L) out += f("18FEEE00", listOf((min(88.0, 40 + t()) + 40).roundToInt(), 75, *le16(((96 + 273) / 0.03125).roundToInt()).toTypedArray(), 0xFF, 0xFF, 0xFF, 0xFF))
        if (n % 10 == 3L) out += f("18FEEF00", listOf(0xFF, 0xFF, 0xFF, (if (accelerating()) 380 else 240) / 4, 0xFF, 0xFF, 0xFF, 0xFF))
        if (n % 10 == 4L) out += f("18FEF200", listOf(*le16(((if (accelerating()) 42.0 else 11.0) / 0.05).roundToInt()).toTypedArray(), 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF))
        if (n % 20 == 5L) out += f("18FEF700", listOf(0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, *le16((27.6 / 0.05).roundToInt()).toTypedArray()))
        if (n % 20 == 6L) out += f("18FEFC00", listOf(0xFF, (71 / 0.4).roundToInt(), 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF))
        if (n % 20 == 7L) out += f("18FEF500", listOf(196, 0xFF, 0xFF, *le16(((12 + 273) / 0.03125).roundToInt()).toTypedArray(), 0xFF, 0xFF, 0xFF))
        if (n % 25 == 8L) {
            val spn = 3251; val fmi = 0
            out += f("18FECA00", listOf(0x04, 0xFF, spn and 0xFF, (spn shr 8) and 0xFF, ((spn shr 16) shl 5) or fmi, 0x01, 0xFF, 0xFF))
        }
        return out
    }

    private class Module(val id: Int, val name: String, var codes: MutableList<Triple<Int, Int, Int>>, val kwp: Boolean = false)

    /** Modules answering the all-module scan. Codes are (high byte, low byte, failure type). */
    private val MODULES = listOf(
        Module(0x7E0, "ECM", mutableListOf()), // live engine codes come from the OBD lists below
        Module(0x7E1, "TCM", mutableListOf()),
        Module(0x7B0, "ABS/ESC", mutableListOf(Triple(0x40, 0x35, 0x11))),           // C0035-11
        Module(0x737, "Airbag", mutableListOf()),
        Module(0x726, "Body control", mutableListOf(Triple(0xC1, 0x40, 0x00))),      // U0140-00
        Module(0x760, "Instrument cluster", mutableListOf(Triple(0x95, 0x02, 0x00)), kwp = true), // B1502
    )

    /** UDS/KWP responses for a module, or null for silence. */
    private fun module(m: Module, req: List<Int>): List<Int>? {
        val svc = req[0]
        if (m.id == 0x7E0 && svc == 0x19) {
            val rec = (dtcs.map { it to 0x09 } + pending.map { it to 0x04 }).flatMap { (c, st) -> listOf(c shr 8, c and 0xFF, 0x00, st) }
            return listOf(0x59, 0x02, 0xFF) + rec
        }
        return when {
            svc == 0x19 && m.kwp -> listOf(0x7F, 0x19, 0x11)
            svc == 0x19 -> listOf(0x59, 0x02, 0xFF) + m.codes.flatMap { (a, b, c) -> listOf(a, b, c, if (m.id == 0x726) 0x20 else 0x09) }
            svc == 0x18 && m.kwp -> listOf(0x58, m.codes.size) + m.codes.flatMap { (a, b, _) -> listOf(a, b, 0xE0) }
            svc == 0x22 && req.size >= 3 && req[1] == 0xF1 && req[2] == 0x97 -> listOf(0x62, 0xF1, 0x97) + m.name.map { it.code }
            svc == 0x14 -> { m.codes.clear(); if (m.id == 0x7E0) { dtcs.clear(); pending.clear() }; listOf(0x54) }
            else -> null
        }
    }

    private fun mode06(args: List<Int>): List<Pair<Int, List<Int>>> {
        if (legacyKLine) return emptyList()
        val mid = args.firstOrNull() ?: return emptyList()
        fun rec(mid: Int, tid: Int, uas: Int, v: Int, mn: Int, mx: Int) =
            listOf(mid, tid, uas, v shr 8, v and 0xFF, mn shr 8, mn and 0xFF, mx shr 8, mx and 0xFF)
        val payload: List<Int> = when (mid) {
            0x00 -> listOf(0x00, 0x80, 0x00, 0x00, 0x01)
            0x20 -> listOf(0x20, 0x80, 0x00, 0x00, 0x01)
            0x40 -> listOf(0x40, 0x00, 0x00, 0x00, 0x01)
            0x60 -> listOf(0x60, 0x00, 0x00, 0x00, 0x01)
            0x80 -> listOf(0x80, 0x00, 0x00, 0x00, 0x01)
            0xA0 -> listOf(0xA0, 0xF8, 0x00, 0x00, 0x00)
            0x01 -> rec(0x01, 0x05, 0x10, 62, 0, 180) + rec(0x01, 0x06, 0x10, 71, 0, 180)
            0x21 -> rec(0x21, 0x80, 0x20, 166, 0, 200)
            0xA1 -> rec(0xA1, 0x0B, 0x24, 4, 0, 0xFFFF) + rec(0xA1, 0x0C, 0x24, 2, 0, 0xFFFF)
            0xA2 -> rec(0xA2, 0x0B, 0x24, 0, 0, 0xFFFF) + rec(0xA2, 0x0C, 0x24, 0, 0, 0xFFFF)
            0xA3 -> rec(0xA3, 0x0B, 0x24, 0, 0, 0xFFFF) + rec(0xA3, 0x0C, 0x24, 0, 0, 0xFFFF)
            0xA4 -> rec(0xA4, 0x0B, 0x24, 37, 0, 0xFFFF) + rec(0xA4, 0x0C, 0x24, 12, 0, 0xFFFF)
            0xA5 -> rec(0xA5, 0x0B, 0x24, 1, 0, 0xFFFF) + rec(0xA5, 0x0C, 0x24, 0, 0, 0xFFFF)
            else -> return emptyList()
        }
        return listOf(ENGINE to listOf(0x46) + payload)
    }

    private fun mode05(args: List<Int>): List<Pair<Int, List<Int>>> {
        if (!legacyKLine || args.size < 2) return emptyList()
        val (tid, sid) = args
        if (sid !in 1..2) return emptyList()
        val v = when (tid) {
            0x01 -> listOf(90); 0x02 -> listOf(90); 0x03 -> listOf(60); 0x04 -> listOf(120)
            0x05 -> listOf(if (sid == 1) 24 else 0, 0, 50); 0x06 -> listOf(if (sid == 1) 27 else 0, 0, 50)
            0x07 -> listOf(if (sid == 1) 12 else 98, 0, 40); 0x08 -> listOf(if (sid == 1) 168 else 142, 120, 255)
            0x09 -> listOf(if (sid == 1) 31 else 0, 0, 60)
            else -> return emptyList()
        }
        return listOf(ENGINE to listOf(0x45, tid, sid) + v)
    }

    private fun engineRunning() = true
    private fun t() = (System.currentTimeMillis() - t0) / 1000.0

    /** The 45-second drive cycle. Everything else (RPM, throttle, boost) is derived from speed and phase. */
    private fun speedKmh(): Double {
        if (parked) return 0.0
        val c = t() % 45.0
        return when {
            c < 5 -> 0.0
            c < 17 -> 115.0 * ((c - 5) / 12.0).let { it * (2 - it) }
            c < 32 -> 115.0 + 6 * sin(c)
            else -> max(0.0, 115.0 * (1 - (c - 32) / 13.0))
        }
    }

    private fun accelerating(): Boolean { val c = t() % 45.0; return c in 5.0..17.0 }

    private fun rpm(): Double {
        val v = speedKmh()
        if (v < 1) return 780 + 25 * sin(t() * 3)
        val ratios = doubleArrayOf(110.0, 64.0, 44.0, 33.0, 27.0)
        val gear = when { v < 25 -> 0; v < 50 -> 1; v < 75 -> 2; v < 100 -> 3; else -> 4 }
        return (900 + v * ratios[gear]).coerceAtMost(6200.0)
    }

    private fun throttle(): Double = when {
        accelerating() -> 78 + 10 * sin(t() * 2)
        speedKmh() > 100 -> 22.0
        speedKmh() < 1 -> 0.0
        else -> 3.0
    }

    private fun mapKpa(): Double = if (accelerating()) 168 + 12 * sin(t() * 1.7) else 32 + throttle() * 0.9
    private fun coolant(): Double = min(91.0, 38 + t() * 0.8)

    /** Data bytes for a Mode 01 PID, encoded exactly as SAE J1979 specifies. */
    private fun pidData(pid: Int): List<Int>? {
        val r = rpm(); val v = speedKmh(); val thr = throttle(); val map = mapKpa()
        val load = (map / 2.0).coerceIn(15.0, 100.0)
        val maf = r * map / 1000.0 * 0.11
        fun u8(x: Double) = listOf(x.roundToInt().coerceIn(0, 255))
        fun u16(x: Double) = x.roundToInt().coerceIn(0, 65535).let { listOf(it shr 8, it and 0xFF) }
        return when (pid) {
            0x00 -> bitmap(0x01..0x20)
            0x20 -> bitmap(0x21..0x40)
            0x40 -> bitmap(0x41..0x60)
            0x60 -> bitmap(0x61..0x80)
            0x01 -> listOf((if (dtcs.isNotEmpty()) 0x80 else 0) or dtcs.size, 0x07, 0x65, 0x21)
            0x03 -> listOf(0x02, 0x00)
            0x04 -> u8(load * 2.55)
            0x05 -> u8(coolant() + 40)
            0x06 -> u8((2.5 * sin(t()) + 100) * 1.28)
            0x07 -> u8((4.0 + 100) * 1.28)
            0x0B -> u8(map)
            0x0C -> u16(r * 4)
            0x0D -> u8(v)
            0x0E -> u8((if (accelerating()) 14.0 else 24.0) * 2 + 128)
            0x0F -> u8(33.0 + 40)
            0x10 -> u16(maf * 100)
            0x11 -> u8(thr * 2.55)
            0x13 -> listOf(0x03)
            0x14 -> listOf((0.45 + 0.4 * sin(t() * 6)).let { ((it + 0.0) / 0.005).roundToInt().coerceIn(0, 255) }, 0x80)
            0x15 -> listOf(140, 0xFF)
            0x1C -> listOf(0x01)
            0x1F -> u16(t())
            0x21 -> u16(0.0)
            0x2F -> u8(62 * 2.55)
            0x30 -> listOf(14)
            0x31 -> u16(distanceSinceClear.toDouble())
            0x33 -> listOf(101)
            0x3C -> u16((620 + 80 * sin(t() / 5) + 40) * 10)
            0x42 -> u16(14.1 * 1000)
            0x43 -> u16(load * 2.55)
            0x44 -> u16((if (accelerating()) 0.86 else 1.0) * 32768)
            0x45 -> u8(thr * 2.55)
            0x46 -> u8(18.0 + 40)
            0x47 -> u8((thr * 0.8 + 12) * 2.55)
            0x49 -> u8((thr * 0.8 + 15) * 2.55)
            0x4A -> u8((thr * 0.4 + 7) * 2.55)
            0x4C -> u8(thr * 2.55)
            0x51 -> listOf(0x01)
            0x5C -> u8(min(98.0, 35 + t() * 0.6) + 40)
            0x5E -> u16(maf * 3600 / (14.7 * 740) * 20)
            else -> null
        }
    }

    private fun bitmap(range: IntRange): List<Int> {
        val bits = IntArray(4)
        for (p in range) {
            val supported = if (p % 0x20 == 0) p < 0x60 else pidSupported(p)
            if (supported) {
                val i = p - range.first
                bits[i / 8] = bits[i / 8] or (0x80 shr (i % 8))
            }
        }
        return bits.toList()
    }

    private fun pidSupported(p: Int) = p in SUPPORTED

    companion object {
        const val ENGINE_CAN = 0x7E8
        private val ENGINE get() = ENGINE_CAN
        private const val TRANS = 0x7E9
        const val VIN = "1RDLN00SIM0000001"
        private const val MONITORING = "\u0000MONITOR"
        private val SUPPORTED = setOf(
            0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x14, 0x15,
            0x1C, 0x1F, 0x21, 0x2F, 0x30, 0x31, 0x33, 0x3C, 0x42, 0x43, 0x44, 0x45, 0x46, 0x47, 0x49, 0x4A,
            0x4C, 0x51, 0x5C, 0x5E,
        )
    }
}
