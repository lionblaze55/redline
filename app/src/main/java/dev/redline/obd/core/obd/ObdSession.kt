package dev.redline.obd.core.obd

import dev.redline.obd.core.can.CanFrame
import dev.redline.obd.core.can.CanMonitor
import dev.redline.obd.core.elm.ElmConnection
import dev.redline.obd.core.elm.ElmTimeoutException
import kotlinx.coroutines.delay

/**
 * Connection preferences from Settings › Connection, passed to [ObdSession.initialize].
 *
 * [protocol] forces a protocol instead of auto-detect. [targetEngine] lets us address the engine
 * ECU directly on CAN (faster, less bus traffic). [fastResponses] enables the ELM "response count"
 * shortcut. [customInit] runs user-supplied AT commands after reset. [slowAdapter] doubles every
 * timeout for clones that answer slowly.
 */
data class InitOptions(
    val protocol: ObdProtocol = ObdProtocol.AUTO,
    /** ATAT level: 0 off, 1 normal, 2 aggressive. */
    val adaptiveTiming: Int = 1,
    val multiPid: Boolean = true,
    val targetEngine: Boolean = true,
    val fastResponses: Boolean = true,
    val customInit: List<String> = emptyList(),
    val slowAdapter: Boolean = false,
)

/**
 * What [ObdSession.initialize] learned about the adapter and the car. Shown on the connection
 * card, stored with each recorded session and used to decide which speed-ups are safe.
 *
 * [ecus] lists every ECU that answered the first request (by CAN id or K-line address) and
 * [primaryEcu] is the one that reported the most supported PIDs, normally the engine.
 */
data class AdapterInfo(
    val version: String,
    val description: String?,
    val stn: String?,
    val protocol: ObdProtocol,
    val ecus: List<String>,
    val primaryEcu: String?,
    val supportedPids: Set<Int>,
    val multiPid: Boolean,
    val responseCount: Boolean,
    val voltage: Double?,
    /** How long one reading took at connect and which speed-up is in use. Written into drive logs. */
    val timing: String = "",
) {
    /** Clones almost always claim v1.5 or v2.1; genuine ELM327 silicon stopped at v1.4/2.x with different @1 text. */
    val likelyClone: Boolean
        get() = stn == null && (version.contains("v1.5") || version.contains("v2.1")) && description?.contains("OBDII to RS232") == true
    val chipLabel: String get() = stn ?: version
}

/** Something about the adapter or car stopped us. [message] is shown to the user, so it says what to check. */
class ObdException(message: String) : Exception(message)

/** Mode 09 data: VIN, calibration IDs (software part numbers) and ECU names keyed by ECU address. */
data class VehicleInfo(val vin: String?, val calibrationIds: List<String>, val ecuNames: Map<String, String>)

/**
 * Mode 02 snapshot taken when [dtc] was stored. [values] holds raw PID bytes, decoded with [Pids] like live
 * data.
 */
data class FreezeFrame(val dtc: String?, val values: Map<Int, IntArray>)

/**
 * Everything that talks OBD on top of an [ElmConnection]: protocol negotiation, PID discovery,
 * batched polling, trouble codes, vehicle info, freeze frame, Mode 05/06/09, the all-module scan,
 * custom PIDs, J1939 and raw CAN monitoring.
 *
 * One session lives for one connection. [initialize] must succeed before anything else is called.
 *
 * A few terms used throughout:
 *  - Functional addressing (header 7DF on 11-bit CAN) asks every ECU at once. Physical addressing
 *    (7E0) talks to the engine ECU only. We poll physically when we can because it is faster and
 *    avoids the transmission ECU answering too, and switch to functional ([broadcast]) for codes
 *    and vehicle info so every module is heard.
 *  - Requests and replies are hex strings; [ResponseParser] turns adapter output into
 *    [EcuMessage]s (one per ECU, with multi-frame ISO-TP replies already reassembled).
 */
class ObdSession(internal val elm: ElmConnection, private val log: (String) -> Unit) {

    // Learned by [initialize], and fixed for the rest of the connection.
    /** The protocol the car speaks. */
    var protocol = ObdProtocol.AUTO; private set
    /** Whether replies start with the sender's address. A few clones can't do it. */
    var headers = true; private set
    /** Address of the engine ECU's replies, such as "7E8". */
    var primaryEcu: String? = null; private set
    /** The standard PIDs the engine ECU says it has. */
    var supported: Set<Int> = emptySet(); private set
    /** Whether the car answers more than one PID per request, and how many at most. */
    var multiPid = false; private set
    var maxBatch = 6; private set
    /** Whether the adapter understands "010C1", see [tryResponseCount]. */
    var responseCount = false; private set
    /** True for trucks and buses that broadcast their data (J1939). */
    var isJ1939 = false; private set
    /**
     * Header used for physical addressing of the engine ECU (e.g. "7E0"), or null when we couldn't set one.
     */
    internal var physicalHeader: String? = null
    /** Header the adapter is set to right now, so we only send ATSH when it needs to change. */
    private var currentHeader: String? = null

    // K-line and J1850 are slow buses (10.4 kbaud); give them longer before declaring a timeout.
    private val requestTimeout get() = if (protocol.isLegacy) 2_500L else 1_200L

