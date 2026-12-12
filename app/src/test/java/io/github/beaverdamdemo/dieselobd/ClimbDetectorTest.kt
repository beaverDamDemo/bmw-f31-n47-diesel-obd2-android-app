package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.data.AltitudeSource
import io.github.beaverdamdemo.dieselobd.data.ClimbDetector
import io.github.beaverdamdemo.dieselobd.data.Sample
import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.Pids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ClimbDetectorTest {

    /**
     * A ride at constant [kmh], 2 samples per second, with altitude from [profile] (metres
     * driven → height). [baro] puts it in the phone barometer column, else in GPS altitude.
     */
    private fun ride(
        totalM: Double, kmh: Double, baro: Boolean, noiseM: Double = 0.0, fuelLh: Double? = null,
        profile: (Double) -> Double,
    ): List<Sample> {
        val rnd = Random(42)
        val out = ArrayList<Sample>()
        var d = 0.0
        var t = 1_700_000_000_000L
        while (d <= totalM) {
            val h = profile(d) + (rnd.nextDouble() * 2 - 1) * noiseM
            val values = HashMap<String, Double>()
            values[Pids.SPEED.key] = kmh
            values[Pids.RPM.key] = 2000.0
            values[Pids.PEDAL.key] = 50.0
            if (baro) values[DerivedKeys.PHONE_ALT] = h
            fuelLh?.let { values[DerivedKeys.FUEL_CALC] = it }
            // Rough position: 1 m = 1e-5 degrees of latitude, enough for hill matching.
            out += Sample(t, 46.0 + d * 0.9e-5, 14.5, if (baro) null else h, null, 5.0, values)
            t += 500
            d += kmh / 3.6 * 0.5
        }
        return out
    }

    /** 1 km flat, 2 km at 5 % (100 m up), 1 km flat. */
    private fun hill(d: Double) = when {
        d < 1000 -> 300.0
        d < 3000 -> 300.0 + (d - 1000) * 0.05
        else -> 400.0
    }

    @Test fun findsOneClimbWithBarometer() {
        val a = ClimbDetector.analyse(ride(4000.0, 60.0, baro = true, noiseM = 0.3, profile = ::hill))
        assertEquals(AltitudeSource.BAROMETER, a.source)
        assertEquals(1, a.climbs.size)
        val c = a.climbs.single()
        assertEquals(100.0, c.gainM, 8.0)
        assertEquals(2000.0, c.lengthM, 250.0)
        assertEquals(5.0, c.avgGradePct, 0.6)
        assertEquals(c.lengthM / (60 / 3.6), c.durationS, 2.0)
        assertEquals(2000.0, c.avgRpm!!, 0.1)
        assertNull("no fuel data in this ride", c.fuelMl)
    }

    @Test fun findsClimbInNoisyGpsAltitude() {
        val a = ClimbDetector.analyse(ride(4000.0, 60.0, baro = false, noiseM = 6.0, profile = ::hill))
        assertEquals(AltitudeSource.GPS, a.source)
        assertEquals(1, a.climbs.size)
        assertEquals(100.0, a.climbs.single().gainM, 15.0)
    }

    @Test fun noisyFlatRoadIsNotAClimb() {
        val a = ClimbDetector.analyse(ride(5000.0, 60.0, baro = false, noiseM = 8.0) { 300.0 })
        assertTrue(a.climbs.isEmpty())
    }

    @Test fun smallHillIsIgnored() {
        // 20 m up: below the minimum gain.
        val a = ClimbDetector.analyse(ride(3000.0, 60.0, baro = true) { d -> 300.0 + (d - 1000).coerceIn(0.0, 400.0) * 0.05 })
        assertTrue(a.climbs.isEmpty())
    }

    @Test fun shortDipDoesNotSplitTheClimb() {
        // 2 km at 5 % with a 3 m dip in the middle.
        val a = ClimbDetector.analyse(ride(4000.0, 60.0, baro = true) { d ->
            hill(d) - if (d in 1900.0..2100.0) 3.0 + (d - 1900) * 0.05 else 0.0
        })
        assertEquals(1, a.climbs.size)
    }

    @Test fun fuelIsIntegrated() {
        // 6 L/h for the ~120 s of the climb = ~200 mL.
        val a = ClimbDetector.analyse(ride(4000.0, 60.0, baro = true, fuelLh = 6.0, profile = ::hill))
        val c = a.climbs.single()
        assertNotNull(c.fuelMl)
        assertEquals(6.0 * c.durationS / 3.6, c.fuelMl!!, 5.0)
        assertEquals(c.fuelMl!! / c.gainM * 100, c.mlPer100mGain!!, 0.001)
    }

    @Test fun sameHillMatchesRepeatAndNotOtherDirection() {
        val up = ClimbDetector.analyse(ride(4000.0, 60.0, baro = true, profile = ::hill)).climbs.single()
        val again = ClimbDetector.analyse(ride(4000.0, 80.0, baro = true, noiseM = 0.5, profile = ::hill)).climbs.single()
        assertTrue(ClimbDetector.sameHill(up, again))
        val reversed = up.copy(startLat = up.endLat, endLat = up.startLat)
        assertFalse(ClimbDetector.sameHill(up, reversed))
    }

    @Test fun standingStillDoesNotStretchTheClimb() {
        // Same hill, but with a minute stopped half way: length stays ~2 km.
        val base = ride(4000.0, 60.0, baro = true, profile = ::hill)
        val mid = base.size / 2
        val stop = (1..120).map { k ->
            val s = base[mid]
            s.copy(tMs = s.tMs + k * 500L, values = s.values + (Pids.SPEED.key to 0.0))
        }
        val shifted = base.subList(mid + 1, base.size).map { it.copy(tMs = it.tMs + 60_000) }
        val a = ClimbDetector.analyse(base.subList(0, mid + 1) + stop + shifted)
        val c = a.climbs.single()
        assertEquals(2000.0, c.lengthM, 250.0)
        assertTrue("stopped ${c.stoppedS}", c.stoppedS >= 55)
    }
}
