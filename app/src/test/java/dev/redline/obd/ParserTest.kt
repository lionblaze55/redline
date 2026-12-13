/*
 * Unit tests for ResponseParser, DTC formatting, readiness decoding and the equation language.
 * Each test feeds a raw adapter output sample (real shapes from the ELM327 datasheet, OBDLink and
 * PIC18 clones) and checks the decoded result. When a user reports an adapter that prints
 * something unexpected, add its raw output here as a new test before fixing the parser.
 */
package dev.redline.obd

import dev.redline.obd.core.obd.Dtc
import dev.redline.obd.core.obd.Expression
import dev.redline.obd.core.obd.ObdProtocol
import dev.redline.obd.core.obd.ParseResult
import dev.redline.obd.core.obd.Pids
import dev.redline.obd.core.obd.Readiness
import dev.redline.obd.core.obd.ResponseParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Samples are real adapter output shapes (ELM327 datasheet, OBDLink, PIC18 clones). */
class ParserTest {

    private fun ok(raw: String, p: ObdProtocol, headers: Boolean) =
        (ResponseParser.parse(raw, p, headers) as ParseResult.Ok).messages

    @Test fun canHeadersWithSpaces() {
        val m = ok("7E8 04 41 0C 1A F8\r\r", ObdProtocol.CAN_11_500, true)
        val pids = ResponseParser.decodePidReplies(m, 1, "7E8")
        assertEquals(1726.0, Pids.byPid[0x0C]!!.decode(pids[0x0C]!!), 0.01)
    }

    @Test fun canHeadersNoSpacesWithPadding() {
        // Some ECUs pad frames to 8 bytes; PCI length must win.
        val m = ok("7E803410D37AAAAAAAA", ObdProtocol.CAN_11_500, true)
        assertEquals(0x37, ResponseParser.decodePidReplies(m, 1, "7E8")[0x0D]!![0])
    }

    @Test fun canTwoEcusSupportedPids() {
        val raw = "SEARCHING...\r7E8 06 41 00 BE 3F A8 13\r7E9 06 41 00 98 18 00 01\r"
        val m = ok(raw, ObdProtocol.AUTO, true)
        val sup = ResponseParser.decodeSupported(m, 0x00)
        assertEquals(setOf("7E8", "7E9"), sup.keys)
        assertTrue(0x0C in sup["7E8"]!!)
        assertTrue(0x20 in sup["7E8"]!!)
    }

    @Test fun canMultiFrameVinWithHeaders() {
        val raw = """
            7E8 10 14 49 02 01 57 50 30
            7E8 21 5A 5A 5A 39 39 5A 54
            7E8 22 53 33 39 32 31 32 34
        """.trimIndent()
        val m = ok(raw, ObdProtocol.CAN_11_500, true)
        assertEquals("WP0ZZZ99ZTS392124", ResponseParser.decodeInfoString(m, 0x02, ObdProtocol.CAN_11_500)["7E8"])
    }

    @Test fun canMultiFrameWithoutHeaders() {
        val raw = "014\r0: 49 02 01 57 50 30\r1: 5A 5A 5A 39 39 5A 54\r2: 53 33 39 32 31 32 34\r"
        val m = ok(raw, ObdProtocol.CAN_11_500, false)
        assertEquals("WP0ZZZ99ZTS392124", ResponseParser.decodeInfoString(m, 0x02, ObdProtocol.CAN_11_500).values.first())
    }

    @Test fun can29Bit() {
        val m = ok("18DAF110 03 41 05 7B", ObdProtocol.CAN_29_500, true)
        assertEquals("18DAF110", m[0].ecu)
        assertEquals(83.0, Pids.byPid[0x05]!!.decode(ResponseParser.decodePidReplies(m, 1, null)[0x05]!!), 0.01)
    }

    @Test fun multiPidReply() {
        // 01 0C 0D 05 as ISO-TP multi-frame
        val raw = "7E8 10 08 41 0C 0B B8 0D 30\r7E8 21 05 5A 00 00 00 00 00\r"
        val r = ResponseParser.decodePidReplies(ok(raw, ObdProtocol.CAN_11_500, true), 1, "7E8")
        assertEquals(3, r.size)
        assertEquals(750.0, Pids.byPid[0x0C]!!.decode(r[0x0C]!!), 0.01)
        assertEquals(48.0, Pids.byPid[0x0D]!!.decode(r[0x0D]!!), 0.01)
        assertEquals(50.0, Pids.byPid[0x05]!!.decode(r[0x05]!!), 0.01)
    }

