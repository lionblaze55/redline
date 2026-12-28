package dev.redline.obd.core

import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.obd.Calculated
import dev.redline.obd.core.perf.LiveTerrain
import dev.redline.obd.core.perf.SpeedDensity
import dev.redline.obd.core.perf.SpeedometerError
import dev.redline.obd.core.perf.SpikeFilter

/**
 * Works out everything the car doesn't report itself: boost, air/fuel ratio, power, fuel use, range,
 * grade, speedometer error, and the trip computer's running totals.
 *
 * [ObdManager] calls [calculate] after every reading and puts the result on the gauges. This class
 * knows nothing about connections or screens. It takes readings in and gives values back, all in
 * metric units.
 *
 * To add a calculated value, follow "Add a calculated value" in the wiki's Code recipes page. The
 * formulas are explained for users on the Calculated values page.
 */
class DriveComputer {

    /** Distance since the trip was last reset, km. */
    var distanceKm = 0.0; private set
    /** Fuel used since the trip was last reset, litres. */
    var fuelL = 0.0; private set
    private var seconds = 0.0
    private var lastCalculated = 0L

    // Grade and climb from phone altitude (barometer preferred, GPS otherwise).
    private val terrain = LiveTerrain()
    // Estimated boost with one-sample airflow spikes taken out.
    private val boostEstimate = SpikeFilter()
    private val speedometer = SpeedometerError()

    /**
     * Altitude from the phone's barometer in metres, before it is lined up with GPS. NaN without a
     * barometer. Climb and grade use this one, because lining it up moves the level, which would look
     * like a hill.
     */
    @Volatile var barometerM = Double.NaN

    /** Call when a connection starts, so the time spent disconnected isn't counted as driving. */
    fun startClock(nowMs: Long) { lastCalculated = nowMs }

    /** Zero the trip totals. */
    fun resetTrip() {
        distanceKm = 0.0; fuelL = 0.0; seconds = 0.0
        terrain.restart()
    }

    /**
     * The average difference between the car's speed and GPS, in percent, or null if this pair of
     * readings didn't count towards it. [carKmh] is null when the car's speed isn't being read.
     */
    fun speedometerError(gpsKmh: Double, carKmh: Double?): Double? = speedometer.update(gpsKmh, carKmh)

    /**
     * Work out every calculated value that [v] has the inputs for.
     *
     * [v] must hold only current readings. A sensor that is no longer being read has to be left out,
     * or distance and fuel would keep adding up from a frozen number.
     *
     * [estimateBoost] asks for the airflow-based boost estimate on a car whose profile isn't marked
     * as turbocharged. [useGpsSpeed] lets GPS stand in for the car's speed, for when the car's signal
     * is lost on the move.
     */
    fun calculate(
        v: Map<String, Double>, car: VehicleProfile, nowMs: Long,
        estimateBoost: Boolean = false, useGpsSpeed: Boolean = false,
    ): Map<String, Double> {
        // At most 2 s, so a pause in the readings can't add a big jump to the totals.
        val dt = ((nowMs - lastCalculated) / 1000.0).coerceIn(0.0, 2.0)
        lastCalculated = nowMs
        val out = HashMap<String, Double>()
        boost(v, car, nowMs, estimateBoost, out)
        val fuelRate = airAndFuel(v, car, out)
        trip(v, fuelRate, dt, useGpsSpeed, out)
        grade(v, nowMs, out)
        range(v, car, out)
        return out
    }

    /** Boost: manifold pressure compared with the air outside, measured if possible, else estimated. */
    private fun boost(v: Map<String, Double>, car: VehicleProfile, nowMs: Long, estimate: Boolean, out: MutableMap<String, Double>) {
        // Many cars (the 1998 Volvo S70 among them) don't report barometric pressure, so fall back on
        // the phone's barometer, then GPS altitude, then sea level. At 1,500 m the difference from sea
        // level is 2.3 psi, which would otherwise show as missing boost.
        val altitude = barometerM.takeIf { !it.isNaN() } ?: v[Calculated.GPS_ALT.key]
        val outside = v["01.33"] ?: altitude?.let { SpeedDensity.airPressureKpa(it) } ?: 101.3

        val manifold = v["01.0B"]
        if (manifold != null) {
            out[Calculated.BOOST.key] = manifold - outside
            boostEstimate.clear()
            return
        }
        // No manifold pressure sensor: turn airflow back into the pressure that would produce it
        // (speed-density run backwards).
        val air = v["01.10"]; val rpm = v["01.0C"]
        if ((car.turbo || estimate) && air != null && rpm != null && rpm > 400 && car.displacementL > 0) {
            // The filter drops the one-sample burst a snapped-open throttle gives; see SpikeFilter.
            val boost = boostEstimate.add(air to rpm, nowMs) { SpeedDensity.mapKpa(air, rpm, v["01.0F"] ?: 25.0, car) - outside }
            // Without a turbo the manifold can't go above outside air pressure.
            out[Calculated.BOOST_EST.key] = if (car.turbo) boost else boost.coerceAtMost(0.0)
        } else boostEstimate.clear()
    }

