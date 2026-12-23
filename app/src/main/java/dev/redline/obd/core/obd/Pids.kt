package dev.redline.obd.core.obd

/**
 * Physical quantity of a value. Values are always stored in the canonical (metric) unit noted next
 * to each entry; UnitFormatter converts to the user's units only for display, so logs, alerts and
 * exports never have to care about unit settings.
 */
enum class Quantity {
    NONE,        // unitless / custom label
    PERCENT,     // %
    TEMPERATURE, // °C
    SPEED,       // km/h
    PRESSURE,    // kPa
    RPM,         // rpm
    VOLTAGE,     // V
    ANGLE,       // °
    AIRFLOW,     // g/s
    TIME,        // s
    MINUTES,     // min
    DISTANCE,    // km
    FUEL_RATE,   // L/h
    CURRENT,     // mA
    TORQUE,      // N·m
    LAMBDA,      // λ
    AFR,         // :1
    ECONOMY,     // L/100 km
    VOLUME,      // L
    COUNT,
    ALTITUDE,    // m
    ACCEL,       // g
    POWER,       // kW
}

/**
 * Anything that can sit on a gauge: a standard PID, a calculated value, an adapter reading,
 * a phone sensor, a trip figure or a user-defined PID.
 *
 * [key] is the stable id used everywhere (dashboards, alerts, recordings, broadcasts), so never
 * change an existing key: saved layouts and logs refer to it. Conventions:
 * "01.0C" standard Mode 01 PIDs, "calc.*" calculated, "trip.*" trip computer, "gps.*"/"accel.*"
 * phone sensors, "adapter.*" adapter readings, "j1939.*" truck values, "can.*" DBC signals,
 * "custom.*" user PIDs.
 *
 * [min]/[max] are the default gauge range in canonical units, [pids] the Mode 01 PIDs needed to
 * compute it, and [slow] marks values that change slowly enough to poll less often.
 */
data class Metric(
    val key: String,
    val name: String,
    val short: String,
    val quantity: Quantity,
    val min: Double,
    val max: Double,
    val decimals: Int = 0,
    val pids: Set<Int> = emptySet(),
    val unitLabel: String? = null,
    val slow: Boolean = false,
    val category: String = "Engine",
)

/**
 * A standard SAE J1979 Mode 01 PID: how to decode its data bytes into a value in canonical units.
 * [decode] receives only the data bytes (A, B, C... in the standard's notation), never the
 * service or PID bytes.
 */
class PidDef(
    val pid: Int,
    val name: String,
    val short: String,
    val quantity: Quantity,
    val min: Double,
    val max: Double,
    val decimals: Int,
    val slow: Boolean = false,
    val category: String = "Engine",
    val decode: (IntArray) -> Double,
) {
    val key = "01.%02X".format(pid)
    fun metric() = Metric(key, name, short, quantity, min, max, decimals, setOf(pid), slow = slow, category = category)
}

/**
 * The table of standard Mode 01 PIDs Redline knows how to decode.
 *
 * To add a PID:
 *  1. Add its data length to [LENGTHS] (required so multi-PID replies can be split; a PID with
 *     an unknown length is always requested on its own).
 *  2. Add a [PidDef] to [ALL] with its formula from SAE J1979 / ISO 15031-5.
 *  3. Add a case to ParserTest if the formula is anything more than a simple scale and offset.
 * The wiki's sensor reference page is generated from this file (tools/gen_sensor_reference.py).
 */
object Pids {
    // Helpers named after the standard's byte letters: A = first data byte, AB = A*256+B, CD = C*256+D.
    private fun a(d: IntArray) = d[0].toDouble()
    private fun ab(d: IntArray) = (d[0] * 256 + d[1]).toDouble()
    private fun cd(d: IntArray) = (d[2] * 256 + d[3]).toDouble()

