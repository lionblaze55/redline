package dev.redline.obd.core.data

import dev.redline.obd.core.can.Dbc
import dev.redline.obd.core.obd.Calculated
import dev.redline.obd.core.obd.J1939
import dev.redline.obd.core.obd.Metric
import dev.redline.obd.core.obd.ObdProtocol
import dev.redline.obd.core.obd.Pids
import dev.redline.obd.core.obd.Quantity
import java.util.Locale
import kotlin.math.abs

/** The units offered for pressure. */
enum class PressureUnit(val label: String) { PSI("psi"), KPA("kPa"), BAR("bar") }
/** The units offered for fuel economy. */
enum class EconomyUnit(val label: String) { MPG_US("mpg"), MPG_UK("mpg (UK)"), L_100KM("L/100 km"), KM_L("km/L") }
/** The app's theme. SYSTEM follows the phone. */
enum class ThemeMode { SYSTEM, DARK, LIGHT }
/**
 * Fuel properties used by calculations: [stoich] is the stoichiometric air/fuel ratio (for AFR
 * and airflow-based fuel rate) and [densityGL] the density in g/L (to turn grams of fuel into litres).
 */
enum class FuelType(val label: String, val stoich: Double, val densityGL: Double) {
    GASOLINE("Gasoline", 14.7, 745.0),
    DIESEL("Diesel", 14.5, 832.0),
    E85("E85", 9.8, 785.0),
}

/**
 * Every user setting, persisted in SharedPreferences by Store, one key per field.
 *
 * To add a setting: add the field here with a default, write it in Store.update and read it in
 * Store.loadSettings (with this class's default as the fallback). Users upgrading from an older
 * version simply get the default, and keep all their other settings.
 *
 * Defaults lean towards the US audience most OBD apps target (imperial units, psi, mpg); the user
 * changes them in Settings › Units.
 */
data class AppSettings(
    val imperial: Boolean = true,
    val pressureUnit: PressureUnit = PressureUnit.PSI,
    val economyUnit: EconomyUnit = EconomyUnit.MPG_US,
    val theme: ThemeMode = ThemeMode.DARK,
    // adapter
    val protocol: ObdProtocol = ObdProtocol.AUTO,
    // ELM ATAT level: 0 off, 1 normal, 2 aggressive. Turn off for clones that drop replies.
    val adaptiveTiming: Int = 1,
    // Allow several PIDs per request on CAN (only used if the car passes the test at connect).
    val multiPid: Boolean = true,
    // Address the engine ECU directly (7E0) instead of broadcasting (7DF) when polling.
    val targetEngine: Boolean = true,
    // Use the ELM response-count suffix so single-PID requests return without waiting for a timeout.
    val fastResponses: Boolean = true,
    // Double every timeout, for slow clones and some K-line cars.
    val slowAdapter: Boolean = false,
    // Extra AT commands sent after reset, separated by ; or new lines (e.g. "ATSH7E0;ATCRA7E8").
    val customInit: String = "",
    // Reconnect automatically when a working link drops (engine cranking, adapter reboot).
    val autoReconnect: Boolean = true,
    // behaviour
    // Connect to [lastTarget] when the app opens.
    val autoConnect: Boolean = false,
    // Switch to full-screen dashboard mode as soon as a connection is up.
    val dashboardOnConnect: Boolean = false,
    val keepScreenOn: Boolean = true,
    val recordSessions: Boolean = true,
    // Mirror dashboard mode horizontally so it reads correctly reflected in the windshield.
    val hudMirror: Boolean = false,
    // The last adapter connected to, as ConnectTarget.encode(). Used by auto-connect and auto-start.
    val lastTarget: String? = null,
    // vehicle
    // Id of the VehicleProfile used for calculations.
    val activeProfile: String = "default",
    // phone sensors
    val gpsLogging: Boolean = true,
    val gSensor: Boolean = true,
    /** How the phone is mounted, for the G-meter: 0 portrait, 1 landscape (top to the left), 2 landscape (top to the right). */
    val phoneMount: Int = 0,
    // alerts
    val alertSounds: Boolean = true,
    val alertVoice: Boolean = true,
    // automation & integrations
    val autoStartDevice: String = "",       // Bluetooth address of the car stereo / hands-free that triggers auto-start
    val autoStartDeviceName: String = "",
    val autoStopOnDisconnect: Boolean = true,
    // Send live values as a broadcast intent for Tasker and similar apps (see Integrations).
    val broadcastValues: Boolean = false,
    // If set, POST live values as JSON to this URL every [uploadIntervalS] seconds.
    val uploadUrl: String = "",
    val uploadIntervalS: Int = 5,
    // Metric keys shown on the home-screen widget (RPM, speed, coolant by default).
    val widgetKeys: List<String> = listOf("01.0C", "01.0D", "01.05"),
    // Live data list: sensors pinned to the top (in the order pinned) and sensors hidden from the list.
    // Hidden sensors aren't polled by the Live data tab; dashboards and the widget are unaffected.
    val pinnedSensors: List<String> = emptyList(),
    val hiddenSensors: Set<String> = emptySet(),
    // Updates: check GitHub for a newer release when the app opens, and whether to pop up about it.
    // "Never show again" on the popup turns updatePopup off; only Settings › Updates turns it back on.
    val checkUpdatesOnLaunch: Boolean = true,
    val updatePopup: Boolean = true,
)

