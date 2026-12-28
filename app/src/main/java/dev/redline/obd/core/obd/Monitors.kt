package dev.redline.obd.core.obd

/**
 * On-board monitoring results.
 *  - Mode 06 (CAN cars): each self-test reports a value with min/max limits, in standard
 *    "unit and scaling" IDs. Includes per-cylinder misfire counts on most cars.
 *  - Mode 05 (pre-CAN cars): oxygen sensor switching tests.
 *  - Mode 09: calibration verification numbers and in-use performance tracking.
 */
data class TestResult(
    val group: String,       // e.g. "Misfire · cylinder 3"
    val name: String,        // e.g. "Misfire count (last 10 cycles)"
    val value: Double,
    val min: Double?,
    val max: Double?,
    val unit: String,
) {
    /** A test passes when its value is within its limits. A missing limit means that side isn't checked. */
    val passed: Boolean get() = (min == null || value >= min) && (max == null || value <= max)
}

/** Decodes on-board test results (Mode 06, and Mode 05 on older cars) and names the tests. */
object Monitors {

    /** Unit and Scaling IDs (UASID): scale, offset, unit, signed. */
    private data class Scaling(val scale: Double, val offset: Double, val unit: String, val signed: Boolean = false)

    /**
     * Unit and Scaling IDs from SAE J1979 appendix E. Every Mode 06 test names one of these to say
     * how its raw 16-bit value converts to a physical value. IDs 0x80 and up are the signed versions.
     */
    private val UAS: Map<Int, Scaling> = buildMap {
        put(0x01, Scaling(1.0, 0.0, "")); put(0x02, Scaling(0.1, 0.0, "")); put(0x03, Scaling(0.01, 0.0, ""))
        put(0x04, Scaling(0.001, 0.0, "")); put(0x05, Scaling(0.0000305, 0.0, "")); put(0x06, Scaling(0.000305, 0.0, ""))
        put(0x07, Scaling(0.25, 0.0, "rpm")); put(0x08, Scaling(0.01, 0.0, "km/h")); put(0x09, Scaling(1.0, 0.0, "km/h"))
        put(0x0A, Scaling(0.122, 0.0, "mV")); put(0x0B, Scaling(0.001, 0.0, "V")); put(0x0C, Scaling(0.01, 0.0, "V"))
        put(0x0D, Scaling(0.00390625, 0.0, "mA")); put(0x0E, Scaling(0.001, 0.0, "A")); put(0x0F, Scaling(0.01, 0.0, "A"))
        put(0x10, Scaling(1.0, 0.0, "ms")); put(0x11, Scaling(100.0, 0.0, "ms")); put(0x12, Scaling(1.0, 0.0, "s"))
        put(0x13, Scaling(1.0, 0.0, "mΩ")); put(0x14, Scaling(1.0, 0.0, "Ω")); put(0x15, Scaling(1.0, 0.0, "kΩ"))
        put(0x16, Scaling(0.1, -40.0, "°C")); put(0x17, Scaling(0.01, 0.0, "kPa")); put(0x18, Scaling(0.0117, 0.0, "kPa"))
        put(0x19, Scaling(0.079, 0.0, "kPa")); put(0x1A, Scaling(1.0, 0.0, "kPa")); put(0x1B, Scaling(10.0, 0.0, "kPa"))
        put(0x1C, Scaling(0.01, 0.0, "°")); put(0x1D, Scaling(0.5, 0.0, "°")); put(0x1E, Scaling(0.0000305, 0.0, "λ"))
        put(0x1F, Scaling(0.05, 0.0, "AFR")); put(0x20, Scaling(0.0039062, 0.0, "ratio")); put(0x21, Scaling(1.0, 0.0, "mHz"))
        put(0x22, Scaling(1.0, 0.0, "Hz")); put(0x23, Scaling(1.0, 0.0, "kHz")); put(0x24, Scaling(1.0, 0.0, "counts"))
        put(0x25, Scaling(1.0, 0.0, "km")); put(0x26, Scaling(0.1, 0.0, "mV/ms")); put(0x27, Scaling(0.01, 0.0, "g/s"))
        put(0x28, Scaling(1.0, 0.0, "g/s")); put(0x29, Scaling(0.25, 0.0, "Pa/s")); put(0x2A, Scaling(0.001, 0.0, "kg/h"))
        put(0x2B, Scaling(1.0, 0.0, "switches")); put(0x2C, Scaling(0.01, 0.0, "g/cyl")); put(0x2D, Scaling(0.01, 0.0, "mg/stroke"))
        put(0x2E, Scaling(1.0, 0.0, "")); put(0x2F, Scaling(0.01, 0.0, "%")); put(0x30, Scaling(0.001526, 0.0, "%"))
        put(0x31, Scaling(0.001, 0.0, "L")); put(0x33, Scaling(0.00024414, 0.0, "λ")); put(0x34, Scaling(1.0, 0.0, "min"))
        put(0x35, Scaling(10.0, 0.0, "ms")); put(0x36, Scaling(0.01, 0.0, "g")); put(0x37, Scaling(0.1, 0.0, "g"))
        put(0x38, Scaling(1.0, 0.0, "g")); put(0x39, Scaling(0.01, -327.68, "%")); put(0x3A, Scaling(0.001, 0.0, "g"))
        put(0x3B, Scaling(0.0001, 0.0, "g")); put(0x3C, Scaling(0.1, 0.0, "µs")); put(0x3D, Scaling(0.01, 0.0, "mA"))
        put(0x3F, Scaling(0.01, 0.0, "L")); put(0x40, Scaling(1.0, 0.0, "ppm")); put(0x41, Scaling(0.01, 0.0, "µA"))
        // signed variants
        put(0x81, Scaling(1.0, 0.0, "", true)); put(0x82, Scaling(0.1, 0.0, "", true)); put(0x83, Scaling(0.01, 0.0, "", true))
        put(0x84, Scaling(0.001, 0.0, "", true)); put(0x85, Scaling(0.0000305, 0.0, "", true)); put(0x86, Scaling(0.000305, 0.0, "", true))
        put(0x8A, Scaling(0.122, 0.0, "mV", true)); put(0x8B, Scaling(0.001, 0.0, "V", true)); put(0x8C, Scaling(0.01, 0.0, "V", true))
        put(0x8D, Scaling(0.00390625, 0.0, "mA", true)); put(0x8E, Scaling(0.001, 0.0, "A", true)); put(0x90, Scaling(1.0, 0.0, "ms", true))
        put(0x96, Scaling(0.1, 0.0, "°C", true)); put(0x9C, Scaling(0.01, 0.0, "°", true)); put(0x9D, Scaling(0.5, 0.0, "°", true))
        put(0xA8, Scaling(1.0, 0.0, "g/s", true)); put(0xA9, Scaling(0.25, 0.0, "Pa/s", true)); put(0xAF, Scaling(0.01, 0.0, "%", true))
        put(0xB0, Scaling(0.003052, 0.0, "%", true)); put(0xB1, Scaling(2.0, 0.0, "mV/s", true))
        put(0xFC, Scaling(0.01, 0.0, "kPa", true)); put(0xFD, Scaling(0.001, 0.0, "kPa", true)); put(0xFE, Scaling(0.25, 0.0, "Pa", true))
    }

