package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.data.RpmLoadGrid
import io.github.beaverdamdemo.dieselobd.data.Sample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RpmLoadGridTest {
    private fun sample(i: Int, rpm: Double, load: Double) = Sample(
        tMs = i * 500L, lat = null, lon = null, alt = null, gpsSpeedKmh = null, gpsAccuracy = null,
        values = mapOf("rpm" to rpm, "load" to load),
    )

    @Test
    fun binsCoverTheRangeAndClampOutside() {
        assertEquals(0, RpmLoadGrid.rpmBin(500.0))
        assertEquals(8, RpmLoadGrid.rpmBin(1350.0)) // 1300–1400
        assertEquals(RpmLoadGrid.RPM_BINS - 1, RpmLoadGrid.rpmBin(4999.0))
        assertEquals(RpmLoadGrid.RPM_BINS - 1, RpmLoadGrid.rpmBin(6000.0))
        assertEquals(0, RpmLoadGrid.rpmBin(450.0))
        assertEquals(9, RpmLoadGrid.loadBin(100.0)) // 100 % goes in the top row
        assertEquals(2, RpmLoadGrid.loadBin(25.0))
    }

    @Test
    fun timeAddsUpPerCell() {
        // 60 s at idle (830 rpm, 30 %), 30 s cruising (1800 rpm, 40 %), engine off ignored.
        val s = (0 until 120).map { sample(it, 830.0, 30.0) } +
            (120 until 180).map { sample(it, 1800.0, 40.0) } +
            (180 until 200).map { sample(it, 0.0, 0.0) }
        val g = RpmLoadGrid.fromSamples(s)
        assertEquals(90.0, g.totalS, 0.6)
        assertEquals(60.0, g.at(RpmLoadGrid.rpmBin(830.0), 3), 0.01)
        val (r, l, share) = g.busiest()!!
        assertEquals(3, r); assertEquals(3, l); assertEquals(2.0 / 3, share, 0.01)
        assertTrue(g.summary()!!.startsWith("Most time: 800–900 rpm at 30–40 % load (67 %)"))
    }

    @Test
    fun liveAccumulationAndHighLoadShare() {
        var g = RpmLoadGrid()
        assertNull(g.busiest())
        g = g.plus(2000.0, 90.0, 1.0).plus(2000.0, 20.0, 3.0).plus(300.0, 50.0, 5.0) // last: engine off
        assertEquals(4.0, g.totalS, 0.001)
        assertEquals(0.25, g.shareAtLoad(80.0), 0.001)
    }
}
