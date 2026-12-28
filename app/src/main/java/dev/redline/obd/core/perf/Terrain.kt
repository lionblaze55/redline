package dev.redline.obd.core.perf

import dev.redline.obd.core.data.FuelType
import dev.redline.obd.core.data.SessionData
import dev.redline.obd.core.data.VehicleProfile
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/*
 * Terrain and expected fuel use.
 *
 * Elevation comes from the phone: its barometer when it has one (steady to about a metre over a
 * few minutes), otherwise GPS altitude (wanders by several metres from fix to fix). Distance comes
 * from the car's speed sensor. From those we work out road grade, total climb and descent, and,
 * with the vehicle profile, how much fuel a drive should have needed. Comparing that with what the
 * car actually burned separates "that was a hilly, fast route" from "the car is using more fuel
 * than it should".
 *
 * Everything here is plain Kotlin with no Android dependencies, so it's covered by JVM tests.
 */

/**
 * Counts total climb and descent while ignoring noise. Readings are first smoothed (each new one
 * weighted by [smoothing]), then a change only counts once the altitude has moved more than
 * [thresholdM] away from the last turning point, so jitter on flat ground adds nothing. Smoothing
 * delays the count slightly but doesn't change the totals.
 */
class ClimbCounter(private val thresholdM: Double, private val smoothing: Double = 1.0) {
    var climbM = 0.0; private set
    var descentM = 0.0; private set
    private var ref = Double.NaN
    private var smooth = Double.NaN

    fun add(altM: Double) {
        if (altM.isNaN()) return
        smooth = if (smooth.isNaN()) altM else smooth + smoothing * (altM - smooth)
        if (ref.isNaN()) { ref = smooth; return }
        if (smooth > ref + thresholdM) { climbM += smooth - ref; ref = smooth }
        else if (smooth < ref - thresholdM) { descentM += ref - smooth; ref = smooth }
    }

    fun reset() { climbM = 0.0; descentM = 0.0; ref = Double.NaN; smooth = Double.NaN }

    /** Start from earlier totals, e.g. when switching between GPS and barometer mid-trip. */
    fun carryOver(climb: Double, descent: Double, keep: Boolean) { if (keep) { climbM = climb; descentM = descent } }

    companion object {
        /** Settings for a phone barometer: steady, so a small threshold. */
        fun barometer() = ClimbCounter(1.0, 0.5)
        /** Settings for GPS altitude, which wanders by several metres between fixes. */
        fun gps() = ClimbCounter(4.0, 0.2)
    }
}

/**
 * Removes sudden steps from a barometric altitude stream. Drives recorded from 0.4.3 on have the
 * unanchored barometer reading ("baro.raw") and barely need this; older ones only have the
 * anchored one, which can jump when GPS first gets a fix. A car can't climb 15 m in a second, so a
 * jump that big is the barometer's level being re-anchored to GPS (or a door slam pressure spike
 * settling), not terrain; the stream is shifted so it carries on smoothly from where it was.
 */
class AltitudeDestepper(private val maxStepM: Double = 15.0) {
    private var last = Double.NaN
    private var shift = 0.0

    fun add(altM: Double): Double {
        if (altM.isNaN()) return altM
        if (!last.isNaN() && abs(altM - last) > maxStepM) shift -= altM - last
        last = altM
        return altM + shift
    }

    fun reset() { last = Double.NaN; shift = 0.0 }
}

/**
 * Takes the car's speed out of barometer altitude.
 *
 * Air moving over a car changes the pressure inside it, by an amount that grows with the square of
 * speed. In the cars this was measured in, the phone's barometer read 13–16 m (40–50 ft) higher at
 * 55 mph than at rest. Uncorrected, every stop from speed looks like a short steep descent (one
 * log showed a 20% downgrade that was really about 7%) and every pull-away like a climb.
 *
 * The size of the effect depends on the car, the windows and the fan, so it is measured rather
 * than assumed: GPS altitude is noisy but doesn't care about speed, so fitting
 * (barometer − GPS) = a + k·v² over a drive gives k. [learn] feeds one sample a second; [correct]
 * removes k·v² from a reading. [forget] below 1 lets k follow a window being opened; 1 fits a whole
 * recorded drive at once.
 *
 * While learning live, the k that [correct] uses only changes when the car is nearly stopped. At
 * rest k·v² is zero whatever k is, so the corrected altitude never jumps because the estimate moved.
 */
