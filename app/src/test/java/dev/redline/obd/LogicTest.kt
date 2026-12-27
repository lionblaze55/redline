/*
 * Tests for the small pure classes ObdManager delegates to. They need no simulator and no
 * connection, so each rule is pinned down directly: what gets polled, when a speedometer error
 * counts, what the spike filter lets through, and how live terrain behaves.
 */
package dev.redline.obd

import dev.redline.obd.core.PollPlan
import dev.redline.obd.core.PollScheduler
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
        assertEquals("oil temperature isn't supported", listOf(0x0C, 0x05), plan(setOf("01.0C", "01.05", "01.5C")).screen)
        assertTrue(plan(emptySet()).pids.isEmpty())
    }

    @Test fun `calculated values pull in their inputs from the best source the car has`() {
        assertEquals(setOf(0x10, 0x0D), plan(setOf("calc.economy")).pids)
        assertEquals("the fuel-rate PID wins over airflow", setOf(0x5E, 0x0D), plan(setOf("calc.economy"), car + 0x5E).pids)
        // No airflow sensor: speed-density needs manifold pressure, RPM and intake temperature.
        assertEquals(setOf(0x0B, 0x0C, 0x0F), plan(setOf("calc.power"), setOf(0x0B, 0x0C, 0x0F)).pids)
    }

    @Test fun `alerts and recording keep sensors read while off screen`() {
        val alert = listOf(AlertRule("a", "01.05", above = true, threshold = 110.0), AlertRule("off", "01.0F", true, 60.0, enabled = false))
        assertEquals(listOf(0x05), plan(emptySet(), alerts = alert).screen)
        assertEquals("a recorded drive holds everything", car, plan(setOf("01.0C"), recording = true).pids)
    }

    /** Runs the scheduler for [requests] requests and returns how often each sensor was read. */
    private fun reads(p: PollPlan, max: Int, requests: Int, moving: Set<Int>, dead: Set<Int> = emptySet()): Map<Int, Int> {
        val s = PollScheduler(); var n = 0.0
        val out = HashMap<Int, Int>()
        repeat(requests) {
            for (pid in s.next(p, max)!!.pids) {
                out[pid] = (out[pid] ?: 0) + 1
                s.result(PollScheduler.key(pid), if (pid in dead) null else if (pid in moving) n++ else 42.0)
            }
        }
        return out
    }

    /** The sensors a 1998 Volvo S70 has, and the ones that move while driving. */
    private val volvo = setOf(0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x14, 0x15)
    private val driving = setOf(0x04, 0x06, 0x0C, 0x0D, 0x0E, 0x10, 0x11, 0x14, 0x15)
    private val dash = setOf("01.0C", "01.0D", "01.05", "calc.boostest", "calc.economy")

    @Test fun `a car that answers one sensor at a time still gets a quick rev counter and a full log`() {
        val r = reads(plan(dash, volvo, recording = true), max = 1, requests = 400, moving = driving)
        println("S70, share of readings: " + r.toSortedMap().map { (k, v) -> "%02X every %.1f".format(k, 400.0 / v) })
        assertEquals("every sensor the car has is read", volvo, r.keys)
        assertTrue("engine speed at least every 6th reading: $r", r[0x0C]!! >= 400 / 6)
        assertTrue("no sensor waits longer than 80 readings: $r", r.values.min() >= 400 / 80)
        assertTrue("moving sensors before still ones: $r", r[0x0E]!! > 2 * r[0x07]!!)
    }

    @Test fun `airflow always goes with engine speed`() {
        val p = plan(dash, volvo, recording = true)
        val one = PollScheduler(); var n = 0.0
        val order = (1..300).map { one.next(p, 1)!!.also { r -> r.pids.forEach { one.result(PollScheduler.key(it), if (it in driving) n++ else 42.0) } } }
        for (i in 0 until 299) if (order[i].pids == listOf(0x0C)) {
            assertTrue("nothing is calculated until airflow is in", order[i].halfPair)
            assertEquals(listOf(0x10), order[i + 1].pids)
        }
        val six = PollScheduler()
        repeat(50) { val r = six.next(p, 6)!!; assertEquals(0x0C in r.pids, 0x10 in r.pids); assertFalse(r.halfPair); assertTrue(r.pids.size <= 6) }
        // No airflow meter: manifold pressure goes with it instead.
        val map = PollScheduler(); val q = plan(setOf("calc.power"), setOf(0x0B, 0x0C, 0x0F))
        assertTrue((1..9).map { map.next(q, 1)!!.pids.single() }.zipWithNext().all { (a, b) -> a != 0x0C || b == 0x0B })
    }

    @Test fun `a modern car gets the important sensors in most requests`() {
        val many = (0x04..0x1F).filter { dev.redline.obd.core.obd.Pids.dataLength(it) != null }.toSet() + volvo
        val r = reads(plan(dash, many, recording = true), max = 6, requests = 100, moving = driving)
        for (lead in listOf(0x0C, 0x0D, 0x10)) assertTrue("$lead: $r", r[lead]!! >= 66)
        assertEquals(many.filter { it in dev.redline.obd.core.obd.Pids.byPid }.toSet(), r.keys)
        assertTrue("requests are full: $r", r.values.sum() >= 595)
    }

    @Test fun `a sensor that never answers doesn't hold up the rest`() {
        val r = reads(plan(emptySet(), setOf(0x04, 0x0E), recording = true), max = 1, requests = 100, moving = setOf(0x0E), dead = setOf(0x04))
        assertTrue("$r", r[0x0E]!! > 70)
    }

    @Test fun `sensors with an unknown reply length and custom PIDs go alone`() {
        val c = dev.redline.obd.core.data.CustomPid("x", "X", "X", "221940", "", "A", 0.0, 1.0, "")
        val p = PollPlan(listOf(0x0C, 0x0D, 0x04, 0xEE), listOf(c), emptyList())
        val s = PollScheduler()
        val got = (1..12).map { s.next(p, 6)!! }
        assertTrue(got.any { it.pids == listOf(0xEE) })
        assertTrue(got.any { it.custom == c && it.pids.isEmpty() })
        assertTrue(got.all { it.pids.size == 1 || 0xEE !in it.pids })
        assertNull(s.next(PollPlan(emptyList(), emptyList(), emptyList()), 6))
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