    /** Name of a Mode 06 monitor ID (which system the tests belong to), from SAE J1979 appendix D. */
    fun midName(mid: Int): String = when (mid) {
        in 0x01..0x10 -> "O2 sensor · ${o2Name(mid - 0x01)}"
        0x21 -> "Catalyst · bank 1"; 0x22 -> "Catalyst · bank 2"; 0x23 -> "Catalyst · bank 3"; 0x24 -> "Catalyst · bank 4"
        0x31 -> "EGR · bank 1"; 0x32 -> "EGR · bank 2"; 0x33 -> "EGR · bank 3"; 0x34 -> "EGR · bank 4"
        0x35 -> "VVT · bank 1"; 0x36 -> "VVT · bank 2"
        0x39 -> "EVAP · cap off"; 0x3A -> "EVAP · 0.090\" leak"; 0x3B -> "EVAP · 0.040\" leak"; 0x3C -> "EVAP · 0.020\" leak"; 0x3D -> "EVAP · purge flow"
        in 0x41..0x50 -> "O2 sensor heater · ${o2Name(mid - 0x41)}"
        0x61 -> "Heated catalyst · bank 1"; 0x62 -> "Heated catalyst · bank 2"
        0x71 -> "Secondary air 1"; 0x72 -> "Secondary air 2"
        0x81 -> "Fuel system · bank 1"; 0x82 -> "Fuel system · bank 2"
        0x85 -> "Boost pressure · bank 1"; 0x86 -> "Boost pressure · bank 2"
        0x90 -> "NOx absorber · bank 1"; 0x98 -> "NOx catalyst · bank 1"
        0xA1 -> "Misfire · general"
        in 0xA2..0xAD -> "Misfire · cylinder ${mid - 0xA1}"
        0xB0 -> "Particulate filter · bank 1"; 0xB1 -> "Particulate filter · bank 2"
        else -> "Monitor %02X".format(mid)
    }

