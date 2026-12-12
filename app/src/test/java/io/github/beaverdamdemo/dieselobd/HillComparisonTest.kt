package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.data.AltitudeSource
import io.github.beaverdamdemo.dieselobd.data.ClimbStats
import io.github.beaverdamdemo.dieselobd.data.HillComparison
import io.github.beaverdamdemo.dieselobd.data.StoredClimb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HillComparisonTest {

    private var nextId = 1L

    private fun climb(
        fuelMl: Double?, durationS: Double = 120.0, entry: Double = 60.0, exit: Double = 60.0,
        gain: Double = 100.0, rpmPerKmh: Double? = 35.0, stoppedS: Double = 0.0,
    ) = StoredClimb(
        id = nextId, rideId = nextId++, hillId = 1,
        stats = ClimbStats(
            startMs = 0, endMs = (durationS * 1000).toLong(), gainM = gain, lengthM = 2000.0,
            startLat = 46.0, startLon = 14.5, endLat = 46.02, endLon = 14.5,
            entryKmh = entry, exitKmh = exit, minKmh = minOf(entry, exit), fuelMl = fuelMl,
            avgRpm = 2000.0, maxRpm = 2500.0, avgPedal = 60.0, avgLoad = 70.0, fullThrottleS = 0.0,
            gearShifts = 0, rpmPerKmh = rpmPerKmh, richShare = 0.0, avgTimingAdv = 10.0, avgIat = 20.0,
            stoppedS = stoppedS, altitudeSource = AltitudeSource.BAROMETER,
        ),
    )

    @Test fun sameSpeedsAndHeightNeedNoCorrection() {
        val cmp = HillComparison(listOf(climb(200.0), climb(220.0)), 1250.0)
        assertEquals(200.0, cmp.attempts[0].adjustedFuelMl!!, 1e-9)
        assertEquals(220.0, cmp.attempts[1].adjustedFuelMl!!, 1e-9)
    }

    @Test fun losingSpeedOnTheHillCountsAsExtraFuel() {
        // In at 90, out at 60: ½·1250·(25² − 16.67²) ≈ 217 kJ ≈ 27 mL at 25 % of 32 MJ/L.
        val cmp = HillComparison(listOf(climb(180.0, entry = 90.0, exit = 60.0), climb(200.0)), 1250.0)
        val adj = cmp.attempts[0].adjustedFuelMl!!
        val expected = 180.0 + HillComparison.joulesToMl(0.5 * 1250 * ((90 / 3.6) * (90 / 3.6) - (60 / 3.6) * (60 / 3.6)))
        assertEquals(expected, adj, 1e-6)
        assertEquals(27.1, adj - 180.0, 0.5)
        // 180 mL looked best, but counting the free momentum (≈207 mL) the steady 200 mL attempt wins.
        assertEquals(cmp.attempts[1], cmp.best)
    }

    @Test fun gainingSpeedIsCredited() {
        val cmp = HillComparison(listOf(climb(230.0, entry = 50.0, exit = 80.0)), 1250.0)
        assertTrue(cmp.attempts[0].adjustedFuelMl!! < 230.0)
    }

    @Test fun heightIsNormalisedToTheTypicalGain() {
        // Detected 4 m less than the others: gets the fuel for 4 m added (1250·9.81·4 J ≈ 6 mL).
        val cmp = HillComparison(listOf(climb(200.0), climb(200.0), climb(200.0, gain = 96.0)), 1250.0)
        assertEquals(100.0, cmp.refGainM, 1e-9)
        assertEquals(HillComparison.joulesToMl(1250 * 9.81 * 4), cmp.attempts[2].adjustedFuelMl!! - 200.0, 1e-6)
    }

    @Test fun stoppedAttemptsAreNotRanked() {
        val cmp = HillComparison(listOf(climb(150.0, stoppedS = 30.0), climb(200.0)), 1250.0)
        assertFalse(cmp.attempts[0].comparable)
        assertEquals(1, cmp.ranked.size)
        assertEquals(200.0, cmp.best!!.stats.fuelMl!!, 1e-9)
    }

    @Test fun withoutFuelDataRankByTime() {
        val cmp = HillComparison(listOf(climb(null, durationS = 130.0), climb(null, durationS = 110.0)), 1250.0)
        assertFalse(cmp.byFuel)
        assertNull(cmp.attempts[0].adjustedFuelMl)
        assertEquals(110.0, cmp.best!!.stats.durationS, 1e-9)
    }

    @Test fun gearGroupsFromRpmPerKmh() {
        // 45/44 = one gear, 36 another, 29/30 a third; highest ratio = lowest gear = group 0.
        val g = HillComparison.gearGroups(listOf(45.0, 36.0, 29.0, 44.0, 30.0, null))
        assertEquals(listOf(0, 1, 2, 0, 2, null), g)
        val cmp = HillComparison(listOf(climb(200.0, rpmPerKmh = 45.0), climb(190.0, rpmPerKmh = 30.0)), 1250.0)
        assertEquals(listOf(0, 1), cmp.attempts.map { it.gearGroup })
        assertEquals(2, cmp.gearRatios.size)
    }
}