class SpeedPressureFit(private val forget: Double = 0.9995) {
    private var w = 0.0; private var sq = 0.0; private var sy = 0.0; private var sqq = 0.0; private var sqy = 0.0
    private var lastGps = Double.NaN
    /** Metres of false altitude per (m/s)² of speed, as currently applied. 0 until enough is known. */
    var k = 0.0; private set

    /** The best fit so far, or NaN before there are a minute of samples over a real spread of speeds. */
    val fit: Double get() {
        if (w < 60) return Double.NaN
        val mq = sq / w
        val variance = sqq / w - mq * mq
        if (variance < 60.0 * 60.0) return Double.NaN // e.g. all town speeds, or all one motorway speed
        return ((sqy / w - mq * sy / w) / variance).coerceIn(-MAX_K, MAX_K)
    }

    /** One sample: speed in m/s, raw barometer altitude and GPS altitude in metres. */
    fun learn(speedMs: Double, baroM: Double, gpsM: Double) {
        if (speedMs.isNaN() || baroM.isNaN() || gpsM.isNaN()) return
        // GPS altitude that hasn't changed is the last fix repeated (signal lost), not a new measurement.
        if (gpsM == lastGps) { adopt(speedMs); return }
        lastGps = gpsM
        val q = speedMs * speedMs; val y = baroM - gpsM
        w = w * forget + 1; sq = sq * forget + q; sy = sy * forget + y; sqq = sqq * forget + q * q; sqy = sqy * forget + q * y
        adopt(speedMs)
    }

    private fun adopt(speedMs: Double) { if (speedMs < 3) fit.let { if (!it.isNaN()) k = it } }

    /** Use the fit as it stands, at any speed. For recorded drives, after feeding every sample. */
    fun adoptNow() { fit.let { if (!it.isNaN()) k = it } }

    fun correct(baroM: Double, speedMs: Double): Double = if (speedMs.isNaN()) baroM else baroM - k * speedMs * speedMs

    private companion object { const val MAX_K = 0.05 }
}

/**
 * Grade and climb while driving, from whichever altitude source the phone has.
 *
 * The barometer is used when there is one (steady to about a metre, corrected for speed by
 * [SpeedPressureFit]) and GPS altitude otherwise. Fed at most once a second, so readings repeated
 * between GPS fixes don't count twice. If the source changes mid-trip (the barometer appears or
 * stops), grade starts over but the climb totals carry on. [restart] zeroes the totals, for a trip
 * reset.
 */
class LiveTerrain {
    private var source: String? = null
    private var grade = GradeEstimator()
    private var climb = ClimbCounter.gps()
    private var lastMs = 0L
    private val destep = AltitudeDestepper()
    private val cabin = SpeedPressureFit()

    /** False until the first altitude has arrived. */
    val active get() = source != null
    val gradeValid get() = grade.valid
    val gradePct get() = grade.gradePct
    val climbM get() = climb.climbM
    val descentM get() = climb.descentM

    /**
     * [baroM] is the raw barometer altitude (null without a barometer), [gpsM] GPS altitude (null
     * without a fix), [speedMs] the car's speed and [distanceM] the trip distance so far.
     */
    fun update(nowMs: Long, baroM: Double?, gpsM: Double?, speedMs: Double, distanceM: Double) {
        val alt = baroM ?: gpsM ?: return
        if (nowMs - lastMs < 1000) return
        lastMs = nowMs
        val from = if (baroM != null) "baro" else "gps"
        if (from != source) {
            val keepClimb = climb.climbM; val keepDescent = climb.descentM
            grade = GradeEstimator(if (baroM != null) 0.5 else 0.2)
            climb = (if (baroM != null) ClimbCounter.barometer() else ClimbCounter.gps()).also { it.carryOver(keepClimb, keepDescent, source != null) }
            source = from
            destep.reset()
        }
        val a = if (baroM != null) {
            if (gpsM != null) cabin.learn(speedMs, baroM, gpsM)
            cabin.correct(destep.add(baroM), speedMs)
        } else alt
        climb.add(a)
        grade.add(distanceM, a)
    }

