package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.data.EfficiencyMap
import io.github.beaverdamdemo.dieselobd.data.Sample
import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.Pids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EfficiencyMapTest {

    private val mass = 1250.0
    private val fuelWPerLh = EfficiencyMap.FUEL_J_PER_L / 3600.0

    private fun aero(v: Double) = 0.5 * EfficiencyMap.AIR_DENSITY * EfficiencyMap.CDA_M2 * v * v * v
    private fun rolling(v: Double) = EfficiencyMap.ROLLING * mass * EfficiencyMap.G * v

    /**
     * Constant speed; [grade] applies between 1 km and [climbEndM]; the engine values per
     * stretch come from [engine] (distance → rpm, load, fuel L/h, pedal).
     */
    private fun ride(
        kmh: Double, totalM: Double, grade: Double = 0.0, climbEndM: Double = 0.0, baro: Boolean = true,
        engine: (Double) -> List<Double>,
    ): List<Sample> {
        val out = ArrayList<Sample>()
        var d = 0.0
        var t = 1_700_000_000_000L
        while (d <= totalM) {
            val h = 300.0 + (d.coerceIn(1000.0, maxOf(1000.0, climbEndM)) - 1000.0) * grade
            val (rpm, load, fuel, pedal) = engine(d)
            val values = hashMapOf(
                Pids.SPEED.key to kmh, Pids.RPM.key to rpm, Pids.LOAD.key to load,
                Pids.PEDAL.key to pedal, DerivedKeys.FUEL_CALC to fuel,
            )
            if (baro) values[DerivedKeys.PHONE_ALT] = h
            out += Sample(t, 46.0, 14.5, null, null, null, values)
            t += 500
            d += kmh / 3.6 * 0.5
        }
        return out
    }

    @Test fun flatCruiseEfficiency() {
        // 90 km/h on the flat: air + rolling ≈ 9.8 kW at the wheels. Fuel set for exactly 25 %.
        val v = 25.0
        val fuelLh = (aero(v) + rolling(v)) / 0.25 / fuelWPerLh
        val map = EfficiencyMap.fromSamples(ride(90.0, 5000.0) { listOf(2500.0, 55.0, fuelLh, 40.0) })
        val c = map.cellAt(EfficiencyMap.rpmBin(2500.0), EfficiencyMap.loadBin(55.0), mass)!!
        assertEquals(0.25, c.efficiency, 0.005)
        assertEquals((aero(v) + rolling(v)) / 1000, c.wheelKw, 0.1)
        assertTrue(c.seconds > 180)
    }

    @Test fun climbEfficiencyIncludesLiftingTheCar() {
        // 60 km/h up 5 %: lifting ≈ 10.2 kW + air + rolling. Climb in its own cell (3000 rpm, 85 %).
        val v = 60 / 3.6
        val climbW = mass * EfficiencyMap.G * v * 0.05 + aero(v) + rolling(v)
        val fuelLh = climbW / 0.25 / fuelWPerLh
        val samples = ride(60.0, 4000.0, grade = 0.05, climbEndM = 3000.0) { d ->
            if (d in 1000.0..3000.0) listOf(3000.0, 85.0, fuelLh, 80.0) else listOf(2000.0, 30.0, 3.0, 20.0)
        }
        val c = EfficiencyMap.fromSamples(samples).cellAt(EfficiencyMap.rpmBin(3000.0), EfficiencyMap.loadBin(85.0), mass)!!
        assertEquals(0.25, c.efficiency, 0.02)
    }

    @Test fun heavierCarMeansMoreWorkForTheSameFuel() {
        val fuelLh = 6.0
        val map = EfficiencyMap.fromSamples(ride(60.0, 4000.0, grade = 0.05, climbEndM = 3000.0) { d ->
            if (d in 1000.0..3000.0) listOf(3000.0, 85.0, fuelLh, 80.0) else listOf(2000.0, 30.0, 3.0, 20.0)
        })
        val light = map.cellAt(EfficiencyMap.rpmBin(3000.0), EfficiencyMap.loadBin(85.0), 1000.0)!!.efficiency
        val heavy = map.cellAt(EfficiencyMap.rpmBin(3000.0), EfficiencyMap.loadBin(85.0), 1500.0)!!.efficiency
        assertTrue(heavy > light)
    }

    @Test fun coastingAndFuelCutAreLeftOut() {
        val map = EfficiencyMap.fromSamples(ride(80.0, 3000.0) { listOf(2200.0, 10.0, 0.0, 0.0) })
        assertEquals(0.0, map.totalS, 0.0)
    }

    @Test fun noAltitudeNoData() {
        val map = EfficiencyMap.fromSamples(ride(80.0, 3000.0, baro = false) { listOf(2200.0, 40.0, 5.0, 30.0) })
        assertEquals(0.0, map.totalS, 0.0)
        assertNull(map.overall(mass))
    }

    @Test fun storedSumsRoundTrip() {
        val map = EfficiencyMap.fromSamples(ride(90.0, 3000.0) { listOf(2500.0, 55.0, 5.0, 40.0) })
        val again = EfficiencyMap.fromSums(map.sums())
        assertEquals(map.overall(mass)!!, again.overall(mass)!!, 1e-12)
        assertEquals(2 * map.totalS, map.plus(again).totalS, 1e-9)
    }
}