    /** Air/fuel ratio, airflow, power, torque and fuel use. Returns the fuel rate in L/h, or null if unknown. */
    private fun airAndFuel(v: Map<String, Double>, car: VehicleProfile, out: MutableMap<String, Double>): Double? {
        val fuel = car.fuelType
        (v["01.44"] ?: v["01.24"])?.let { lambda -> out[Calculated.AFR.key] = lambda * fuel.stoich }

        // The ignition can be on with the engine stopped (just switched off, or stalled). The airflow
        // sensor still reads a little then, which isn't fuel being burned or power being made.
        val stopped = v["01.0C"]?.let { it < 50 } == true

        // Airflow: the sensor if the car has one, otherwise speed-density from manifold pressure, engine
        // speed and intake temperature.
        val air = v["01.10"] ?: run {
            val rpm = v["01.0C"]; val manifold = v["01.0B"]
            if (rpm == null || manifold == null) null
            else SpeedDensity.mafGs(rpm, manifold, v["01.0F"] ?: 25.0, car).also { out[Calculated.MAF_EST.key] = it }
        }
        // About 1.32 hp per g/s of air on petrol; 1 hp = 0.7457 kW. A rule of thumb that is fine for
        // comparing runs but isn't a dyno figure.
        if (air != null) out[Calculated.POWER.key] = if (stopped) 0.0 else air * 1.32 * 0.7457 * (14.7 / fuel.stoich).coerceAtMost(1.6)

        val torquePercent = v["01.62"]; val referenceTorque = v["01.63"]
        if (torquePercent != null && referenceTorque != null) out[Calculated.TORQUE_EST.key] = torquePercent / 100 * referenceTorque

        // Fuel: the car's own figure if it gives one, otherwise airflow ÷ air/fuel ratio ÷ fuel density.
        val rate = v["01.5E"] ?: air?.let { if (stopped) 0.0 else it * 3600.0 / (fuel.stoich * fuel.densityGL) } ?: return null
        out[Calculated.FUEL_RATE.key] = rate
        // L/100 km means nothing when barely moving. NaN shows as "—".
        v["01.0D"]?.let { speed -> out[Calculated.ECONOMY.key] = if (speed > 3) rate / speed * 100 else Double.NaN }
        return rate
    }

    /** Add [dt] seconds of driving to the trip totals. */
    private fun trip(v: Map<String, Double>, fuelRate: Double?, dt: Double, useGpsSpeed: Boolean, out: MutableMap<String, Double>) {
        val speed = v["01.0D"] ?: v[Calculated.GPS_SPEED.key]?.takeIf { useGpsSpeed }
        if (speed != null) distanceKm += speed * dt / 3600.0
        if (fuelRate != null) fuelL += fuelRate * dt / 3600.0
        seconds += dt
        out[Calculated.TRIP_DISTANCE.key] = distanceKm
        out[Calculated.TRIP_FUEL.key] = fuelL
        out[Calculated.TRIP_TIME.key] = seconds
        tripL100()?.let { out[Calculated.TRIP_ECONOMY.key] = it }
        if (seconds > 5) out[Calculated.TRIP_AVG_SPEED.key] = distanceKm / seconds * 3600
    }

    /** This trip's average consumption in L/100 km, or null before the first 100 m. */
    private fun tripL100(): Double? = if (distanceKm > 0.1) fuelL / distanceKm * 100 else null

    /** Grade and climb from the phone's altitude; see [LiveTerrain]. */
    private fun grade(v: Map<String, Double>, nowMs: Long, out: MutableMap<String, Double>) {
        val speedMs = (v["01.0D"] ?: v[Calculated.GPS_SPEED.key])?.div(3.6) ?: Double.NaN
        terrain.update(nowMs, barometerM.takeIf { !it.isNaN() }, v[Calculated.GPS_ALT.key], speedMs, distanceKm * 1000)
        if (!terrain.active) return
        if (terrain.gradeValid) out[Calculated.GRADE.key] = terrain.gradePct
        out[Calculated.TRIP_CLIMB.key] = terrain.climbM
        out[Calculated.TRIP_DESCENT.key] = terrain.descentM
    }

    /** Range: remaining fuel at this trip's consumption, or a cautious 10 L/100 km for the first 2 km. */
    private fun range(v: Map<String, Double>, car: VehicleProfile, out: MutableMap<String, Double>) {
        val level = v["01.2F"] ?: return
        val l100 = tripL100()?.takeIf { distanceKm > 2 } ?: 10.0
        out[Calculated.RANGE.key] = level / 100 * car.tankL / l100 * 100
    }

    companion object {
        /** The values that come from engine sensors. They disappear from the gauges when their inputs do. */
        val FROM_ENGINE = setOf(
            Calculated.BOOST.key, Calculated.BOOST_EST.key, Calculated.AFR.key, Calculated.MAF_EST.key, Calculated.POWER.key,
            Calculated.TORQUE_EST.key, Calculated.FUEL_RATE.key, Calculated.ECONOMY.key, Calculated.RANGE.key,
        )
    }
}
