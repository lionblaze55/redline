package dev.redline.obd.core.perf

import dev.redline.obd.core.data.VehicleProfile
import kotlin.math.max

/**
 * Drag-strip style timer fed with (time, speed) samples. Crossing times are interpolated between
 * samples, which matters because cars report speed only 5-20 times a second: at 150 km/h a 100 ms
 * sample gap is over 4 m of travel.
 *
 * States: WAITING_FOR_STOP (need to see the car stopped) -> READY (stopped, armed) -> RUNNING
 * (moving; distance integrated with the trapezoid rule) -> DONE (all splits passed). Stopping
 * during a run resets to waiting. The start time is interpolated to the moment speed crossed
 * 1 km/h, so a slow first sample doesn't add time.
 *
 * Distances come from integrating OBD speed, so the result depends on the speedometer's accuracy;
 * a 3% speedo error is a 3% distance error.
 */
class DragTimer(private val splitsM: List<Pair<String, Double>> = DEFAULT_SPLITS) {
    enum class Phase { WAITING_FOR_STOP, READY, RUNNING, DONE }

    data class Split(val label: String, val seconds: Double, val trapKmh: Double)

    var phase = Phase.WAITING_FOR_STOP; private set
    var elapsed = 0.0; private set
    var distanceM = 0.0; private set
    val splits = mutableListOf<Split>()
    private var startT = 0L
    private var lastT = 0L
    private var lastV = 0.0

    fun reset() { phase = Phase.WAITING_FOR_STOP; elapsed = 0.0; distanceM = 0.0; splits.clear() }

    /** Add a speed reading: the time in ms and km/h. */
    fun feed(t: Long, kmh: Double) {
        when (phase) {
            Phase.WAITING_FOR_STOP, Phase.DONE -> if (kmh < 1.0) { phase = Phase.READY; splits.clear(); distanceM = 0.0; elapsed = 0.0 }
            Phase.READY -> if (kmh >= 1.0) {
                startT = if (lastV < 1.0 && lastT > 0) lastT + ((t - lastT) * (1.0 - lastV) / (kmh - lastV)).toLong() else t
                phase = Phase.RUNNING
                distanceM = (kmh / 3.6) * (t - startT) / 2000.0
            }
            Phase.RUNNING -> {
                val dt = (t - lastT) / 1000.0
                val d0 = distanceM
                distanceM += (lastV + kmh) / 2 / 3.6 * dt
                elapsed = (t - startT) / 1000.0
                for ((label, m) in splitsM) {
                    if (splits.none { it.label == label } && d0 < m && distanceM >= m) {
                        val f = (m - d0) / (distanceM - d0)
                        splits += Split(label, (lastT + (t - lastT) * f - startT) / 1000.0, lastV + (kmh - lastV) * f)
                    }
                }
                if (splits.size == splitsM.size) phase = Phase.DONE
                if (kmh < 1.0) phase = Phase.WAITING_FOR_STOP
            }
        }
        lastT = t; lastV = kmh
    }

    companion object {
        /** Standard drag strip timing points in metres: 60 ft, 330 ft, 1/8 mile, 1/4 mile. */
        val DEFAULT_SPLITS = listOf("60 ft" to 18.288, "330 ft" to 100.584, "1/8 mile" to 201.168, "1/4 mile" to 402.336)
    }
}

/**
 * 0-X acceleration timer (0-60 mph, 0-100 km/h, ...). Arms when the car is stopped, starts when it
 * moves, and stops at [targetKmh], with both ends interpolated between samples.
 */
class SprintTimer(var targetKmh: Double) {
    var phase = DragTimer.Phase.WAITING_FOR_STOP; private set
    var elapsed = 0.0; private set
    private var startT = 0L
    private var lastT = 0L
    private var lastV = 0.0

    /** Add a speed reading: the time in ms and km/h. */
    fun feed(t: Long, kmh: Double) {
        when (phase) {
            DragTimer.Phase.WAITING_FOR_STOP, DragTimer.Phase.DONE -> if (kmh < 1.0) phase = DragTimer.Phase.READY
            DragTimer.Phase.READY -> if (kmh >= 1.0) {
                startT = if (lastV < 1.0 && lastT > 0) lastT + ((t - lastT) * (1.0 - lastV) / (kmh - lastV)).toLong() else t
                phase = DragTimer.Phase.RUNNING; elapsed = 0.0
            }
            DragTimer.Phase.RUNNING -> {
                if (kmh >= targetKmh) {
                    val hit = if (kmh > lastV) lastT + ((t - lastT) * (targetKmh - lastV) / (kmh - lastV)).toLong() else t
                    elapsed = (hit - startT) / 1000.0
                    phase = DragTimer.Phase.DONE
                } else if (kmh < 1.0) phase = DragTimer.Phase.READY else elapsed = (t - startT) / 1000.0
            }
        }
        lastT = t; lastV = kmh
    }
}

/**
 * Braking distance from [fromKmh] to a stop. Arms once the car is at least 2 km/h above the start
 * speed, starts timing as speed drops through it, and finishes below 0.5 km/h. Speeding up again
 * during the stop, or drifting 20 km/h under the start speed without braking, cancels the run.
 */
