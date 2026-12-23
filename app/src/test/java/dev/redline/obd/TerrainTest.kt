/*
 * Tests for the terrain analysis and physics fuel model (core/perf/Terrain.kt): climb counting that
 * ignores altitude noise, live grade, the fuel model's absolute level for a typical car, and the
 * whole drive analysis on a synthetic recorded drive.
 */
package dev.redline.obd

import dev.redline.obd.core.data.SessionData
import dev.redline.obd.core.data.SessionSummary
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.perf.AltitudeDestepper
import dev.redline.obd.core.perf.ClimbCounter
import dev.redline.obd.core.perf.Dyno
import dev.redline.obd.core.perf.DriveAnalysis
import dev.redline.obd.core.perf.FuelModel
import dev.redline.obd.core.perf.GradeEstimator
import dev.redline.obd.core.perf.SpeedPressureFit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin
import kotlin.random.Random

class TerrainTest {
    private val car = VehicleProfile("t", "Test car") // 1500 kg, Cd·A 0.65, petrol

    @Test
    fun `climb counter ignores GPS noise on flat ground`() {
        val rnd = Random(1)
        val c = ClimbCounter.gps()
        repeat(600) { c.add(100 + rnd.nextDouble(-2.0, 2.0)) }
        assertEquals(0.0, c.climbM, 0.001)
        assertEquals(0.0, c.descentM, 0.001)
    }

    @Test
    fun `climb counter measures a real hill through the noise`() {
        val rnd = Random(2)
        val c = ClimbCounter.gps()
        for (i in 0..1000) c.add(i * 0.1 + rnd.nextDouble(-1.5, 1.5)) // 100 m up
        for (i in 0..500) c.add(100 - i * 0.1 + rnd.nextDouble(-1.5, 1.5)) // 50 m down
        assertTrue("climb ${c.climbM}", c.climbM in 95.0..106.0)
        assertTrue("descent ${c.descentM}", c.descentM in 44.0..56.0)
    }

    @Test
    fun `grade estimator finds a 5 percent slope`() {
        val g = GradeEstimator(0.5)
        var d = 0.0
        repeat(60) { d += 20.0; g.add(d, d * 0.05) } // 20 m/s, rising 5 m per 100 m
        assertTrue(g.valid)
        assertEquals(5.0, g.gradePct, 0.3)
    }

    @Test
    fun `grade is held while stopped`() {
        val g = GradeEstimator(0.5)
        var d = 0.0
        repeat(30) { d += 20.0; g.add(d, -d * 0.04) }
        val before = g.gradePct
        repeat(30) { g.add(d, -d * 0.04 + 0.5) } // stationary, altitude drifting
        assertEquals(before, g.gradePct, 1e-9)
    }

    @Test
    fun `steady 100 km per h on the flat uses a realistic amount of fuel`() {
        val n = 3600
        val v = DoubleArray(n) { 100 / 3.6 }
        val (litres, e) = FuelModel.expected(v, DoubleArray(n), BooleanArray(n) { true }, car)
        // 100 km in an hour: a mid-size petrol sedan does roughly 6–9 L/100 km at this speed.
        assertTrue("got $litres L/100 km", litres in 6.0..9.0)
        assertTrue("air resistance should dominate at 100 km/h", e.aeroJ > e.rollingJ)
        assertEquals(0.0, e.climbJ, 1e-6)
    }

    @Test
    fun `climbing costs the potential energy and descending saves fuel`() {
        val n = 600
        val v = DoubleArray(n) { 20.0 }        // 72 km/h for 10 minutes = 12 km
        val flat = FuelModel.expected(v, DoubleArray(n), BooleanArray(n) { true }, car).first
        val up = FuelModel.expected(v, DoubleArray(n) { 1.0 }, BooleanArray(n) { true }, car).first   // +120 m
        val down = FuelModel.expected(v, DoubleArray(n) { -1.0 }, BooleanArray(n) { true }, car).first
        // m·g·h = 1500 × 9.81 × 120 = 1.77 MJ at the wheels ≈ 0.25 L of petrol through a 21% efficient engine.
        assertTrue("extra for climbing ${up - flat}", (up - flat) in 0.18..0.32)
        assertTrue(down < flat)
    }

