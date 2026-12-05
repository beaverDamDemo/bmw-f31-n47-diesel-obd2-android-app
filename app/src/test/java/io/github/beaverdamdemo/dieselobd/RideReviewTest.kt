package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.data.CsvExporter
import io.github.beaverdamdemo.dieselobd.data.RideReview
import io.github.beaverdamdemo.dieselobd.data.Sample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideReviewTest {
    /** 2 samples per second, like the recorder. Pedal is % of travel (0 = released, 100 = floored). */
    private fun sample(i: Int, speed: Double, rpm: Double, pedal: Double, coolant: Double = 90.0) = Sample(
        tMs = 1_000_000L + i * 500L, lat = null, lon = null, alt = null, gpsSpeedKmh = null, gpsAccuracy = null,
        values = mapOf("speed" to speed, "rpm" to rpm, "pedal" to pedal, "coolant" to coolant),
    )

    @Test
    fun calmCruise() {
        val s = (0 until 600).map { sample(it, 80.0, 1800.0, 16.0) }
        val r = RideReview.from(s)!!
        assertEquals("Gentle", r.style)
        assertEquals(0, r.hardAccelerations)
        assertEquals(0, r.hardBrakings)
        assertEquals(1800.0, r.avgRpm!!, 0.1)
        assertEquals(80.0, r.avgMovingSpeedKmh!!, 0.1)
        assertEquals(0.0, r.fullThrottleS, 0.01)
        assertEquals(16.0, r.avgPedalPct!!, 0.5)
        assertEquals(1.0, r.rpmBandShares[1], 0.01) // all time in 1500–2500
    }

    @Test
    fun hardDriving() {
        // Repeated full-throttle sprints 20 -> 100 km/h in 8 s (2.8 m/s²), then hard braking back.
        val s = ArrayList<Sample>()
        var i = 0
        repeat(10) {
            for (k in 0 until 16) s += sample(i++, 20.0 + 5.0 * k, 4000.0, 100.0)
            for (k in 0 until 8) s += sample(i++, 100.0 - 10.0 * k, 1500.0, 0.0)
        }
        val r = RideReview.from(s)!!
        assertEquals("Hard", r.style)
        assertTrue("accels ${r.hardAccelerations}", r.hardAccelerations >= 8)
        assertTrue("brakes ${r.hardBrakings}", r.hardBrakings >= 8)
        assertTrue(r.fullThrottleS > 60)
        assertEquals(100.0, r.maxPedalPct!!, 0.1)
    }

    @Test
    fun pushingAColdEngineIsReported() {
        val s = (0 until 100).map { sample(it, 50.0, if (it in 40..60) 3600.0 else 1500.0, 30.0, coolant = 45.0) }
        val r = RideReview.from(s)!!
        assertEquals(10.5, r.coldHardS, 0.6)
        assertTrue(r.lines().any { it.second.contains("cold engine 0:1") })
    }

    @Test
    fun tooShortRideHasNoReview() {
        assertNull(RideReview.from((0 until 5).map { sample(it, 50.0, 1500.0, 20.0) }))
    }

    @Test
    fun reviewIsInTheCsvLegend() {
        val csv = CsvExporter.toCsv((0 until 100).map { sample(it, 60.0, 1700.0, 30.0) })
        val review = csv.lines().filter { it.startsWith("# Review – ") }
        assertNotNull(review.firstOrNull { it.startsWith("# Review – Throttle: ") })
        assertNotNull(review.firstOrNull { it.startsWith("# Review – Driving style: ") })
        // Commas would split the line into Excel cells; the viewer's legend parser must not take it for a column.
        assertFalse(review.any { ',' in it || " = " in it })
    }
}