/**
 * Per-car settings for calculations the ECU doesn't report: engine size and volumetric efficiency
 * for speed-density airflow, fuel type for AFR and fuel flow, tank size for range, and weight,
 * drag area (Cd·A) and rolling resistance for the road dyno. Defaults suit a typical mid-size
 * petrol sedan, so most people only need to set engine size and tank size.
 */
data class VehicleProfile(
    val id: String,
    val name: String,
    val fuelType: FuelType = FuelType.GASOLINE,
    val displacementL: Double = 2.0,
    /** Volumetric efficiency for MAP-based airflow on cars without a MAF sensor. ~0.80–0.90 NA, higher with boost already in MAP. */
    val volumetricEfficiency: Double = 0.85,
    val tankL: Double = 60.0,
    val weightKg: Double = 1500.0,
    /** Drag coefficient × frontal area (m²), for the dyno. A typical sedan is 0.6–0.7. */
    val cdA: Double = 0.65,
    /** Tyre rolling resistance coefficient, for the dyno. 0.010-0.015 for car tyres on tarmac. */
    val rollingResistance: Double = 0.015,
    val vin: String = "",
    /**
     * Scales the physics fuel model (FuelModel) to this car. 1.0 is uncalibrated. Set from a
     * normal drive with "Use as baseline" in the drive viewer, so later drives show how far they
     * are from this car's own normal rather than from a generic car.
     */
    val fuelModelFactor: Double = 1.0,
    /** Which drive the calibration came from, shown to the user. Empty when uncalibrated. */
    val fuelBaseline: String = "",
    /** Turbocharged or supercharged. Decides whether boost belongs on the Auto dashboard. */
    val turbo: Boolean = false,
    /** Filled in when the car was chosen in the vehicle picker; 0 / empty for hand-made profiles. */
    val year: Int = 0,
    /** What was picked, for display: "2.3 L 5-cyl turbo · Manual 5-spd". */
    val spec: String = "",
)

/**
 * A threshold that triggers a sound and/or spoken warning. [threshold] is in canonical units
 * (°C, km/h, kPa...), so changing display units never changes when an alert fires.
 * [above] = true fires when the value rises to the threshold, false when it falls to it
 * (e.g. battery voltage below 12 V).
 */
data class AlertRule(
    val id: String,
    val key: String,
    val above: Boolean,
    val threshold: Double,
    val enabled: Boolean = true,
)