    /**
     * Send a command and return its reply, or null on timeout. Used where a missing answer just means "not
     * supported".
     */
    internal suspend fun tryCmd(cmd: String, timeout: Long = 2_000): String? = try {
        elm.command(cmd, timeout)
    } catch (e: ElmTimeoutException) {
        null
    }

    private fun String?.ok() = this != null && contains("OK", ignoreCase = true)

    /**
     * Bring the adapter and car up. Steps, each reported through [progress]:
     *  1. Reset (ATZ), turn off echo/linefeeds/spaces, turn on headers, set adaptive timing,
     *     run the user's custom init commands, read battery voltage.
     *  2. Find the protocol: ask for PID 0100 on the chosen protocol (or ATSP0 auto). If auto fails,
     *     try each protocol in [ObdProtocol.SEARCH_ORDER], then listen for J1939 broadcast traffic.
     *  3. Read which PIDs the primary ECU supports, following the 0120/0140/... chain.
     *  4. On 11-bit CAN, try the speed-ups: physical addressing (ATSH7E0), the response-count suffix
     *     ("010C1" tells the adapter to stop waiting after one reply) and multi-PID requests. Each is
     *     tested with a real request and only enabled if the car's answer decodes correctly.
     * Throws [ObdException] with a user-facing explanation if the adapter or the car doesn't answer.
     */
    suspend fun initialize(opts: InitOptions, progress: (String) -> Unit): AdapterInfo {
        elm.timeoutScale = if (opts.slowAdapter) 2.0 else 1.0

        progress("Resetting adapter")
        val chip = resetAdapter()
        applySettings(opts)
        val voltage = readVoltage()

        progress("Connecting to the car")
        if (opts.protocol == ObdProtocol.J1939) {
            return initJ1939(chip.version, chip.description, chip.stn, voltage, progress)
                ?: throw ObdException("No J1939 traffic heard. Check the adapter is on the 9-pin/J1939 port and the key is on.")
        }
        val firstReply = findProtocol(opts.protocol, progress)
        if (firstReply == null) {
            if (opts.protocol == ObdProtocol.AUTO) {
                progress("Listening for J1939 (heavy duty)")
                initJ1939(chip.version, chip.description, chip.stn, voltage, progress)?.let { return it }
            }
            tryCmd("ATSP0")
            throw ObdException(
                "The adapter works but the car didn't answer. Turn the ignition ON (or start the engine) " +
                    "and check the adapter is firmly in the OBD port.",
            )
        }

        val ecus = readSensorList(firstReply, progress)

        // The speed-ups only stay on if a real request proves they work: plenty of clones accept the
        // command and then return garbage or nothing.
        if (opts.targetEngine) addressEngineDirectly()
        val testPids = listOf(0x0C, 0x0D, 0x05, 0x04, 0x11, 0x0B, 0x0F, 0x10).filter { it in supported }
        var timing = ""
        if (opts.fastResponses && testPids.isNotEmpty()) {
            if (protocol.isCan && physicalHeader != null) tryResponseCount(testPids[0])
            if (protocol.isLegacy && ecus.size == 1) timing = speedUpOldCar(testPids[0], mayShortenWait = opts.adaptiveTiming == 1)
        }
        if (protocol.isCan && opts.multiPid && testPids.size >= 2) measureBatchSize(testPids.take(6))

        return AdapterInfo(chip.version, chip.description, chip.stn, protocol, ecus, primaryEcu, supported, multiPid, responseCount, voltage, timing)
    }

    // ---- the steps of [initialize], in order

    /** What the adapter says it is. [stn] is only set for adapters with an STN chip (OBDLink and similar). */
    private class Chip(val version: String, val description: String?, val stn: String?)

    /** Reset the adapter and ask what it is. Throws if nothing ELM327-like answers. */
    private suspend fun resetAdapter(): Chip {
        // Some BLE dongles miss the first command after connect; ATZ twice is harmless.
        var reset = tryCmd("ATZ", 4_000)
        if (reset == null) { delay(300); reset = tryCmd("ATZ", 4_000) }
        delay(200)
        plainReplies()

        val version = tryCmd("ATI")?.lines()?.lastOrNull { it.isNotBlank() }?.trim()
            ?: reset?.lines()?.lastOrNull { it.contains("ELM", true) || it.contains("STN", true) }
            ?: throw ObdException("The adapter isn't answering. It may be asleep: unplug it for 10 seconds and try again. " +
                "Scan tools that only work with their own app (XTOOL, Launch, Autel, ThinkCar and similar) don't speak ELM327 and can't be used.")
        val description = tryCmd("AT@1")?.takeIf { !it.contains("?") }?.trim()
        val stn = tryCmd("STI")?.takeIf { !it.contains("?") && it.isNotBlank() }?.trim()
        log("Adapter: $version${stn?.let { " / $it" } ?: ""}${description?.let { " / $it" } ?: ""}")
        return Chip(version, description, stn)
    }

    /** Headers, timing and the user's own commands. Whatever is set here, [recover] has to set again. */
    private suspend fun applySettings(opts: InitOptions) {
        headers = tryCmd("ATH1").ok()
        if (!headers) log("Adapter refused ATH1; running without headers")
        // ATAT: let the adapter shorten its wait for replies based on how fast the ECU answered before.
        timingMode = opts.adaptiveTiming
        customInit = opts.customInit
        if (timingMode in 0..2) tryCmd("ATAT$timingMode")
        for (c in opts.customInit) {
            val r = tryCmd(c.trim(), 3_000)
            log("Custom init $c -> ${r ?: "timeout"}")
        }
    }