    /** Start climb and grade again from zero, for a trip reset. */
    fun restart() { source = null }
}

/**
 * Live road grade (%) from a stream of (cumulative distance, altitude) points. Grade is the
 * altitude change over the last 80–400 m of travel, so it reacts within a few seconds at road
 * speeds but isn't thrown about by single noisy fixes. While the car is stopped the last grade is
 * held. Altitude is lightly smoothed first; [smoothing] is the weight of each new reading (use a
 * smaller value for GPS than for a barometer).
 */
class GradeEstimator(private val smoothing: Double = 0.3) {
    private val dist = ArrayDeque<Double>()
    private val alt = ArrayDeque<Double>()
    private var smoothAlt = Double.NaN
    var gradePct = 0.0; private set
    var valid = false; private set

    fun add(distanceM: Double, altM: Double): Double {
        if (altM.isNaN() || distanceM.isNaN()) return gradePct
        smoothAlt = if (smoothAlt.isNaN()) altM else smoothAlt + smoothing * (altM - smoothAlt)
        // Only add a point once we've moved at least 5 m, so a stationary car doesn't fill the window.
        if (dist.isNotEmpty() && distanceM - dist.last() < 5.0) return gradePct
        dist.addLast(distanceM); alt.addLast(smoothAlt)
        while (dist.size > 2 && distanceM - dist[1] >= MIN_WINDOW_M) { dist.removeFirst(); alt.removeFirst() }
        while (dist.size > 2 && distanceM - dist.first() > MAX_WINDOW_M) { dist.removeFirst(); alt.removeFirst() }
        val run = distanceM - dist.first()
        if (run >= MIN_WINDOW_M) {
            gradePct = ((smoothAlt - alt.first()) / run * 100).coerceIn(-MAX_GRADE, MAX_GRADE)
            valid = true
        }
        return gradePct
    }

    fun reset() { dist.clear(); alt.clear(); smoothAlt = Double.NaN; gradePct = 0.0; valid = false }

    companion object {
        const val MIN_WINDOW_M = 80.0
        const val MAX_WINDOW_M = 400.0
        /** Public roads rarely exceed 20%; anything beyond 30% is a bad altitude reading. */
        const val MAX_GRADE = 30.0
    }
}

/**
 * Physics model of the fuel a drive needs. For every second of the drive:
 *
 *   force at the wheels = mass × acceleration          (speeding up)
 *                       + ½ × ρ × Cd·A × speed²          (air resistance)
 *                       + Crr × mass × g × cos θ         (tyre rolling resistance)
 *                       + mass × g × sin θ               (climbing; negative downhill)
 *
 * Positive power (force × speed) has to come from the engine, through the drivetrain. Negative
 * power is braking or engine braking, which on modern engines costs no fuel (fuel cut-off).
 * On top of that, the engine burns fuel to run itself and accessories (alternator, power
 * steering, A/C), modelled as a constant load whenever the engine is running.
 *
 * Fuel energy = wheel energy ÷ drivetrain efficiency ÷ engine efficiency, plus accessory energy
 * ÷ engine efficiency. Litres = energy ÷ the fuel's energy content.
 *
 * Average engine efficiency over a real drive (lots of part load) is much lower than an engine's
 * peak: about 25% for petrol and 32% for diesel. The model gets the *shape* right (hills, speed,
 * stop-start) but its absolute level varies by car, which is why it can be calibrated against a
 * normal drive via [VehicleProfile.fuelModelFactor].
 */
