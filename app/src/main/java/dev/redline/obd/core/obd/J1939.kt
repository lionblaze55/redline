package dev.redline.obd.core.obd

/**
 * SAE J1939 (heavy-duty diesel trucks, buses, equipment). The engine broadcasts its data
 * continuously as Parameter Groups, so instead of asking for PIDs we listen to the bus for a
 * moment and decode whatever arrives. Values land in the same keys as OBD-II PIDs, so every
 * dashboard works unchanged on a truck.
 */
object J1939 {

    /** CAN frame as seen by the adapter: 29-bit ID + up to 8 data bytes. */
    data class Frame(val id: Long, val data: IntArray) {
        val pgn: Int get() {
            val pf = ((id shr 16) and 0xFF).toInt()
            val ps = ((id shr 8) and 0xFF).toInt()
            val dp = ((id shr 24) and 0x03).toInt()
            return (dp shl 16) or (pf shl 8) or (if (pf >= 0xF0) ps else 0)
        }
        val source: Int get() = (id and 0xFF).toInt()
    }

    private fun u8(d: IntArray, i: Int) = if (i < d.size && d[i] != 0xFF) d[i] else null
    private fun u16(d: IntArray, i: Int) = if (i + 1 < d.size && !(d[i] == 0xFF && d[i + 1] == 0xFF)) d[i] or (d[i + 1] shl 8) else null

    /**
     * Decode one frame into metric keys (canonical units). Byte positions below are 0-based;
     * J1939-71 documents them 1-based.
     */
    fun decode(f: Frame): Map<String, Double> {
        val d = f.data
        val out = HashMap<String, Double>()
        when (f.pgn) {
            0xF004 -> { // EEC1
                u16(d, 3)?.let { out["01.0C"] = it * 0.125 }
                u8(d, 2)?.let { out["01.62"] = it - 125.0 }
                u8(d, 1)?.let { out["01.61"] = it - 125.0 }
            }
            0xF003 -> { // EEC2
                u8(d, 1)?.let { out["01.49"] = it * 0.4 }
                u8(d, 2)?.let { out["01.04"] = it.toDouble() }
            }
            0xFEF1 -> u16(d, 1)?.let { out["01.0D"] = it / 256.0 } // CCVS wheel-based speed
            0xFEEE -> { // ET1
                u8(d, 0)?.let { out["01.05"] = it - 40.0 }
                u16(d, 2)?.let { out["01.5C"] = it * 0.03125 - 273 }
            }
            0xFEEF -> u8(d, 3)?.let { out[Calculated.OIL_PRESSURE.key] = it * 4.0 } // EFL/P1
            0xFEF6 -> { // IC1
                u8(d, 1)?.let { out[Calculated.BOOST.key] = it * 2.0 }
                u8(d, 2)?.let { out["01.0F"] = it - 40.0 }
            }
            0xFEF2 -> u16(d, 0)?.let { out["01.5E"] = it * 0.05 } // LFE fuel rate
            0xFEF5 -> { // AMB
                u8(d, 0)?.let { out["01.33"] = it * 0.5 }
                u16(d, 3)?.let { out["01.46"] = it * 0.03125 - 273 }
            }
            0xFEF7 -> u16(d, 6)?.let { out[Calculated.VOLTAGE.key] = it * 0.05 } // VEP1 battery potential
            0xFEFC -> u8(d, 1)?.let { out["01.2F"] = it * 0.4 } // DD fuel level
            0xFEE5 -> d.takeIf { it.size >= 4 }?.let { out["01.1F"] = ((it[0].toLong() or (it[1].toLong() shl 8) or (it[2].toLong() shl 16) or (it[3].toLong() shl 24)) * 0.05 * 3600) } // engine hours
        }
        return out
    }

    /** PIDs we can present as "supported" on a J1939 vehicle (they map onto the PGNs above). */
    val PSEUDO_PIDS = setOf(0x0C, 0x62, 0x61, 0x49, 0x04, 0x0D, 0x05, 0x5C, 0x0F, 0x5E, 0x33, 0x46, 0x2F, 0x1F)