    /**
     * Set [protocol] to the one the car answers on, and return its reply to the first request (0100).
     * With [wanted] on AUTO the adapter searches first, then each protocol is tried in turn, because
     * many clones search badly. Null if the car never answered.
     */
    private suspend fun findProtocol(wanted: ObdProtocol, progress: (String) -> Unit): String? {
        tryCmd("ATSP${wanted.elm}")
        protocol = wanted
        // Auto-detect can take a long time on K-line (5-baud init alone is ~2.5 s), hence 16 s.
        var reply = probe0100(if (wanted == ObdProtocol.AUTO) 16_000 else 9_000)
        if (reply == null && wanted == ObdProtocol.AUTO) {
            for (p in ObdProtocol.SEARCH_ORDER) {
                progress("Trying ${p.label}")
                tryCmd("ATSP${p.elm}")
                protocol = p
                reply = probe0100(if (p.isSlow || p.isLegacy) 10_000 else 4_000)
                if (reply != null) break
            }
        }
        if (reply == null) return null
        // ATDPN reports the protocol the adapter actually settled on ("A6" = auto, found CAN 11/500).
        ObdProtocol.fromDpn(tryCmd("ATDPN") ?: "")?.takeIf { it != ObdProtocol.AUTO }?.let { protocol = it }
        log("Protocol: ${protocol.label}")
        return reply
    }

    /**
     * Work out which ECUs there are, which one is the engine ([primaryEcu]) and which sensors it has
     * ([supported]). Returns the ECUs' addresses.
     *
     * Each reply covers 32 PIDs, and its last bit says whether there is another list after it: 0100
     * covers 01-20, 0120 covers 21-40, and so on.
     */
    private suspend fun readSensorList(firstReply: String, progress: (String) -> Unit): List<String> {
        var perEcu = ResponseParser.decodeSupported(okMessages(firstReply), 0x00)
        // An engine computer that is still starting up (key just turned, engine cranking) can answer
        // before its sensor list is ready. Wait for the list; without it there is nothing to show.
        val giveUp = System.currentTimeMillis() + SENSOR_LIST_WAIT_MS
        while (perEcu.values.all { it.isEmpty() }) {
            if (System.currentTimeMillis() > giveUp) throw ObdException(
                "The car answered but didn't say which sensors it has. Switch the ignition off and on, then connect again.")
            progress("Waiting for the car's sensor list")
            log("The car's sensor list isn't ready; asking again")
            delay(sensorListRetryMs)
            tryCmd("0100", requestTimeout * 2)?.let { perEcu = ResponseParser.decodeSupported(okMessages(it), 0x00) }
        }
        primaryEcu = perEcu.maxByOrNull { it.value.size }?.key
        val ecus = perEcu.keys.toList()
        log("ECUs: ${ecus.joinToString()} (primary $primaryEcu)")

        val all = (perEcu[primaryEcu] ?: emptySet()).toMutableSet()
        var base = 0x20
        while (base <= 0xC0 && base in all) {
            progress("Reading supported sensors")
            val r = tryCmd("01%02X".format(base), requestTimeout * 2) ?: break
            val sets = ResponseParser.decodeSupported(okMessages(r), base)
            all += sets[primaryEcu] ?: sets.values.firstOrNull() ?: break
            base += 0x20
        }
        supported = all.filter { it % 0x20 != 0 }.toSet()
        log("Supported PIDs: ${supported.sorted().joinToString(" ") { "%02X".format(it) }}")
        return ecus
    }

    /** On 11-bit CAN, talk to the engine ECU alone (header 7E0) so the others don't answer too. */
    private suspend fun addressEngineDirectly() {
        if (!protocol.isCan || protocol.canIdBits != 11 || !headers) return
        val replyId = primaryEcu?.toIntOrNull(16)?.takeIf { it in 0x7E8..0x7EF } ?: return
        val header = "%03X".format(replyId - 8) // an ECU answers on its own address + 8
        if (tryCmd("ATSH$header").ok()) {
            physicalHeader = header; currentHeader = header
            log("Addressing engine ECU directly ($header)")
        }
    }

    /** True if the car's reply to [command] holds a reading for [pid]. */
    private suspend fun answers(command: String, pid: Int): Boolean =
        tryCmd(command, requestTimeout)?.let { pid in ResponseParser.decodePidReplies(okMessages(it), 1, primaryEcu) } == true

    /** Does "010C1" work? The 1 on the end tells the adapter to stop waiting after one reply. */
    private suspend fun tryResponseCount(pid: Int) {
        responseCount = answers("01%02X1".format(pid), pid)
        log("Response-count shortcut: ${if (responseCount) "on" else "not supported"}")
    }

