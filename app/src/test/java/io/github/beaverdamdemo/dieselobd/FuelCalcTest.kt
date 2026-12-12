package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.obd.FuelCalc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FuelCalcTest {

    @Test fun lambdaOneCruise() {
        // 10 g/s air at lambda 1 = 0.680 g/s fuel = 3.29 L/h.
        val lh = FuelCalc.litresPerHour(10.0, 1.0, 1.0, 2, 20.0, 2000.0)!!
        assertEquals(10.0 / 14.7 * 3600 / 745, lh, 0.001)
        // At 90 km/h that is ~3.65 L/100 km.
        assertEquals(lh / 90 * 100, FuelCalc.litresPer100Km(lh, 90.0)!!, 0.001)
    }

    @Test fun richFullLoadUsesMoreFuelForTheSameAir() {
        val atOne = FuelCalc.litresPerHour(50.0, 1.0, 1.0, 2, 100.0, 3000.0)!!
        val rich = FuelCalc.litresPerHour(50.0, 0.88, 0.88, 4, 100.0, 3000.0)!!
        assertEquals(1 / 0.88, rich / atOne, 0.001)
    }

    @Test fun measuredLambdaWinsOverTarget() {
        val lh = FuelCalc.litresPerHour(10.0, 0.95, 1.0, 2, 30.0, 2000.0)!!
        assertEquals(10.0 / (14.7 * 0.95) * 3600 / 745, lh, 0.001)
    }

    @Test fun fuelCutFromLeanSensor() {
        assertEquals(0.0, FuelCalc.litresPerHour(4.0, 1.99, 1.0, 4, 0.0, 2500.0)!!, 0.0)
    }

    @Test fun fuelCutWithoutSensorFromStatusAndPedal() {
        assertEquals(0.0, FuelCalc.litresPerHour(4.0, null, 1.0, 4, 0.0, 2500.0)!!, 0.0)
        // Same status with the foot down = full-load enrichment, not fuel cut.
        assertEquals(50.0 / (14.7 * 0.88) * 3600 / 745, FuelCalc.litresPerHour(50.0, null, 0.88, 4, 100.0, 2500.0)!!, 0.001)
    }

    @Test fun noAirFlowNoFuel() {
        assertNull(FuelCalc.litresPerHour(null, 1.0, 1.0, 2, 20.0, 2000.0))
    }

    @Test fun noL100WhenStanding() {
        assertNull(FuelCalc.litresPer100Km(0.8, 2.0))
        assertNull(FuelCalc.litresPer100Km(0.8, null))
    }
}