    /**
     * Data byte counts for SAE J1979 Mode 01 PIDs. A multi-PID reply is one long byte string
     * (41 0C 1A F8 0D 32 ...), so without these lengths we couldn't tell where one PID ends.
     */
    private val LENGTHS: Map<Int, Int> = buildMap {
        put(0x00, 4); put(0x01, 4); put(0x02, 2); put(0x03, 2)
        for (p in 0x04..0x11) put(p, 1)
        put(0x0C, 2); put(0x10, 2)
        put(0x12, 1); put(0x13, 1)
        for (p in 0x14..0x1B) put(p, 2)
        put(0x1C, 1); put(0x1D, 1); put(0x1E, 1); put(0x1F, 2); put(0x20, 4)
        put(0x21, 2); put(0x22, 2); put(0x23, 2)
        for (p in 0x24..0x2B) put(p, 4)
        for (p in 0x2C..0x30) put(p, 1)
        put(0x31, 2); put(0x32, 2); put(0x33, 1)
        for (p in 0x34..0x3B) put(p, 4)
        for (p in 0x3C..0x3F) put(p, 2)
        put(0x40, 4); put(0x41, 4); put(0x42, 2); put(0x43, 2); put(0x44, 2)
        for (p in 0x45..0x4C) put(p, 1)
        put(0x4D, 2); put(0x4E, 2); put(0x4F, 4); put(0x50, 4); put(0x51, 1); put(0x52, 1)
        put(0x53, 2); put(0x54, 2)
        for (p in 0x55..0x58) put(p, 2)
        put(0x59, 2); put(0x5A, 1); put(0x5B, 1); put(0x5C, 1); put(0x5D, 2); put(0x5E, 2); put(0x5F, 1)
        put(0x60, 4); put(0x61, 1); put(0x62, 1); put(0x63, 2); put(0x64, 5); put(0x65, 2); put(0x66, 5)
        put(0x67, 3); put(0x68, 7); put(0x6F, 3); put(0x70, 9); put(0x78, 9); put(0x79, 9); put(0x7C, 9)
        put(0x80, 4); put(0x84, 1); put(0x8D, 1); put(0x8E, 1); put(0x9D, 4); put(0xA0, 4); put(0xA2, 2); put(0xA4, 4); put(0xA6, 4); put(0xC0, 4)
    }

    /** Number of data bytes PID [pid] returns, or null if we don't know it. */
    fun dataLength(pid: Int): Int? = LENGTHS[pid]