/**
 * A user-defined PID. [request] is the hex request without spaces ("221940"), [header] an optional
 * CAN header to send it to ("7E0", "7E1"...), and [equation] a Torque-style formula evaluated by
 * Expression. Values are shown in [unit] as-is; no unit conversion is applied to custom PIDs.
 */
data class CustomPid(
    val id: String,
    val name: String,
    val short: String,
    val request: String,
    val header: String,
    val equation: String,
    val min: Double,
    val max: Double,
    val unit: String,
    val decimals: Int = 1,
) {
    val key get() = "custom.$id"
    /** This PID as a [Metric], which is what gauges and lists work with. */
    fun metric() = Metric(key, name, short.ifBlank { name.take(10) }, Quantity.NONE, min, max, decimals, unitLabel = unit, category = "Custom")
}

/** How a dashboard tile draws its value. */
enum class TileStyle(val label: String) { DIAL("Dial"), BAR("Bar"), DIGITAL("Digital"), GRAPH("Graph") }

/** One gauge on a dashboard page. [wide] tiles span two columns. */
data class Tile(
    val id: String,
    val key: String,
    val style: TileStyle,
    val wide: Boolean = false,
    /** Thresholds in canonical units (°C, km/h, kPa...). The gauge turns amber/red above them. */
    val warn: Double? = null,
    val alarm: Double? = null,
)

/** A swipeable dashboard page. */
data class DashPage(val id: String, val name: String, val tiles: List<Tile>)

/**
 * Everything a gauge can show (standard PIDs, calculated values, custom PIDs and DBC signals),
 * looked up by key and filtered against what the connected car supports.
 */
object MetricCatalog {
    /** Standard PIDs and calculated values never change, so build their Metric objects once. */
    private val builtIn: List<Metric> by lazy { Pids.ALL.map { it.metric() } + Calculated.ALL }
    private val builtInByKey: Map<String, Metric> by lazy { builtIn.associateBy { it.key } }

    /** Every value there is: standard, calculated, the user's custom PIDs and the signals in the DBC file. */
    fun all(custom: List<CustomPid>, dbc: Dbc? = null): List<Metric> =
        builtIn + custom.map { it.metric() } + (dbc?.allSignals?.map { it.metric() } ?: emptyList())

    /** Look up one metric by key. Called for every gauge on every recomposition, so built-ins are a map lookup. */
    fun find(key: String, custom: List<CustomPid>, dbc: Dbc? = null): Metric? =
        builtInByKey[key]
            ?: custom.firstOrNull { it.key == key }?.metric()
            ?: dbc?.signal(key)?.metric()

    /** Whether the connected car can provide [m]. Null [supported] means not connected: show everything. */
    fun available(m: Metric, supported: Set<Int>?): Boolean {
        if (supported == null) return true
        return when (m.key) {
            Calculated.FUEL_RATE.key, Calculated.TRIP_FUEL.key -> 0x5E in supported || 0x10 in supported
            Calculated.ECONOMY.key, Calculated.TRIP_ECONOMY.key -> 0x0D in supported && (0x5E in supported || 0x10 in supported)
            Calculated.AFR.key -> 0x44 in supported || 0x24 in supported
            Calculated.VOLTAGE.key, Calculated.TRIP_TIME.key -> true
            Calculated.MAF_EST.key -> 0x0B in supported && 0x0C in supported && 0x10 !in supported
            Calculated.POWER.key -> 0x10 in supported || (0x0B in supported && 0x0C in supported)
            Calculated.BOOST.key -> 0x0B in supported || J1939.PSEUDO_PIDS == supported
            Calculated.BOOST_EST.key -> 0x10 in supported && 0x0C in supported && 0x0B !in supported
            Calculated.OIL_PRESSURE.key -> J1939.PSEUDO_PIDS == supported
            else -> when {
                m.key.startsWith("custom.") || m.key.startsWith("can.") || m.key in Calculated.PHONE -> true
                else -> m.pids.all { it in supported }
            }
        }
    }
}