class BrakeTimer(var fromKmh: Double) {
    /** Waiting to be fast enough, fast enough, braking, stopped. */
    enum class Phase { ARMING, ARMED, BRAKING, DONE }
    var phase = Phase.ARMING; private set
    var seconds = 0.0; private set
    var distanceM = 0.0; private set
    private var startT = 0L
    private var lastT = 0L
    private var lastV = 0.0

    /** Add a speed reading: the time in ms and km/h. */
    fun feed(t: Long, kmh: Double) {
        when (phase) {
            Phase.ARMING, Phase.DONE -> if (kmh >= fromKmh + 2) { phase = Phase.ARMED }
            Phase.ARMED -> if (kmh < fromKmh) {
                startT = if (lastV >= fromKmh) lastT + ((t - lastT) * (lastV - fromKmh) / (lastV - kmh)).toLong() else t
                distanceM = (fromKmh + kmh) / 2 / 3.6 * (t - startT) / 1000.0
                phase = Phase.BRAKING
            } else if (kmh < fromKmh - 20) phase = Phase.ARMING
            Phase.BRAKING -> {
                distanceM += (lastV + kmh) / 2 / 3.6 * (t - lastT) / 1000.0
                seconds = (t - startT) / 1000.0
                if (kmh < 0.5) phase = Phase.DONE
                if (kmh > lastV + 3) phase = Phase.ARMING // back on the throttle: abandon
            }
        }
        lastT = t; lastV = kmh
    }
}

/**
 * Road dyno: wheel power from the car's mass and acceleration plus aerodynamic and rolling
 * losses, during a full-throttle pull in one gear. Accuracy depends on the profile's weight and
 * drag figures and on how smoothly the car reports speed; treat it as a before/after tool.
 */
object Dyno {
    /** One point on the curve: engine speed, wheel power and wheel torque. */
    data class Point(val rpm: Double, val kw: Double, val nm: Double)
    /** The whole curve, averaged every 250 rpm, and its peaks. */
    data class Result(
        val points: List<Point>, val peakKw: Double, val peakKwRpm: Double, val peakNm: Double, val peakNmRpm: Double,
        /** Average road grade over the pull (%). Non-zero means the hill correction was applied. */
        val avgGradePct: Double = 0.0,
    )
    /** One reading during a pull: time, vehicle speed (km/h), engine speed and road grade (% , + uphill). */
    data class Sample(val t: Long, val kmh: Double, val rpm: Double, val gradePct: Double = 0.0)

    private const val RHO = 1.2
    private const val G = 9.81

    /**
     * Wheel power from a full-throttle pull. Force at the wheels is what it took to accelerate the
     * car, push the air aside, roll the tyres and lift the car up the slope (m·g·sin θ). Without the
     * slope term a pull uphill reads low and one downhill reads high; with it, either direction
     * gives the same curve, provided the grade is known (phone barometer or GPS).
     */
    fun compute(samples: List<Sample>, p: VehicleProfile): Result? {
        if (samples.size < 8) return null
        // Smooth speed with a centered moving average to tame quantisation (speed is whole km/h).
        val s = samples.sortedBy { it.t }
        val v = DoubleArray(s.size) { i ->
            val lo = max(0, i - 2); val hi = minOf(s.size - 1, i + 2)
            (lo..hi).sumOf { s[it].kmh } / (hi - lo + 1) / 3.6
        }
        val raw = mutableListOf<Point>()
        val grades = mutableListOf<Double>()
        for (i in 2 until s.size - 2) {
            val dt = (s[i + 2].t - s[i - 2].t) / 1000.0
            if (dt <= 0) continue
            val a = (v[i + 2] - v[i - 2]) / dt
            val vel = v[i]
            val rpm = s[i].rpm
            if (a <= 0 || rpm < 500) continue
            val theta = kotlin.math.atan(s[i].gradePct.let { if (it.isNaN()) 0.0 else it } / 100)
            val force = p.weightKg * a + 0.5 * RHO * p.cdA * vel * vel +
                p.rollingResistance * p.weightKg * G * kotlin.math.cos(theta) + p.weightKg * G * kotlin.math.sin(theta)
            val watts = force * vel
            if (watts <= 0) continue
            val nm = watts / (rpm * 2 * Math.PI / 60)
            raw += Point(rpm, watts / 1000, nm)
            grades += s[i].gradePct.let { if (it.isNaN()) 0.0 else it }
        }
        if (raw.size < 4) return null
        // Bin by 250 rpm
        val pts = raw.groupBy { (it.rpm / 250).toInt() }.toSortedMap().map { (b, l) ->
            Point(b * 250.0 + 125, l.map { it.kw }.average(), l.map { it.nm }.average())
        }
        val pk = pts.maxBy { it.kw }
        val pt = pts.maxBy { it.nm }
        return Result(pts, pk.kw, pk.rpm, pt.nm, pt.rpm, grades.average())
    }
}