    /** Decoders. Ranges are typical gauge ranges, not the PID's full encodable range. */
    val ALL: List<PidDef> = buildList {
        add(PidDef(0x04, "Calculated engine load", "Load", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        add(PidDef(0x05, "Coolant temperature", "Coolant", Quantity.TEMPERATURE, 40.0, 130.0, 0, slow = true, category = "Temperatures") { a(it) - 40 })
        add(PidDef(0x06, "Short term fuel trim · bank 1", "STFT B1", Quantity.PERCENT, -25.0, 25.0, 1, category = "Fuel") { (a(it) - 128) * 100 / 128 })
        add(PidDef(0x07, "Long term fuel trim · bank 1", "LTFT B1", Quantity.PERCENT, -25.0, 25.0, 1, slow = true, category = "Fuel") { (a(it) - 128) * 100 / 128 })
        add(PidDef(0x08, "Short term fuel trim · bank 2", "STFT B2", Quantity.PERCENT, -25.0, 25.0, 1, category = "Fuel") { (a(it) - 128) * 100 / 128 })
        add(PidDef(0x09, "Long term fuel trim · bank 2", "LTFT B2", Quantity.PERCENT, -25.0, 25.0, 1, slow = true, category = "Fuel") { (a(it) - 128) * 100 / 128 })
        add(PidDef(0x0A, "Fuel pressure", "Fuel press", Quantity.PRESSURE, 0.0, 765.0, 0, category = "Fuel") { a(it) * 3 })
        add(PidDef(0x0B, "Intake manifold pressure", "MAP", Quantity.PRESSURE, 0.0, 255.0, 0) { a(it) })
        add(PidDef(0x0C, "Engine speed", "RPM", Quantity.RPM, 0.0, 8000.0, 0) { ab(it) / 4 })
        add(PidDef(0x0D, "Vehicle speed", "Speed", Quantity.SPEED, 0.0, 240.0, 0) { a(it) })
        add(PidDef(0x0E, "Timing advance", "Timing", Quantity.ANGLE, -20.0, 50.0, 1) { a(it) / 2 - 64 })
        add(PidDef(0x0F, "Intake air temperature", "IAT", Quantity.TEMPERATURE, -40.0, 100.0, 0, slow = true, category = "Temperatures") { a(it) - 40 })
        add(PidDef(0x10, "Mass air flow", "MAF", Quantity.AIRFLOW, 0.0, 300.0, 1) { ab(it) / 100 })
        add(PidDef(0x11, "Throttle position", "Throttle", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        val o2 = listOf("B1S1", "B1S2", "B1S3", "B1S4", "B2S1", "B2S2", "B2S3", "B2S4")
        for ((i, s) in o2.withIndex()) {
            add(PidDef(0x14 + i, "O2 sensor voltage · $s", "O2 $s", Quantity.VOLTAGE, 0.0, 1.275, 3, category = "Oxygen sensors") { a(it) / 200 })
        }
        add(PidDef(0x1F, "Run time since start", "Run time", Quantity.TIME, 0.0, 7200.0, 0, slow = true, category = "Status") { ab(it) })
        add(PidDef(0x21, "Distance with check engine light on", "MIL dist", Quantity.DISTANCE, 0.0, 65535.0, 0, slow = true, category = "Status") { ab(it) })
        add(PidDef(0x22, "Fuel rail pressure (relative)", "Rail rel", Quantity.PRESSURE, 0.0, 5177.0, 0, category = "Fuel") { ab(it) * 0.079 })
        add(PidDef(0x23, "Fuel rail pressure", "Rail", Quantity.PRESSURE, 0.0, 30000.0, 0, category = "Fuel") { ab(it) * 10 })
        for ((i, s) in o2.withIndex()) {
            add(PidDef(0x24 + i, "Wideband O2 lambda · $s", "λ $s", Quantity.LAMBDA, 0.5, 1.5, 3, category = "Oxygen sensors") { ab(it) * 2 / 65536 })
        }
        add(PidDef(0x2C, "Commanded EGR", "EGR cmd", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        add(PidDef(0x2D, "EGR error", "EGR err", Quantity.PERCENT, -100.0, 100.0, 0) { (a(it) - 128) * 100 / 128 })
        add(PidDef(0x2E, "Commanded evaporative purge", "Purge", Quantity.PERCENT, 0.0, 100.0, 0, slow = true) { a(it) * 100 / 255 })
        add(PidDef(0x2F, "Fuel tank level", "Fuel", Quantity.PERCENT, 0.0, 100.0, 0, slow = true, category = "Fuel") { a(it) * 100 / 255 })
        add(PidDef(0x30, "Warm-ups since codes cleared", "Warm-ups", Quantity.COUNT, 0.0, 255.0, 0, slow = true, category = "Status") { a(it) })
        add(PidDef(0x31, "Distance since codes cleared", "Clr dist", Quantity.DISTANCE, 0.0, 65535.0, 0, slow = true, category = "Status") { ab(it) })
        add(PidDef(0x33, "Barometric pressure", "Baro", Quantity.PRESSURE, 70.0, 110.0, 0, slow = true) { a(it) })
        for ((i, s) in o2.withIndex()) {
            add(PidDef(0x34 + i, "Wideband O2 current · $s", "O2 mA $s", Quantity.CURRENT, -128.0, 128.0, 2, category = "Oxygen sensors") { cd(it) / 256 - 128 })
        }
        val cat = listOf(0x3C to "B1S1", 0x3D to "B2S1", 0x3E to "B1S2", 0x3F to "B2S2")
        for ((p, s) in cat) add(PidDef(p, "Catalyst temperature · $s", "Cat $s", Quantity.TEMPERATURE, 0.0, 1000.0, 0, slow = true, category = "Temperatures") { ab(it) / 10 - 40 })
        add(PidDef(0x42, "Control module voltage", "ECU volt", Quantity.VOLTAGE, 8.0, 16.0, 2, slow = true, category = "Status") { ab(it) / 1000 })
        add(PidDef(0x43, "Absolute load", "Abs load", Quantity.PERCENT, 0.0, 200.0, 0) { ab(it) * 100 / 255 })
        add(PidDef(0x44, "Commanded lambda", "λ cmd", Quantity.LAMBDA, 0.6, 1.3, 3, category = "Fuel") { ab(it) * 2 / 65536 })
        add(PidDef(0x45, "Relative throttle position", "Rel thr", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        add(PidDef(0x46, "Ambient air temperature", "Ambient", Quantity.TEMPERATURE, -40.0, 60.0, 0, slow = true, category = "Temperatures") { a(it) - 40 })
        add(PidDef(0x47, "Absolute throttle position B", "Thr B", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        add(PidDef(0x48, "Absolute throttle position C", "Thr C", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        add(PidDef(0x49, "Accelerator pedal position D", "Pedal D", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        add(PidDef(0x4A, "Accelerator pedal position E", "Pedal E", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        add(PidDef(0x4B, "Accelerator pedal position F", "Pedal F", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        add(PidDef(0x4C, "Commanded throttle actuator", "Thr cmd", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        add(PidDef(0x4D, "Time run with check engine light on", "MIL time", Quantity.MINUTES, 0.0, 65535.0, 0, slow = true, category = "Status") { ab(it) })
        add(PidDef(0x4E, "Time since codes cleared", "Clr time", Quantity.MINUTES, 0.0, 65535.0, 0, slow = true, category = "Status") { ab(it) })
        add(PidDef(0x52, "Ethanol content", "Ethanol", Quantity.PERCENT, 0.0, 100.0, 0, slow = true, category = "Fuel") { a(it) * 100 / 255 })
        add(PidDef(0x59, "Fuel rail absolute pressure", "Rail abs", Quantity.PRESSURE, 0.0, 30000.0, 0, category = "Fuel") { ab(it) * 10 })
        add(PidDef(0x5A, "Relative accelerator pedal", "Pedal", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        add(PidDef(0x5B, "Hybrid battery remaining", "HV batt", Quantity.PERCENT, 0.0, 100.0, 0, slow = true, category = "Status") { a(it) * 100 / 255 })
        add(PidDef(0x5C, "Engine oil temperature", "Oil temp", Quantity.TEMPERATURE, 40.0, 150.0, 0, slow = true, category = "Temperatures") { a(it) - 40 })
        add(PidDef(0x5D, "Fuel injection timing", "Inj timing", Quantity.ANGLE, -210.0, 302.0, 1, category = "Fuel") { ab(it) / 128 - 210 })
        add(PidDef(0x5E, "Engine fuel rate", "Fuel rate", Quantity.FUEL_RATE, 0.0, 40.0, 2, category = "Fuel") { ab(it) / 20 })
        add(PidDef(0x61, "Driver demand torque", "Demand Tq", Quantity.PERCENT, -125.0, 130.0, 0) { a(it) - 125 })
        add(PidDef(0x62, "Actual engine torque", "Actual Tq", Quantity.PERCENT, -125.0, 130.0, 0) { a(it) - 125 })
        add(PidDef(0x63, "Engine reference torque", "Ref Tq", Quantity.TORQUE, 0.0, 1000.0, 0, slow = true) { ab(it) })
        add(PidDef(0x67, "Coolant temperature · sensor 1", "Coolant 1", Quantity.TEMPERATURE, 40.0, 130.0, 0, slow = true, category = "Temperatures") { it[1] - 40.0 })
        add(PidDef(0x68, "Intake air temperature · sensor 1", "IAT 1", Quantity.TEMPERATURE, -40.0, 100.0, 0, slow = true, category = "Temperatures") { it[1] - 40.0 })
        add(PidDef(0x6F, "Turbo compressor inlet pressure", "Turbo in", Quantity.PRESSURE, 0.0, 255.0, 0, category = "Turbo & diesel") { it[1].toDouble() })
        add(PidDef(0x70, "Actual boost pressure (absolute)", "Boost abs", Quantity.PRESSURE, 0.0, 300.0, 0, category = "Turbo & diesel") { (it[3] * 256 + it[4]) * 0.03125 })
        add(PidDef(0x78, "Exhaust gas temperature · bank 1", "EGT B1", Quantity.TEMPERATURE, 0.0, 1000.0, 0, category = "Turbo & diesel") { (it[1] * 256 + it[2]) / 10.0 - 40 })
        add(PidDef(0x79, "Exhaust gas temperature · bank 2", "EGT B2", Quantity.TEMPERATURE, 0.0, 1000.0, 0, category = "Turbo & diesel") { (it[1] * 256 + it[2]) / 10.0 - 40 })
        add(PidDef(0x7C, "Particulate filter temperature", "DPF temp", Quantity.TEMPERATURE, 0.0, 800.0, 0, category = "Turbo & diesel") { (it[1] * 256 + it[2]) / 10.0 - 40 })
        add(PidDef(0x84, "Manifold surface temperature", "Manifold", Quantity.TEMPERATURE, 0.0, 200.0, 0, slow = true, category = "Temperatures") { a(it) - 40 })
        add(PidDef(0x8D, "Throttle position G", "Thr G", Quantity.PERCENT, 0.0, 100.0, 0) { a(it) * 100 / 255 })
        add(PidDef(0x9D, "Engine fuel rate (mass)", "Fuel g/s", Quantity.AIRFLOW, 0.0, 20.0, 2, category = "Fuel") { ab(it) * 0.02 })
        add(PidDef(0xA2, "Cylinder fuel rate", "Cyl fuel", Quantity.NONE, 0.0, 200.0, 1, category = "Fuel") { ab(it) / 32 })
        add(PidDef(0xA4, "Transmission gear", "Gear", Quantity.COUNT, 0.0, 10.0, 0, category = "Status") { (it[1] shr 4).toDouble() })
        add(PidDef(0x8E, "Engine friction torque", "Friction", Quantity.PERCENT, -125.0, 130.0, 0) { a(it) - 125 })
        add(PidDef(0xA6, "Odometer", "Odometer", Quantity.DISTANCE, 0.0, 999999.0, 1, slow = true, category = "Status") {
            (it[0].toLong() shl 24 or (it[1].toLong() shl 16) or (it[2].toLong() shl 8) or it[3].toLong()) / 10.0
        })
    }

    /** Lookup by PID number, used when decoding replies. */
    val byPid: Map<Int, PidDef> = ALL.associateBy { it.pid }
}

/**
 * Values that aren't a single standard PID: calculated in ObdManager.derive, read from the adapter,
 * measured by the phone (GPS, accelerometer) or decoded from J1939 broadcasts.
 */
object Calculated {
    val BOOST = Metric("calc.boost", "Boost / vacuum", "Boost", Quantity.PRESSURE, -100.0, 200.0, 1, setOf(0x0B), category = "Calculated")
    /**
     * Boost worked out from airflow, RPM, intake temperature and engine size, for turbo cars whose ECU
     * doesn't report manifold pressure (many 1990s cars measure airflow only). Rough: within 10–20%
     * once on boost, and it reads low at idle.
     */
    val BOOST_EST = Metric("calc.boostest", "Boost (estimated from airflow)", "Boost est", Quantity.PRESSURE, -100.0, 200.0, 1, setOf(0x10, 0x0C), category = "Calculated")
    val FUEL_RATE = Metric("calc.fuelrate", "Fuel flow", "Fuel flow", Quantity.FUEL_RATE, 0.0, 40.0, 2, category = "Calculated")
    val ECONOMY = Metric("calc.economy", "Instant fuel economy", "Economy", Quantity.ECONOMY, 0.0, 30.0, 1, category = "Calculated")
    val AFR = Metric("calc.afr", "Commanded air/fuel ratio", "AFR", Quantity.AFR, 9.0, 20.0, 1, setOf(0x44), category = "Calculated")
    val POWER = Metric("calc.power", "Engine power (estimate)", "Power", Quantity.POWER, 0.0, 300.0, 0, setOf(0x10), category = "Calculated")
    val VOLTAGE = Metric("adapter.voltage", "Battery voltage (adapter)", "Battery", Quantity.VOLTAGE, 10.0, 15.5, 1, category = "Status")
    val TRIP_DISTANCE = Metric("trip.distance", "Trip distance", "Trip", Quantity.DISTANCE, 0.0, 500.0, 1, setOf(0x0D), category = "Trip")
    val TRIP_FUEL = Metric("trip.fuel", "Trip fuel used", "Trip fuel", Quantity.VOLUME, 0.0, 60.0, 2, category = "Trip")
    val TRIP_ECONOMY = Metric("trip.economy", "Trip average economy", "Trip avg", Quantity.ECONOMY, 0.0, 30.0, 1, setOf(0x0D), category = "Trip")
    val TRIP_CLIMB = Metric("trip.climb", "Trip climb (total ascent)", "Climb", Quantity.ALTITUDE, 0.0, 2000.0, 0, setOf(0x0D), category = "Trip")
    val TRIP_DESCENT = Metric("trip.descent", "Trip descent (total)", "Descent", Quantity.ALTITUDE, 0.0, 2000.0, 0, setOf(0x0D), category = "Trip")
    val TRIP_TIME = Metric("trip.time", "Trip time", "Trip time", Quantity.TIME, 0.0, 7200.0, 0, category = "Trip")
    val TRIP_AVG_SPEED = Metric("trip.avgspeed", "Trip average speed", "Avg speed", Quantity.SPEED, 0.0, 200.0, 0, setOf(0x0D), category = "Trip")

    val MAF_EST = Metric("calc.maf", "Mass air flow (estimated)", "MAF est", Quantity.AIRFLOW, 0.0, 300.0, 1, setOf(0x0B, 0x0C), category = "Calculated")
    val RANGE = Metric("calc.range", "Range on remaining fuel", "Range", Quantity.DISTANCE, 0.0, 800.0, 0, setOf(0x2F), category = "Calculated")
    val TORQUE_EST = Metric("calc.torque", "Engine torque (from % and reference)", "Torque", Quantity.TORQUE, 0.0, 600.0, 0, setOf(0x62, 0x63), category = "Calculated")
    val GPS_SPEED = Metric("gps.speed", "GPS speed", "GPS speed", Quantity.SPEED, 0.0, 240.0, 0, category = "Phone sensors")
    val GPS_ALT = Metric("gps.alt", "Altitude (GPS)", "Altitude", Quantity.ALTITUDE, 0.0, 3000.0, 0, category = "Phone sensors")
    /** Altitude from the phone's barometer, anchored to GPS altitude so it reads height above sea level. */
    val BARO_ALT = Metric("baro.alt", "Altitude (barometer)", "Baro alt", Quantity.ALTITUDE, 0.0, 3000.0, 0, category = "Phone sensors")
    /** Road grade over the last 80–400 m: + uphill, − downhill. Uses the barometer if the phone has one, else GPS. */
    val GRADE = Metric("calc.grade", "Road grade", "Grade", Quantity.PERCENT, -15.0, 15.0, 1, setOf(0x0D), category = "Phone sensors")
    val SPEED_ERROR = Metric("calc.speederror", "Speedometer error (OBD vs GPS)", "Speedo err", Quantity.PERCENT, -15.0, 15.0, 1, setOf(0x0D), category = "Phone sensors")
    val G_LONG = Metric("accel.long", "Acceleration (longitudinal)", "Accel G", Quantity.ACCEL, -1.2, 1.2, 2, category = "Phone sensors")
    val G_LAT = Metric("accel.lat", "Cornering (lateral)", "Lateral G", Quantity.ACCEL, -1.2, 1.2, 2, category = "Phone sensors")
    val OIL_PRESSURE = Metric("j1939.oilpress", "Engine oil pressure (J1939)", "Oil press", Quantity.PRESSURE, 0.0, 700.0, 0, category = "Heavy duty (J1939)")

    val ALL = listOf(BOOST, BOOST_EST, FUEL_RATE, ECONOMY, AFR, POWER, MAF_EST, RANGE, TORQUE_EST, VOLTAGE, TRIP_DISTANCE, TRIP_FUEL, TRIP_ECONOMY, TRIP_TIME, TRIP_AVG_SPEED,
        TRIP_CLIMB, TRIP_DESCENT, GPS_SPEED, GPS_ALT, BARO_ALT, GRADE, SPEED_ERROR, G_LONG, G_LAT, OIL_PRESSURE)

    /** Values that come from the phone rather than the car. */
    val PHONE = setOf(GPS_SPEED.key, GPS_ALT.key, BARO_ALT.key, G_LONG.key, G_LAT.key)

    /** Calculated values that need a fuel-rate source get it chosen at runtime (PID 5E, else MAF). */
    val NEEDS_FUEL = setOf(FUEL_RATE.key, ECONOMY.key, TRIP_FUEL.key, TRIP_ECONOMY.key)
}
