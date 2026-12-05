package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.data.RideDatabase
import io.github.beaverdamdemo.dieselobd.obd.GearShift
import io.github.beaverdamdemo.dieselobd.obd.GearShiftDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GearShiftDetectorTest {
    /** Readings every 350 ms (~3 Hz, like a real ELM327). */
    private class Drive {
        val d = GearShiftDetector()
        var t = 0L
        val shifts = mutableListOf<GearShift>()
        fun at(rpm: Double, speed: Double) {
            t += 350
            d.onReading(t, rpm, speed)?.let { shifts += it }
        }
        /** Accelerate in a gear with [ratio] rpm per km/h (ratio stays constant, a little noise). */
        fun inGear(ratio: Double, from: Double, to: Double, n: Int = 8) {
            for (i in 0 until n) {
                val v = from + (to - from) * i / (n - 1)
                val noise = if (i % 2 == 0) 1.01 else 0.99
                at(v * ratio * noise, v)
            }
        }
    }

    @Test
    fun manualUpshiftWithClutch() {
        val dr = Drive()
        dr.inGear(70.0, 20.0, 35.0) // 2nd
        // Clutch pressed: rpm falls toward idle while speed holds.
        dr.at(1800.0, 35.0); dr.at(1300.0, 35.0); dr.at(1500.0, 35.0)
        dr.inGear(45.0, 35.0, 50.0) // 3rd
        assertEquals(1, dr.shifts.size)
        val s = dr.shifts[0]
        assertEquals(1, s.direction)
        assertEquals(70.0, s.fromRatio, 3.0)
        assertEquals(45.0, s.toRatio, 3.0)
        assertTrue(s.endMs > s.startMs)
    }

    @Test
    fun fastAutomaticShiftWithoutInBetweenReadings() {
        val dr = Drive()
        dr.inGear(34.0, 60.0, 75.0)
        dr.inGear(28.0, 75.0, 90.0) // jumps straight to the next gear
        assertEquals(1, dr.shifts.size)
        assertEquals(1, dr.shifts[0].direction)
    }

    @Test
    fun downshift() {
        val dr = Drive()
        dr.inGear(28.0, 80.0, 70.0)
        dr.inGear(34.0, 70.0, 75.0)
        assertEquals(listOf(-1), dr.shifts.map { it.direction })
    }

    @Test
    fun blipThatReturnsToSameGearIsNotAShift() {
        val dr = Drive()
        dr.inGear(45.0, 40.0, 50.0)
        dr.at(50.0 * 52, 50.0) // wheel spin / converter slip
        dr.inGear(45.0, 50.0, 60.0)
        assertEquals(0, dr.shifts.size)
    }

    @Test
    fun steadyCruiseHasNoShifts() {
        val dr = Drive()
        repeat(5) { dr.inGear(28.0, 100.0, 105.0) }
        assertEquals(0, dr.shifts.size)
    }

    @Test
    fun longCoastInNeutralIsNotAShift() {
        val dr = Drive()
        dr.inGear(45.0, 50.0, 55.0)
        repeat(25) { dr.at(800.0, 55.0 - it * 0.5) } // ~9 s at idle rpm
        dr.inGear(34.0, 45.0, 55.0)
        assertEquals(0, dr.shifts.size)
    }

    @Test
    fun noShiftAcrossAStop() {
        val dr = Drive()
        dr.inGear(70.0, 30.0, 20.0)
        repeat(5) { dr.at(800.0, 0.0) }
        dr.inGear(45.0, 20.0, 30.0)
        assertEquals(0, dr.shifts.size)
    }

    @Test
    fun countShiftsCountsRuns() {
        assertEquals(2, RideDatabase.countShifts(listOf(0.0, 1.0, 1.0, 0.0, -1.0, null, 0.0)))
        assertEquals(2, RideDatabase.countShifts(listOf(1.0, -1.0)))
        assertEquals(0, RideDatabase.countShifts(listOf(0.0, null)))
    }
}