/**
 * Speed-density airflow estimate for cars without a MAF sensor, the same method many ECUs use.
 * Air mass per minute = (RPM / 2) × displacement × volumetric efficiency × air density, where
 * density comes from the ideal gas law using manifold pressure and intake temperature
 * (28.97 g/mol for air, R = 8.314 J/(mol·K)). The /2 is because a four-stroke engine fills each
 * cylinder once every two revolutions.
 *
 * Volumetric efficiency is a profile setting (default 0.85); it varies with RPM in reality, so
 * treat the result as an estimate. Turbocharged cars are handled naturally because MAP rises.
 */
object SpeedDensity {
    /** Outside air pressure in kPa at [altitudeM] above sea level, for a standard atmosphere. */
    fun airPressureKpa(altitudeM: Double): Double = 101.325 * Math.pow(1 - altitudeM.coerceIn(-500.0, 9000.0) / 44330.77, 5.2553)

    /**
     * [mafGs] run backwards: the manifold pressure (kPa) that would give [mafGs] of airflow. Used to
     * estimate boost on turbo cars with an airflow sensor but no pressure sensor. It assumes the
     * profile's volumetric efficiency everywhere, so it reads low at idle and is rough under boost.
     */
    fun mapKpa(mafGs: Double, rpm: Double, iatC: Double, p: VehicleProfile): Double {
        if (rpm <= 0 || p.volumetricEfficiency <= 0 || p.displacementL <= 0) return 0.0
        return mafGs * 120 * (iatC + 273.15) * 8.314 / (28.97 * rpm * p.volumetricEfficiency * p.displacementL)
    }

    /** Airflow in g/s from engine speed, manifold pressure and intake temperature. */
    fun mafGs(rpm: Double, mapKpa: Double, iatC: Double, p: VehicleProfile): Double {
        val iatK = iatC + 273.15
        if (iatK <= 0 || rpm <= 0) return 0.0
        val imap = rpm * mapKpa / iatK / 2.0
        return imap / 60.0 * p.volumetricEfficiency * p.displacementL * 28.97 / 8.314
    }
}

/**
 * Speedometer error: the car's speed against GPS speed, as a percentage of GPS speed (positive
 * means the car reads fast).
 *
 * GPS speed arrives once a second and about a second late, so comparing single readings while
 * accelerating or braking gives errors of 20% or more that aren't real. Only readings taken at a
 * steady speed above [minKmh] count, and they are averaged. Between those the last figure stands:
 * the error is a property of the car, not of the moment.
 */
class SpeedometerError(private val minKmh: Double = 30.0) {
    private var error = Double.NaN
    private var prevGps = Double.NaN
    private var prevObd = Double.NaN

    /**
     * Feed one GPS speed and the car's speed at that moment, both km/h. [obdKmh] is null when the
     * car's reading is missing or stale; the average then starts over, since there's nothing to
     * compare. Returns the new average when this reading counted towards it, otherwise null.
     */
    @Synchronized fun update(gpsKmh: Double, obdKmh: Double?): Double? {
        val steady = obdKmh != null && kotlin.math.abs(gpsKmh - prevGps) < 1.5 && kotlin.math.abs(obdKmh - prevObd) < 1.5
        prevGps = gpsKmh; prevObd = obdKmh ?: Double.NaN
        if (obdKmh == null) { error = Double.NaN; return null }
        if (!steady || gpsKmh < minKmh) return null
        val e = (obdKmh - gpsKmh) / gpsKmh * 100
        error = if (error.isNaN()) e else error + 0.15 * (e - error)
        return error
    }
}

/**
 * The middle of the last three readings, which removes a spike that lasts a single reading.
 *
 * Used for estimated boost. When the throttle snaps open the airflow sensor sees the manifold
 * filling up, a burst of air that never reaches the cylinders, and airflow and RPM are read a
 * moment apart. Either gives one wild figure: +11 psi was logged on an engine with no turbo.
 *
 * That only works when readings come quickly. On an old K-line car each sensor is read once every
 * second or two, so "the last three" would span several seconds: the gauge would show where boost
 * was a while ago and miss short events altogether. When readings are more than [maxGapMs] apart
 * the filter steps aside and passes each one straight through.
 */
class SpikeFilter(private val maxGapMs: Long = 700) {
    private val recent = ArrayDeque<Double>()
    private var lastInputs: Any? = null
    private var lastMs = 0L

    /**
     * Add a reading and return the filtered value. [inputs] identifies the raw readings [value] is
     * worked out from: the caller may run several times between new readings, and repeats mustn't
     * fill the window with copies of one sample.
     */
    fun add(inputs: Any, nowMs: Long, value: () -> Double): Double {
        if (inputs != lastInputs) {
            lastInputs = inputs
            if (nowMs - lastMs > maxGapMs) recent.clear()
            lastMs = nowMs
            recent.addLast(value())
            if (recent.size > 3) recent.removeFirst()
        }
        return recent.sorted()[recent.size / 2]
    }

    fun clear() { recent.clear(); lastInputs = null; lastMs = 0 }
}
