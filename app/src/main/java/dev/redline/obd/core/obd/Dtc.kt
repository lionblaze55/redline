package dev.redline.obd.core.obd

/**
 * How a code was found.
 *  - STORED (Mode 03, or UDS status "confirmed"): turned the check engine light on, or would have.
 *  - PENDING (Mode 07, or UDS "pending"): seen once; becomes stored if it happens again on the next drive.
 *  - PERMANENT (Mode 0A): can't be cleared with a scan tool; the ECU removes it after the monitor
 *    passes again. Exists so clearing codes right before an inspection doesn't hide a fault.
 *  - HISTORY (UDS modules only): was present at some point but isn't confirmed or pending now.
 */
enum class DtcKind(val label: String) { STORED("Stored"), PENDING("Pending"), PERMANENT("Permanent"), HISTORY("History") }

/**
 * One diagnostic trouble code. [code] is "P0301" for OBD-II codes, "C0035-11" for UDS codes from
 * the module scan (base code plus failure-type byte) or "SPN 110 FMI 0" for J1939. [ecu] is the
 * address of the module that reported it.
 */
data class Dtc(val code: String, val kind: DtcKind, val ecu: String) {
    val description: String get() = describe(code)
    val system: String get() = when (code.firstOrNull()) {
        'P' -> "Powertrain"; 'C' -> "Chassis"; 'B' -> "Body"; 'U' -> "Network"; else -> ""
    }
    /**
     * P1xxx, P3xxx (and B/C/U 1xxx/3xxx) codes are defined by the car maker, so generic descriptions can't be
     * precise.
     */
    val manufacturerSpecific: Boolean get() = code.length == 5 && (code[1] == '1' || code[1] == '3')