    private fun o2Name(i: Int): String = "bank ${i / 4 + 1} sensor ${i % 4 + 1}"

    /**
     * Name of a test within a monitor. Only the common standard test IDs have names; manufacturer tests show
     * as "Test xx".
     */
    fun tidName(mid: Int, tid: Int): String = when {
        mid in 0xA1..0xAD && tid == 0x0B -> "Misfires, average of last 10 drives"
        mid in 0xA1..0xAD && tid == 0x0C -> "Misfires, current/last drive"
        tid == 0x01 -> "Rich to lean threshold"
        tid == 0x02 -> "Lean to rich threshold"
        tid == 0x05 -> "Rich to lean switch time"
        tid == 0x06 -> "Lean to rich switch time"
        tid == 0x07 -> "Minimum sensor voltage"
        tid == 0x08 -> "Maximum sensor voltage"
        tid == 0x09 -> "Time between transitions"
        else -> "Test %02X".format(tid)
    }

    /** Apply a UASID to a raw value. Unknown UASIDs fall back to the raw number with no unit. */
    private fun scaled(raw: Int, uas: Int): Pair<Double, String> {
        val sc = UAS[uas] ?: return raw.toDouble() to ""
        val v = if (sc.signed && raw > 32767) raw - 65536 else raw
        return v * sc.scale + sc.offset to sc.unit
    }

    /** Parse "46 MID TID UAS TVhi TVlo MINhi MINlo MAXhi MAXlo [MID TID ...]" (CAN format). */
    fun decodeMode06(data: IntArray): List<TestResult> {
        if (data.isEmpty() || data[0] != 0x46) return emptyList()
        val out = mutableListOf<TestResult>()
        var i = 1
        while (i + 9 <= data.size) {
            val mid = data[i]; val tid = data[i + 1]; val uas = data[i + 2]
            val tv = data[i + 3] * 256 + data[i + 4]
            val mn = data[i + 5] * 256 + data[i + 6]
            val mx = data[i + 7] * 256 + data[i + 8]
            val (v, unit) = scaled(tv, uas)
            out += TestResult(midName(mid), tidName(mid, tid), v, scaled(mn, uas).first, scaled(mx, uas).first, unit)
            i += 9
        }
        return out
    }

    // ---------------------------------------------------------------- Mode 05 (pre-CAN)