    @Test fun legacyIso9141WithHeaders() {
        val raw = "BUS INIT: ...OK\r48 6B 10 41 0C 0F A0 F7\r"
        val m = ok(raw, ObdProtocol.ISO_9141, true)
        assertEquals("10", m[0].ecu)
        assertEquals(1000.0, Pids.byPid[0x0C]!!.decode(ResponseParser.decodePidReplies(m, 1, "10")[0x0C]!!), 0.01)
    }

    @Test fun legacyDtcs() {
        val raw = "48 6B 10 43 04 20 01 71 00 00 xx".replace(" xx", " 1E")
        val codes = ResponseParser.decodeDtcs(ok(raw, ObdProtocol.ISO_9141, true), 0x03, ObdProtocol.ISO_9141).map { it.second }
        assertEquals(listOf("P0420", "P0171"), codes)
    }

    @Test fun canDtcsWithCount() {
        val codes = ResponseParser.decodeDtcs(ok("7E8 06 43 02 01 33 C1 23", ObdProtocol.CAN_11_500, true), 0x03, ObdProtocol.CAN_11_500)
        assertEquals(listOf("P0133", "U0123"), codes.map { it.second })
    }

    @Test fun legacyVinMultiMessage() {
        val raw = """
            48 6B 10 49 02 01 00 00 00 59 AA
            48 6B 10 49 02 02 56 31 4C 53 AA
            48 6B 10 49 02 03 35 36 38 33 AA
            48 6B 10 49 02 04 57 31 32 33 AA
            48 6B 10 49 02 05 34 35 36 37 AA
        """.trimIndent()
        val vin = ResponseParser.decodeInfoString(ok(raw, ObdProtocol.ISO_9141, true), 0x02, ObdProtocol.ISO_9141)["10"]
        assertEquals("YV1LS5683W1234567", vin)
    }

    @Test fun errorsAndNoise() {
        assertEquals("NO DATA", (ResponseParser.parse("NO DATA\r", ObdProtocol.CAN_11_500, true) as ParseResult.Error).kind)
        assertEquals("UNABLE TO CONNECT", (ResponseParser.parse("SEARCHING...\rUNABLE TO CONNECT\r", ObdProtocol.AUTO, true) as ParseResult.Error).kind)
        assertEquals("?", (ResponseParser.parse("?", ObdProtocol.AUTO, true) as ParseResult.Error).kind)
        assertEquals("CAN ERROR", (ResponseParser.parse("CAN ERROR", ObdProtocol.CAN_11_500, true) as ParseResult.Error).kind)
    }

    @Test fun responsePendingIsDropped() {
        val m = ok("7E8 03 7F 22 78\r7E8 04 62 19 40 7A", ObdProtocol.CAN_11_500, true)
        assertEquals(1, m.size)
        assertEquals(0x62, m[0].data[0])
    }

    @Test fun dtcFormat() {
        assertEquals("P0420", Dtc.format(0x04, 0x20))
        assertEquals("C0300", Dtc.format(0x43, 0x00))
        assertEquals("B1234", Dtc.format(0x92, 0x34))
        assertEquals("U0100", Dtc.format(0xC1, 0x00))
    }

    @Test fun readiness() {
        val r = Readiness.decode(intArrayOf(0x82, 0x07, 0x65, 0x21))!!
        assertTrue(r.milOn); assertEquals(2, r.dtcCount)
        val cat = r.monitors.first { it.name == "Catalyst" }
        assertTrue(cat.supported); assertTrue(!cat.complete)
    }

    @Test fun expressions() {
        val b = intArrayOf(0x1A, 0xF8, 0x80, 0xFF)
        assertEquals(1726.0, Expression.parse("(A*256+B)/4").eval(b), 1e-9)
        assertEquals(-1.0, Expression.parse("signed(D)").eval(b), 1e-9)
        assertEquals(1.0, Expression.parse("{C:7}").eval(b), 1e-9)
        assertEquals(0.0, Expression.parse("{C:6}").eval(b), 1e-9)
        assertEquals(26.0 - 40, Expression.parse("A - 40").eval(b), 1e-9)
        assertEquals(15.0, Expression.parse("max(A>>1, 3) + 2").eval(b), 1e-9)
        assertEquals(0x1AF8.toDouble(), Expression.parse("A<<8 | B").eval(b), 1e-9)
        assertNull(Expression.validate("A*1.8+32"))
        assertTrue(Expression.validate("A*(B") != null)
    }
}
