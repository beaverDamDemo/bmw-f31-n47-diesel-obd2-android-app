package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.data.Badge
import io.github.beaverdamdemo.dieselobd.data.BadgeRide
import io.github.beaverdamdemo.dieselobd.data.Badges
import io.github.beaverdamdemo.dieselobd.data.GearTable
import io.github.beaverdamdemo.dieselobd.data.Ride
import io.github.beaverdamdemo.dieselobd.data.RideFacts
import io.github.beaverdamdemo.dieselobd.data.Sample
import io.github.beaverdamdemo.dieselobd.data.SharedRoute
import io.github.beaverdamdemo.dieselobd.data.Sun
import io.github.beaverdamdemo.dieselobd.ui.coldness
import io.github.beaverdamdemo.dieselobd.ui.cornerRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.hypot

class FunFeaturesTest {
    // ---- gears (ratios of a real Polo 1.2 TSI: 2nd to 6th; 1st is rarely long enough)
    private val polo = listOf(68.4, 45.8, 33.1, 26.4, 21.6)
    private fun drive(ratios: List<Double>, each: Int = 200) = ratios.asSequence().flatMap { r ->
        (0 until each).asSequence().map { i -> val v = (1100 / r + i % 20).toInt() + 1.0; v * r to v }
    }

    @Test fun learnsGears() {
        val t = GearTable.learn(drive(polo))!!
        assertEquals(2, t.first)
        assertEquals(5, t.ratios.size)
        assertEquals(2, t.gear(68.0 * 30, 30.0))
        assertEquals(6, t.gear(21.7 * 100, 100.0))
        assertNull(t.gear(54.0 * 40, 40.0)) // between 2nd and 3rd: clutch
        assertNull(t.gear(800.0, 50.0))     // rolling in neutral
        assertNull(t.gear(null, 50.0))
        assertEquals(1, GearTable.learn(drive(listOf(125.0) + polo))!!.first)
    }

    @Test fun gearsNeedEnoughDriving() {
        assertNull(GearTable.learn(drive(polo, each = 20)))
        assertNull(GearTable.learn(drive(listOf(33.1, 26.4, 21.6)))) // motorway only: can't number them
    }

    // ---- night
    @Test fun sunHeight() {
        fun at(t: String) = Sun.elevation(Instant.parse(t).toEpochMilli(), 45.5, 13.7)
        assertEquals(67.9, at("2026-06-21T11:07:00Z"), 1.0)  // 90 - 45.5 + 23.4 at noon
        assertEquals(21.1, at("2026-12-21T11:03:00Z"), 1.0)
        assertTrue(at("2026-12-21T19:00:00Z") < -20)
        assertEquals(1f, Sun.darkness(Instant.parse("2026-12-21T19:00:00Z").toEpochMilli(), 45.5, 13.7, 12), 0f)
        assertEquals(0f, Sun.darkness(Instant.parse("2026-06-21T11:00:00Z").toEpochMilli(), 45.5, 13.7, 23), 0f)
        assertEquals(1f, Sun.darkness(0, null, null, 23), 0f)
        assertEquals(0f, Sun.darkness(0, null, null, 12), 0f)
    }

    @Test fun coldEngine() {
        assertEquals(1f, coldness(20.0), 0f); assertEquals(0f, coldness(80.0), 0f); assertEquals(0f, coldness(null), 0f)
    }

    /** The corner squares never touch the round dial. */
    @Test fun cornersStayClear() {
        for ((w, h) in listOf(400f to 780f, 850f to 330f, 800f to 800f, 800f to 1000f, 600f to 500f)) {
            val c = cornerRoom(w, h)
            assertTrue("$w x $h: $c", c > 0 && hypot((w / 2 - c).coerceAtLeast(0f), (h / 2 - c).coerceAtLeast(0f)) >= minOf(w, h) / 2 - 0.5f)
        }
    }