    /**
     * K-line and J1850 cars. After a reply the adapter keeps listening for a while in case another
     * computer answers too, and on these slow buses that wait is most of the time a reading takes
     * (about 0.3 s each on a 1998 Volvo). With one computer on the bus there is nothing to wait for, so
     * tell the adapter to stop after the first reply. Both ways are timed, and the shortcut is only
     * kept if the car still answers correctly with it.
     *
     * Without the shortcut, the next best thing is to let the adapter shorten its own wait as far as it
     * dares (ATAT2). That is only tried if [mayShortenWait], meaning the setting is at its default.
     *
     * Returns a note of the times measured, for the drive log.
     */
    private suspend fun speedUpOldCar(pid: Int, mayShortenWait: Boolean): String {
        val plainRequest = "01%02X".format(pid)
        val t0 = System.currentTimeMillis()
        val plainWorks = answers(plainRequest, pid)
        val plainMs = System.currentTimeMillis() - t0

        val t1 = System.currentTimeMillis()
        responseCount = plainWorks && answers(plainRequest + "1", pid) && answers(plainRequest + "1", pid)
        val countedMs = (System.currentTimeMillis() - t1) / 2
        if (responseCount) {
            log("Response-count shortcut: on ($countedMs ms a reading instead of $plainMs ms)")
            return "$countedMs ms a reading with the response-count shortcut ($plainMs ms without)"
        }
        log("Response-count shortcut: not supported by this adapter ($plainMs ms a reading)")
        val note = "$plainMs ms a reading, no response-count shortcut"
        if (!plainWorks || !mayShortenWait || !tryCmd("ATAT2").ok()) return note

        val t2 = System.currentTimeMillis()
        if ((1..3).all { answers(plainRequest, pid) }) {
            val shortMs = (System.currentTimeMillis() - t2) / 3
            timingMode = 2
            log("Aggressive adaptive timing: on ($shortMs ms a reading)")
            return "$note, $shortMs ms with ATAT2"
        }
        tryCmd("ATAT1")
        log("Aggressive adaptive timing: this car needs the normal wait")
        return note
    }

    /**
     * Find out how many sensors the car answers in one request, by asking for all of [pids] at once.
     * This is measured once, here, and not changed later: one damaged reply mustn't count as the car's
     * limit, so a short answer is asked for again.
     */
    private suspend fun measureBatchSize(pids: List<Int>) {
        val request = "01" + pids.joinToString("") { "%02X".format(it) }
        suspend fun answered() = tryCmd(request, requestTimeout * 2)
            ?.let { ResponseParser.decodePidReplies(okMessages(it), 1, primaryEcu).size } ?: 0
        var got = answered()
        if (got < pids.size) got = maxOf(got, answered())
        multiPid = got >= 2
        if (multiPid && got < pids.size) maxBatch = got
        log("Multi-PID requests: ${if (multiPid) "on (max $maxBatch)" else "off"}")
    }

    // What [recover] needs to put the adapter back the way [initialize] left it.
    private var timingMode = 1
    private var customInit: List<String> = emptyList()

    /** Echo, linefeeds and spaces off: fewer bytes per reply. The parser copes if a clone ignores it. */
    private suspend fun plainReplies() {
        tryCmd("ATE0")
        tryCmd("ATE0") // clones sometimes need it twice after reset
        tryCmd("ATL0")
        tryCmd("ATS0")
    }

    /**
     * The car has gone silent. Reset the adapter, put its settings back and ask the car again, in case
     * it's the adapter that has lost its place and not the car that was switched off. Everything learned
     * about the car at connect still holds, so this takes a second or two. Returns whether the car
     * answered; throws if the adapter itself is dead, so that the whole connection is made again.
     */
    suspend fun recover(): Boolean {
        if (isJ1939) return false
        if (tryCmd("ATZ", 4_000) == null && tryCmd("ATZ", 4_000) == null) throw ObdException("The adapter has stopped responding")
        delay(200)
        plainReplies()
        if (headers) tryCmd("ATH1")
        if (timingMode in 0..2) tryCmd("ATAT$timingMode")
        for (c in customInit) tryCmd(c.trim(), 3_000)
        tryCmd("ATSP${protocol.elm}")
        physicalHeader?.let { tryCmd("ATSH$it") }
        currentHeader = physicalHeader
        return probe0100(if (protocol.isLegacy || protocol.isSlow) 10_000 else 4_000) != null
    }

    /** Why the last request got no readings, in the adapter's words ("NO DATA", "CAN ERROR"...). */
    var lastFailure = ""; private set

    private companion object { const val SENSOR_LIST_WAIT_MS = 10_000L }
    internal var sensorListRetryMs = 500L

    /** Ask for PID 0100 (supported PIDs 01-20) and return the raw reply only if a valid 41 00 came back. */
    private suspend fun probe0100(timeout: Long): String? {
        val r = tryCmd("0100", timeout) ?: return null
        val parsed = ResponseParser.parse(r, protocol, headers)
        if (parsed is ParseResult.Ok && parsed.messages.any { it.data.size >= 2 && it.data[0] == 0x41 && it.data[1] == 0x00 }) return r
        log("0100 on ${protocol.label}: ${(parsed as? ParseResult.Error)?.kind ?: "unexpected reply"}")
        return null
    }

    /** Parse a raw reply, returning no messages for NO DATA, errors or garbage. */
    internal fun okMessages(raw: String): List<EcuMessage> =
        (ResponseParser.parse(raw, protocol, headers) as? ParseResult.Ok)?.messages.orEmpty()

    // ------------------------------------------------------------------ polling

