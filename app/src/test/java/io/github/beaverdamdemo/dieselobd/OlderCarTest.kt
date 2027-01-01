package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.data.Car
import io.github.beaverdamdemo.dieselobd.data.CarIdentity
import io.github.beaverdamdemo.dieselobd.obd.DemoTransport
import io.github.beaverdamdemo.dieselobd.obd.Elm327
import io.github.beaverdamdemo.dieselobd.obd.EngineType
import io.github.beaverdamdemo.dieselobd.obd.ObdParser
import io.github.beaverdamdemo.dieselobd.obd.Pids
import io.github.beaverdamdemo.dieselobd.obd.SlowPoller
import io.github.beaverdamdemo.dieselobd.ui.RpmStyle
import io.github.beaverdamdemo.dieselobd.ui.RpmZones
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cars from before ~2008: K-line instead of CAN, often no VIN. */
class OlderCarTest {
    private val petrol = EngineType.PETROL
    private val corsa = CarIdentity.signature(false, setOf(0x01, 0x04, 0x05, 0x0B, 0x0C, 0x0D))!!
    private val kalos = CarIdentity.signature(false, setOf(0x01, 0x04, 0x05, 0x0C, 0x0D, 0x10))!!
    private fun car(id: Long, vin: String? = null, signature: String? = null, engine: EngineType = petrol) =
        Car(id, vin, engine, null, null, signature = signature)

    @Test fun signatureDependsOnFirstBlockAndConnectionOnly() {
        assertNotEquals(corsa, kalos)
        assertEquals(corsa, CarIdentity.signature(false, setOf(0x01, 0x04, 0x05, 0x0B, 0x0C, 0x0D, 0x21, 0x33)))
        assertNotEquals(corsa, CarIdentity.signature(true, setOf(0x01, 0x04, 0x05, 0x0B, 0x0C, 0x0D)))
        assertEquals("K-80000001", CarIdentity.signature(false, setOf(0x01, 0x20)))
        assertNull(CarIdentity.signature(false, emptySet()))
    }

    @Test fun carsWithoutVinAreToldApart() {
        val known = listOf(car(1, signature = corsa))
        assertEquals(1L, CarIdentity.match(known, null, petrol, corsa, false)?.id)
        assertNull(CarIdentity.match(known, null, petrol, kalos, false))
        // Engine type missed this time: still the same car.
        assertEquals(1L, CarIdentity.match(known, null, EngineType.UNKNOWN, corsa, false)?.id)
    }

    @Test fun vinMissedOnceOrFoundLater() {
        val withVin = car(1, "W0L0XCF0644123456", corsa)
        assertEquals(1L, CarIdentity.match(listOf(withVin), null, petrol, corsa, false)?.id)
        assertEquals(1L, CarIdentity.match(listOf(car(1, signature = corsa)), "W0L0XCF0644123456", petrol, corsa, false)?.id)
        // Same model, other VIN: another car. Two of them and no VIN: can't tell which.
        assertNull(CarIdentity.match(listOf(withVin), "W0L0XCF0644999999", petrol, corsa, false))
        assertNull(CarIdentity.match(listOf(withVin, car(2, "W0L0XCF0644999999", corsa)), null, petrol, corsa, false))
    }

    @Test fun carFromOldRidesIsTakenOverOnce() {
        val old = car(1)
        assertEquals(1L, CarIdentity.match(listOf(old), "WVWZZZ6RZCY123456", petrol, corsa, false)?.id)
        assertEquals(1L, CarIdentity.match(listOf(old), null, petrol, corsa, false)?.id)
        assertNull(CarIdentity.match(listOf(old), null, EngineType.DIESEL, corsa, false))
        assertNull(CarIdentity.match(listOf(old.copy(signature = corsa)), null, petrol, kalos, false))
    }

    @Test fun demoAndRealCarsNeverMix() {
        val demo = CarIdentity.signature(false, setOf(0x01, 0x0C), demo = true)!!
        assertTrue(car(1, signature = demo).isDemo)
        assertNull(CarIdentity.match(listOf(car(1)), null, petrol, demo, true))
        assertNull(CarIdentity.match(listOf(car(1, signature = demo)), null, petrol, corsa, false))
    }

    @Test fun nameWins() {
        assertEquals("Car · petrol", car(1).label)
        assertEquals("Corsa", car(1).copy(name = "Corsa").label)
    }

    @Test fun slowPollingKeepsRevsFreshAndStarvesNothing() {
        val working = listOf(
            Pids.RPM, Pids.SPEED, Pids.LOAD, Pids.MAP, Pids.PEDAL, Pids.THROTTLE, Pids.TIMING_ADV, Pids.STFT,
            Pids.FUEL_SYS, Pids.O2_S2, Pids.COOLANT, Pids.IAT, Pids.LTFT, Pids.FUEL_LEVEL,
        )
        val poller = SlowPoller()
        val asked = HashMap<String, MutableList<Long>>()
        for (c in 0L until 600L) {
            val now = poller.next(c, working)
            assertTrue(Pids.RPM in now && Pids.SPEED in now)
            assertTrue(now.size <= 2 + SlowPoller.EXTRAS_PER_CYCLE)
            now.forEach { asked.getOrPut(it.key) { mutableListOf() } += c }
        }
        fun longestWait(key: String) = asked.getValue(key).zipWithNext().maxOf { (a, b) -> b - a }
        assertTrue(working.all { it.key in asked })
        // A cycle is about 0.45 s: every value must come round before it counts as stale.
        for (pid in working) {
            val waitMs = longestWait(pid.key) * 450
            assertTrue("${pid.key}: $waitMs ms", waitMs < Pids.maxAgeMs(pid.key, slowLink = true))
        }
        assertTrue(longestWait("load") < longestWait("coolant"))
    }

    @Test fun slowPollingRarelyAsksForFailingValues() {
        val poller = SlowPoller()
        val n = (0L until 200L).count { Pids.LOAD in poller.next(it, listOf(Pids.RPM, Pids.LOAD)) { p -> p == Pids.LOAD } }
        assertTrue("$n", n in 1..5)
    }

    @Test fun ownRedline() {
        assertEquals(RpmZones(5000, 6500), RpmZones.of(petrol, 6500))
        assertEquals(RpmZones(3500, 4500), RpmZones.of(EngineType.DIESEL, 4500))
        for (style in RpmStyle.entries) for (engine in EngineType.entries) for (red in RpmZones.REDLINE_RANGE step 100) {
            val max = style.scale(engine, red).max
            assertTrue("$style $engine $red: $max", max >= red + 500)
        }
        assertEquals(7000, RpmStyle.GOLD.scale(petrol, 6500).max)
        // A lower red line doesn't shorten the scale.
        assertEquals(7000, RpmStyle.GOLD.scale(petrol, 5000).max)
    }

    @Test fun olderDemoCar() = runBlocking {
        val transport = DemoTransport(older = true)
        transport.connect()
        val elm = Elm327(transport)
        elm.start(this)
        try {
            elm.initialize { }
            assertFalse(elm.isCan)
            assertEquals("ISO 14230-4 KWP (fast)", elm.protocolName)
            assertNull(elm.vin)
            assertEquals(petrol, elm.engineType)
            assertNotNull(elm.readPid(Pids.RPM))
            assertNotNull(elm.readPid(Pids.MAP))
            assertNull(elm.readPid(Pids.MAF))
            assertNull(elm.readPid(Pids.PEDAL))
            assertEquals(listOf("P0401", "P2463"), ObdParser.parseDtcs(elm.send("03"), 3, elm.isCan))
        } finally {
            elm.close()
        }
    }
}
