package io.github.beaverdamdemo.dieselobd

import io.github.beaverdamdemo.dieselobd.obd.EngineType
import io.github.beaverdamdemo.dieselobd.ui.RpmStyle
import io.github.beaverdamdemo.dieselobd.ui.RpmZones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RpmStyleTest {
    @Test
    fun `diesel scales end at 5000 or 5500, petrol ones at 7000, and show the red zone`() {
        for (style in RpmStyle.entries) for (engine in EngineType.entries) {
            val max = style.scale(engine).max
            assertTrue("$style $engine: $max", if (engine == EngineType.PETROL) max == 7000 else max == 5000 || max == 5500)
            assertTrue("$style $engine", RpmZones.of(engine).red < max)
        }
    }

    @Test
    fun `yellow and red zones`() {
        assertEquals(RpmZones(3000, 4000), RpmZones.of(EngineType.DIESEL))
        assertEquals(RpmZones(4500, 6000), RpmZones.of(EngineType.PETROL))
    }

    @Test
    fun `needle always moves forward and stops at the ends`() {
        for (style in RpmStyle.entries) for (engine in EngineType.entries) {
            val s = style.scale(engine)
            val angles = (0..s.max step 50).map { s.angle(it.toFloat()) }
            assertTrue("$style", angles.zipWithNext().all { (a, b) -> b > a })
            assertTrue("$style: more than one turn", angles.last() - angles.first() < 360f)
            assertEquals(angles.first(), s.angle(-100f), 0f)
            assertEquals(angles.last(), s.angle(9000f), 0f)
        }
    }

    @Test
    fun `style button goes through every style and back`() {
        var s = RpmStyle.BAVARIAN
        val seen = List(RpmStyle.entries.size) { s.also { s = s.next() } }
        assertEquals(RpmStyle.entries.toSet(), seen.toSet())
        assertEquals(RpmStyle.BAVARIAN, s)
        assertTrue(RpmStyle.entries.all { it.next().previous() == it })
    }

    @Test
    fun `unknown saved style falls back to the first`() {
        assertEquals(RpmStyle.BAVARIAN, RpmStyle.byName(null))
        assertEquals(RpmStyle.BAVARIAN, RpmStyle.byName("GONE"))
        assertEquals(RpmStyle.MOBY_DICK, RpmStyle.byName("MOBY_DICK"))
    }
}
