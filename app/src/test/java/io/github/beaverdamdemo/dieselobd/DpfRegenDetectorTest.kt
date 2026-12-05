package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.obd.DpfRegenDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DpfRegenDetectorTest {
    /** Catalyst temperature arrives about every 4 s (slow PID). */
    private class Run {
        val d = DpfRegenDetector()
        var t = 0L
        fun cat(c: Double, seconds: Int) {
            repeat(seconds / 4) { t += 4_000; d.onReading(t, c, null) }
        }
    }

    @Test
    fun normalDrivingNeverWarns() {
        val r = Run()
        r.cat(200.0, 600); r.cat(450.0, 300); r.cat(300.0, 300) // motorway full throttle peaked at 450 °C
        assertFalse(r.d.status.active)
        assertEquals(null, r.d.status.lastEndMs)
    }

    @Test
    fun shortHotBurstIsNotARegeneration() {
        val r = Run()
        r.cat(300.0, 60); r.cat(520.0, 20); r.cat(380.0, 60)
        assertFalse(r.d.status.active)
    }

    @Test
    fun regenerationStartsAndFinishes() {
        val r = Run()
        r.cat(300.0, 120)
        val hotFrom = r.t + 4_000
        r.cat(600.0, 40)
        assertTrue(r.d.status.active)
        assertEquals(hotFrom, r.d.status.startMs) // dated back to when it got hot
        // A short dip (e.g. coasting) does not end it.
        r.cat(380.0, 32); r.cat(590.0, 600)
        assertTrue(r.d.status.active)
        val coolFrom = r.t + 4_000
        r.cat(300.0, 80)
        assertFalse(r.d.status.active)
        assertEquals(hotFrom, r.d.status.lastStartMs)
        assertEquals(coolFrom, r.d.status.lastEndMs)
    }

    @Test
    fun dpfSensorWinsOverCatalyst() {
        val d = DpfRegenDetector()
        var t = 0L
        repeat(10) { t += 4_000; d.onReading(t, 300.0, 610.0) }
        assertTrue(d.status.active)
        assertTrue(d.status.fromDpfSensor)
        assertEquals(610.0, d.status.tempC!!, 0.01)
    }

    @Test
    fun noTemperatureKeepsState() {
        val d = DpfRegenDetector()
        d.onReading(1_000, null, Double.NaN)
        assertFalse(d.status.active)
        assertEquals(null, d.status.tempC)
    }
}
