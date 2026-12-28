package dev.redline.obd

import dev.redline.obd.core.DriveComputer
import dev.redline.obd.core.data.VehicleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The calculated values, straight from readings. No connection or simulator is involved. */
class DriveComputerTest {
    private val car = VehicleProfile("s70", "S70", displacementL = 2.4, turbo = true)
    private val computer = DriveComputer().apply { startClock(0) }

    /** Feed the same readings once a second for [seconds], and return the last result. */
    private fun drive(seconds: Int, vararg readings: Pair<String, Double>): Map<String, Double> {
        var out = emptyMap<String, Double>()
        for (s in 1..seconds) out = computer.calculate(mapOf(*readings), car, nowMs = s * 1000L)
        return out
    }

    @Test fun `trip totals add up`() {
        // 36 km/h for 100 s is 1 km. 3.6 L/h for 100 s is 0.1 L, so 10 L/100 km.
        val out = drive(100, "01.0D" to 36.0, "01.5E" to 3.6)
        assertEquals(1.0, out["trip.distance"]!!, 1e-6)
        assertEquals(0.1, out["trip.fuel"]!!, 1e-6)
        assertEquals(10.0, out["trip.economy"]!!, 1e-6)
        computer.resetTrip()
        assertEquals(0.0, computer.distanceKm, 0.0)
    }

    @Test fun `a pause in the readings doesn't add a jump`() {
        computer.calculate(mapOf("01.0D" to 100.0), car, nowMs = 1_000)
        computer.calculate(mapOf("01.0D" to 100.0), car, nowMs = 60_000)
        assertTrue("at most 2 s are counted", computer.distanceKm < 100.0 / 3600 * 3.1)
    }

    @Test fun `boost is measured against the outside air`() {
        assertEquals(50.0, drive(1, "01.0B" to 150.0, "01.33" to 100.0)["calc.boost"]!!, 1e-6)
        computer.barometerM = 1_500.0 // about 84.6 kPa up there
        assertEquals(65.4, drive(1, "01.0B" to 150.0)["calc.boost"]!!, 0.5)
    }

    @Test fun `a stopped engine burns nothing, whatever the airflow sensor says`() {
        val out = drive(1, "01.0C" to 0.0, "01.10" to 2.0)
        assertEquals(0.0, out["calc.fuelrate"]!!, 0.0)
        assertEquals(0.0, out["calc.power"]!!, 0.0)
    }

    @Test fun `values without their inputs are left out`() {
        val out = drive(1, "01.05" to 90.0)
        for (key in DriveComputer.FROM_ENGINE) assertFalse(key, key in out)
    }

    @Test fun `GPS stands in for speed only when asked`() {
        val readings = mapOf("gps.speed" to 36.0)
        computer.calculate(readings, car, nowMs = 1_000)
        assertEquals(0.0, computer.distanceKm, 0.0)
        computer.calculate(readings, car, nowMs = 2_000, useGpsSpeed = true)
        assertEquals(0.01, computer.distanceKm, 1e-6)
    }
}
