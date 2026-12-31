package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.data.Car
import io.github.beaverdamdemo.dieselobd.data.CarIdentity
import io.github.beaverdamdemo.dieselobd.obd.EngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarIdentityTest {

    @Test fun makerFromVin() {
        assertEquals("BMW", CarIdentity.maker("WBA8K11090K123456"))
        assertEquals("Volkswagen", CarIdentity.maker("wvwzzz6rzcy123456"))
        assertNull(CarIdentity.maker("XXX12345678901234"))
    }

    @Test fun labels() {
        assertEquals("BMW · diesel · turbo", CarIdentity.label("WBA8K11090K123456", EngineType.DIESEL, true))
        assertEquals("Car · petrol · no turbo", CarIdentity.label(null, EngineType.PETROL, false))
        // Unknown parts are left out.
        assertEquals("Car", CarIdentity.label(null, EngineType.UNKNOWN, null))
        assertEquals("Demo: Volkswagen · petrol", CarIdentity.label("WVWZZZ6RZCDEMO001", EngineType.PETROL, null))
    }

    @Test fun turboFromPids() {
        assertEquals(true, CarIdentity.turboFromPids(setOf(0x04, 0x0C, 0x70)))
        assertNull(CarIdentity.turboFromPids(setOf(0x04, 0x0B, 0x0C)))
    }

    @Test fun turboFromBoost() {
        assertEquals(true, CarIdentity.turboFromBoost(0.9, 0))
        // No boost values at all: can't tell.
        assertNull(CarIdentity.turboFromBoost(null, 0))
        // No boost, but never driven hard: can't tell yet.
        assertNull(CarIdentity.turboFromBoost(0.02, 3))
        // Floored for a while and the intake stayed at outside pressure: no turbo.
        assertEquals(false, CarIdentity.turboFromBoost(0.02, 40))
        // In between: not sure.
        assertNull(CarIdentity.turboFromBoost(0.2, 40))
    }

    @Test fun turboOnceSeenStays() {
        assertEquals(true, CarIdentity.mergeTurbo(true, false))
        assertEquals(true, CarIdentity.mergeTurbo(false, true))
        assertEquals(false, CarIdentity.mergeTurbo(null, false))
        assertEquals(false, CarIdentity.mergeTurbo(false, null))
        assertNull(CarIdentity.mergeTurbo(null, null))
    }

    @Test fun engineFromRecordedValues() {
        assertEquals(EngineType.DIESEL, CarIdentity.engineFromRecordedValues(mapOf("inj_qty" to 500, "egr_cmd" to 400)))
        assertEquals(EngineType.PETROL, CarIdentity.engineFromRecordedValues(mapOf("lambda" to 800, "stft" to 800)))
        assertEquals(EngineType.UNKNOWN, CarIdentity.engineFromRecordedValues(emptyMap()))
    }

    @Test fun shownCar() {
        val bmw = Car(1, "WBA8K11090K123456", EngineType.DIESEL, true, null)
        val polo = Car(2, "WVWZZZ6RZCY123456", EngineType.PETROL, true, 1250)
        val cars = listOf(bmw, polo)
        assertEquals(polo, CarIdentity.choose(cars, picked = 2, connected = 1, latest = 1))
        assertEquals(bmw, CarIdentity.choose(cars, picked = null, connected = 1, latest = 2))
        assertEquals(polo, CarIdentity.choose(cars, picked = null, connected = null, latest = 2))
        // Picked or connected car without data on this screen: falls through.
        assertEquals(bmw, CarIdentity.choose(cars, picked = 9, connected = 8, latest = null))
        assertNull(CarIdentity.choose(emptyList(), 1, 1, 1))
        assertEquals(1250, polo.massOrDefault)
    }

    @Test fun fileNameTellsTheEngine() {
        val ride = io.github.beaverdamdemo.dieselobd.data.Ride(7, 0L, 1000L, 0, 0.0, null, null, "OBDII", 1)
        fun end(car: Car?) = io.github.beaverdamdemo.dieselobd.data.CsvExporter.fileName(ride, car).substringAfter("_7")
        assertEquals("_diesel-turbo.csv", end(Car(1, null, EngineType.DIESEL, true, null)))
        assertEquals("_petrol-turbo.csv", end(Car(1, null, EngineType.PETROL, true, null, name = "My / car")))
        assertEquals("_petrol.csv", end(Car(1, null, EngineType.PETROL, false, null)))
        assertEquals("_petrol.csv", end(Car(1, null, EngineType.PETROL, null, null)))
        assertEquals(".csv", end(Car(1, null, EngineType.UNKNOWN, true, null)))
        assertEquals(".csv", end(null))
    }

    @Test fun csvNamesTheCar() {
        val ride = io.github.beaverdamdemo.dieselobd.data.Ride(7, 0L, 1000L, 0, 0.0, null, null, "OBDII", 1)
        val car = Car(1, "WBA8K11090K123456", EngineType.DIESEL, true, null)
        val csv = io.github.beaverdamdemo.dieselobd.data.CsvExporter.toCsv(emptyList(), ride, car)
        org.junit.Assert.assertTrue(csv.contains("\n# Car: BMW · diesel · turbo (VIN WBA8K11090K123456)\n"))
        org.junit.Assert.assertTrue(csv.contains("\n# Car + driver weight: 1250 kg (default)\n"))
        val weighed = io.github.beaverdamdemo.dieselobd.data.CsvExporter.toCsv(emptyList(), ride, car.copy(massKg = 1680))
        org.junit.Assert.assertTrue(weighed.contains("\n# Car + driver weight: 1680 kg\n"))
        org.junit.Assert.assertFalse(io.github.beaverdamdemo.dieselobd.data.CsvExporter.toCsv(emptyList(), ride, null).contains("# Car:"))
    }
}
