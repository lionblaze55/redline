/*
 * Tests for the small pure classes ObdManager delegates to. They need no simulator and no
 * connection, so each rule is pinned down directly: what gets polled, when a speedometer error
 * counts, what the spike filter lets through, and how live terrain behaves.
 */
package dev.redline.obd

import dev.redline.obd.core.PollPlan
import dev.redline.obd.core.data.AlertRule
import dev.redline.obd.core.perf.LiveTerrain
import dev.redline.obd.core.perf.SpeedometerError
import dev.redline.obd.core.perf.SpikeFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    private val car = setOf(0x04, 0x05, 0x0C, 0x0D, 0x0F, 0x10, 0x11, 0x2F, 0x44)

    private fun plan(keys: Set<String>, supported: Set<Int> = car, alerts: List<AlertRule> = emptyList(), recording: Boolean = false) =
        PollPlan.of(keys, supported, emptyList(), alerts, recording)

    @Test fun `only what is on screen is polled, and only if the car has it`() {
        val p = plan(setOf("01.0C", "01.05", "01.5C"))
        assertEquals(listOf(0x0C), p.fast)
        assertEquals("coolant changes slowly; oil temperature isn't supported", listOf(0x05), p.slow)
    }

    @Test fun `calculated values pull in their inputs from the best source the car has`() {
        assertEquals(setOf(0x10, 0x0D), plan(setOf("calc.economy")).fast.toSet())
        assertEquals("the fuel-rate PID wins over airflow", setOf(0x5E, 0x0D), plan(setOf("calc.economy"), car + 0x5E).fast.toSet())
        // No airflow sensor: speed-density needs manifold pressure, RPM and intake temperature.
        val noMaf = plan(setOf("calc.power"), setOf(0x0B, 0x0C, 0x0F))
        assertEquals(setOf(0x0B, 0x0C, 0x0F), (noMaf.fast + noMaf.slow).toSet())
    }

    @Test fun `alerts and recording keep sensors read while off screen`() {
        val alert = listOf(AlertRule("a", "01.05", above = true, threshold = 110.0), AlertRule("off", "01.0F", true, 60.0, enabled = false))
        assertEquals(listOf(0x05), plan(emptySet(), alerts = alert).slow)
        val rec = plan(emptySet(), recording = true)
        assertTrue((rec.fast + rec.slow).containsAll(listOf(0x0C, 0x0D, 0x05, 0x04, 0x11, 0x10)))
        assertTrue(plan(emptySet()).let { it.fast.isEmpty() && it.slow.isEmpty() })
    }

    @Test fun `while recording, every other sensor the car has is wanted in the background`() {
        assertTrue("nothing extra when not recording", plan(setOf("01.0C")).background.isEmpty())
        // On screen or core: RPM, speed, coolant, load, throttle, airflow, intake temp. The rest are background.
        assertEquals(listOf(0x2F, 0x44), plan(setOf("01.0C", "01.0F"), recording = true).background)
    }

    @Test fun `spare room in a cycle goes to background sensors`() {
        assertEquals("one at a time: one extra per three on screen", 1, PollPlan.backgroundBudget(5, 1))
        assertEquals(2, PollPlan.backgroundBudget(6, 1))
        assertEquals(1, PollPlan.backgroundBudget(1, 1))
        assertEquals("five on screen leaves one free seat, so add a request", 7, PollPlan.backgroundBudget(5, 6))
        assertEquals("three free seats cost nothing", 3, PollPlan.backgroundBudget(3, 6))
        assertEquals(6, PollPlan.backgroundBudget(6, 6))
    }

    @Test fun `background sensors that change are read more often than ones that don't`() {
        val s = dev.redline.obd.core.BackgroundScheduler()
        val pids = listOf(0x06, 0x0E, 0x2F, 0x31) // trim and timing move; fuel level and distance don't
        val reads = HashMap<Int, Int>()
        var n = 0
        repeat(200) {
            for (pid in s.pick(pids, 1)) {
                reads[pid] = (reads[pid] ?: 0) + 1
                s.result(pid, if (pid == 0x06 || pid == 0x0E) (n++).toDouble() else 42.0)
            }
        }
        assertEquals(200, reads.values.sum())
        assertTrue("every sensor is still read: $reads", pids.all { (reads[it] ?: 0) >= 10 })
        assertTrue("moving ones several times as often: $reads", reads[0x06]!! > 3 * reads[0x2F]!! && reads[0x0E]!! > 3 * reads[0x31]!!)
        // A sensor that starts moving gets its share back.
        val before = reads[0x2F]!!
        repeat(40) { for (pid in s.pick(pids, 1)) { reads[pid] = reads[pid]!! + 1; s.result(pid, (n++).toDouble()) } }
        assertTrue(reads[0x2F]!! - before >= 8)
        // One that never answers doesn't hold up the rest.
        val t = dev.redline.obd.core.BackgroundScheduler()
        val got = (1..40).flatMap { t.pick(listOf(1, 2), 1).onEach { p -> t.result(p, if (p == 1) null else it.toDouble()) } }
        assertTrue(got.count { it == 2 } > 25)
    }

    @Test fun `requests hold at most six sensors, and unknown lengths go alone`() {
        val b = PollPlan.batches(listOf(0x04, 0x05, 0x0C, 0x0D, 0x0F, 0x10, 0x11, 0xEE), 9)
        assertEquals(listOf(6, 1, 1), b.map { it.size })
        assertEquals(listOf(0xEE), b.last())
    }

    @Test fun `speedometer error counts only steady readings above town speed`() {
        val s = SpeedometerError()
        assertNull("first reading: nothing to call steady yet", s.update(80.0, 82.0))
        assertEquals(2.5, s.update(80.0, 82.0)!!, 0.01)
        assertNull("braking", s.update(60.0, 82.0))
        assertNull("steady but slow", s.also { it.update(20.0, 21.0) }.update(20.0, 21.0))
        assertNull("no reading from the car", s.update(80.0, null))
        // After a gap the average starts again rather than mixing in the old figure.
        s.update(100.0, 110.0)
        assertEquals(10.0, s.update(100.0, 110.0)!!, 0.01)
    }

    @Test fun `the spike filter drops one wild reading and ignores repeats`() {
        val f = SpikeFilter()
        assertEquals(-60.0, f.add(1, 1_000) { -60.0 }, 0.0)
        assertEquals("with two readings, the later one", -58.0, f.add(2, 1_200) { -58.0 }, 0.0)
        assertEquals("one spike doesn't show", -58.0, f.add(3, 1_400) { 77.0 }, 0.0)
        var ran = false
        assertEquals(-58.0, f.add(3, 1_500) { ran = true; 99.0 }, 0.0)
        assertFalse("the same readings again aren't a new sample", ran)
        // A real change gets through once it has lasted two readings.
        assertEquals(77.0, f.add(4, 1_600) { 80.0 }, 0.0)
        f.clear()
        assertEquals(5.0, f.add(4, 1_700) { 5.0 }, 0.0)
    }

    @Test fun `on a slow car the spike filter passes readings straight through`() {
        // K-line: one reading every second or two. Holding back for a median would show boost from seconds ago.
        val f = SpikeFilter()
        assertEquals(-70.0, f.add(1, 1_000) { -70.0 }, 0.0)
        assertEquals(20.0, f.add(2, 2_800) { 20.0 }, 0.0)
        assertEquals(-65.0, f.add(3, 4_500) { -65.0 }, 0.0)
    }

    @Test fun `outside air pressure follows altitude`() {
        assertEquals(101.3, dev.redline.obd.core.perf.SpeedDensity.airPressureKpa(0.0), 0.1)
        assertEquals(97.9, dev.redline.obd.core.perf.SpeedDensity.airPressureKpa(290.0), 0.2) // about 950 ft
        assertEquals(84.6, dev.redline.obd.core.perf.SpeedDensity.airPressureKpa(1500.0), 0.3)
    }

    @Test fun `airflow is read straight after engine speed`() {
        val p = plan(setOf("01.10", "01.11", "01.0C", "01.0D", "calc.boostest"))
        assertEquals(p.fast.indexOf(0x0C) + 1, p.fast.indexOf(0x10))
    }

    @Test fun `live terrain counts a climb, and carries it over when the altitude source changes`() {
        val t = LiveTerrain()
        assertFalse(t.active)
        // 5% climb at 20 m/s for a minute on GPS altitude: 60 m up.
        for (i in 0..60) t.update(i * 1000L, null, 100 + i.toDouble(), 20.0, i * 20.0)
        assertTrue(t.active && t.gradeValid)
        assertEquals(5.0, t.gradePct, 1.0)
        assertTrue("climb ${t.climbM}", t.climbM in 50.0..62.0)
        val soFar = t.climbM
        // The barometer starts reporting (a different level, as it isn't anchored): no jump, totals kept.
        for (i in 61..90) t.update(i * 1000L, 500.0, 160.0, 20.0, i * 20.0)
        assertEquals(soFar, t.climbM, 1.0)
        // Readings arriving faster than once a second are ignored.
        t.update(90_100L, 900.0, 160.0, 20.0, 1810.0)
        assertEquals(soFar, t.climbM, 1.0)
        t.restart()
        assertFalse(t.active)
    }
}
