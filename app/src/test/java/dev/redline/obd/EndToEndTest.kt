/*
 * End-to-end tests: ObdSession driven against the DemoTransport simulator with realistic timing
 * off, covering adapter init, protocol detection (including the fallback search when a forced
 * protocol is wrong), PID discovery, polling, trouble codes, VIN and custom PIDs on both the CAN
 * and K-line simulated cars.
 */
package dev.redline.obd

import dev.redline.obd.core.elm.ElmConnection
import dev.redline.obd.core.obd.DtcKind
import dev.redline.obd.core.obd.InitOptions
import dev.redline.obd.core.obd.ObdProtocol
import dev.redline.obd.core.obd.ObdSession
import dev.redline.obd.core.obd.Pids
import dev.redline.obd.core.transport.DemoTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Full stack (framing → init → parsing → services) against the byte-accurate simulator. */
class EndToEndTest {

    private fun session(legacy: Boolean): Pair<ObdSession, DemoTransport> = runBlocking {
        val t = DemoTransport(legacyKLine = legacy, realisticTiming = false)
        t.connect()
        ObdSession(ElmConnection(t) { println("ELM: $it") }) { println("OBD: $it") } to t
    }

    @Test fun canCar() = runBlocking {
        val (s, _) = session(legacy = false)
        val info = s.initialize(InitOptions()) { println("step: $it") }
        assertEquals(ObdProtocol.CAN_11_500, info.protocol)
        assertEquals("7E8", info.primaryEcu)
        assertTrue(info.ecus.contains("7E9"))
        assertTrue(0x0C in info.supportedPids && 0x5E in info.supportedPids && 0x44 in info.supportedPids)
        assertTrue("multi-PID should be detected", info.multiPid)
        assertTrue(info.responseCount)

        val r = s.queryPids(listOf(0x0C, 0x0D, 0x05, 0x04, 0x11, 0x0B))
        assertEquals(6, r.size)
        val rpm = Pids.byPid[0x0C]!!.decode(r[0x0C]!!)
        assertTrue(rpm in 600.0..6500.0)

        val dtcs = s.readDtcs()
        assertEquals(listOf("P0420", "P0171"), dtcs.filter { it.kind == DtcKind.STORED }.map { it.code })
        assertEquals(listOf("P0300"), dtcs.filter { it.kind == DtcKind.PENDING }.map { it.code })

        val vi = s.readVehicleInfo()
        assertEquals(DemoTransport.VIN, vi.vin)

        val ready = s.readReadiness()
        assertNotNull(ready); assertTrue(ready!!.milOn)

        val ff = s.readFreezeFrame()
        assertEquals("P0420", ff!!.dtc)
        assertTrue(ff.values.containsKey(0x0C))

        val custom = s.queryCustom("221940", "7E1")
        assertEquals(122, custom!![0])

        assertTrue(s.clearDtcs())
        assertTrue(s.readDtcs().isEmpty())
        // still polling fine after header juggling
        assertTrue(s.queryPids(listOf(0x0D)).containsKey(0x0D))
    }

    @Test fun aDamagedReplyDoesNotShrinkLaterRequests() = runBlocking {
        val (s, t) = session(legacy = false)
        t.damagedReplies = 1 // even one that hits the test at connect
        s.initialize(InitOptions()) {}
        assertTrue(s.multiPid); assertEquals(6, s.maxBatch)
        val six = listOf(0x0C, 0x0D, 0x05, 0x04, 0x11, 0x0B)
        t.damagedReplies = 1
        assertEquals("one sensor got through", 1, s.queryPids(six).size)
        assertEquals("the next request is as big as ever", 6, s.maxBatch)
        assertEquals(6, s.queryPids(six).size)
    }

    @Test fun waitsForACarWhoseSensorListIsNotReady() = runBlocking {
        val (s, t) = session(legacy = true)
        s.sensorListRetryMs = 1
        t.shortSensorLists = 5
        val info = s.initialize(InitOptions()) {}
        assertTrue("got the whole list in the end", 0x0C in info.supportedPids && info.supportedPids.size > 5)
    }

    @Test fun kLineCar() = runBlocking {
        val (s, _) = session(legacy = true)
        val info = s.initialize(InitOptions()) { println("step: $it") }
        assertEquals(ObdProtocol.ISO_9141, info.protocol)
        assertEquals("10", info.primaryEcu)
        assertTrue(!info.multiPid)
        assertTrue("one computer on the bus, so the adapter needn't wait for more replies", info.responseCount)
        val r = s.queryPids(listOf(0x0C))
        assertTrue(r.containsKey(0x0C))
        val dtcs = s.readDtcs()
        assertEquals(listOf("P0420", "P0171", "P0300"), dtcs.map { it.code })
        assertEquals(DemoTransport.VIN, s.readVehicleInfo().vin)
    }

    @Test fun forcedWrongProtocolFallsBack() = runBlocking {
        val (s, _) = session(legacy = false)
        // User forces K-line on a CAN car: init must fail with a clear message rather than hang.
        val e = runCatching { s.initialize(InitOptions(protocol = ObdProtocol.ISO_9141)) {} }.exceptionOrNull()
        assertNotNull(e)
    }
}