    private data class O2Test(val name: String, val scale: Double, val unit: String)

    private val MODE05 = mapOf(
        0x01 to O2Test("Rich to lean threshold", 0.005, "V"),
        0x02 to O2Test("Lean to rich threshold", 0.005, "V"),
        0x03 to O2Test("Low voltage for switch time", 0.005, "V"),
        0x04 to O2Test("High voltage for switch time", 0.005, "V"),
        0x05 to O2Test("Rich to lean switch time", 0.004, "s"),
        0x06 to O2Test("Lean to rich switch time", 0.004, "s"),
        0x07 to O2Test("Minimum sensor voltage", 0.005, "V"),
        0x08 to O2Test("Maximum sensor voltage", 0.005, "V"),
        0x09 to O2Test("Time between transitions", 0.04, "s"),
        0x0A to O2Test("Sensor period", 0.04, "s"),
    )
    val MODE05_TIDS = MODE05.keys.sorted()

    /** "45 TID O2SID value [min max]" */
    fun decodeMode05(data: IntArray, sensorName: String): TestResult? {
        if (data.size < 4 || data[0] != 0x45) return null
        val t = MODE05[data[1]] ?: return null
        val v = data[3] * t.scale
        val mn = if (data.size >= 6) data[4] * t.scale else null
        val mx = if (data.size >= 6) data[5] * t.scale else null
        return TestResult("O2 sensor · $sensorName", t.name, v, mn, mx, t.unit)
    }

    // ---------------------------------------------------------------- Mode 09 extras

    /**
     * Counter names for in-use performance tracking on spark-ignition engines, in the order they
     * appear in the 09 08 reply. Diesels use 09 0B with a different list, which isn't decoded yet.
     */
    private val IPT_SPARK = listOf(
        "OBD monitoring conditions", "Ignition cycles", "Catalyst B1 completed", "Catalyst B1 conditions",
        "Catalyst B2 completed", "Catalyst B2 conditions", "O2 sensor B1 completed", "O2 sensor B1 conditions",
        "O2 sensor B2 completed", "O2 sensor B2 conditions", "EGR/VVT completed", "EGR/VVT conditions",
        "Secondary air completed", "Secondary air conditions", "EVAP completed", "EVAP conditions",
        "Secondary O2 B1 completed", "Secondary O2 B1 conditions", "Secondary O2 B2 completed", "Secondary O2 B2 conditions",
    )

    /**
     * One monitor's in-use performance counters. [completed] is how many times the monitor ran to
     * completion; [conditions] how many drives met the conditions for it to run. Regulators expect
     * the ratio to stay above roughly 0.1 to 0.336 depending on the monitor.
     */
    data class Ipt(val name: String, val completed: Int, val conditions: Int) {
        val ratio: Double get() = if (conditions == 0) 0.0 else completed.toDouble() / conditions
    }

    /** In-use performance tracking (09 08): counters come in completed/conditions pairs after the two general counters. */
    fun decodeIpt(bytes: List<Int>): Pair<Map<String, Int>, List<Ipt>> {
        val words = bytes.chunked(2).filter { it.size == 2 }.map { it[0] * 256 + it[1] }
        if (words.size < 2) return emptyMap<String, Int>() to emptyList()
        val general = mapOf(IPT_SPARK[0] to words[0], IPT_SPARK[1] to words[1])
        val pairs = mutableListOf<Ipt>()
        var i = 2
        while (i + 1 < words.size && i + 1 < IPT_SPARK.size) {
            pairs += Ipt(IPT_SPARK[i].removeSuffix(" completed"), words[i], words[i + 1])
            i += 2
        }
        return general to pairs
    }

    /** Calibration verification numbers (09 06): 4 bytes each. */
    fun decodeCvn(bytes: List<Int>): List<String> =
        bytes.chunked(4).filter { it.size == 4 }.map { c -> c.joinToString("") { "%02X".format(it) } }
}