object FuelModel {
    const val RHO = 1.2
    const val G = 9.81
    const val DRIVETRAIN_EFFICIENCY = 0.85
    const val ACCESSORY_W = 1500.0

    /** Average real-world engine efficiency, by fuel. */
    fun engineEfficiency(f: FuelType) = when (f) { FuelType.DIESEL -> 0.32; else -> 0.25 }

    /** Lower heating value in MJ per kg. */
    fun energyMjPerKg(f: FuelType) = when (f) { FuelType.GASOLINE -> 43.4; FuelType.DIESEL -> 42.8; FuelType.E85 -> 29.2 }

    /**
     * What the model predicts for [p] (uncalibrated), in L/100 km, on a made-up mixed drive: twelve
     * town stop-start legs up to 50 km/h and one 8-minute stretch at 100 km/h, about half the
     * distance each. Used to line the model up with a car's EPA rating before any real drive exists.
     */
    fun referenceL100(p: VehicleProfile): Double {
        val v = ArrayList<Double>()
        fun leg(topKmh: Double, accelS: Int, cruiseS: Int, brakeS: Int, idleS: Int) {
            val top = topKmh / 3.6
            for (i in 1..accelS) v += top * i / accelS
            repeat(cruiseS) { v += top }
            for (i in 1..brakeS) v += top * (1 - i.toDouble() / brakeS)
            repeat(idleS) { v += 0.0 }
        }
        repeat(12) { leg(50.0, 10, 45, 8, 15) }
        leg(100.0, 18, 480, 14, 10)
        val speed = v.toDoubleArray()
        val litres = expected(speed, DoubleArray(speed.size), BooleanArray(speed.size) { true }, p.copy(fuelModelFactor = 1.0)).first
        return litres / (speed.sum() / 1000) * 100
    }

    /** Where the energy at the wheels and for accessories went, in joules (before engine losses). */
    data class Energy(
        val accelerationJ: Double, val aeroJ: Double, val rollingJ: Double, val climbJ: Double, val accessoriesJ: Double,
    ) {
        val totalJ get() = accelerationJ + aeroJ + rollingJ + climbJ + accessoriesJ
    }

    /**
     * Expected fuel in litres for a drive sampled once per second. [speedMs] is speed in m/s,
     * [gradePct] the road grade (NaN or 0 for unknown), [engineOn] whether the engine was running
     * (used for accessory load at standstill).
     */
    fun expected(
        speedMs: DoubleArray, gradePct: DoubleArray, engineOn: BooleanArray, p: VehicleProfile, dtS: Double = 1.0,
    ): Pair<Double, Energy> {
        val m = p.weightKg
        var acc = 0.0; var aero = 0.0; var roll = 0.0; var climb = 0.0; var accessories = 0.0
        var wheelJ = 0.0
        for (i in speedMs.indices) {
            val v = speedMs[i]
            if (engineOn[i]) accessories += ACCESSORY_W * dtS
            if (v < 0.3) continue
            // Acceleration from neighbouring samples (central difference smooths whole-km/h steps).
            val lo = max(0, i - 1); val hi = minOf(speedMs.size - 1, i + 1)
            val a = if (hi > lo) (speedMs[hi] - speedMs[lo]) / ((hi - lo) * dtS) else 0.0
            val g = gradePct[i].let { if (it.isNaN()) 0.0 else it }
            val theta = atan(g / 100)
            val fAcc = m * a
            val fAero = 0.5 * RHO * p.cdA * v * v
            val fRoll = p.rollingResistance * m * G * cos(theta)
            val fClimb = m * G * sin(theta)
            val power = (fAcc + fAero + fRoll + fClimb) * v
            if (power <= 0) continue // coasting or braking: fuel cut-off
            val e = power * dtS
            wheelJ += e
            // Attribute this second's energy to each positive force in proportion.
            val parts = doubleArrayOf(max(fAcc, 0.0), fAero, fRoll, max(fClimb, 0.0))
            val sum = parts.sum()
            if (sum > 0) {
                acc += e * parts[0] / sum; aero += e * parts[1] / sum
                roll += e * parts[2] / sum; climb += e * parts[3] / sum
            }
        }
        val eff = engineEfficiency(p.fuelType)
        val fuelJ = wheelJ / DRIVETRAIN_EFFICIENCY / eff + accessories / eff
        val kg = fuelJ / (energyMjPerKg(p.fuelType) * 1e6)
        val litres = kg / (p.fuelType.densityGL / 1000.0) * p.fuelModelFactor
        return litres to Energy(acc, aero, roll, climb, accessories)
    }
}