    companion object {
        /**
         * Two raw bytes to a code. The top two bits of [a] pick the letter (P, C, B, U), the next two the
         * first digit (0-3), and the remaining 12 bits are the last three hex digits.
         * Example: 01 33 -> P0133.
         */
        fun format(a: Int, b: Int): String {
            val letter = "PCBU"[(a shr 6) and 0x03]
            val d1 = (a shr 4) and 0x03
            return "%c%d%X%02X".format(letter, d1, a and 0x0F, b)
        }

        /**
         * Plain-English description: the specific text if we have it, otherwise a description of the
         * code's area (e.g. "ignition system or misfire" for P03xx).
         */
        fun describe(code: String): String {
            if (code.startsWith("SPN")) return J1939.describe(code) ?: "J1939 fault"
            // UDS codes carry a failure-type byte: "C0035-11" -> base code + failure type
            if (code.length == 8 && code[5] == '-') {
                return describe(code.substring(0, 5)) + " · " + failureType(code.substring(6).toIntOrNull(16) ?: -1)
            }
            DESCRIPTIONS[code]?.let { return it }
            if (code.length != 5) return "Unknown code"
            if (code[0] == 'P' && code[1] == '1') return "Manufacturer-specific powertrain code (${area(code)})"
            if (code[0] == 'P') return "Generic powertrain code (${area(code)})"
            return when (code[0]) {
                'C' -> "Chassis system code"
                'B' -> "Body system code"
                'U' -> "Network communication code"
                else -> "Unknown code"
            }
        }

        /** ISO 14229 failure type byte (the "-XX" part of UDS codes), common values only. */
        fun failureType(ftb: Int): String = when (ftb) {
            0x00 -> "no subtype"; 0x01 -> "general electrical failure"; 0x02 -> "general signal failure"
            0x04 -> "system internal failure"; 0x08 -> "bus signal / message failure"; 0x11 -> "circuit short to ground"
            0x12 -> "circuit short to battery"; 0x13 -> "circuit open"; 0x14 -> "short to ground or open"
            0x15 -> "short to battery or open"; 0x16 -> "circuit voltage below threshold"; 0x17 -> "circuit voltage above threshold"
            0x1C -> "voltage out of range"; 0x1F -> "circuit intermittent"; 0x21 -> "signal amplitude < minimum"
            0x22 -> "signal amplitude > maximum"; 0x23 -> "signal stuck low"; 0x24 -> "signal stuck high"
            0x26 -> "signal rate of change below threshold"; 0x29 -> "signal invalid"; 0x2F -> "signal erratic"
            0x31 -> "no signal"; 0x38 -> "signal frequency incorrect"; 0x41 -> "general checksum failure"
            0x42 -> "general memory failure"; 0x47 -> "watchdog / safety failure"; 0x49 -> "internal electronic failure"
            0x4B -> "over temperature"; 0x54 -> "missing calibration"; 0x55 -> "not configured"
            0x62 -> "signal compare failure"; 0x64 -> "signal plausibility failure"; 0x71 -> "actuator stuck"
            0x72 -> "actuator stuck open"; 0x73 -> "actuator stuck closed"; 0x77 -> "commanded position not reachable"
            0x7B -> "low fluid level"; 0x81 -> "invalid serial data received"; 0x82 -> "alive/sequence counter incorrect"
            0x83 -> "value of signal protection incorrect"; 0x86 -> "signal invalid"; 0x87 -> "missing message"
            0x88 -> "bus off"; 0x92 -> "performance or incorrect operation"; 0x96 -> "component internal failure"
            0x98 -> "component or system over temperature"
            else -> if (ftb >= 0) "failure type %02X".format(ftb) else ""
        }

        /** SAE J2012 groups generic powertrain codes by their third character. */
        private fun area(code: String) = when (code[2]) {
            '0' -> "fuel, air or emission controls"
            '1', '2' -> "fuel and air metering"
            '3' -> "ignition system or misfire"
            '4' -> "auxiliary emission controls"
            '5' -> "speed, idle control or auxiliary inputs"
            '6' -> "computer or output circuits"
            '7', '8', '9' -> "transmission"
            'A', 'B', 'C' -> "hybrid propulsion"
            else -> "powertrain"
        }

        /**
         * Descriptions for the most common generic codes, written in plain language. It deliberately
         * doesn't try to cover every code; [describe] falls back to the code's area for the rest.
         * Contributions welcome, but please only add generic (P0/P2/U0) codes whose meaning is the same
         * on every make.
         */
        private val DESCRIPTIONS: Map<String, String> = mapOf(
            "P0010" to "Camshaft position actuator circuit (bank 1)",
            "P0011" to "Camshaft timing over-advanced or system performance (bank 1)",
            "P0012" to "Camshaft timing over-retarded (bank 1)",
            "P0013" to "Exhaust camshaft position actuator circuit (bank 1)",
            "P0014" to "Exhaust camshaft timing over-advanced (bank 1)",
            "P0016" to "Crankshaft/camshaft position correlation (bank 1 sensor A)",
            "P0017" to "Crankshaft/camshaft position correlation (bank 1 sensor B)",
            "P0018" to "Crankshaft/camshaft position correlation (bank 2 sensor A)",
            "P0020" to "Camshaft position actuator circuit (bank 2)",
            "P0021" to "Camshaft timing over-advanced or system performance (bank 2)",
            "P0030" to "O2 sensor heater control circuit (bank 1 sensor 1)",
            "P0031" to "O2 sensor heater circuit low (bank 1 sensor 1)",
            "P0032" to "O2 sensor heater circuit high (bank 1 sensor 1)",
            "P0036" to "O2 sensor heater control circuit (bank 1 sensor 2)",
            "P0037" to "O2 sensor heater circuit low (bank 1 sensor 2)",
            "P0038" to "O2 sensor heater circuit high (bank 1 sensor 2)",
            "P0040" to "O2 sensor signals swapped bank 1 sensor 1 / bank 2 sensor 1",
            "P0050" to "O2 sensor heater control circuit (bank 2 sensor 1)",
            "P0068" to "MAP/MAF – throttle position correlation",
            "P0087" to "Fuel rail/system pressure too low",
            "P0088" to "Fuel rail/system pressure too high",
            "P0089" to "Fuel pressure regulator performance",
            "P0100" to "Mass air flow circuit malfunction",
            "P0101" to "Mass air flow circuit range/performance",
            "P0102" to "Mass air flow circuit low input",
            "P0103" to "Mass air flow circuit high input",
            "P0104" to "Mass air flow circuit intermittent",
            "P0105" to "Manifold absolute pressure circuit malfunction",
            "P0106" to "Manifold absolute pressure range/performance",
            "P0107" to "Manifold absolute pressure circuit low input",
            "P0108" to "Manifold absolute pressure circuit high input",
            "P0110" to "Intake air temperature circuit malfunction",
            "P0111" to "Intake air temperature circuit range/performance",
            "P0112" to "Intake air temperature circuit low input",
            "P0113" to "Intake air temperature circuit high input",
            "P0115" to "Engine coolant temperature circuit malfunction",
            "P0116" to "Engine coolant temperature circuit range/performance",
            "P0117" to "Engine coolant temperature circuit low input",
            "P0118" to "Engine coolant temperature circuit high input",
            "P0120" to "Throttle position sensor A circuit malfunction",
            "P0121" to "Throttle position sensor A range/performance",
            "P0122" to "Throttle position sensor A circuit low input",
            "P0123" to "Throttle position sensor A circuit high input",
            "P0125" to "Insufficient coolant temperature for closed loop fuel control",
            "P0128" to "Coolant thermostat (coolant temperature below regulating temperature)",
            "P0130" to "O2 sensor circuit malfunction (bank 1 sensor 1)",
            "P0131" to "O2 sensor circuit low voltage (bank 1 sensor 1)",
            "P0132" to "O2 sensor circuit high voltage (bank 1 sensor 1)",
            "P0133" to "O2 sensor circuit slow response (bank 1 sensor 1)",
            "P0134" to "O2 sensor circuit no activity detected (bank 1 sensor 1)",
            "P0135" to "O2 sensor heater circuit malfunction (bank 1 sensor 1)",
            "P0136" to "O2 sensor circuit malfunction (bank 1 sensor 2)",
            "P0137" to "O2 sensor circuit low voltage (bank 1 sensor 2)",
            "P0138" to "O2 sensor circuit high voltage (bank 1 sensor 2)",
            "P0139" to "O2 sensor circuit slow response (bank 1 sensor 2)",
            "P0140" to "O2 sensor circuit no activity detected (bank 1 sensor 2)",
            "P0141" to "O2 sensor heater circuit malfunction (bank 1 sensor 2)",
            "P0150" to "O2 sensor circuit malfunction (bank 2 sensor 1)",
            "P0151" to "O2 sensor circuit low voltage (bank 2 sensor 1)",
            "P0152" to "O2 sensor circuit high voltage (bank 2 sensor 1)",
            "P0153" to "O2 sensor circuit slow response (bank 2 sensor 1)",
            "P0155" to "O2 sensor heater circuit malfunction (bank 2 sensor 1)",
            "P0156" to "O2 sensor circuit malfunction (bank 2 sensor 2)",
            "P0161" to "O2 sensor heater circuit malfunction (bank 2 sensor 2)",
            "P0170" to "Fuel trim malfunction (bank 1)",
            "P0171" to "System too lean (bank 1)",
            "P0172" to "System too rich (bank 1)",
            "P0173" to "Fuel trim malfunction (bank 2)",
            "P0174" to "System too lean (bank 2)",
            "P0175" to "System too rich (bank 2)",
            "P0190" to "Fuel rail pressure sensor circuit malfunction",
            "P0191" to "Fuel rail pressure sensor range/performance",
            "P0192" to "Fuel rail pressure sensor circuit low input",
            "P0193" to "Fuel rail pressure sensor circuit high input",
            "P0200" to "Injector circuit malfunction",
            "P0201" to "Injector circuit malfunction – cylinder 1",
            "P0202" to "Injector circuit malfunction – cylinder 2",
            "P0203" to "Injector circuit malfunction – cylinder 3",
            "P0204" to "Injector circuit malfunction – cylinder 4",
            "P0205" to "Injector circuit malfunction – cylinder 5",
            "P0206" to "Injector circuit malfunction – cylinder 6",
            "P0217" to "Engine overheat condition",
            "P0218" to "Transmission over temperature condition",
            "P0219" to "Engine overspeed condition",
            "P0220" to "Throttle position sensor B circuit malfunction",
            "P0221" to "Throttle position sensor B range/performance",
            "P0222" to "Throttle position sensor B circuit low input",
            "P0223" to "Throttle position sensor B circuit high input",
            "P0230" to "Fuel pump primary circuit malfunction",
            "P0234" to "Turbo/supercharger overboost condition",
            "P0235" to "Turbo/supercharger boost sensor A circuit",
            "P0236" to "Turbo/supercharger boost sensor A range/performance",
            "P0237" to "Turbo/supercharger boost sensor A circuit low",
            "P0238" to "Turbo/supercharger boost sensor A circuit high",
            "P0243" to "Turbo/supercharger wastegate solenoid A malfunction",
            "P0245" to "Turbo/supercharger wastegate solenoid A low",
            "P0246" to "Turbo/supercharger wastegate solenoid A high",
            "P0299" to "Turbo/supercharger underboost condition",
            "P0300" to "Random/multiple cylinder misfire detected",
            "P0301" to "Cylinder 1 misfire detected",
            "P0302" to "Cylinder 2 misfire detected",
            "P0303" to "Cylinder 3 misfire detected",
            "P0304" to "Cylinder 4 misfire detected",
            "P0305" to "Cylinder 5 misfire detected",
            "P0306" to "Cylinder 6 misfire detected",
            "P0307" to "Cylinder 7 misfire detected",
            "P0308" to "Cylinder 8 misfire detected",
            "P0313" to "Misfire detected with low fuel",
            "P0316" to "Misfire detected on startup (first 1000 revolutions)",
            "P0320" to "Ignition/distributor engine speed input circuit",
            "P0325" to "Knock sensor 1 circuit malfunction (bank 1)",
            "P0326" to "Knock sensor 1 circuit range/performance (bank 1)",
            "P0327" to "Knock sensor 1 circuit low input (bank 1)",
            "P0328" to "Knock sensor 1 circuit high input (bank 1)",
            "P0330" to "Knock sensor 2 circuit malfunction (bank 2)",
            "P0332" to "Knock sensor 2 circuit low input (bank 2)",
            "P0335" to "Crankshaft position sensor A circuit malfunction",
            "P0336" to "Crankshaft position sensor A range/performance",
            "P0337" to "Crankshaft position sensor A circuit low input",
            "P0338" to "Crankshaft position sensor A circuit high input",
            "P0339" to "Crankshaft position sensor A circuit intermittent",
            "P0340" to "Camshaft position sensor A circuit malfunction (bank 1)",
            "P0341" to "Camshaft position sensor A range/performance (bank 1)",
            "P0342" to "Camshaft position sensor A circuit low input (bank 1)",
            "P0343" to "Camshaft position sensor A circuit high input (bank 1)",
            "P0345" to "Camshaft position sensor A circuit malfunction (bank 2)",
            "P0351" to "Ignition coil A primary/secondary circuit malfunction",
            "P0352" to "Ignition coil B primary/secondary circuit malfunction",
            "P0353" to "Ignition coil C primary/secondary circuit malfunction",
            "P0354" to "Ignition coil D primary/secondary circuit malfunction",
            "P0355" to "Ignition coil E primary/secondary circuit malfunction",
            "P0356" to "Ignition coil F primary/secondary circuit malfunction",
            "P0400" to "Exhaust gas recirculation flow malfunction",
            "P0401" to "Exhaust gas recirculation flow insufficient",
            "P0402" to "Exhaust gas recirculation flow excessive",
            "P0403" to "Exhaust gas recirculation circuit malfunction",
            "P0404" to "Exhaust gas recirculation circuit range/performance",
            "P0405" to "EGR sensor A circuit low",
            "P0410" to "Secondary air injection system malfunction",
            "P0411" to "Secondary air injection system incorrect flow",
            "P0420" to "Catalyst system efficiency below threshold (bank 1)",
            "P0421" to "Warm up catalyst efficiency below threshold (bank 1)",
            "P0430" to "Catalyst system efficiency below threshold (bank 2)",
            "P0440" to "Evaporative emission control system malfunction",
            "P0441" to "Evaporative emission control system incorrect purge flow",
            "P0442" to "Evaporative emission control system leak detected (small leak)",
            "P0443" to "Evaporative emission purge control valve circuit",
            "P0446" to "Evaporative emission vent control circuit",
            "P0449" to "Evaporative emission vent valve/solenoid circuit",
            "P0451" to "Evaporative emission pressure sensor range/performance",
            "P0452" to "Evaporative emission pressure sensor low input",
            "P0453" to "Evaporative emission pressure sensor high input",
            "P0455" to "Evaporative emission control system leak detected (large leak)",
            "P0456" to "Evaporative emission control system leak detected (very small leak)",
            "P0457" to "Evaporative emission leak detected (fuel cap loose/off)",
            "P0460" to "Fuel level sensor circuit malfunction",
            "P0461" to "Fuel level sensor circuit range/performance",
            "P0462" to "Fuel level sensor circuit low input",
            "P0463" to "Fuel level sensor circuit high input",
            "P0480" to "Cooling fan 1 control circuit malfunction",
            "P0481" to "Cooling fan 2 control circuit malfunction",
            "P0491" to "Secondary air injection system (bank 1)",
            "P0496" to "Evaporative emission system high purge flow",
            "P0500" to "Vehicle speed sensor malfunction",
            "P0501" to "Vehicle speed sensor range/performance",
            "P0502" to "Vehicle speed sensor circuit low input",
            "P0503" to "Vehicle speed sensor intermittent/erratic/high",
            "P0504" to "Brake switch A/B correlation",
            "P0505" to "Idle control system malfunction",
            "P0506" to "Idle control system RPM lower than expected",
            "P0507" to "Idle control system RPM higher than expected",
            "P0520" to "Engine oil pressure sensor/switch circuit malfunction",
            "P0521" to "Engine oil pressure sensor/switch range/performance",
            "P0522" to "Engine oil pressure sensor/switch low voltage",
            "P0523" to "Engine oil pressure sensor/switch high voltage",
            "P0530" to "A/C refrigerant pressure sensor circuit malfunction",
            "P0560" to "System voltage malfunction",
            "P0562" to "System voltage low",
            "P0563" to "System voltage high",
            "P0571" to "Brake switch A circuit malfunction",
            "P0600" to "Serial communication link malfunction",
            "P0601" to "Internal control module memory checksum error",
            "P0602" to "Control module programming error",
            "P0603" to "Internal control module keep alive memory (KAM) error",
            "P0604" to "Internal control module RAM error",
            "P0605" to "Internal control module ROM error",
            "P0606" to "ECM/PCM processor fault",
            "P0607" to "Control module performance",
            "P0615" to "Starter relay circuit",
            "P0620" to "Generator control circuit malfunction",
            "P0625" to "Generator field terminal circuit low",
            "P0641" to "Sensor reference voltage A circuit open",
            "P0650" to "Malfunction indicator lamp (MIL) control circuit",
            "P0660" to "Intake manifold tuning valve control circuit (bank 1)",
            "P0700" to "Transmission control system malfunction (check transmission codes)",
            "P0705" to "Transmission range sensor circuit malfunction (PRNDL input)",
            "P0710" to "Transmission fluid temperature sensor circuit malfunction",
            "P0711" to "Transmission fluid temperature sensor range/performance",
            "P0715" to "Input/turbine speed sensor circuit malfunction",
            "P0717" to "Input/turbine speed sensor circuit no signal",
            "P0720" to "Output speed sensor circuit malfunction",
            "P0725" to "Engine speed input circuit malfunction",
            "P0730" to "Incorrect gear ratio",
            "P0731" to "Gear 1 incorrect ratio",
            "P0732" to "Gear 2 incorrect ratio",
            "P0733" to "Gear 3 incorrect ratio",
            "P0734" to "Gear 4 incorrect ratio",
            "P0735" to "Gear 5 incorrect ratio",
            "P0740" to "Torque converter clutch circuit malfunction",
            "P0741" to "Torque converter clutch circuit performance or stuck off",
            "P0743" to "Torque converter clutch circuit electrical",
            "P0748" to "Pressure control solenoid A electrical",
            "P0750" to "Shift solenoid A malfunction",
            "P0755" to "Shift solenoid B malfunction",
            "P0760" to "Shift solenoid C malfunction",
            "P0765" to "Shift solenoid D malfunction",
            "P0770" to "Shift solenoid E malfunction",
            "P0780" to "Shift malfunction",
            "P2096" to "Post catalyst fuel trim system too lean (bank 1)",
            "P2097" to "Post catalyst fuel trim system too rich (bank 1)",
            "P2101" to "Throttle actuator control motor circuit range/performance",
            "P2135" to "Throttle/pedal position sensor A/B voltage correlation",
            "P2187" to "System too lean at idle (bank 1)",
            "P2188" to "System too rich at idle (bank 1)",
            "P2195" to "O2 sensor signal stuck lean (bank 1 sensor 1)",
            "P2196" to "O2 sensor signal stuck rich (bank 1 sensor 1)",
            "P2270" to "O2 sensor signal stuck lean (bank 1 sensor 2)",
            "P2271" to "O2 sensor signal stuck rich (bank 1 sensor 2)",
            "P2279" to "Intake air system leak",
            "P2463" to "Diesel particulate filter – soot accumulation",
            "U0001" to "High speed CAN communication bus",
            "U0073" to "Control module communication bus off",
            "U0100" to "Lost communication with ECM/PCM",
            "U0101" to "Lost communication with TCM",
            "U0121" to "Lost communication with ABS control module",
            "U0140" to "Lost communication with body control module",
            "U0155" to "Lost communication with instrument panel cluster",
        )
    }
}