/**
 * Converts canonical metric values to the user's display units and formats them. This is the only
 * place unit conversion happens. Missing or NaN values format as "—".
 */
class UnitFormatter(val s: AppSettings) {

    /** The unit to show after [m]'s value, "" if it has none. */
    fun unit(m: Metric): String = m.unitLabel ?: unit(m.quantity)

    /** The unit [q] is shown in, "" if it has none. */
    fun unit(q: Quantity): String = when (q) {
        Quantity.NONE, Quantity.COUNT -> ""
        Quantity.PERCENT -> "%"
        Quantity.TEMPERATURE -> if (s.imperial) "°F" else "°C"
        Quantity.SPEED -> if (s.imperial) "mph" else "km/h"
        Quantity.PRESSURE -> s.pressureUnit.label
        Quantity.RPM -> "rpm"
        Quantity.VOLTAGE -> "V"
        Quantity.ANGLE -> "°"
        Quantity.AIRFLOW -> "g/s"
        Quantity.TIME -> ""
        Quantity.MINUTES -> "min"
        Quantity.DISTANCE -> if (s.imperial) "mi" else "km"
        Quantity.FUEL_RATE -> if (s.imperial) "gal/h" else "L/h"
        Quantity.CURRENT -> "mA"
        Quantity.TORQUE -> if (s.imperial) "lb·ft" else "N·m"
        Quantity.LAMBDA -> "λ"
        Quantity.AFR -> ": 1"
        Quantity.ECONOMY -> s.economyUnit.label
        Quantity.VOLUME -> if (s.imperial) "gal" else "L"
        Quantity.ALTITUDE -> if (s.imperial) "ft" else "m"
        Quantity.ACCEL -> "g"
        Quantity.POWER -> if (s.imperial) "hp" else "kW"
    }

    /** A metric value as text in the user's units, such as "12.3 mi". */
    fun text(q: Quantity, v: Double, decimals: Int): String = "%.${decimals}f %s".format(Locale.US, convert(q, v), unit(q))

    /** A metric value in the user's units. */
    fun convert(q: Quantity, v: Double): Double = when (q) {
        Quantity.TEMPERATURE -> if (s.imperial) v * 9 / 5 + 32 else v
        Quantity.SPEED -> if (s.imperial) v * 0.621371 else v
        Quantity.DISTANCE -> if (s.imperial) v * 0.621371 else v
        Quantity.PRESSURE -> when (s.pressureUnit) {
            PressureUnit.PSI -> v * 0.145038
            PressureUnit.KPA -> v
            PressureUnit.BAR -> v / 100
        }
        Quantity.FUEL_RATE -> if (s.imperial) v * 0.264172 else v
        Quantity.VOLUME -> if (s.imperial) v * 0.264172 else v
        Quantity.TORQUE -> if (s.imperial) v * 0.737562 else v
        Quantity.ECONOMY -> economy(v)
        Quantity.ALTITUDE -> if (s.imperial) v * 3.28084 else v
        Quantity.POWER -> if (s.imperial) v * 1.34102 else v
        else -> v
    }

    /**
     * The inverse of [convert]: a value typed in display units back to canonical units, for
     * thresholds the user enters. Most conversions are linear, but fuel economy in mpg or km/L is
     * a reciprocal of L/100 km, so it's handled exactly rather than by a linear inverse.
     */
    fun toCanonical(q: Quantity, v: Double): Double {
        if (q == Quantity.ECONOMY) return when (s.economyUnit) {
            EconomyUnit.L_100KM -> v
            EconomyUnit.MPG_US -> if (v > 0) 235.215 / v else Double.NaN
            EconomyUnit.MPG_UK -> if (v > 0) 282.481 / v else Double.NaN
            EconomyUnit.KM_L -> if (v > 0) 100 / v else Double.NaN
        }
        val a = convert(q, 0.0)
        val b = convert(q, 1.0) - a
        return if (b == 0.0) v else (v - a) / b
    }

