/*
 * Tests for ObdManager's polling and trip computer against the simulator: what gets polled when
 * nothing relevant is on screen, and that the trip totals and each recording's own totals are right.
 */
package dev.redline.obd

import dev.redline.obd.core.CarStatus
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.ObdManager
import dev.redline.obd.core.data.AlertRule
import dev.redline.obd.core.data.AppSettings
import dev.redline.obd.core.data.SessionStore
import dev.redline.obd.core.transport.ConnectTarget
import dev.redline.obd.core.transport.DemoTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ObdManagerTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var car: DemoTransport
    /** Set to make every new connection fail, as when the adapter is asleep or unpowered. */
    @Volatile private var adapterGone = false
    /** Set to make the car stay silent on new connections too. */
    @Volatile private var carSilent = false

    private fun run(record: Boolean, rules: List<AlertRule> = emptyList(), block: suspend (ObdManager) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val m = ObdManager(
            scope, { _, _ -> if (adapterGone) throw java.io.IOException("adapter not found") else DemoTransport(legacyKLine = false, realisticTiming = false).also { car = it; it.ignitionOn = !carSilent } },
            { AppSettings(recordSessions = record) }, { emptyList() }, SessionStore(tmp.root), alertRules = { rules },
        )
        try {
            m.connect(TARGET)
            withTimeout(20_000) { m.state.first { it is ConnState.Connected } }
            block(m)
        } finally { m.disconnect(); scope.cancel() }
    }

    private suspend fun ObdManager.waitFor(key: String) = withTimeout(10_000) { values.first { it.containsKey(key) } }

    @Test fun `fuel is read for the whole recording even with no fuel gauge on screen`() = run(record = true) { m ->
        m.subscribe("dash", setOf("01.0C"))
        m.waitFor("01.5E")
        delay(500)
        assertTrue(m.values.value["trip.fuel"]!! > 0)
    }

    @Test fun `trip distance doesn't run on from a speed that is no longer read`() = run(record = false) { m ->
        m.subscribe("dash", setOf("01.0D"))
        withTimeout(30_000) { m.values.first { (it["01.0D"] ?: 0.0) > 5 && (it["trip.distance"] ?: 0.0) > 0 } }
        m.subscribe("dash", setOf("01.05"))
        delay(700)
        val before = m.values.value["trip.distance"]!!
        delay(1_000)
        assertEquals(before, m.values.value["trip.distance"]!!, 0.0)
    }

    @Test fun `road grade on its own polls speed`() = run(record = false) { m ->
        m.subscribe("dash", setOf("calc.grade"))
        m.waitFor("01.0D")
    }

    @Test fun `a sensor with an alert is read off screen, one with the alert off isn't`() = run(record = false, rules = listOf(
        AlertRule("a", "01.5C", above = true, threshold = 130.0),
        AlertRule("b", "01.0E", above = true, threshold = 130.0, enabled = false),
    )) { m ->
        m.subscribe("dash", setOf("01.0C"))
        m.waitFor("01.5C")
        assertFalse(m.values.value.containsKey("01.0E"))
    }

    @Test fun `resetting the trip keeps the recorded drive's own distance`() = run(record = true) { m ->
        m.subscribe("dash", setOf("01.0D"))
        withTimeout(30_000) { m.values.first { (it["trip.distance"] ?: 0.0) > 0.02 } }
        val before = m.values.value["trip.distance"]!!
        m.resetTrip()
        // The summary file is rewritten every few seconds. Wait for one written after the reset: the
        // drive's distance carries on from where it was, so it's the first one past the old figure.
        // (An earlier version took the first summary to appear, which on a slow machine could be one
        // written before any distance had been counted.)
        val logged = withTimeout(30_000) {
            var d: Double?
            do { delay(20); d = m.sessions.list().singleOrNull()?.distanceKm } while (d == null || d <= before)
            d
        }
        val trip = m.values.value["trip.distance"]!!
        assertTrue("logged $logged, $before before the reset and $trip since", logged > trip + before * 0.8)
    }

    @Test fun `switching the ignition off clears engine values and stops counting fuel`() = run(record = true) { m ->
        m.subscribe("dash", setOf("01.0C", "calc.fuelrate"))
        m.waitFor("calc.fuelrate")
        car.ignitionOn = false
        withTimeout(10_000) { m.values.first { !it.containsKey("01.0C") && !it.containsKey("calc.fuelrate") } }
        delay(300)
        val fuel = m.values.value["trip.fuel"]!!
        delay(1_000)
        assertEquals(fuel, m.values.value["trip.fuel"]!!, 0.0)
        assertTrue("battery voltage is still read", m.values.value.containsKey("adapter.voltage"))
        car.ignitionOn = true
        m.waitFor("01.0C")
    }

    @Test fun `a sensor that is no longer polled disappears from the live values`() = run(record = false) { m ->
        m.subscribe("dash", setOf("01.0E", "calc.afr"))
        m.waitFor("01.0E"); m.waitFor("calc.afr")
        m.subscribe("dash", setOf("01.0C"))
        withTimeout(10_000) { m.values.first { !it.containsKey("01.0E") && !it.containsKey("calc.afr") && it.containsKey("01.0C") } }
    }

    @Test fun `a simulator drive is filed under the simulator, and can be moved to a car`() = run(record = true) { m ->
        m.subscribe("dash", setOf("01.0C"))
        m.waitFor("01.0C")
        val s = withTimeout(10_000) { var x = m.sessions.list().singleOrNull(); while (x == null || x.carId.isEmpty()) { delay(50); x = m.sessions.list().singleOrNull() }; x }
        assertEquals(SessionStore.SIMULATOR, s.carId)
        // Old logs have no car at all; setCar is how they get one.
        val dir = tmp.newFolder()
        java.io.File(dir, "old.properties").writeText("start=1\nduration=60\n")
        java.io.File(dir, "old.csv").writeText("t_ms,key,value\n")
        val store = SessionStore(dir)
        assertEquals("", store.summary("old")!!.carId)
        store.setCar("old", "volvo", "S70")
        assertEquals("volvo" to "S70", store.summary("old")!!.let { it.carId to it.carName })
        assertEquals(60L, store.summary("old")!!.durationS)
    }

    @Test fun `readings are cleared when polling is held up, and come back afterwards`() = run(record = false) { m ->
        m.staleMs = 1_200
        m.subscribe("dash", setOf("01.0C", "01.0D"))
        m.waitFor("01.0C")
        m.consoleMode = true // the console has the link, as a trouble-code scan would
        withTimeout(10_000) { m.values.first { !it.containsKey("01.0C") && !it.containsKey("01.0D") } }
        m.consoleMode = false
        m.waitFor("01.0C")
    }

    @Test fun `speedometer error needs a fresh speed from the car and a steady speed`() = run(record = false) { m ->
        m.staleMs = 60_000
        m.subscribe("dash", setOf("01.0D"))
        withTimeout(30_000) { m.values.first { (it["01.0D"] ?: 0.0) > 40 } }
        // Braking hard according to GPS: not steady, so no figure yet.
        m.publishExternal(mapOf("gps.speed" to 90.0)); m.publishExternal(mapOf("gps.speed" to 60.0))
        assertFalse(m.values.value.containsKey("calc.speederror"))
        // Two matching GPS readings at the car's own speed give an error near zero.
        repeat(3) { m.publishExternal(mapOf("gps.speed" to m.values.value["01.0D"]!!)); delay(20) }
        assertEquals(0.0, m.values.value["calc.speederror"]!!, 5.0)
        // The car's speed stops arriving while GPS says we're slowing to a stop: the figure goes
        // rather than comparing GPS with a reading from seconds ago.
        m.consoleMode = true
        delay(2_300)
        m.publishExternal(mapOf("gps.speed" to 16.0))
        assertFalse(m.values.value.containsKey("calc.speederror"))
    }

    @Test fun `losing the signal at speed doesn't end the drive`() = run(record = true) { m ->
        m.drives.endAfterMs = 300
        m.subscribe("dash", setOf("01.0C"))
        withTimeout(30_000) { m.values.first { (it["01.0D"] ?: 0.0) > 20 } }
        val drive = m.recordingId!!
        val stuck = car
        stuck.ignitionOn = false; carSilent = true // nothing comes back, not even after a reset
        withTimeout(10_000) { m.carStatus.first { it == CarStatus.LOST } }
        assertFalse("old readings are cleared", m.values.value.containsKey("01.0C"))
        val before = m.values.value["trip.distance"]!!
        repeat(6) { m.publishExternal(mapOf("gps.speed" to 110.0)); delay(500) } // far longer than a parked car gets
        assertTrue(m.recording.value); assertEquals(drive, m.recordingId)
        assertTrue("GPS keeps the distance going", m.values.value["trip.distance"]!! > before + 0.02)
        carSilent = false
        withTimeout(30_000) { m.values.first { it.containsKey("01.0C") } }
        assertTrue("it reconnected by itself", stuck !== car)
        assertEquals(CarStatus.ANSWERING, m.carStatus.value); assertEquals("same drive", drive, m.recordingId)
    }

    @Test fun `a lost signal that never comes back is saved in the end`() = run(record = true) { m ->
        m.drives.giveUpAfterMs = 1_000; m.retryStepMs = 200; m.slowRetryMs = 300
        m.subscribe("dash", setOf("01.0C"))
        withTimeout(30_000) { m.values.first { (it["01.0D"] ?: 0.0) > 20 } }
        car.ignitionOn = false; carSilent = true
        withTimeout(10_000) { m.carStatus.first { it == CarStatus.LOST } }
        withTimeout(20_000) { m.recording.first { !it } }
        assertEquals(null, m.recordingId)
    }

    @Test fun `a car that seemed switched off but drives on is picked up again`() = run(record = true) { m ->
        m.subscribe("dash", setOf("01.0C"))
        car.parked = true // silent at a red light
        withTimeout(10_000) { m.values.first { it["01.0D"] == 0.0 } }
        val drive = m.recordingId!!; val stuck = car
        car.ignitionOn = false
        withTimeout(10_000) { m.carStatus.first { it == CarStatus.OFF } }
        m.publishExternal(mapOf("gps.speed" to 50.0))
        withTimeout(20_000) { m.values.first { it.containsKey("01.0C") } }
        assertTrue("reconnected", stuck !== car); assertEquals("same drive", drive, m.recordingId)
    }

    @Test fun `an adapter that lost its place is set up again without a reconnect`() = run(record = true) { m ->
        m.subscribe("dash", setOf("01.0C"))
        withTimeout(30_000) { m.values.first { (it["01.0D"] ?: 0.0) > 20 } }
        val drive = m.recordingId!!; val adapter = car
        adapter.confused = true // only a reset helps
        withTimeout(10_000) { m.carStatus.first { it == CarStatus.LOST } }
        withTimeout(10_000) { m.carStatus.first { it == CarStatus.ANSWERING } }
        m.waitFor("01.0C")
        assertTrue("same connection", adapter === car); assertEquals("same drive", drive, m.recordingId)
        assertTrue("the reason is in the log", m.log.value.any { "CAN ERROR" in it.text })
    }

    @Test fun `a drive ends when the car is switched off and a new one starts when it comes back`() = run(record = true) { m ->
        m.drives.endAfterMs = 1_500
        m.subscribe("dash", setOf("01.0C"))
        m.waitFor("01.0C")
        val first = m.recordingId!!
        delay(15_500) // recordings shorter than 15 s aren't kept
        // A short silence carries on in the same drive.
        car.parked = true
        withTimeout(10_000) { m.values.first { it["01.0D"] == 0.0 } }
        car.ignitionOn = false
        withTimeout(10_000) { m.values.first { !it.containsKey("01.0C") } }
        assertEquals(CarStatus.OFF, m.carStatus.value)
        car.ignitionOn = true
        m.waitFor("01.0C")
        assertEquals(first, m.recordingId)
        // A long one ends it, at the moment the car went quiet, with nothing recorded after that.
        car.ignitionOn = false
        val offAt = System.currentTimeMillis()
        withTimeout(15_000) { m.recording.first { !it } } // paused as soon as the car goes quiet
        withTimeout(15_000) { while (m.recordingId != null) delay(50) } // and saved once it stays quiet
        val saved = m.sessions.list().single { it.id == first }
        assertTrue("ends at switch-off: ${saved.durationS} s", saved.start + saved.durationS * 1000 <= offAt + 6_000)
        assertEquals(null, m.recordingId)
        // Switched on again, still connected: a new drive.
        car.ignitionOn = true
        withTimeout(15_000) { m.recording.first { it } }
        assertTrue(m.recordingId != null && m.recordingId != first)
    }

    @Test fun `a lost adapter is retried until it comes back`() = run(record = false) { m ->
        m.retryStepMs = 20; m.slowRetryMs = 200
        m.subscribe("dash", setOf("01.0C"))
        m.waitFor("01.0C")
        adapterGone = true
        car.close()
        // Past the six quick tries it keeps going, more slowly, rather than giving up.
        withTimeout(15_000) { m.state.first { it is ConnState.Connecting && it.step.startsWith("Waiting for the adapter") } }
        delay(700)
        assertTrue(m.state.value is ConnState.Connecting)
        adapterGone = false
        m.wake()
        withTimeout(15_000) { m.state.first { it is ConnState.Connected } }
        m.waitFor("01.0C")
    }

    @Test fun `a recorded drive holds sensors that were never on screen`() = run(record = true) { m ->
        m.subscribe("dash", setOf("01.0C"))
        // Ignition timing and fuel trim aren't on screen, in the core set, or needed for fuel use.
        withTimeout(15_000) { m.values.first { it.containsKey("01.0E") && it.containsKey("01.06") && it.containsKey("01.2F") } }
        // And they stay: a background reading isn't dropped between its turns.
        delay(600)
        assertTrue(m.values.value.containsKey("01.0E"))
    }

    private companion object { val TARGET = ConnectTarget.Demo(false, false) }
}