    /**
     * Query up to [maxBatch] Mode 01 PIDs in one request and return the raw data bytes per PID.
     *
     * With a single PID and the response-count shortcut enabled, "1" is appended so the adapter
     * returns as soon as one ECU answers instead of waiting out its timeout. That's only safe for
     * replies that fit in one CAN frame (5 data bytes or fewer).
     */
    suspend fun queryPids(pids: List<Int>): Map<Int, IntArray> {
        if (pids.isEmpty()) return emptyMap()
        val sb = StringBuilder("01")
        pids.forEach { sb.append("%02X".format(it)) }
        val single = pids.size == 1
        if (single && responseCount && (Pids.dataLength(pids[0]) ?: 9) <= 5) sb.append('1')
        val raw = try {
            elm.command(sb.toString(), requestTimeout + if (single) 0 else 400)
        } catch (e: ElmTimeoutException) {
            lastFailure = "no reply from the adapter"
            return emptyMap()
        }
        // A reply can come back damaged with some sensors missing. They simply come round again.
        val result = ResponseParser.decodePidReplies(okMessages(raw), 1, primaryEcu)
        if (result.isEmpty()) lastFailure = (ResponseParser.parse(raw, protocol, headers) as? ParseResult.Error)?.kind ?: "unreadable reply ${raw.take(40)}"
        return result
    }

    /** Battery voltage measured by the adapter at the OBD port (ATRV). Doesn't need the car to answer. */
    suspend fun readVoltage(): Double? {
        val r = tryCmd("ATRV", 1_500) ?: return null
        return Regex("(\\d{1,2}[.,]\\d)").find(r)?.value?.replace(',', '.')?.toDoubleOrNull()
    }

    /** Run [block] with functional (broadcast) addressing so every ECU answers, then restore. */
    private suspend fun <T> broadcast(block: suspend (ElmConnection.Batch) -> T): T = elm.batch {
        val restore = physicalHeader
        if (restore != null) send("ATSH7DF")
        try { block(this) } finally { if (restore != null) runCatching { send("ATSH$restore") } }
    }

    /**
     * Stored (Mode 03), pending (Mode 07) and permanent (Mode 0A) trouble codes from every ECU that
     * answers. Uses functional addressing so the transmission and other emissions ECUs are included.
     */
    suspend fun readDtcs(): List<Dtc> = if (isJ1939) readJ1939Dtcs() else broadcast { b ->
        val out = mutableListOf<Dtc>()
        val modes = listOf(0x03 to DtcKind.STORED, 0x07 to DtcKind.PENDING, 0x0A to DtcKind.PERMANENT)
        for ((mode, kind) in modes) {
            val raw = try { b.send("%02X".format(mode), requestTimeout * 3) } catch (e: ElmTimeoutException) { continue }
            for ((ecu, code) in ResponseParser.decodeDtcs(okMessages(raw), mode, protocol)) out += Dtc(code, kind, ecu)
        }
        out
    }

    /**
     * Mode 04: clear codes, freeze frame and readiness on every emissions ECU. Returns true if any ECU
     * confirmed (44). Most ECUs refuse while the engine is running. Not supported on J1939.
     */
    suspend fun clearDtcs(): Boolean = if (isJ1939) false else broadcast { b ->
        val raw = try { b.send("04", 6_000) } catch (e: ElmTimeoutException) { return@broadcast false }
        okMessages(raw).any { it.data.firstOrNull() == 0x44 }
    }

    /** PID 0101: MIL status, number of stored codes and the state of each readiness monitor. */
    suspend fun readReadiness(): Readiness? = if (isJ1939) null else queryPids(listOf(0x01))[0x01]?.let { Readiness.decode(it) }

    /** Mode 09: VIN (PID 02), calibration IDs (04) and ECU names (0A), from every ECU that answers. */
    suspend fun readVehicleInfo(): VehicleInfo = if (isJ1939) VehicleInfo(null, emptyList(), emptyMap()) else broadcast { b ->
        suspend fun info(pid: Int): Map<String, String> = try {
            ResponseParser.decodeInfoString(okMessages(b.send("09%02X".format(pid), requestTimeout * 4)), pid, protocol)
        } catch (e: ElmTimeoutException) { emptyMap() }
        val vin = info(0x02).values.firstOrNull { it.length >= 11 }
        val cal = info(0x04).values.toList()
        val names = info(0x0A)
        VehicleInfo(vin, cal, names)
    }

    /**
     * Mode 02 freeze frame 0: find which PIDs were captured (0200), then read each one. PID 02 of the
     * freeze frame holds the code that triggered it.
     */
    suspend fun readFreezeFrame(): FreezeFrame? {
        if (isJ1939) return null
        val raw = tryCmd("020000", requestTimeout * 2) ?: return null
        val sets = ResponseParser.decodeSupported(okMessages(raw), 0x00, service = 0x02)
        val pids = (sets[primaryEcu] ?: sets.values.firstOrNull() ?: return null).filter { it % 0x20 != 0 }
        if (pids.isEmpty()) return null
        var dtc: String? = null
        val values = LinkedHashMap<Int, IntArray>()
        for (pid in pids) {
            val r = tryCmd("02%02X00".format(pid), requestTimeout) ?: continue
            val got = ResponseParser.decodePidReplies(okMessages(r), 2, primaryEcu, freezeFrame = true)[pid] ?: continue
            if (pid == 0x02) { if (got.size >= 2 && (got[0] != 0 || got[1] != 0)) dtc = Dtc.format(got[0], got[1]) }
            else values[pid] = got
        }
        return FreezeFrame(dtc, values)
    }

