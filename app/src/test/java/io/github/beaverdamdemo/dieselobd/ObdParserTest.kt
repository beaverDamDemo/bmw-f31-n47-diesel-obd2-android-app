package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.obd.DemoTransport
import io.github.beaverdamdemo.dieselobd.obd.Diagnostics
import io.github.beaverdamdemo.dieselobd.obd.Elm327
import io.github.beaverdamdemo.dieselobd.obd.EngineType
import io.github.beaverdamdemo.dieselobd.obd.ObdParser
import io.github.beaverdamdemo.dieselobd.obd.Pids
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdParserTest {

    private fun lines(raw: String, cmd: String = "") = ObdParser.cleanLines(raw, cmd)

    @Test fun rpm() {
        assertEquals(1726.0, ObdParser.decodePid(lines("410C1AF8\r\r"), Pids.RPM)!!, 0.01)
    }

    @Test fun rpmWithSpacesAndEcho() {
        assertEquals(1726.0, ObdParser.decodePid(lines("010C\r41 0C 1A F8\r\r", "010C"), Pids.RPM)!!, 0.01)
    }

    @Test fun searchingIsIgnored() {
        assertEquals(50.0, ObdParser.decodePid(lines("SEARCHING...\r410D32\r"), Pids.SPEED)!!, 0.01)
    }

    @Test fun noData() {
        val l = lines("NO DATA\r")
        assertTrue(ObdParser.isError(l))
        assertNull(ObdParser.decodePid(l, Pids.RPM))
    }

    @Test fun wrongPidIsRejected() {
        assertNull(ObdParser.decodePid(lines("410D32"), Pids.RPM))
    }

    @Test fun coolantAndPedal() {
        assertEquals(90.0, ObdParser.decodePid(lines("410582"), Pids.COOLANT)!!, 0.01)
        assertEquals(100.0, ObdParser.decodePid(lines("4149FF"), Pids.PEDAL)!!, 0.01)
        // The F31's pedal sensor: raw 0x25 (14.51 %) released, 0xCC (80 %) floored -> 0..100 % travel.
        assertEquals(0.0, ObdParser.decodePid(lines("414925"), Pids.PEDAL)!!, 0.1)
        assertEquals(100.0, ObdParser.decodePid(lines("4149CC"), Pids.PEDAL)!!, 0.01)
        assertEquals(50.0, ObdParser.decodePid(lines("414A79"), Pids.PEDAL_E)!!, 1.0)
    }

    @Test fun railPressureInBar() {
        // 15000 * 10 kPa = 150 MPa = 1500 bar
        assertEquals(1500.0, ObdParser.decodePid(lines("41233A98"), Pids.RAIL)!!, 0.01)
    }

    @Test fun supportedBitmap() {
        // BE1FA813: classic example → 01,03,04,05,06,07,0C,0D,0E,0F,10,11,13,15,1C,1F,20
        val s = ObdParser.parseSupported(lines("4100BE1FA813"), 0x00)
        assertEquals(setOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20), s)
    }

    @Test fun dtcDecode() {
        assertEquals("P0401", ObdParser.decodeDtc(0x04, 0x01))
        assertEquals("P2463", ObdParser.decodeDtc(0x24, 0x63))
        assertEquals("C0035", ObdParser.decodeDtc(0x40, 0x35))
        assertEquals("U0100", ObdParser.decodeDtc(0xC1, 0x00))
        assertEquals("P242F", ObdParser.decodeDtc(0x24, 0x2F))
    }

    @Test fun dtcsCanSingleFrame() {
        assertEquals(listOf("P0401", "P2463"), ObdParser.parseDtcs(lines("430204012463"), 0x03, isCan = true))
    }

    @Test fun dtcsCanNone() {
        assertEquals(emptyList<String>(), ObdParser.parseDtcs(lines("4300"), 0x03, isCan = true))
    }

    @Test fun dtcsCanMultiFrame() {
        val raw = "00A\r0:430401330134\r1:01350136000000\r"
        assertEquals(listOf("P0133", "P0134", "P0135", "P0136"), ObdParser.parseDtcs(lines(raw), 0x03, isCan = true))
    }

    @Test fun dtcsNonCan() {
        assertEquals(listOf("P0133", "P0401"), ObdParser.parseDtcs(lines("430133040100 00"), 0x03, isCan = false))
    }

    @Test fun monitorStatus() {
        val m = ObdParser.parseMonitorStatus(lines("41018207E500"))!!
        assertTrue(m.milOn)
        assertEquals(2, m.dtcCount)
    }

    @Test fun voltage() {
        assertEquals(12.6, ObdParser.parseVoltage(lines("12.6V"))!!, 0.001)
    }

    /** Runs the real ELM327 init + polling + diagnostics code against the simulated car. */
    @Test fun endToEndWithDemoCar() = runBlocking {
        val transport = DemoTransport()
        transport.connect()
        val elm = Elm327(transport)
        elm.start(this)
        try {
            elm.initialize { }
            assertTrue(elm.isCan)
            assertTrue(elm.useResponseCount)
            assertTrue(0x0C in elm.supportedPids)
            assertTrue(0x5E in elm.supportedPids) // from the 0140 bitmap
            assertFalse(0x31 in elm.supportedPids)
            assertEquals(EngineType.DIESEL, elm.engineType)
            assertEquals("WBA8K1100DEMO0000", elm.vin)

            val rpm = elm.readPid(Pids.RPM)
            assertNotNull(rpm)
            assertTrue(rpm!! >= 800.0)
            assertNotNull(elm.readVoltage())
            assertNotNull(elm.readPid(Pids.FUEL_RATE))

            val diag = Diagnostics(elm)
            val report = diag.readCodes()
            assertEquals(true, report.milOn)
            assertEquals(listOf("P0401", "P2463"), report.stored)
            assertEquals(listOf("P0299"), report.pending)
            val ff = diag.readFreezeFrame()
            assertEquals("P0401", ff.first().value)
            assertTrue(diag.clearCodes())
            assertEquals(emptyList<String>(), diag.readCodes().stored)
        } finally {
            elm.close()
        }
    }

    @Test fun multiSensorPidNeedsSupportBit() {
        // 0x7C DPF temp: A=01 (sensor 1 present), B-C = 0x1194 = 4500 -> 450.0 - 40 = 410 °C
        assertEquals(410.0, ObdParser.decodePid(lines("417C0111940000"), Pids.DPF_TEMP)!!, 0.01)
        // Same answer with the sensor-present bit cleared -> no value.
        assertNull(ObdParser.decodePid(lines("417C0011940000"), Pids.DPF_TEMP))
    }

    @Test fun extendedPidFormulas() {
        assertEquals(2.0, ObdParser.decodePid(lines("415D6A00"), Pids.INJ_TIMING)!!, 0.01) // 27136/128-210
        assertEquals(35.0, ObdParser.decodePid(lines("4162A0"), Pids.TORQUE_ACT)!!, 0.01)
        assertEquals(123456.7, ObdParser.decodePid(lines("41A60012D687"), Pids.ODOMETER)!!, 0.01)
    }

    @Test fun probeSeparatesWorkingFromMissing() = runBlocking {
        val transport = DemoTransport()
        transport.connect()
        val elm = Elm327(transport)
        elm.start(this)
        try {
            elm.initialize { }
            assertTrue(0x7C in elm.supportedPids) // from the 0160 bitmap
            val (rpm, _) = elm.probePid(Pids.RPM)
            assertNotNull(rpm)
            val (dpf, _) = elm.probePid(Pids.DPF_TEMP)
            assertNotNull(dpf)
            val (odo, raw) = elm.probePid(Pids.ODOMETER)
            assertNull(odo)
            assertTrue(raw.contains("NO DATA"))
            // A full scan of the catalog must be quick (no timeouts on NO DATA answers).
            val t0 = System.currentTimeMillis()
            val working = Pids.ALL.count { elm.probePid(it).first != null }
            val ms = System.currentTimeMillis() - t0
            println("scan: $working/${Pids.ALL.size} working in $ms ms")
            assertTrue("scan took $ms ms", ms < Pids.ALL.size * 200L)
            // All catalog keys are unique (they are DB columns).
            assertEquals(Pids.ALL.size, Pids.ALL.map { it.key }.toSet().size)
        } finally {
            elm.close()
        }
    }

    @Test fun pressuresAreInBar() {
        assertEquals(1.60, ObdParser.decodePid(lines("410BA0"), Pids.MAP)!!, 0.001)   // 160 kPa
        assertEquals(0.98, ObdParser.decodePid(lines("413362"), Pids.BARO)!!, 0.001)  // 98 kPa
        // 0x70: A=02 (actual boost present), D-E = 0x1400 = 5120/32 = 160 kPa
        assertEquals(1.60, ObdParser.decodePid(lines("41700200001400"), Pids.BOOST_ACT)!!, 0.001)
        assertEquals("bar", Pids.MAP.unit)
        assertTrue(Pids.ALL.none { it.unit == "kPa" })
    }

    @Test fun railAndTurboFromSharedPids() {
        // 016D: bits 0-2 present; target 0x2EE0 = 12000 -> 1200 bar, actual 0x2D50 = 11600 -> 1160 bar, fuel 70-40 = 30 °C
        val rail = lines("416D072EE02D5046")
        assertEquals(1200.0, ObdParser.decodePid(rail, Pids.RAIL_CMD)!!, 0.01)
        assertEquals(1160.0, ObdParser.decodePid(rail, Pids.RAIL_ACT)!!, 0.01)
        assertEquals(30.0, ObdParser.decodePid(rail, Pids.FUEL_TEMP)!!, 0.01)
        // 0171: target 0x80 = 50.2 %, actual not present (bit 1 clear) -> null
        val vgt = lines("4171018000")
        assertEquals(50.2, ObdParser.decodePid(vgt, Pids.VGT_CMD)!!, 0.1)
        assertNull(ObdParser.decodePid(vgt, Pids.VGT_ACT))
        // 01A2: 0x0320 = 800/32 = 25 mg/stroke
        assertEquals(25.0, ObdParser.decodePid(lines("41A20320"), Pids.INJ_QTY)!!, 0.01)
    }

    @Test fun engineTypeFromMonitorStatus() {
        // Byte B bit 3: 1 = compression ignition.
        assertEquals(EngineType.DIESEL, ObdParser.parseEngineType(lines("4101000FE500")))
        assertEquals(EngineType.PETROL, ObdParser.parseEngineType(lines("41010007E500")))
        assertEquals(EngineType.UNKNOWN, ObdParser.parseEngineType(lines("NO DATA")))
    }

    @Test fun vinCanMultiFrame() {
        val raw = "014\r0:490201575657\r1:5A5A5A36525A43\r2:44454D4F303031"
        assertEquals("WVWZZZ6RZCDEMO001", ObdParser.parseVin(lines(raw)))
    }

    @Test fun vinOlderProtocolLines() {
        // ISO 9141 / KWP: five "49 02 n" lines of 4 bytes, the first padded with zeros.
        val raw = "490201000000 57\r49020256575A5A\r4902035A36525A\r490204434445 4D\r4902054F303031"
        assertEquals("WVWZZZ6RZCDEMO001", ObdParser.parseVin(lines(raw)))
        assertNull(ObdParser.parseVin(lines("NO DATA")))
    }

    @Test fun petrolMixturePids() {
        assertEquals(1.0, ObdParser.decodePid(lines("413480008000"), Pids.LAMBDA)!!, 0.001)
        assertEquals(0.88, ObdParser.decodePid(lines("413470A48000"), Pids.LAMBDA)!!, 0.001)
        assertEquals(0.88, ObdParser.decodePid(lines("414470A4"), Pids.LAMBDA_CMD)!!, 0.001)
        assertEquals(-6.25, ObdParser.decodePid(lines("410678"), Pids.STFT)!!, 0.001) // (120-128)*100/128
        assertEquals(2.34, ObdParser.decodePid(lines("410783"), Pids.LTFT)!!, 0.01)
        assertEquals(20.0, ObdParser.decodePid(lines("410EA8"), Pids.TIMING_ADV)!!, 0.01) // 168/2-64
        assertEquals(2.0, ObdParser.decodePid(lines("41030200"), Pids.FUEL_SYS)!!, 0.001)
        assertEquals(0.7, ObdParser.decodePid(lines("41158CFF"), Pids.O2_S2)!!, 0.001)
    }

    /** The petrol demo car identifies as petrol and answers lambda, but no diesel values. */
    @Test fun petrolDemoCar() = runBlocking {
        val transport = DemoTransport(petrol = true)
        transport.connect()
        val elm = Elm327(transport)
        elm.start(this)
        try {
            elm.initialize { }
            assertEquals(EngineType.PETROL, elm.engineType)
            assertEquals("WVWZZZ6RZCDEMO001", elm.vin)
            assertNotNull(elm.readPid(Pids.LAMBDA))
            assertNotNull(elm.readPid(Pids.LAMBDA_CMD))
            assertNotNull(elm.readPid(Pids.TIMING_ADV))
            assertNotNull(elm.readPid(Pids.STFT))
            assertNotNull(elm.readPid(Pids.MAF))
            assertNull(elm.readPid(Pids.RAIL))
            assertNull(elm.readPid(Pids.DPF_TEMP))
            assertNull(elm.readPid(Pids.FUEL_RATE))
        } finally {
            elm.close()
        }
    }
}