    // ---- picture
    private fun fix(i: Int, lat: Double, lon: Double, acc: Double = 5.0) = Sample(i * 1000L, lat, lon, null, null, acc, emptyMap())

    @Test fun startAndEndAreHidden() {
        // North 10 km and back to the start: nothing within 1 km of home may be left, either way.
        val out = (0..500).map { fix(it, 45.0 + it * 0.0002, 14.0) }
        val ride = out + out.reversed().mapIndexed { i, s -> s.copy(tMs = (501 + i) * 1000L) }
        val pieces = SharedRoute.of(ride)
        assertEquals(1, pieces.size)
        val lat0 = ride.map { it.lat!! }.average()
        val home = (45.0 - lat0) * Math.PI / 180 * 6_371_000
        assertTrue(pieces.flatten().all { hypot(it.first, it.second - home) >= 999 })
        assertTrue(pieces.flatten().size > 700)
        // A bad first fix still counts as the start.
        val bad = listOf(fix(0, 45.05, 14.0, acc = 400.0)) + out.drop(1)
        val la = bad.drop(1).map { it.lat!! }.average()
        val y = (45.05 - la) * Math.PI / 180 * 6_371_000
        assertTrue(SharedRoute.of(bad).flatten().all { hypot(it.first, it.second - y) >= 999 })
    }

    @Test fun shortRideHasNoRoute() {
        assertTrue(SharedRoute.of((0..100).map { fix(it, 45.0 + it * 0.0002, 14.0) }).isEmpty())
        assertTrue(SharedRoute.of(emptyList()).isEmpty())
    }

    // ---- badges
    private fun ride(id: Long, km: Double, car: Long = 1, score: Int? = 40, ambient: Double? = 15.0, alt: Double? = 300.0, coolant: Double = 20.0, hardCold: Double = 5.0, climbs: List<Double> = emptyList()) =
        BadgeRide(Ride(id, id * 1000, id * 1000 + 500, 100, km, 90.0, 3000.0, "x", car), RideFacts(id, score, coolant, hardCold, ambient, ambient, alt), climbs)

    @Test fun badgesGoToTheRideTheyWereEarnedOn() {
        val s = Badges.of(listOf(ride(3, 30.0, car = 2, ambient = -3.0), ride(1, 60.0), ride(2, 45.0, score = 5, alt = 1200.0, climbs = listOf(350.0))))
        assertEquals(2L, s.earned[Badge.KM_100]!!.rideId)
        assertEquals(2L, s.earned[Badge.GENTLE_1]!!.rideId)
        assertEquals(2L, s.earned[Badge.ALT_1000]!!.rideId)
        assertEquals(2L, s.earned[Badge.CLIMB_300]!!.rideId)
        assertEquals(3L, s.earned[Badge.FROST]!!.rideId)
        assertEquals(3L, s.earned[Badge.TWO_CARS]!!.rideId)
        for (b in listOf(Badge.KM_1000, Badge.DEEP_FROST, Badge.HEAT, Badge.RIDES_10, Badge.ALT_2000)) assertFalse(b.name, b in s.earned)
        assertEquals(60.0, s.totals.longestKm, 0.0)
    }

    @Test fun nothingWithoutData() {
        assertTrue(Badges.of(emptyList()).earned.isEmpty())
        // A few metres in the yard don't count; missing values earn nothing.
        assertTrue(Badges.of(listOf(ride(1, 0.2, ambient = -20.0))).earned.isEmpty())
        assertTrue(Badges.of(listOf(ride(1, 5.0, score = null, ambient = null, alt = null))).earned.isEmpty())
    }

    @Test fun oneGpsJumpIsNoMountain() {
        val s = (0..100).map { Sample(it * 500L, 45.0, 14.0, if (it == 50) 3000.0 else 400.0, null, 5.0, emptyMap()) }
        assertEquals(400.0, RideFacts.from(1, s).maxAltM!!, 0.0)
    }
}