    /**
     * Send a custom / manufacturer request such as "221940" (Mode 22, PID 1940) and return the data
     * bytes after the echoed request. [header] (e.g. "7E0", "7E1" for the transmission) is set for
     * this request only and restored afterwards, all inside one [ElmConnection.batch] so polling
     * can't slip a request in with the wrong header.
     */
    suspend fun queryCustom(request: String, header: String?): IntArray? {
        val req = request.replace(" ", "").uppercase()
        if (req.length < 2 || req.length % 2 != 0) return null
        val mode = req.substring(0, 2).toInt(16)
        val echoLen = req.length / 2
        val raw = elm.batch {
            val wanted = header?.takeIf { it.isNotBlank() }?.uppercase() ?: physicalHeader
            if (wanted != null && wanted != currentHeader) { send("ATSH$wanted"); currentHeader = wanted }
            val r = try { send(req, requestTimeout * 2) } catch (e: ElmTimeoutException) { null }
            if (currentHeader != physicalHeader) {
                send("ATSH${physicalHeader ?: "7DF"}"); currentHeader = physicalHeader
            }
            r
        } ?: return null
        val msg = okMessages(raw).firstOrNull { it.data.firstOrNull() == mode + 0x40 } ?: return null
        return if (msg.data.size >= echoLen) msg.data.copyOfRange(echoLen, msg.data.size) else null
    }

    /** Raw terminal access for the adapter console. Returns "(no answer)" instead of throwing. */
    suspend fun raw(cmd: String): String = try { elm.command(cmd, 6_000) } catch (e: ElmTimeoutException) { "(no answer)" }

    // ------------------------------------------------------------------ J1939

    /**
     * Latest decoded J1939 values, kept between polls (trucks broadcast some PGNs only every few seconds).
     */
    private var j1939Values = HashMap<String, Double>()

    /**
     * J1939 (heavy-duty trucks, 29-bit CAN at 250k) has no request/response polling for live data:
     * ECUs broadcast parameter groups (PGNs) on their own. Switch to protocol A, listen for 1.5 s and
     * treat it as J1939 if at least three frames decode. The engine ECU is the source of EEC1
     * (PGN F004), or failing that the busiest source.
     */
    private suspend fun initJ1939(version: String, description: String?, stn: String?, voltage: Double?, progress: (String) -> Unit): AdapterInfo? {
        tryCmd("ATSPA")
        headers = tryCmd("ATH1").ok()
        tryCmd("ATCAF1")
        val lines = elm.capture("ATMA", 1_500)
        val frames = lines.mapNotNull { J1939.parseLine(it) }
        if (frames.size < 3) { tryCmd("ATSP0"); return null }
        protocol = ObdProtocol.J1939
        isJ1939 = true
        frames.forEach { j1939Values.putAll(J1939.decode(it)) }
        val engineSrc = frames.firstOrNull { it.pgn == 0xF004 }?.source ?: frames.groupBy { it.source }.maxBy { it.value.size }.key
        primaryEcu = "%02X".format(engineSrc)
        supported = J1939.PSEUDO_PIDS
        log("J1939: ${frames.size} frames, PGNs ${frames.map { "%04X".format(it.pgn) }.distinct().joinToString(" ")}")
        progress("Heavy-duty J1939 vehicle")
        return AdapterInfo(version, description, stn, protocol, frames.map { "%02X".format(it.source) }.distinct(), primaryEcu,
            supported, multiPid = false, responseCount = false, voltage = voltage)
    }

    /**
     * Listen to the J1939 bus for [windowMs] and return every value decoded (metric keys, canonical units).
     */
    suspend fun pollJ1939(windowMs: Long = 400): Map<String, Double> {
        val out = HashMap<String, Double>()
        elm.capture("ATMA", windowMs) { line -> J1939.parseLine(line)?.let { out.putAll(J1939.decode(it)) } }
        return out
    }

    /**
     * J1939 active fault codes come from DM1 (PGN FECA), which ECUs broadcast about once a second.
     * A single code fits in one frame; several codes arrive as a BAM multi-packet transfer that we
     * reassemble here.
     */
    private suspend fun readJ1939Dtcs(): List<Dtc> {
        val lines = elm.capture("ATMA", 2_500)
        val frames = lines.mapNotNull { J1939.parseLine(it) }
        frames.firstOrNull { it.pgn == 0xFECA }?.let { return J1939.decodeDm1(it.data) }
        // Multi-code DM1 arrives via the BAM transport protocol: TP.CM (EC00) announces, TP.DT (EB00)
        // carries.
        val cm = frames.firstOrNull { it.pgn == 0xEC00 && it.data.size >= 8 && it.data[0] == 0x20 &&
            (it.data[5] or (it.data[6] shl 8) or (it.data[7] shl 16)) == 0xFECA } ?: return emptyList()
        val size = cm.data[1] or (cm.data[2] shl 8)
        val packets = frames.filter { it.pgn == 0xEB00 && it.source == cm.source }.sortedBy { it.data[0] }.distinctBy { it.data[0] }
        val bytes = packets.flatMap { it.data.drop(1) }.take(size)
        return J1939.decodeDm1(bytes.toIntArray())
    }

    // ------------------------------------------------------------------ on-board monitoring