    @Test
    fun `calibration factor scales the expected fuel`() {
        val n = 300
        val v = DoubleArray(n) { 15.0 }
        val base = FuelModel.expected(v, DoubleArray(n), BooleanArray(n) { true }, car).first
        val scaled = FuelModel.expected(v, DoubleArray(n), BooleanArray(n) { true }, car.copy(fuelModelFactor = 1.2)).first
        assertEquals(base * 1.2, scaled, 1e-9)
    }

    @Test
    fun `dyno gives the same power uphill and downhill once grade is known`() {
        val p = VehicleProfile("p", "Test", weightKg = 1500.0, cdA = 0.0, rollingResistance = 0.0)
        // The engine pushes with a constant 4500 N, in a fixed gear (150 rpm per m/s). On a slope
        // gravity takes g·sinθ off (or adds it to) the acceleration, so a pull uphill is slower and
        // one downhill faster, but at any given rpm the power is the same.
        fun pull(grade: Double, told: Double = grade): Dyno.Result {
            val a = 3.0 - 9.81 * sin(kotlin.math.atan(grade / 100))
            return Dyno.compute((0..60).map { i ->
                val ms = i * 250L
                val v = 20 + a * ms / 1000
                Dyno.Sample(ms, v * 3.6, v * 150, told)
            }, p)!!
        }
        val up = pull(5.0); val down = pull(-5.0); val flat = pull(0.0)
        // Power = 4500 N × speed, and speed = rpm / 150, so at 4,125 rpm: 4500 × 27.5 = 123.75 kW.
        fun at(r: Dyno.Result) = r.points.first { it.rpm == 4125.0 }.kw
        assertEquals(123.75, at(flat), 1.5)
        assertEquals(at(flat), at(up), 1.5)
        assertEquals(at(flat), at(down), 1.5)
        assertEquals(5.0, up.avgGradePct, 1e-9)
        // Without the correction the uphill pull reads about 16% low (2.51 vs 3 m/s²).
        assertTrue(at(pull(5.0, told = 0.0)) < at(flat) * 0.87)
    }

    @Test
    fun `barometer re-anchoring is not counted as a climb`() {
        val d = AltitudeDestepper()
        val c = ClimbCounter.barometer()
        // Reads 120 m relative, then GPS anchors it to 480 m in one step, then a real 10 m rise.
        (0 until 30).forEach { c.add(d.add(120.0)) }
        (0 until 30).forEach { c.add(d.add(480.0)) }
        (0 until 30).forEach { c.add(d.add(480.0 + it / 3.0)) }
        assertTrue("climb ${c.climbM}", c.climbM in 8.0..10.5)
    }

    @Test
    fun `drive analysis over a hilly recorded drive`() {
        // 20 minutes at a steady 60 km/h over one 60 m hill, altitude from GPS with a little noise.
        val rnd = Random(3)
        val secs = 1200
        val t = LongArray(secs) { it * 1000L }
        val speed = FloatArray(secs) { 60f }
        val alt = FloatArray(secs) { (200 + 60 * sin(Math.PI * it / secs) + rnd.nextDouble(-1.0, 1.0)).toFloat() }
        val summary = SessionSummary("x", 0, secs.toLong(), 20.0, 1.6, 60.0, "", "", "", listOf("01.0D", "gps.alt"), 0)
        val data = SessionData(summary, mapOf("01.0D" to (t to speed), "gps.alt" to (t to alt)))
        val a = DriveAnalysis.of(data, car)
        assertEquals(20.0, a.distanceKm, 0.1)
        assertTrue("climb ${a.climbM}", a.climbM in 52.0..66.0)
        assertTrue("descent ${a.descentM}", a.descentM in 52.0..66.0)
        assertEquals("GPS", a.altitudeSource)
        assertTrue(a.steepestClimbPct > 0.5 && a.steepestDescentPct > 0.5)
        assertTrue(a.expectedFuelL > 0.5 && a.expectedFuelL < 2.5)
        assertEquals(a.actualFuelL / a.expectedFuelL - 1, a.deviation, 1e-9)
    }

    @Test
    fun `drive analysis without altitude still estimates fuel`() {
        val t = LongArray(600) { it * 1000L }
        val speed = FloatArray(600) { 80f }
        val summary = SessionSummary("y", 0, 600, 13.3, 0.0, 80.0, "", "", "", listOf("01.0D"), 0)
        val a = DriveAnalysis.of(SessionData(summary, mapOf("01.0D" to (t to speed))), car)
        assertTrue(a.climbM.isNaN())
        assertTrue(a.expectedFuelL > 0)
        assertTrue("no fuel reported, so no deviation", a.deviation.isNaN())
    }