    /**
     * True when a higher display value means a lower canonical value (mpg and km/L versus L/100 km).
     * "Above 20 mpg" is then "below 11.8 L/100 km", so alert directions must be flipped.
     */
    fun inverted(q: Quantity): Boolean = q == Quantity.ECONOMY && s.economyUnit != EconomyUnit.L_100KM

    /**
     * Fuel economy is stored as L/100 km. mpg = 235.215 / L/100 km (US) or 282.481 (UK). Capped at 99.9 for
     * coasting.
     */
    private fun economy(l100: Double): Double = when (s.economyUnit) {
        EconomyUnit.L_100KM -> l100
        EconomyUnit.MPG_US -> if (l100 > 0.01) 235.215 / l100 else 99.9
        EconomyUnit.MPG_UK -> if (l100 > 0.01) 282.481 / l100 else 99.9
        EconomyUnit.KM_L -> if (l100 > 0.01) 100 / l100 else 99.9
    }.coerceAtMost(99.9)

    /** Gauge range in display units. Economy is special: MPG ranges are inverted relative to L/100 km. */
    fun range(m: Metric): Pair<Double, Double> {
        if (m.quantity == Quantity.ECONOMY) {
            return when (s.economyUnit) {
                EconomyUnit.L_100KM -> 0.0 to 30.0
                EconomyUnit.KM_L -> 0.0 to 30.0
                else -> 0.0 to 60.0
            }
        }
        if (m.quantity == Quantity.PRESSURE && m.key == Calculated.BOOST.key) {
            return when (s.pressureUnit) {
                PressureUnit.PSI -> -15.0 to 30.0
                PressureUnit.KPA -> -100.0 to 200.0
                PressureUnit.BAR -> -1.0 to 2.0
            }
        }
        val a = convert(m.quantity, m.min)
        val b = convert(m.quantity, m.max)
        return niceRange(minOf(a, b), maxOf(a, b))
    }

    /** Round a converted range outward to tidy numbers (0..149 mph -> 0..150). */
    private fun niceRange(lo: Double, hi: Double): Pair<Double, Double> {
        val span = hi - lo
        if (span <= 0) return lo to hi
        val mag = Math.pow(10.0, Math.floor(Math.log10(span)))
        val step = if (span / mag < 3) mag / 10 else mag / 2
        return Math.floor(lo / step + 1e-9) * step to Math.ceil(hi / step - 1e-9) * step
    }

    /** How many decimals to show for [m]. Some units need more than others. */
    fun decimals(m: Metric): Int = when {
        m.quantity == Quantity.PRESSURE && s.pressureUnit == PressureUnit.BAR -> 2
        m.quantity == Quantity.PRESSURE && s.pressureUnit == PressureUnit.PSI -> maxOf(m.decimals, 1)
        else -> m.decimals
    }

    /** [canonical] in the user's units, or null if there is no reading. */
    fun display(m: Metric, canonical: Double?): Double? =
        canonical?.takeIf { !it.isNaN() }?.let { convert(m.quantity, it) }

    /** [canonical] as text in the user's units without the unit, or "—" if there is no reading. */
    fun format(m: Metric, canonical: Double?): String {
        val v = display(m, canonical) ?: return "—"
        if (m.quantity == Quantity.TIME) return duration(v)
        val d = decimals(m)
        val s = String.format(Locale.US, "%.${d}f", v)
        return if (s.startsWith("-") && abs(v) < 0.5 * Math.pow(10.0, -d.toDouble())) s.substring(1) else s
    }

    /** Like [format], with the unit. */
    fun withUnit(m: Metric, canonical: Double?): String {
        val u = unit(m)
        val v = format(m, canonical)
        return if (u.isEmpty() || v == "—") v else "$v $u"
    }

    companion object {
        /** Seconds as "4:05" or "1:04:05". */
        fun duration(seconds: Double): String {
            val t = seconds.toLong().coerceAtLeast(0)
            val h = t / 3600; val m = (t % 3600) / 60; val sec = t % 60
            return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
        }
    }
}