    /** DM1 active diagnostic trouble codes: lamp bytes then 4-byte SPN/FMI/OC records. */
    fun decodeDm1(d: IntArray): List<Dtc> {
        val out = mutableListOf<Dtc>()
        var i = 2
        while (i + 3 < d.size) {
            val spn = d[i] or (d[i + 1] shl 8) or ((d[i + 2] shr 5) shl 16)
            val fmi = d[i + 2] and 0x1F
            i += 4
            if (spn == 0 || spn == 0x7FFFF) continue
            out += Dtc("SPN $spn FMI $fmi", DtcKind.STORED, "J1939")
        }
        return out
    }

    /** What a truck's fault code means, or null if [code] isn't one. */
    fun describe(code: String): String? {
        val m = Regex("SPN (\\d+) FMI (\\d+)").find(code) ?: return null
        val spn = m.groupValues[1].toInt(); val fmi = m.groupValues[2].toInt()
        return "${SPN[spn] ?: "Parameter $spn"}: ${FMI[fmi] ?: "failure mode $fmi"}"
    }

    private val SPN = mapOf(
        84 to "Wheel-based vehicle speed", 91 to "Accelerator pedal position", 94 to "Fuel delivery pressure",
        97 to "Water in fuel indicator", 98 to "Engine oil level", 100 to "Engine oil pressure", 102 to "Boost pressure",
        105 to "Intake manifold temperature", 108 to "Barometric pressure", 110 to "Engine coolant temperature",
        111 to "Coolant level", 157 to "Fuel rail pressure", 158 to "Battery potential (switched)", 168 to "Battery potential",
        171 to "Ambient air temperature", 174 to "Fuel temperature", 175 to "Engine oil temperature", 190 to "Engine speed",
        651 to "Injector cylinder 1", 652 to "Injector cylinder 2", 653 to "Injector cylinder 3", 654 to "Injector cylinder 4",
        655 to "Injector cylinder 5", 656 to "Injector cylinder 6", 1569 to "Engine protection torque derate",
        3216 to "Aftertreatment intake NOx", 3226 to "Aftertreatment outlet NOx", 3251 to "DPF differential pressure",
        3364 to "DEF quality", 3719 to "DPF soot load", 4364 to "SCR conversion efficiency", 5246 to "Aftertreatment SCR operator inducement",
    )

    private val FMI = mapOf(
        0 to "above normal (most severe)", 1 to "below normal (most severe)", 2 to "erratic or incorrect data",
        3 to "voltage above normal / shorted high", 4 to "voltage below normal / shorted low", 5 to "current below normal / open circuit",
        6 to "current above normal / grounded", 7 to "mechanical system not responding", 8 to "abnormal frequency or pulse width",
        9 to "abnormal update rate", 10 to "abnormal rate of change", 11 to "root cause unknown", 12 to "bad device or component",
        13 to "out of calibration", 14 to "special instructions", 15 to "above normal (least severe)", 16 to "above normal (moderately severe)",
        17 to "below normal (least severe)", 18 to "below normal (moderately severe)", 19 to "received network data in error",
        20 to "data drifted high", 21 to "data drifted low", 31 to "condition exists",
    )

    /** Parse an ATMA line with headers on: "18FEEE00 7B 8C ..." or "18FEEE007B8C...". */
    fun parseLine(line: String): Frame? {
        val c = line.replace(" ", "").uppercase()
        if (c.length < 10 || !c.all { it in '0'..'9' || it in 'A'..'F' }) return null
        val id = c.substring(0, 8).toLongOrNull(16) ?: return null
        val body = c.substring(8)
        if (body.length % 2 != 0) return null
        return Frame(id, IntArray(body.length / 2) { body.substring(it * 2, it * 2 + 2).toInt(16) })
    }
}