    @Test
    fun `small GPS anchoring steps don't count as climb when the raw barometer was logged`() {
        val n = 300
        val t = LongArray(n) { it * 1000L }
        val anchored = FloatArray(n) { if (it < 60) 100f else 110f } // 10 m step at the first GPS fix
        val raw = FloatArray(n) { 100f }
        val summary = SessionSummary("z", 0, 300, 5.0, 0.0, 60.0, "", "", "", emptyList(), 0)
        val data = SessionData(summary, mapOf("01.0D" to (t to FloatArray(n) { 60f }), "baro.alt" to (t to anchored), "baro.raw" to (t to raw)))
        assertEquals(0.0, DriveAnalysis.of(data, car).climbM, 0.01)
    }

    @Test
    fun `a fuel total that covers part of the drive isn't compared`() {
        val n = 600
        val t = LongArray(n) { it * 1000L }
        val maf = LongArray(100) { it * 1000L }
        val summary = SessionSummary("w", 0, 600, 10.0, 0.3, 60.0, "", "", "", emptyList(), 0)
        val speed = "01.0D" to (t to FloatArray(n) { 60f })
        val part = DriveAnalysis.of(SessionData(summary, mapOf(speed, "01.10" to (maf to FloatArray(100) { 10f }))), car)
        assertTrue(part.fuelPartial && part.deviation.isNaN())
        val full = DriveAnalysis.of(SessionData(summary, mapOf(speed, "01.10" to (t to FloatArray(n) { 10f }))), car)
        assertTrue(!full.fuelPartial && !full.deviation.isNaN())
    }

    // A flat road driven as stop, 90 km/h, stop... In the car the barometer reads k·v² too high.
    private fun stopAndGo(n: Int) = FloatArray(n) { val p = it % 120; (when { p < 20 -> p / 20f; p < 80 -> 1f; p < 100 -> (100 - p) / 20f; else -> 0f }) * 90f }

    @Test
    fun `the barometer's rise with speed is measured against GPS and removed`() {
        val n = 900
        val rnd = Random(4)
        val speed = stopAndGo(n)
        val fit = SpeedPressureFit()
        var changedAtSpeed = false
        for (i in 0 until n) {
            val v = speed[i] / 3.6
            val before = fit.k
            fit.learn(v, 200 + 0.022 * v * v, 230 + rnd.nextDouble(-4.0, 4.0))
            if (fit.k != before && v >= 3) changedAtSpeed = true
        }
        assertEquals(0.022, fit.k, 0.004)
        assertTrue("the applied figure only moves while stopped", !changedAtSpeed)
        assertEquals(200.0, fit.correct(200 + 0.022 * 625, 25.0), 2.5)
    }

    @Test
    fun `speeding up and slowing down on a flat road isn't counted as climbing`() {
        val n = 900
        val rnd = Random(5)
        val t = LongArray(n) { it * 1000L }
        val speed = stopAndGo(n)
        val baro = FloatArray(n) { val v = speed[it] / 3.6; (200 + 0.022 * v * v).toFloat() }
        val gps = FloatArray(n) { 230f + rnd.nextDouble(-4.0, 4.0).toFloat() }
        val summary = SessionSummary("s", 0, n.toLong(), 12.0, 0.0, 90.0, "", "", "", emptyList(), 0)
        val series = mapOf("01.0D" to (t to speed), "baro.raw" to (t to baro))
        val without = DriveAnalysis.of(SessionData(summary, series), car)
        val with = DriveAnalysis.of(SessionData(summary, series + ("gps.alt" to (t to gps))), car)
        assertTrue("uncorrected ${without.climbM}", without.climbM > 80)
        assertTrue("corrected ${with.climbM}", with.climbM < 20)
    }

    @Test
    fun `no correction is made from a drive at one steady speed`() {
        val fit = SpeedPressureFit()
        for (i in 0 until 600) fit.learn(25.0, 300.0 + i * 0.1, 320.0 + i * 0.1 + (i % 7))
        fit.adoptNow()
        assertEquals(0.0, fit.k, 0.0)
    }
}