/**
 * Everything the drive viewer shows about terrain and fuel for one recorded drive.
 * Distances in km, altitudes in metres, grades in %, fuel in litres. [actualFuelL] is what the car
 * reported (NaN if it couldn't), [expectedFuelL] the model's estimate (NaN without speed data).
 */
data class DriveAnalysis(
    val distanceKm: Double,
    val climbM: Double,
    val descentM: Double,
    val steepestClimbPct: Double,
    val steepestDescentPct: Double,
    val altitudeSource: String?,
    val expectedFuelL: Double,
    val actualFuelL: Double,
    val expectedUncalibratedL: Double,
    val energy: FuelModel.Energy?,
    /** The log only has fuel readings for part of the drive, so [actualFuelL] is left out. */
    val fuelPartial: Boolean = false,
) {
    /** Actual ÷ expected − 1: +0.12 means 12% more fuel than the model expected. NaN if either is missing. */
    val deviation: Double get() =
        if (expectedFuelL > 0 && !actualFuelL.isNaN() && actualFuelL > 0) actualFuelL / expectedFuelL - 1 else Double.NaN

    companion object {
        private const val SPEED = "01.0D"
        private const val GPS_SPEED = "gps.speed"
        private const val RPM = "01.0C"
        const val BARO_ALT = "baro.alt"
        /** Barometer altitude before GPS anchoring: the right shape, but not height above sea level. */
        const val BARO_RAW = "baro.raw"
        const val GPS_ALT = "gps.alt"

        /** Analyse a recorded drive with the given vehicle profile. */
        fun of(data: SessionData, p: VehicleProfile): DriveAnalysis {
            val speed = data.series[SPEED]?.takeIf { it.first.size >= 2 } ?: data.series[GPS_SPEED]
            val baro = (data.series[BARO_RAW] ?: data.series[BARO_ALT])?.takeIf { it.first.size >= 20 }
            val altSeries = baro ?: data.series[GPS_ALT]?.takeIf { it.first.size >= 5 }
            val altSource = when { baro != null -> "barometer"; altSeries != null -> "GPS"; else -> null }
            val partial = fuelCoverage(data).let { !it.isNaN() && it < 0.8 }
            val actual = data.summary.fuelL.takeIf { it > 0 && !partial } ?: Double.NaN
            if (speed == null) return DriveAnalysis(data.summary.distanceKm, Double.NaN, Double.NaN, Double.NaN, Double.NaN,
                altSource, Double.NaN, actual, Double.NaN, null, partial)

            // Resample to one point per second.
            val endMs = max(speed.first.last(), altSeries?.first?.lastOrNull() ?: 0L)
            val n = (endMs / 1000).toInt() + 1
            val v = DoubleArray(n) { sampleAt(speed, it * 1000L, hold = true) / 3.6 }
            val destep = AltitudeDestepper()
            // Barometer readings rise with speed (see SpeedPressureFit); GPS altitude, where the drive has
            // it, shows by how much.
            val cabin = SpeedPressureFit(forget = 1.0)
            val gpsAlt = data.series[GPS_ALT]?.takeIf { baro != null && it.first.size >= 60 }
            if (gpsAlt != null) {
                for (i in 0 until n) {
                    val ms = i * 1000L
                    if (ms < gpsAlt.first.first() || ms > gpsAlt.first.last() || ms < baro!!.first.first() || ms > baro.first.last()) continue
                    cabin.learn(v[i], sampleAt(baro, ms, hold = false), sampleAt(gpsAlt, ms, hold = false))
                }
                cabin.adoptNow()
            }
            val alt = DoubleArray(n) {
                if (altSeries == null) Double.NaN
                else sampleAt(altSeries, it * 1000L, hold = false).let { a -> if (baro != null) cabin.correct(destep.add(a), v[it]) else a }
            }
            val rpm = data.series[RPM]
            val engineOn = BooleanArray(n) { i -> if (rpm != null) sampleAt(rpm, i * 1000L, hold = true) > 300 else v[i] > 0.3 }

            // Distance, grade and climb.
            val grades = DoubleArray(n) { Double.NaN }
            val counter = if (baro != null) ClimbCounter.barometer() else ClimbCounter.gps()
            val est = GradeEstimator(if (baro != null) 0.5 else 0.2)
            var distM = 0.0
            var steepUp = 0.0; var steepDown = 0.0
            for (i in 0 until n) {
                if (i > 0) distM += (v[i] + v[i - 1]) / 2
                if (!alt[i].isNaN()) {
                    counter.add(alt[i])
                    val g = est.add(distM, alt[i])
                    if (est.valid) {
                        grades[i] = g
                        steepUp = max(steepUp, g); steepDown = minOf(steepDown, g)
                    }
                }
            }
            val (rawL, energy) = FuelModel.expected(v, grades, engineOn, p.copy(fuelModelFactor = 1.0))
            val hasAlt = altSeries != null
            return DriveAnalysis(
                distanceKm = distM / 1000,
                climbM = if (hasAlt) counter.climbM else Double.NaN,
                descentM = if (hasAlt) counter.descentM else Double.NaN,
                steepestClimbPct = if (hasAlt) steepUp else Double.NaN,
                steepestDescentPct = if (hasAlt) abs(steepDown) else Double.NaN,
                altitudeSource = altSource,
                expectedFuelL = rawL * p.fuelModelFactor,
                actualFuelL = actual,
                expectedUncalibratedL = rawL,
                energy = energy,
                fuelPartial = partial,
            )
        }

        /**
         * How much of the drive (0–1) the sensor behind the fuel figure was actually being read. Before
         * 0.4.3 it was only polled while a fuel value was on screen, so older logs can have a fuel total
         * that covers part of the drive. NaN if the log has none of those sensors (e.g. an import).
         */
        internal fun fuelCoverage(data: SessionData): Double {
            val s = listOf("01.5E", "01.10", "01.0B").firstNotNullOfOrNull { data.series[it] } ?: return Double.NaN
            val t = s.first
            val total = data.series.values.maxOf { it.first.lastOrNull() ?: 0L }
            if (total < 60_000 || t.isEmpty()) return Double.NaN
            // Gaps up to 15 s are normal on a slow car with a lot of sensors on screen.
            var covered = minOf(t[0], 15_000L) + minOf(total - t.last(), 15_000L)
            for (i in 1 until t.size) { val gap = t[i] - t[i - 1]; if (gap <= 15_000) covered += gap }
            return covered.toDouble() / total
        }

        /** Value of a (time ms, value) series at [t]: linear interpolation, or the last value if [hold]. */
        internal fun sampleAt(s: Pair<LongArray, FloatArray>, t: Long, hold: Boolean): Double {
            val (ts, vs) = s
            if (ts.isEmpty()) return Double.NaN
            if (t <= ts[0]) return vs[0].toDouble()
            if (t >= ts.last()) return vs.last().toDouble()
            var lo = 0; var hi = ts.size - 1
            while (hi - lo > 1) { val mid = (lo + hi) / 2; if (ts[mid] <= t) lo = mid else hi = mid }
            if (hold) return vs[lo].toDouble()
            val f = (t - ts[lo]).toDouble() / (ts[hi] - ts[lo]).coerceAtLeast(1)
            return vs[lo] + f * (vs[hi] - vs[lo])
        }
    }
}