/**
 * Readiness monitors decoded from Mode 01 PID 01, the data emissions inspections check.
 *
 * A monitor is a self-test the ECU runs during normal driving. "Complete" means it has run since
 * codes were last cleared; "incomplete" means it hasn't yet, which is normal right after clearing
 * codes or disconnecting the battery. Spark (petrol) and compression (diesel) engines have
 * different monitor sets, chosen by bit 3 of byte B.
 */
data class Readiness(
    val milOn: Boolean,
    val dtcCount: Int,
    val compressionIgnition: Boolean,
    val monitors: List<Monitor>,
) {
    data class Monitor(val name: String, val supported: Boolean, val complete: Boolean)

    companion object {
        /**
         * Byte A: bit 7 MIL on, bits 0-6 number of stored codes. Byte B: continuous monitors (bits 0-2
         * supported, bits 4-6 incomplete). Bytes C and D: non-continuous monitors (C supported,
         * D incomplete).
         */
        fun decode(d: IntArray): Readiness? {
            if (d.size < 4) return null
            val (a, b, c, e) = d
            val diesel = b and 0x08 != 0
            val mons = mutableListOf<Monitor>()
            val cont = listOf("Misfire", "Fuel system", "Components")
            for (i in 0..2) mons += Monitor(cont[i], b and (1 shl i) != 0, b and (1 shl (i + 4)) == 0)
            val names = if (!diesel) listOf("Catalyst", "Heated catalyst", "Evaporative system", "Secondary air", "A/C refrigerant", "O2 sensor", "O2 sensor heater", "EGR system")
            else listOf("NMHC catalyst", "NOx/SCR", "", "Boost pressure", "", "Exhaust gas sensor", "Particulate filter", "EGR/VVT")
            for (i in 0..7) {
                if (names[i].isEmpty()) continue
                mons += Monitor(names[i], c and (1 shl i) != 0, e and (1 shl i) == 0)
            }
            return Readiness(a and 0x80 != 0, a and 0x7F, diesel, mons)
        }
    }
}