    /**
     * Mode 06 on-board test results (CAN cars only). First walk the supported-MID bitmaps
     * (0600, 0620, ...), then request each monitor ID and decode its tests with limits.
     * These are the raw numbers behind readiness: e.g. MID A2-A9 are per-cylinder misfire counts.
     */
    suspend fun readMode06(progress: (String) -> Unit = {}): List<TestResult> {
        if (!protocol.isCan || isJ1939) return emptyList()
        val mids = mutableListOf<Int>()
        var base = 0x00
        while (base <= 0xE0) {
            val r = tryCmd("06%02X".format(base), requestTimeout * 2) ?: break
            val sets = ResponseParser.decodeSupported(okMessages(r), base, service = 0x06)
            val set = sets[primaryEcu] ?: sets.values.firstOrNull() ?: break
            mids += set.filter { it % 0x20 != 0 }
            if ((base + 0x20) !in set) break
            base += 0x20
        }
        val out = mutableListOf<TestResult>()
        for (mid in mids.sorted()) {
            progress(Monitors.midName(mid))
            val r = tryCmd("06%02X".format(mid), requestTimeout * 2) ?: continue
            val m = okMessages(r).firstOrNull { it.data.firstOrNull() == 0x46 && (it.ecu == primaryEcu || primaryEcu == null) }
                ?: okMessages(r).firstOrNull { it.data.firstOrNull() == 0x46 } ?: continue
            out += Monitors.decodeMode06(m.data)
        }
        return out
    }

    /**
     * Mode 05 oxygen sensor test results. Only pre-CAN cars use Mode 05 (CAN cars report the same
     * tests through Mode 06). PID 13 says which O2 sensors are fitted; we assume B1S1+B1S2 if it's missing.
     */
    suspend fun readMode05(progress: (String) -> Unit = {}): List<TestResult> {
        if (protocol.isCan || isJ1939) return emptyList()
        val present = queryPids(listOf(0x13))[0x13]?.get(0) ?: 0x03
        val names = listOf("B1S1", "B1S2", "B1S3", "B1S4", "B2S1", "B2S2", "B2S3", "B2S4")
        val out = mutableListOf<TestResult>()
        for (i in 0 until 8) {
            if (present and (1 shl i) == 0) continue
            progress("O2 sensor ${names[i]}")
            for (tid in Monitors.MODE05_TIDS) {
                val r = tryCmd("05%02X%02X".format(tid, i + 1), requestTimeout) ?: continue
                val m = okMessages(r).firstOrNull { it.data.firstOrNull() == 0x45 } ?: continue
                Monitors.decodeMode05(m.data, names[i])?.let { out += it }
            }
        }
        return out
    }

    /**
     * Mode 09 emissions data: calibration verification numbers (CVN) and in-use performance tracking (IPT).
     */
    data class EmissionsInfo(val cvns: List<String>, val iptGeneral: Map<String, Int>, val ipt: List<Monitors.Ipt>)

    /**
     * Read CVNs (0906) and IPT counters (0908): how often each monitor has run versus how often it could
     * have.
     */
    suspend fun readEmissionsInfo(): EmissionsInfo {
        val cvn = tryCmd("0906", requestTimeout * 3)?.let {
            ResponseParser.decodeInfoBytes(okMessages(it), 0x06, protocol).values.firstOrNull()
        }.orEmpty()
        val ipt = tryCmd("0908", requestTimeout * 3)?.let {
            ResponseParser.decodeInfoBytes(okMessages(it), 0x08, protocol).values.firstOrNull()
        }.orEmpty()
        val (gen, pairs) = Monitors.decodeIpt(ipt)
        return EmissionsInfo(Monitors.decodeCvn(cvn), gen, pairs)
    }

    // ------------------------------------------------------------------ all-module scan (UDS / KWP over CAN)

    /**
     * One module found by [scanModules]: its request/response CAN ids, name if it reports one, and its codes.
     */
    data class Module(val requestId: Int, val responseId: Int, val name: String?, val service: String, val dtcs: List<Dtc>)

