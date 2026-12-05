package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.obd.BmwModuleScanner
import io.github.beaverdamdemo.dieselobd.obd.BmwReadOnly
import io.github.beaverdamdemo.dieselobd.obd.BmwUds
import io.github.beaverdamdemo.dieselobd.obd.DemoTransport
import io.github.beaverdamdemo.dieselobd.obd.Elm327
import io.github.beaverdamdemo.dieselobd.obd.Pids
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BmwModuleScanTest {

    @Test fun guardAllowsOnlyReads() {
        for (ok in listOf("3E00", "3E80", "22F190", "22F190F18C")) assertTrue(ok, BmwReadOnly.isAllowed(ok))
        val refused = listOf(
            "2EF19001",   // write data
            "1003",       // extended session
            "1002",       // programming session
            "2701",       // security access
            "3101FF00",   // routine control (e.g. DPF regeneration)
            "1101",       // ECU reset
            "14FFFFFF",   // clear fault memory
            "2F600103",   // actuator control
            "3E01", "22F1", "22", "", "ATZ", "ZZ",
        )
        for (bad in refused) {
            assertFalse(bad, BmwReadOnly.isAllowed(bad))
            assertTrue(runCatching { BmwReadOnly.require(bad) }.isFailure)
        }
    }

    @Test fun reassemblesSingleAndMultiFrame() {
        assertArrayEquals(intArrayOf(0x7E, 0x00), BmwUds.reassemble(listOf("612 F1 02 7E 00"), 0x12))
        // Length digit after the header (ATD1) and a missing F1 byte are both tolerated.
        assertArrayEquals(intArrayOf(0x7E, 0x00), BmwUds.reassemble(listOf("612 8 F1 02 7E 00"), 0x12))
        assertArrayEquals(intArrayOf(0x7E, 0x00), BmwUds.reassemble(listOf("612 02 7E 00"), 0x12))
        // Another module's answer is ignored.
        assertNull(BmwUds.reassemble(listOf("618 F1 02 7E 00"), 0x12))
        assertNull(BmwUds.reassemble(listOf("NO DATA"), 0x12))

        val vin = listOf(
            "612 F1 10 14 62 F1 90 57 42",
            "612 F1 21 41 38 4B 31 31 30",
            "612 F1 22 30 44 45 4D 4F 30",
            "612 F1 23 30 30 30",
        )
        val payload = BmwUds.reassemble(vin, 0x12)!!
        assertEquals(20, payload.size)
        assertEquals("WBA8K1100DEMO000", BmwUds.decodeRead(payload, 0xF190)!!.take(16))
        // Missing frame -> no answer rather than a wrong one.
        assertNull(BmwUds.reassemble(vin.filterIndexed { i, _ -> i != 2 }, 0x12))
    }

    @Test fun decodesNegativeAnswers() {
        assertEquals("not available (identifier not supported)", BmwUds.decodeRead(intArrayOf(0x7F, 0x22, 0x31), 0xF187))
        assertNull(BmwUds.decodeRead(intArrayOf(0x62, 0xF1, 0x87, 0x41), 0xF190)) // answer to another question
    }

    @Test fun scanAgainstDemoCarAndAdapterIsRestored() = runBlocking {
        val transport = DemoTransport()
        transport.connect()
        val elm = Elm327(transport)
        elm.start(this)
        try {
            elm.initialize { }
            val sent = mutableListOf<String>()
            val results = BmwModuleScanner(elm) { cmd, _ -> sent += cmd }.scan()
            val byShort = results.associateBy { it.module.short }

            val dde = byShort.getValue("DDE")
            assertTrue(dde.answered)
            assertEquals("WBA8K1100DEMO0000", dde.info.toMap()["VIN"])
            assertNotNull(dde.info.toMap()["Software version"])
            assertFalse(byShort.getValue("ACSM").answered) // not simulated: silent
            assertEquals("not available (identifier not supported)", byShort.getValue("KOMBI").info.toMap()["Part number"])
            assertEquals(6, results.count { it.answered })

            // Everything sent to a module was a read; everything else was an adapter setting.
            val toCar = sent.filter { it.startsWith("> [") }.map { it.substringAfter("] ") }
            assertTrue(toCar.isNotEmpty())
            assertTrue(toCar.all { BmwReadOnly.isAllowed(it) })

            // Normal polling still works after the scan.
            assertNotNull(elm.readPid(Pids.RPM))
        } finally {
            elm.close()
        }
    }
}
