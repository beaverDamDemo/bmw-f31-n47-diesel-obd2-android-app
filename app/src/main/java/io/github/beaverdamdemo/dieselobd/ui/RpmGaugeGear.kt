package io.github.beaverdamdemo.dieselobd.ui

import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * Where a look shows the gear: from the dial's centre, in dial radii (x right, y down), in the gap
 * of its scale where the needle never goes. [size] = height of the digit in dial radii.
 * [onTop] = stands on something that moves, so it is drawn after it.
 */
internal class GearSpot(val x: Float, val y: Float, val size: Float, val color: Color, val onTop: Boolean = false)

private val White = Color(0xFFF4F6F8)
private val Ink = Color(0xFF15110A)
private val Orange = Color(0xFFFF9A3C)
private val Yellow = Color(0xFFFFD02E)

internal fun gearSpot(style: RpmStyle): GearSpot = when (style) {
    RpmStyle.BAVARIAN -> GearSpot(0f, 0.84f, 0.21f, White)
    RpmStyle.GOLD -> GearSpot(0f, 0.765f, 0.23f, Ink)
    RpmStyle.MOBY_DICK -> GearSpot(0.46f, 0.42f, 0.40f, White)
    RpmStyle.LED_RING -> GearSpot(0f, 0.70f, 0.34f, Color(0xFF6FD3FF))
    RpmStyle.IVORY -> GearSpot(0f, 0.62f, 0.26f, Color(0xFF7A1F1A))
    RpmStyle.LED_DIAL -> GearSpot(0f, 0.72f, 0.24f, White)
    RpmStyle.CARBON -> GearSpot(0f, 0.85f, 0.20f, White)
    RpmStyle.LED_TURBINE -> GearSpot(0f, 0.80f, 0.24f, Color(0xFF3BF0A0))
    RpmStyle.WHITE_RACE -> GearSpot(0f, 0.80f, 0.22f, Color(0xFFD01818))
    RpmStyle.COCKPIT -> GearSpot(0f, 0.68f, 0.30f, Color(0xFF7FC4FF))
    RpmStyle.LED_DOTS -> GearSpot(0f, 0.70f, 0.34f, White)
    RpmStyle.TITANIUM -> GearSpot(0f, 0.68f, 0.24f, Ink)
    RpmStyle.HURACAN -> GearSpot(0.44f, 0.44f, 0.36f, White)
    RpmStyle.FERRARI -> GearSpot(0.38f, 0.43f, 0.18f, White)
    RpmStyle.PORSCHE_992 -> GearSpot(0f, 0.69f, 0.20f, White)
    RpmStyle.PORSCHE_962 -> GearSpot(0.38f, 0.61f, 0.22f, Yellow)
    RpmStyle.F1_1985 -> GearSpot(0.06f, 0.62f, 0.28f, Yellow)
    RpmStyle.F40 -> GearSpot(0f, 0.72f, 0.26f, White)
    RpmStyle.F50 -> GearSpot(0.47f, 0.02f, 0.30f, Color(0xFFE8F03A))
    RpmStyle.EB110 -> GearSpot(0.083f, 0.34f, 0.23f, White)
    RpmStyle.COCKPIT_FAN -> GearSpot(0f, 0.82f, 0.22f, Color(0xFFCBA6FF))
    RpmStyle.COCKPIT_HORIZON -> GearSpot(0f, 0.68f, 0.36f, Color(0xFF6FE0D0))
    RpmStyle.STACK -> GearSpot(0f, -0.07f, 0.34f, Color(0xFFFFCC1A), onTop = true)
    RpmStyle.DRAGON_EYE -> GearSpot(0f, 0f, 0.24f, White, onTop = true)
    RpmStyle.VOLCANO -> GearSpot(0f, 0.25f, 0.24f, White, onTop = true)
    RpmStyle.COMET -> GearSpot(0f, -0.05f, 0.23f, White, onTop = true)
    RpmStyle.NIGHT_RACER -> GearSpot(0.51f, 0.49f, 0.24f, Color(0xFF8CD1FF))
    RpmStyle.AURORA -> GearSpot(0f, 0f, 0.23f, White, onTop = true)
    RpmStyle.MIAMI -> GearSpot(0f, 0.76f, 0.24f, Color(0xFFFF8CD9))
}

private val GEAR_FACE: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)

/** @param gear null = between gears, in neutral or with the clutch pressed: a faint dash */
internal fun DrawScope.drawRpmGear(style: RpmStyle, gear: Int?) {
    val s = gearSpot(style)
    val color = if (gear != null) s.color else s.color.copy(alpha = 0.35f)
    val p = center + Offset(s.x * dialR, s.y * dialR)
    if (style == RpmStyle.MIAMI) {
        // The last of four display digits, moved to the middle.
        val h = s.size * dialR
        sevenSegment(gear?.toString() ?: "-", p - Offset(h * 1.03f, 0f), h, color, Color.Transparent)
        return
    }
    // A capital digit is about 0.7 of the text size.
    label(gear?.toString() ?: "–", p, s.size * dialR / 0.7f, color, if (style == RpmStyle.NIGHT_RACER) SLANTED else GEAR_FACE)
}