    /**
     * Probe every 11-bit diagnostic address for modules beyond the engine (ABS, airbag, body,
     * transmission ...) and read their trouble codes with UDS ReadDTCInformation (19 02 FF), falling
     * back to KWP2000 ReadDTCByStatus (18 00 FF 00) when the module rejects UDS.
     *
     * For each candidate id 700-7F7 we set the header to that id, accept replies only from id + 8
     * (ATCRA), and tell the adapter to send ISO-TP flow control to that id (ATFCSH) so multi-frame
     * replies work. A short timeout (ATST19, about 100 ms) keeps a full scan to a minute or so.
     * Everything is restored in the finally block, even if the scan is cancelled.
     *
     * Responses on request id + 8 is the common layout, but some makes use other offsets; those
     * modules won't be found.
     */
    suspend fun scanModules(progress: (done: Int, total: Int, found: Int) -> Unit): List<Module> {
        if (!protocol.isCan || protocol.canIdBits != 11 || isJ1939) throw ObdException("The module scan works on 11-bit CAN cars (most cars from 2008 on).")
        val ids = (0x700..0x7F7).filter { (it and 0x0F) < 8 }
        val found = mutableListOf<Module>()
        elm.batch {
            suspend fun q(c: String, t: Long = 250) = try { send(c, t) } catch (e: ElmTimeoutException) { null }
            // Short timeout, user-defined flow control mode, and a flow-control frame of 30 00 00 (send
            // everything, no delay).
            q("ATST19"); q("ATFCSM1"); q("ATFCSD300000")
            try {
                for ((n, id) in ids.withIndex()) {
                    progress(n, ids.size, found.size)
                    q("ATSH%03X".format(id)); q("ATCRA%03X".format(id + 8)); q("ATFCSH%03X".format(id))
                    val r = q("1902FF", 400) ?: continue
                    val msgs = okMessages(r)
                    var service = "UDS"
                    var dtcs: List<Dtc>? = null
                    msgs.firstOrNull { it.data.firstOrNull() == 0x59 }?.let { m ->
                        dtcs = (3 until m.data.size - 3 step 4).mapNotNull { i ->
                            val st = m.data[i + 3]
                            if (m.data[i] == 0 && m.data[i + 1] == 0 && m.data[i + 2] == 0) return@mapNotNull null
                            val kind = when {
                                st and 0x08 != 0 -> DtcKind.STORED
                                st and 0x04 != 0 -> DtcKind.PENDING
                                else -> DtcKind.HISTORY
                            }
                            Dtc(Dtc.format(m.data[i], m.data[i + 1]) + "-%02X".format(m.data[i + 2]), kind, "%03X".format(id))
                        }
                    }
                    if (dtcs == null && msgs.any { it.data.size >= 2 && it.data[0] == 0x7F && it.data[1] == 0x19 }) {
                        service = "KWP2000"
                        val k = q("1800FF00", 400)?.let { okMessages(it) }.orEmpty().firstOrNull { it.data.firstOrNull() == 0x58 }
                        dtcs = k?.let { m ->
                            (2 until m.data.size - 2 step 3).mapNotNull { i ->
                                if (m.data[i] == 0 && m.data[i + 1] == 0) null
                                else Dtc(Dtc.format(m.data[i], m.data[i + 1]), if (m.data[i + 2] and 0x20 != 0) DtcKind.STORED else DtcKind.PENDING, "%03X".format(id))
                            }
                        } ?: emptyList()
                    }
                    val list = dtcs ?: continue
                    // UDS DID F197 is the system name (e.g. "ABS", "AIRBAG") on modules that support it.
                    val name = q("22F197", 400)?.let { okMessages(it) }.orEmpty().firstOrNull { it.data.size > 3 && it.data[0] == 0x62 }
                        ?.data?.drop(3)?.map { it.toChar() }?.filter { it.code in 0x20..0x7E }?.joinToString("")?.trim()?.takeIf { it.isNotEmpty() }
                    found += Module(id, id + 8, name, service, list)
                    log("Module %03X (%s): %s, %d code(s)".format(id, service, name ?: "unnamed", list.size))
                }
            } finally {
                q("ATCRA"); q("ATFCSM0"); q("ATST32")
                q("ATSH${physicalHeader ?: "7DF"}")
            }
        }
        progress(ids.size, ids.size, found.size)
        return found
    }

    /** Clear codes on one module found by [scanModules]: UDS 14 FF FF FF (all groups) or KWP 14 FF 00. */
    suspend fun clearModule(m: Module): Boolean = elm.batch {
        suspend fun q(c: String, t: Long = 500) = try { send(c, t) } catch (e: ElmTimeoutException) { null }
        try {
            q("ATSH%03X".format(m.requestId)); q("ATCRA%03X".format(m.responseId))
            val r = q(if (m.service == "UDS") "14FFFFFF" else "14FF00", 3_000) ?: return@batch false
            okMessages(r).any { it.data.firstOrNull() == 0x54 }
        } finally {
            q("ATCRA"); q("ATSH${physicalHeader ?: "7DF"}")
        }
    }

    // ------------------------------------------------------------------ raw CAN monitoring

    /**
     * Passive CAN monitoring (ATMA). With [filterIds] set, a hardware filter (ATCF/ATCM) is computed so
     * the adapter only passes those ids, which matters on cheap clones whose buffer overflows on a busy
     * bus. Calls [onFrame] for every frame until [until] returns true, restarting the capture after a
     * BUFFER FULL. Normal OBD formatting, filters and header are restored afterwards.
     */
    suspend fun monitorCan(filterIds: Collection<Long>?, until: () -> Boolean, onFrame: (CanFrame) -> Unit) {
        if (!protocol.isCan) throw ObdException("Bus monitoring needs a CAN car.")
        val ext = protocol.canIdBits == 29
        tryCmd("ATCAF0"); tryCmd("ATH1")
        val f = filterIds?.let { CanMonitor.filterFor(it, ext) }
        if (f != null) {
            val w = if (ext) 8 else 3
            tryCmd("ATCF%0${w}X".format(f.first)); tryCmd("ATCM%0${w}X".format(f.second))
        }
        try {
            while (!until()) {
                var overflow = false
                elm.capture("ATMA", 5_000, until) { line ->
                    if (line.contains("BUFFER FULL")) overflow = true
                    CanMonitor.parse(line)?.let(onFrame)
                }
                if (overflow) log("Adapter buffer overflowed while monitoring; restarting (a filter or an STN adapter helps)")
            }
        } finally {
            tryCmd("ATAR"); tryCmd("ATCAF1")
            if (f != null) { tryCmd("ATCF${if (ext) "00000000" else "000"}"); tryCmd("ATCM${if (ext) "00000000" else "000"}") }
            physicalHeader?.let { tryCmd("ATSH$it") }
        }
    }
}
