/*
 * Feature tests against the simulator and pure decoders: Mode 06/05, Mode 09 emissions info, the
 * all-module scan, J1939, CAN monitoring with a DBC, DBC signal decoding (Intel/Motorola, signed),
 * Torque CSV import, the performance timers and speed-density maths.
 */
package dev.redline.obd

import dev.redline.obd.core.can.CanMonitor
import dev.redline.obd.core.can.Dbc
import dev.redline.obd.core.data.TorqueCsv
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.elm.ElmConnection
import dev.redline.obd.core.obd.DtcKind
import dev.redline.obd.core.obd.InitOptions
import dev.redline.obd.core.obd.J1939
import dev.redline.obd.core.obd.Monitors
import dev.redline.obd.core.obd.ObdProtocol
import dev.redline.obd.core.obd.ObdSession
import dev.redline.obd.core.obd.Quantity
import dev.redline.obd.core.perf.DragTimer
import dev.redline.obd.core.perf.Dyno
import dev.redline.obd.core.perf.SpeedDensity
import dev.redline.obd.core.transport.DemoTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FeaturesTest {

    private fun session(legacy: Boolean = false, j1939: Boolean = false): ObdSession = runBlocking {
        val t = DemoTransport(legacyKLine = legacy, realisticTiming = false, j1939 = j1939)
        t.connect()
        ObdSession(ElmConnection(t) { println("ELM: $it") }) { println("OBD: $it") }
    }

    @Test fun mode06Misfires() = runBlocking {
        val s = session()
        s.initialize(InitOptions()) {}
        val r = s.readMode06()
        val cyl3 = r.first { it.group == "Misfire · cylinder 3" && it.name.contains("10 drives") }
        assertEquals(37.0, cyl3.value, 0.01)
        val cat = r.first { it.group.startsWith("Catalyst") }
        assertTrue(cat.passed)
        val o2 = r.first { it.group.startsWith("O2 sensor") && it.name == "Rich to lean switch time" }
        assertEquals(62.0, o2.value, 0.01); assertEquals("ms", o2.unit)
    }

    @Test fun mode05OnKLine() = runBlocking {
        val s = session(legacy = true)
        s.initialize(InitOptions()) {}
        val r = s.readMode05()
        assertTrue(r.size >= 10)
        val t = r.first { it.group.endsWith("B1S1") && it.name == "Rich to lean switch time" }
        assertEquals(0.096, t.value, 1e-6)
    }

    @Test fun emissionsInfo() = runBlocking {
        val s = session()
        s.initialize(InitOptions()) {}
        val e = s.readEmissionsInfo()
        assertEquals(listOf("5A3C91E2"), e.cvns)
        assertEquals(0x42, e.iptGeneral["OBD monitoring conditions"])
        assertEquals(0x31, e.ipt.first().completed)
    }

    @Test fun moduleScan() = runBlocking {
        val s = session()
        s.initialize(InitOptions()) {}
        val mods = s.scanModules { _, _, _ -> }
        val byId = mods.associateBy { it.requestId }
        assertTrue(byId.keys.containsAll(listOf(0x7E0, 0x7E1, 0x7B0, 0x737, 0x726, 0x760)))
        assertEquals("ABS/ESC", byId[0x7B0]!!.name)
        assertEquals(listOf("C0035-11"), byId[0x7B0]!!.dtcs.map { it.code })
        assertEquals(DtcKind.HISTORY, byId[0x726]!!.dtcs.single().kind)
        assertEquals("KWP2000", byId[0x760]!!.service)
        assertEquals("B1502", byId[0x760]!!.dtcs.single().code)
        assertTrue(byId[0x7E0]!!.dtcs.any { it.code == "P0420-00" && it.kind == DtcKind.STORED })
        assertTrue(s.clearModule(byId[0x7B0]!!))
        // OBD polling still works after all the header juggling
        assertTrue(s.queryPids(listOf(0x0C, 0x0D)).size == 2)
    }

    @Test fun j1939Truck() = runBlocking {
        val s = session(j1939 = true)
        val info = s.initialize(InitOptions()) { println("step: $it") }
        assertEquals(ObdProtocol.J1939, info.protocol)
        val v = s.pollJ1939(600)
        assertTrue("rpm", v.containsKey("01.0C"))
        val dtcs = s.readDtcs()
        assertEquals("SPN 3251 FMI 0", dtcs.single().code)
        assertTrue(dtcs.single().description.startsWith("DPF differential pressure"))
    }

    @Test fun canMonitorWithDbc() = runBlocking {
        val dbc = Dbc.parse("demo", File("src/main/assets/redline-demo.dbc").readText())
        assertEquals(3, dbc.messages.size)
        val s = session()
        s.initialize(InitOptions()) {}
        val seen = HashMap<String, Double>()
        var n = 0
        s.monitorCan(dbc.messages.keys, until = { n > 60 }) { f ->
            n++
            dbc.messages[f.id]?.signals?.forEach { sig -> sig.decode(f.data)?.let { seen[sig.name] = it } }
        }
        assertTrue(seen.keys.containsAll(listOf("WHEEL_SPEED_FL", "STEER_ANGLE", "GEAR")))
        assertTrue(seen["STEER_ANGLE"]!! in -90.0..90.0)
        // back to normal OBD afterwards
        assertTrue(s.queryPids(listOf(0x0D)).containsKey(0x0D))
    }

    @Test fun dbcMotorolaAndSigned() {
        val d = Dbc.parse("t", """
            BO_ 2364539904 EEC1: 8 Vector__XXX
             SG_ EngSpeed : 24|16@1+ (0.125,0) [0|8031.875] "rpm" Vector__XXX
            BO_ 37 STEER: 8 X
             SG_ ANGLE : 7|16@0- (0.1,0) [-500|500] "deg" X
             SG_ MUXED m1 : 16|8@1+ (1,0) [0|255] "" X
        """.trimIndent())
        val eec1 = d.messages[0x0CF00400L]!!
        assertEquals(1000.0, eec1.signals[0].decode(intArrayOf(0, 0, 0, 0x40, 0x1F, 0, 0, 0))!!, 1e-9)
        val st = d.messages[37L]!!
        assertEquals(1, st.signals.size) // multiplexed skipped
        assertEquals(-12.3, st.signals[0].decode(intArrayOf(0xFF, 0x85, 0, 0, 0, 0, 0, 0))!!, 1e-9)
        assertEquals(0x0FFL to 0x7FFL, CanMonitor.filterFor(listOf(0x0FFL), false))
        assertEquals(0x0B0L to 0x7FBL, CanMonitor.filterFor(listOf(0x0B4L, 0x0B0L), false))
    }

    @Test fun torqueCsv() {
        val csv = """
            # Example
            Name,ShortName,ModeAndPID,Equation,Min Value,Max Value,Units,Header
            Trans Temp,TFT,0x221940,A-40,-40,150,°C,7E1
            "Boost, desired",BstD,221234,"(A*256+B)/100",0,300,kPa,
            Odd one,X,22ZZ,A,0,1,,
            Linked,L,221111,Val{Other}*2,0,1,,
        """.trimIndent()
        var n = 0
        val r = TorqueCsv.import(csv) { "id${n++}" }
        assertEquals(2, r.pids.size)
        assertEquals("221940", r.pids[0].request); assertEquals("7E1", r.pids[0].header)
        assertEquals("Boost, desired", r.pids[1].name)
        assertEquals(2, r.skipped.size)
        val back = TorqueCsv.import(TorqueCsv.export(r.pids)) { "x" }
        assertEquals(r.pids.map { it.equation }, back.pids.map { it.equation })
    }

    @Test fun performanceMaths() {
        // Constant 3 m/s² from rest: 60 mph (26.82 m/s) at 8.94 s, quarter mile at sqrt(2*402.336/3)=16.38 s
        val drag = DragTimer()
        val sprint = dev.redline.obd.core.perf.SprintTimer(96.56)
        var t = 0L
        repeat(10) { drag.feed(t, 0.0); sprint.feed(t, 0.0); t += 100 }
        val t0 = t
        while (t - t0 < 20_000) {
            val v = 3.0 * (t - t0) / 1000.0 * 3.6
            drag.feed(t, v); sprint.feed(t, v); t += 100
        }
        assertEquals(8.94, sprint.elapsed, 0.12)
        assertEquals(16.38, drag.splits.first { it.label == "1/4 mile" }.seconds, 0.15)

        val p = VehicleProfile("p", "Test", weightKg = 1500.0, cdA = 0.0, rollingResistance = 0.0)
        // 1500 kg at 3 m/s² -> F = 4500 N; at 20 m/s power = 90 kW
        val samples = (0..40).map { i -> val ms = i * 250L; Dyno.Sample(ms, (10 + 3.0 * ms / 1000) * 3.6, 2000.0 + i * 100) }
        val res = Dyno.compute(samples, p)!!
        val near20 = res.points.minBy { kotlin.math.abs(it.rpm - 3375) }
        assertTrue(near20.kw in 80.0..100.0)

        // 2.0 L, 100 kPa, 25 °C, 3000 rpm, VE 0.85: 42.5 L/s of air at 1.169 g/L -> ~49.7 g/s
        assertEquals(49.7, SpeedDensity.mafGs(3000.0, 100.0, 25.0, VehicleProfile("p", "x", displacementL = 2.0)), 1.0)
    }

    @Test fun monitorsDecoding() {
        val r = Monitors.decodeMode06(intArrayOf(0x46, 0xA4, 0x0B, 0x24, 0x00, 0x25, 0x00, 0x00, 0xFF, 0xFF))
        assertEquals(37.0, r.single().value, 0.0)
        val j = J1939.decode(J1939.parseLine("0CF00400 F0 7D 91 40 1F FF FF FF")!!)
        assertEquals(1000.0, j["01.0C"]!!, 1e-9)
        assertNotNull(J1939.describe("SPN 110 FMI 0"))
    }

    @Test
    fun `broadcast extras have variable-friendly names`() {
        assertEquals("pid_01_0C", Integrations.variableName("01.0C"))
        assertEquals("calc_boost", Integrations.variableName("calc.boost"))
        assertEquals("adapter_voltage", Integrations.variableName("adapter.voltage"))
        assertEquals("can_1D0_WHEEL_SPEED_FL", Integrations.variableName("can.1D0.WHEEL_SPEED_FL"))
    }

    @Test
    fun `thresholds typed in display units convert back exactly`() {
        val us = dev.redline.obd.core.data.UnitFormatter(dev.redline.obd.core.data.AppSettings())
        assertEquals(100.0, us.toCanonical(Quantity.TEMPERATURE, 212.0), 1e-9)          // °F -> °C
        assertEquals(11.7608, us.toCanonical(Quantity.ECONOMY, 20.0), 1e-3)            // 20 mpg -> L/100 km
        assertEquals(20.0, us.convert(Quantity.ECONOMY, us.toCanonical(Quantity.ECONOMY, 20.0)), 1e-9)
        assertTrue(us.inverted(Quantity.ECONOMY))
        val metric = dev.redline.obd.core.data.UnitFormatter(dev.redline.obd.core.data.AppSettings(imperial = false,
            economyUnit = dev.redline.obd.core.data.EconomyUnit.L_100KM))
        assertEquals(8.5, metric.toCanonical(Quantity.ECONOMY, 8.5), 1e-9)
        assertTrue(!metric.inverted(Quantity.ECONOMY))
    }

    @Test
    fun `export leaves a gap where a sensor stopped being read`() {
        val dir = java.nio.file.Files.createTempDirectory("exp").toFile()
        val steady = LongArray(60) { it * 1000L }
        // Read every second for 10 s, not at all for 40 s, then again.
        val patchy = (LongArray(10) { it * 1000L } + LongArray(10) { 50_000L + it * 1000L })
        val data = dev.redline.obd.core.data.SessionData(
            dev.redline.obd.core.data.SessionSummary("e", 0, 60, 0.0, 0.0, 0.0, "", "", "", emptyList(), 0),
            mapOf("a" to (steady to FloatArray(60) { 1f }), "b" to (patchy to FloatArray(20) { 2f })),
        )
        val out = java.io.File(dir, "o.csv")
        dev.redline.obd.core.data.SessionStore(dir).exportWide(data, out, listOf(Triple("a", "A", { x: Double -> x }), Triple("b", "B", { x: Double -> x })), stepMs = 1000)
        val rows = out.readLines().drop(1).map { it.split(',') }
        // The same export with details of the drive: comment lines first, then the same table.
        val labelled = java.io.File(dir, "l.csv")
        dev.redline.obd.core.data.SessionStore(dir).exportWide(data, labelled, listOf(Triple("a", "A", { x: Double -> x })), stepMs = 1000,
            info = listOf("Car" to "2008 Toyota Matrix", "VIN" to ""))
        assertEquals(listOf("# Car: 2008 Toyota Matrix", "time_s,\"A\""), labelled.readLines().take(2))
        assertEquals("2.000", rows[9][2]); assertEquals("2.000", rows[13][2])
        assertEquals("gap", "", rows[30][2])
        assertEquals("2.000", rows[52][2])
        assertTrue(rows.all { it[1] == "1.000" })
    }
}
