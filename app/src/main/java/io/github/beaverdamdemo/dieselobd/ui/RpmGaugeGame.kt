package io.github.beaverdamdemo.dieselobd.ui

import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * Rev counters taken over from the motorbike game: Stack, Dragon eye, Volcano, Comet, Night racer,
 * Aurora, Bugatti EB110 and Miami neon. Measures are in [u] as in the game: the dial is 108 u in
 * radius. [t] = seconds, for flames and twinkling stars; 0 in still pictures.
 */

private val DrawScope.u: Float get() = dialR / 108f

private val LedRed = Color(0xFFFF291F)
private val LedAmber = Color(0xFFFFA814)
private val EyeGreen = Color(0xFF73FF59)
private val EyeGold = Color(0xFFFFC72E)
private val Lava = Color(0xFFFF6B14)
private val Ember = Color(0xFFFFCC52)
private val Ice = Color(0xFF8CEBFF)
private val Violet = Color(0xFF9E6BFF)
private val StackIce = Color(0xFF40D1FF)
private val StackYellow = Color(0xFFFFCC1A)
private val StackRed = Color(0xFFFF2429)
private val Silver = Color(0xFFEDF0F7)
private val Frost = Color(0xFFDBF5FF)
private val NeonPink = Color(0xFFFF2EA8)
private val NeonCyan = Color(0xFF1AF2FF)
private val NeonViolet = Color(0xFFAB65FF)

private val BOLD: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
private val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
internal val SLANTED: Typeface = Typeface.create("sans-serif", Typeface.BOLD_ITALIC)

private fun Color.light(f: Float) = lerp(this, Color.White, f).copy(alpha = alpha)
private fun Color.dark(f: Float) = lerp(this, Color.Black, f).copy(alpha = alpha)
private fun part(x: Float) = x - floor(x)
private fun DrawScope.off(x: Float, y: Float) = center + Offset(x * u, y * u)

/** Piece of a ring between two angles and two radii. */
private fun DrawScope.piece(a: Float, b: Float, r0: Float, r1: Float, color: Color) {
    val r = (r0 + r1) / 2 * u
    if (b > a) drawArc(color, a - 90f, b - a, false, center - Offset(r, r), Size(2 * r, 2 * r), style = Stroke((r1 - r0) * u))
}

/** Light on the dial between two angles: strong at [outer], gone at [inner]. */
private fun DrawScope.glow(a: Float, b: Float, inner: Float, outer: Float, color: Color) {
    if (b <= a) return
    val r = outer * u
    drawArc(
        Brush.radialGradient(inner / outer to color.copy(alpha = 0f), 1f to color, center = center, radius = r),
        a - 90f, b - a, true, center - Offset(r, r), Size(2 * r, 2 * r),
    )
}

/** Rim of shiny metal: light comes and goes twice around the dial. */
private fun DrawScope.shinyRim(r: Float, width: Float, dark: Color, bright: Color, turn: Float) {
    val colors = List(37) { i -> (0.5f + 0.5f * cos((i * 20f - turn) * PI.toFloat() / 180f)).let { lerp(dark, bright, it * it) } }
    // The gradient's seam would show as a hairline at 3 o'clock: cover it with its own colour.
    drawCircle(Brush.sweepGradient(colors, center), r * u, style = Stroke(width * u))
    piece(89f, 91f, r - width / 2, r + width / 2, colors[0])
}

private fun DrawScope.polygon(color: Color, p: List<Offset>) = drawPath(
    Path().apply { p.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) }; close() }, color,
)

private fun DrawScope.polyline(color: Color, width: Float, p: List<Offset>) = drawPath(
    Path().apply { p.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }, color, style = Stroke(width * u, cap = StrokeCap.Round),
)

/** Tapered pointer that starts away from the centre. */
private fun DrawScope.pointer(deg: Float, from: Float, to: Float, root: Float, tip: Float, color: Color) = rotate(deg, center) {
    polygon(color, listOf(off(-root, -from), off(-tip, -to), off(tip, -to), off(root, -from)))
}

private fun DrawScope.fourStar(p: Offset, r: Float, color: Color) =
    polygon(color, List(8) { at(it * 45f, (if (it % 2 == 0) r else r * 0.36f) * u, p) })

/** Stars spread evenly over the dial; every fourth one twinkles. */
private fun DrawScope.stars(count: Int, reach: Float, twinkling: Boolean, t: Float) {
    for (i in 0 until count) {
        if ((i % 4 == 0) != twinkling) continue
        val alpha = if (twinkling) 0.35f + 0.3f * sin(t * 2 + i) else 0.42f
        drawCircle(Color(0xFFD9E0FF).copy(alpha = alpha), (0.6f + i % 3 * 0.35f) * u, at(i * 137.508f, sqrt((i + 0.5f) / count) * reach * u))
    }
}

/** The numbers get smaller when a high red line makes the scale longer. */
private fun fit(s: RpmScale) = (7000f / s.max).coerceIn(0.7f, 1f)

private fun DrawScope.thousands(s: RpmScale, r: Float, size: Float, face: Typeface = BOLD, stretch: Float = 1f, color: (Int) -> Color) =
    numerals(s, r * u, size * fit(s) * u, face, stretch = stretch, color = color)

// ------------------------------------------------------------------ Stack: a ring of lights, the middle is the shift light

internal fun DrawScope.stackFace(s: RpmScale, z: RpmZones) {
    drawCircle(Color(0xFF1A1C21), 108 * u)
    drawCircle(Color(0xFF040508), 104 * u)
    drawCircle(Brush.radialGradient(listOf(Color(0xFF0B2230), Color(0xFF040508)), center, 82 * u), 82 * u)
    drawCircle(StackIce.copy(alpha = 0.35f), 106 * u, style = Stroke(1.5f * u))
    stackLights(s, z, 0, s.max, false)
}

private fun DrawScope.stackLights(s: RpmScale, z: RpmZones, from: Int, to: Int, lit: Boolean) {
    for (v in from until to step 100) {
        val a = s.angle(v.toFloat())
        val b = s.angle(v + 100f)
        val gap = min(0.55f, (b - a) * 0.15f)
        val color = zoneColor(v.toFloat(), z, lerp(StackIce, Color.White, 0.5f * s.fraction(v.toFloat())), StackYellow, StackRed)
        if (lit) piece(a, b, 81f, 103f, color.copy(alpha = 0.18f))
        piece(a + gap, b - gap, 85f, 99f, if (lit) color else color.copy(alpha = if (v >= z.warn) 0.30f else 0.13f))
    }
}

internal fun DrawScope.stackLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    stackLights(s, z, 0, (((rpm + 50) / 100).toInt() * 100).coerceIn(0, s.max), true)
    thousands(s, 69f, 17f) { v ->
        if (rpm < v) Color(0xFF758A99) else zoneColor(v.toFloat(), z, Color.White, StackYellow, StackRed.light(0.25f))
    }
    val high = rpm >= z.warn
    val ring = zoneColor(rpm, z, StackIce.copy(alpha = 0.55f), StackYellow, StackRed)
    if (high) drawCircle(ring.copy(alpha = 0.28f), 50 * u)
    drawCircle(Color(0xFF080B0F), 42 * u)
    drawCircle(ring, 43 * u, style = Stroke((if (high) 5 else 2) * u))
    label(digits, off(0f, 25f), 17 * u, if (rpm >= z.red) StackRed.light(0.25f) else StackIce, BOLD)
    pointer(s.angle(rpm), 46f, 102f, 3.5f, 0.3f, Color(0xEBFFFFFF))
}

// ------------------------------------------------------------------ Dragon eye: the pupil opens with the revs

private fun DrawScope.dragonScales(s: RpmScale, z: RpmZones, upTo: Float, lit: Boolean) {
    val step = s.max / 50f
    for (row in 0..1) for (i in 0 until 50) {
        val v = (i + row * 0.5f) * step
        if (lit && v + step / 2 > upTo) break
        val r = if (row == 0) 84f else 93f
        val color = zoneColor(v + step / 2, z, lerp(Color(0xFF26BFA6), EyeGreen, v / s.max), EyeGold, LedRed)
        val k = if (lit) 0.86f else 1f
        rotate(s.angle(v) + 2.7f, center) {
            // Pointed plate, leaning on the next one. Lit ones are smaller: the dark edge stays visible.
            val w = r * 0.052f * k
            fun p(x: Float, y: Float) = off(x * w, -(r + y * k))
            polygon(if (lit) color else color.dark(if (v + step / 2 >= z.warn) 0.58f else 0.80f), listOf(p(-0.9f, -4f), p(-0.75f, 4f), p(0f, 9.5f), p(0.75f, 4f), p(0.9f, -4f), p(0f, -7f)))
        }
    }
}

internal fun DrawScope.dragonFace(s: RpmScale, z: RpmZones) {
    drawCircle(Color(0xFF0E1713), 108 * u)
    drawCircle(Color(0xFF4D6B4D), 106 * u, style = Stroke(3 * u))
    dragonScales(s, z, 0f, false)
    thousands(s, 67f, 16f) { if (it >= z.red) LedRed.light(0.2f) else Color(0xFFCCF2B8) }
}

internal fun DrawScope.dragonLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String, t: Float) {
    dragonScales(s, z, rpm, true)
    val hot = zoneColor(rpm, z, EyeGold, LedAmber, LedRed)
    drawCircle(Brush.radialGradient(listOf(hot, lerp(Color(0xFF1A4D1A), hot, 0.45f), Color(0xFF1A4D1A)), center, 54 * u), 54 * u)
    for (i in 0 until 48) {
        val a = i * 7.5f + 1.7f * (i % 3)
        drawLine(Color(0x730F290D), at(a, (20 + i * 7 % 9) * u), at(a, (46 + i * 5 % 8) * u), 1.6f * u)
    }
    drawCircle(Color(0xFF08120A), 54 * u, style = Stroke(4 * u))
    // A slit with pointed ends; it breathes a little.
    val wide = (15 + 17 * s.fraction(rpm) + 0.6f * sin(t * 1.6f)) * 2
    drawPath(
        Path().apply {
            off(0f, -51f).let { moveTo(it.x, it.y) }
            for (side in listOf(1, -1)) { val c = off(side * wide, 0f); val e = off(0f, side * 51f); quadraticTo(c.x, c.y, e.x, e.y) }
            close()
        },
        Color(0xFF030403),
    )
    drawCircle(Color(0x73FFFFFF), 6 * u, off(-30f, -26f))
    label(digits, off(0f, 78f), 19 * u, if (rpm >= z.red) LedRed.light(0.3f) else EyeGreen, BOLD, 1.1f)
}

// ------------------------------------------------------------------ Volcano: lava fills the channel

internal fun DrawScope.volcanoFace(s: RpmScale, z: RpmZones) {
    drawCircle(Color(0xFF1A1312), 103 * u)
    for (i in 0 until 40) {
        val shade = 0.15f + i * 7 % 5 * 0.025f
        piece(i * 9f, i * 9f + 8.4f, 97f, 104 + i * 5 % 4 * 1.3f, Color(shade * 1.12f, shade, shade * 0.95f))
    }
    for ((from, to, color) in listOf(
        Triple(0, z.warn, Color(0xFF8C543D).dark(0.76f)), Triple(z.warn, z.red, LedAmber.dark(0.5f)), Triple(z.red, s.max, LedRed.dark(0.5f)),
    )) piece(s.angle(from.toFloat()), s.angle(to.toFloat()), 80f, 95f, color)
    // Glowing stones along the zones, with a bright line where each one starts.
    for ((from, to, color) in listOf(Triple(z.warn, z.red, LedAmber), Triple(z.red, s.max, LedRed))) {
        val a = s.angle(from.toFloat())
        val b = s.angle(to.toFloat())
        val n = ((b - a) / 7.5f).roundToInt().coerceAtLeast(1)
        for (i in 0 until n) {
            val x = a + (b - a) * i / n + 0.45f
            val y = a + (b - a) * (i + 1) / n - 0.45f
            piece(x, y, 96.5f, 106f, color.dark(0.35f)); piece(x, y, 98f, 104.5f, color); piece(x, y, 100.3f, 102f, color.light(0.45f))
        }
        drawLine(Color(0xFF0D0505), at(a, 77 * u), at(a, 107 * u), 6 * u)
        drawLine(color.light(0.35f), at(a, 77 * u), at(a, 107 * u), 3 * u)
    }
}

internal fun DrawScope.volcanoLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String, t: Float) {
    val k = s.fraction(rpm)
    val start = s.angle(0f)
    val here = s.angle(rpm)
    val over = rpm >= z.red
    // Hot rock behind the numbers, hottest at the front.
    val rock = if (over) LedRed else Lava
    glow(start, here, 46f, 80f, Color(0xFFB81A05).copy(alpha = 0.40f + 0.05f * sin(t * 3)))
    for ((i, back) in listOf(100f, 60f, 28f).withIndex()) glow(maxOf(start, here - back), here, 46f, 80f, rock.copy(alpha = 0.24f + 0.04f * sin(t * 4 + i * 2)))
    val cell = s.max / 60f
    piece(start, here, 77f, 98f, Lava.copy(alpha = 0.22f))
    for (i in 0 until 60) {
        val v = i * cell
        if (v >= rpm) break
        val flow = 0.5f + 0.5f * sin(v * 0.011f - t * 5) * sin(v * 0.0043f + t * 2.3f)
        val hot = when {
            v >= z.red -> lerp(LedRed, Color(0xFFFF8C73), flow)
            v >= z.warn -> lerp(Color(0xFFFA9E0D), Color(0xFFFFEB73), flow)
            else -> lerp(Color(0xFFE63308), Ember, 0.15f + 0.55f * flow)
        }
        val a = s.angle(v)
        val b = s.angle(min(v + cell, rpm)) + 0.2f
        piece(a, b, 80f, 95f, hot)
        piece(a, b, 85.5f, 88 + 3 * flow, hot.light(0.45f))
    }
    val tip = at(here, 87.5f * u)
    drawCircle(Ember.copy(alpha = 0.22f), 15 * u, tip); drawCircle(Ember, 9 * u, tip); drawCircle(Color(0xFFFFF7D9), 5 * u, tip)
    ticks(s, 1000, 80 * u, 76 * u, 2 * u) { Color(0xFFD9BFAD) }
    thousands(s, 65f, 17f) { Color(0xCC140503) }
    thousands(s, 65f, 16f) { zoneColor(it.toFloat(), z, Color(0xFFFFE0B3), LedAmber.light(0.2f), LedRed.light(0.25f)) }

    // The mountain at night.
    val crater = lerp(Color(0xFF120D1F), if (over) Color(0xFF8C0F0A) else Color(0xFF611C0F), 0.35f + 0.65f * k)
    drawCircle(Brush.radialGradient(listOf(crater, Color(0xFF120D1F)), center, 53 * u), 53 * u)
    // The higher the revs, the more stones fly and the higher they go.
    for (i in 0 until 5 + (26 * k).toInt()) {
        val p = part(t * (0.55f + i * 3 % 5 * 0.09f) + i * 0.618f)
        val side = part(i * 0.377f) * 2 - 1
        val high = (10 + 24 * k) * (0.6f + 0.4f * part(i * 0.731f))
        drawCircle((if (i % 3 == 0) Ember else Lava).copy(alpha = 1 - p * 0.7f), (2.4f - 1.4f * p) * u, off(side * (7 + 17 * k) * p, -11 - high * 4 * p * (1 - p)))
    }
    val fire = (5 + 15 * k) * (0.85f + 0.15f * sin(t * 17))
    polygon(Lava.copy(alpha = 0.75f), listOf(off(-7f, -8f), off(0f, -10 - fire), off(7f, -8f)))
    polygon(Ember, listOf(off(-4f, -8f), off(0f, -10 - fire * 0.6f), off(4f, -8f)))
    val foot = List(13) { at(118f + it * 124f / 12f, 53 * u) }
    polygon(Color(0xFF45302E), listOf(off(-10f, -11f), off(-4f, -7f), off(4f, -7f), off(10f, -11f), off(22f, 8f)) + foot + off(-22f, 8f))
    for (side in listOf(-1f, 1f)) {
        val run = listOf(off(side * 5, -7f), off(side * 13, 2f), off(side * 17, 14f), off(side * 27, 24f), off(side * 29, 38f))
        polyline(Lava.copy(alpha = 0.25f), 5 + 5 * k, run)
        polyline(lerp(Lava, Ember, 0.4f * k), 1.8f + 2.6f * k, run)
    }
    drawCircle(Color(0xFF47332E), 53 * u, style = Stroke(2.5f * u))
    label(digits, off(0f, 78f), 19 * u, if (over) LedRed.light(0.3f) else Ember, BOLD, 1.1f)
}

// ------------------------------------------------------------------ Comet: flies past the stars of the scale

internal fun DrawScope.cometFace() {
    drawCircle(Brush.radialGradient(listOf(Color(0xFF211447), Color(0xFF11092B), Color(0xFF050512)), center, 100 * u), 101 * u)
    shinyRim(104f, 8f, Color(0xFF2B1F57), Color(0xFFC7B8FF), 135f)
    stars(60, 97f, false, 0f)
}

internal fun DrawScope.cometLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String, t: Float) {
    stars(60, 97f, true, t)
    val start = s.angle(0f)
    val here = s.angle(rpm)
    val over = rpm >= z.red
    val fire = zoneColor(rpm, z, Ice, EyeGold, LedRed)
    // The sky glows along the whole way flown: violet far behind, the colour of the comet near it.
    glow(start, here, 36f, 82f, Color(0xFF804DFF).copy(alpha = 0.55f))
    for ((i, back) in listOf(80f, 45f, 20f).withIndex()) glow(maxOf(start, here - back), here, 36f, 82f, fire.copy(alpha = 0.20f + 0.04f * sin(t * 3 + i * 2)))
    val n = 48
    if (here - start > 1f) for (i in 0 until n) {
        val f = (i + 1f) / n
        val a = start + (here - start) * i / n
        val b = start + (here - start) * f + 0.2f
        val w = 4.5f + 6f * f
        piece(a, b, 89 - w * 1.4f, 89 + w * 1.25f, Violet.copy(alpha = 0.25f + 0.20f * f))
        piece(a, b, 89 - w * 0.7f, 89 + w * 0.7f, lerp(Color(0xFFB380FF), fire, f).copy(alpha = 0.62f + 0.33f * f))
    }
    for (v in 0..s.max step 500) {
        val big = v % 1000 == 0
        val lit = rpm >= v - 60
        val p = at(s.angle(v.toFloat()), 89 * u)
        val color = zoneColor(v.toFloat(), z, Ice, EyeGold, LedRed)
        if (lit) drawCircle(color.copy(alpha = 0.16f), (if (big) 8 else 5) * u, p)
        fourStar(p, if (big) 8f else 4.6f, if (lit) color.light(0.35f) else color.dark(0.5f))
    }
    thousands(s, 69f, 16f) { if (it >= z.red) LedRed.light(0.25f) else Color(0xFFDBE0FF) }
    val head = at(here, 89 * u)
    drawCircle(fire.copy(alpha = 0.25f), 17 * u, head); drawCircle(fire.copy(alpha = 0.85f), 11 * u, head); drawCircle(Color.White, 6.5f * u, head)

    val land = if (over) Color(0xFFD9291F) else lerp(Color(0xFF295CC7), Color(0xFFD9732E), ((rpm - z.warn + 800) / 800).coerceIn(0f, 1f))
    val moon = part(t * 0.16f + 0.1f) * 360f
    rotate(-16f, center) {
        // Half of the planet's ring behind it, the other half in front.
        fun ring(from: Float) {
            for (band in 0..2) {
                val rx = (40 + band * 5) * u
                drawArc(
                    lerp(Color(0xFFE6CCFF), Violet, band * 0.35f).copy(alpha = 0.85f - band * 0.18f), from, 180f, false,
                    center - Offset(rx, rx * 0.3f), Size(2 * rx, rx * 0.6f), style = Stroke(3.6f * u),
                )
            }
        }
        fun moonDot() { val a = moon * PI.toFloat() / 180f; drawCircle(Color(0xFFE0E0CC), 3.6f * u, off(cos(a) * 55, sin(a) * 16.5f)) }
        if (moon > 180) moonDot()
        ring(180f)
        drawCircle(land.copy(alpha = 0.18f), 34 * u)
        drawCircle(Brush.radialGradient(listOf(land, land.dark(0.38f)), off(-7f, -7f), 34 * u), 30 * u)
        for (i in -2..2) {
            val y = i * 10 + 2f
            val w = sqrt(29 * 29 - y * y)
            drawLine(Color(0x1AFFFFFF), off(-w, y), off(w, y), (3 + abs(i % 2) * 2) * u)
        }
        ring(0f)
        if (moon <= 180) moonDot()
    }
    label(digits, off(0f, 78f), 19 * u, if (over) LedRed.light(0.3f) else Ice, BOLD, 1.1f)
}

// ------------------------------------------------------------------ Night racer: blue light follows the needle

internal fun DrawScope.nightFace(s: RpmScale, z: RpmZones) {
    drawCircle(Color(0xFF030406), 103 * u)
    val zero = s.angle(0f)
    val warn = s.angle(z.warn.toFloat())
    val red = s.angle(z.red.toFloat())
    val end = s.angle(s.max.toFloat())
    for (i in 0 until 12) glow(zero + (warn - zero) * i / 12, zero + (warn - zero) * (i + 1) / 12, 55f, 97f, lerp(Color(0xFF081A2E), Color(0xFF33082B), i / 11f).copy(alpha = 0.75f))
    glow(warn, red, 46f, 97f, Color(0xFFFFAD0A).copy(alpha = 0.62f))
    glow(red, end, 42f, 97f, Color(0xFFFF0D0A).copy(alpha = 0.82f))
    // Silver arc, thicker in the middle, rose where the light is weaker.
    for (i in 0 until 88) {
        val f = i / 88f
        val a = zero + (end - zero) * f
        val w = 1.5f + 2.2f * sin(f * PI.toFloat())
        piece(a, a + (end - zero) / 88 + 0.25f, 101 - w, 101 + w, lerp(Color(0xFF995C66), Color(0xFFFFFAFA), 0.5f + 0.5f * cos(f * 13.2f - 0.4f)))
    }
}

internal fun DrawScope.nightLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    val zero = s.angle(0f)
    val warn = s.angle(z.warn.toFloat())
    val red = s.angle(z.red.toFloat())
    val end = s.angle(s.max.toFloat())
    val here = s.angle(rpm)
    val over = rpm >= z.red
    val lit = min(here, warn)
    glow(zero, lit, 36f, 97f, Color(0xFF0D29FF))
    for (back in listOf(90f, 55f, 28f, 12f)) glow(maxOf(zero, lit - back), lit, 36f, 97f, Color(0xFF1A80F2).copy(alpha = 0.28f))
    if (rpm >= z.warn && !over) glow(warn, red, 46f, 97f, Color(0xFFFFAD0A).copy(alpha = 0.7f))
    if (over) glow(red, end, 42f, 97f, Color(0xFFFF0D0A))
    for ((a, b, color) in listOf(Triple(warn, red, Color(0xFFFFAD0A)), Triple(red, end, Color(0xFFFF0D0A)))) {
        piece(a, b, 89f, 98f, color.copy(alpha = 0.30f)); piece(a, b, 91.5f, 96.5f, color); piece(a, b, 93.3f, 94.8f, color.light(0.5f))
    }
    ticks(s, 200, 95 * u, 90 * u, 1.5f * u, skip = 1000) { Silver.copy(alpha = 0.75f) }
    ticks(s, 1000, 95 * u, 86 * u, 3.6f * u) { Silver }
    thousands(s, 72f, 21f, SLANTED, 1.1f) { Silver }
    val front = if (over) Color(0xFFFFBFB3) else Color(0xFFA6E6FF)
    pointer(here, 48f, 99f, 7f, 3.5f, front.copy(alpha = 0.22f))
    pointer(here, 49f, 99f, 4.4f, 2f, Color(0xFF05050A))
    pointer(here, 50f, 98f, 3.2f, 1.1f, Color(0xFFFF731A))
    drawLine(Color(0xFFFFE0B3), at(here, 51 * u), at(here, 97 * u), 1.1f * u)
    val tens = digits.dropLast(1).ifEmpty { "0" }
    label(tens, off(2f, 2f), 42 * u, Color(0xFF737580), SLANTED, 1.2f)
    label(tens, off(2f, 0f), 42 * u, if (over) Color(0xFFFF6B66) else Silver, SLANTED, 1.2f)
    label("x10 RPM", off(2f, 28f), 12 * u, Color(0xFF808799), SLANTED, 1.15f)
}

// ------------------------------------------------------------------ Aurora: northern lights behind the needle, zones of ice

private fun aurora(v: Float, z: RpmZones): Color {
    if (v >= z.red) return LedRed
    val f = (v / z.red).coerceIn(0f, 1f)
    return if (f < 0.55f) lerp(Color(0xFF26FF80), Color(0xFF1AB8F2), f / 0.55f) else lerp(Color(0xFF1AB8F2), Color(0xFFB847FF), (f - 0.55f) / 0.45f)
}

internal fun DrawScope.auroraFace(s: RpmScale, z: RpmZones) {
    drawCircle(Color(0xFF030811), 101 * u)
    shinyRim(104f, 7f, Color(0xFF1A3347), Color(0xFFCCF2FF), 144f)
    stars(46, 96f, false, 0f)
    for (i in 0 until 40) piece(s.angle(i * z.warn / 40f), s.angle((i + 1) * z.warn / 40f) + 0.2f, 96.5f, 99.5f, aurora(i * z.warn / 40f, z).dark(0.45f))
}

/** A zone as a row of pointed ice crystals growing inwards; they glimmer one after the other. */
private fun DrawScope.iceSplinters(s: RpmScale, from: Int, to: Int, ice: Color, light: Color, rpm: Float, t: Float) {
    val a0 = s.angle(from.toFloat())
    val a1 = s.angle(to.toFloat())
    val n = ((a1 - a0) / 3.6f).roundToInt().coerceAtLeast(2)
    piece(a0, a1, 95.5f, 101.5f, ice.copy(alpha = 0.35f))
    for (i in 0 until n) {
        val a = a0 + (a1 - a0) * i / n
        val b = a0 + (a1 - a0) * (i + 1) / n
        val mid = (a + b) / 2 + 0.7f * sin(i * 2.7f)
        val length = if (i % 2 == 0) 15 + 3 * sin(i * 1.9f) else 8 + 2 * sin(i * 3.1f)
        val glint = (0.5f + 0.5f * sin(t * 2.4f - i * 0.8f)).pow(6)
        val lit = s.angle(rpm) >= mid
        val top = at(mid, 101 * u)
        val tip = at(mid, (100 - length) * u)
        polygon(lerp(ice, light, if (lit) 0.75f else 0.25f + 0.55f * glint), listOf(at(a, 101 * u), top, tip))
        polygon(if (lit) ice else ice.dark(0.42f), listOf(top, at(b, 101 * u), tip))
        if (glint > 0.6f && i % 2 == 0) fourStar(tip, 3.5f + 2 * glint, light.copy(alpha = glint))
    }
}

internal fun DrawScope.auroraLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String, t: Float) {
    stars(46, 96f, true, t)
    val here = s.angle(rpm)
    val top = rpm.coerceIn(0f, s.max.toFloat())
    val step = s.max / 64f
    var v = 0f
    // Curtains of light; their lower edge waves.
    while (v < top) {
        val near = v / top
        val rays = 0.80f + 0.20f * sin(v * 0.013f + t * 2.1f) * sin(v * 0.0047f - t * 1.3f)
        val hem = 37 + 9 * sin(v * 0.0031f + t * 1.7f) + 4 * sin(v * 0.0083f - t * 2.6f)
        glow(s.angle(v), s.angle(min(v + step, top)) + 0.1f, hem, 96f, aurora(v, z).copy(alpha = (0.42f + 0.5f * near * near) * rays))
        v += step
    }
    iceSplinters(s, z.warn, z.red, Color(0xFFFFC733), Color(0xFFFFF7B8), rpm, t)
    iceSplinters(s, z.red, s.max, Color(0xFFFF1A38), Color(0xFFFFA89E), rpm, t)
    ticks(s, 500, 96 * u, 91 * u, 1.4f * u, skip = 1000) { Frost.copy(alpha = 0.65f) }
    ticks(s, 1000, 96 * u, 86 * u, 2.8f * u) { Frost }
    thousands(s, 72f, 18f) { if (it >= z.red) LedRed.light(0.35f) else Frost }
    val light = aurora(rpm, z)
    pointer(here, 20f, 98f, 8f, 4f, light.copy(alpha = 0.28f))
    pointer(here, 20f, 97f, 4.6f, 1.8f, Color(0xFF03080F))
    pointer(here, 20f, 96f, 3.4f, 0.9f, if (rpm >= z.red) Color(0xFFFFCCC2) else Color.White)
    drawCircle(light.copy(alpha = 0.22f), 29 * u)
    drawCircle(Color(0xFF050D17), 25 * u)
    drawCircle(light.light(0.25f), 25 * u, style = Stroke(2.4f * u))
    label(digits, off(0f, 74f), 21 * u, if (rpm >= z.red) LedRed.light(0.3f) else Frost, BOLD, 1.1f)
}

// ------------------------------------------------------------------ Bugatti EB110: flat black dial let into burr walnut

internal fun DrawScope.eb110Face(s: RpmScale, z: RpmZones) {
    val white = Color(0xFFF5F5ED)
    clipPath(Path().apply { addOval(Rect(center, 108 * u)) }) {
        drawRect(Brush.linearGradient(listOf(Color(0xFF8A4526), Color(0xFF5E2812), Color(0xFF96512E)), off(-108f, -108f), off(108f, 108f)))
        // Burr figure: light and dark clouds from large to small. Fixed seed: same wood at every redraw.
        val random = Random(110)
        for ((count, cloudR) in listOf(120 to 22f, 500 to 9f, 1800 to 3f)) repeat(count) {
            val p = at(random.nextFloat() * 360f, (88 + random.nextFloat() * 22) * u)
            val cloud = cloudR * u * (0.5f + random.nextFloat())
            val color = if (random.nextInt(5) < 2) Color(0x38D08850) else Color(0x402A0D05)
            drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), p, cloud), cloud, p)
        }
    }
    drawCircle(Color(0xCC1A0A05), 107 * u, style = Stroke(2 * u))
    drawCircle(Color(0xFF050404), 95 * u)
    piece(99f, 225f, 94.7f, 96.3f, Color(0xFFE08C5C))
    drawCircle(Color(0xFF0C0C0D), 90 * u)
    drawCircle(Color(0xFF060607), 89 * u)
    val stroke = { v: Int -> zoneColor(v.toFloat(), z, white, Color(0xFFFFBD33), Color(0xFFFF3B21)) }
    ticks(s, 100, 87 * u, 80 * u, 1.4f * u, skip = 1000, color = stroke)
    ticks(s, 1000, 87 * u, 75 * u, 3f * u, color = stroke)
    for (v in 0..s.max step 1000) label("${v / 100}", at(s.angle(v.toFloat()), 62 * u), 17 * fit(s) * u, white, BOLD)
    label("giri/min x100", off(0f, -40f), 8 * u, white.dark(0.12f), MEDIUM)
    // EB, back to back, as on the grille.
    for (side in listOf(-1f, 1f)) {
        fun p(x: Float, y: Float) = off(side * x, -24 + y)
        drawLine(white, p(0.9f, -5.5f), p(0.9f, 5.5f), 1.5f * u)
        if (side < 0) for (y in listOf(-5f, 0f, 5f)) drawLine(white, p(0.9f, y), p(7f, y), 1.4f * u)
        else for (y in listOf(-2.6f, 2.6f)) {
            drawArc(white, -90f, 180f, false, p(1f, y - 2.6f), Size(5.2f * u, 5.2f * u), style = Stroke(1.4f * u))
            for (edge in listOf(y - 2.6f, y + 2.6f)) drawLine(white, p(0.9f, edge), p(3.8f, edge), 1.3f * u)
        }
    }
    drawRect(Color(0xFF808F80), off(-15f, 57f), Size(44 * u, 18 * u))
    drawRect(Color(0xFF1F1F21), off(-15f, 57f), Size(44 * u, 18 * u), style = Stroke(1.5f * u))
}

internal fun DrawScope.eb110Live(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    // Shift lights let into the wood: the yellow ones through the yellow zone, then the red ones.
    for (i in 0..6) {
        val yellow = i < 4
        val from = if (yellow) z.warn + (z.red - z.warn) * i / 4 else z.red + (i - 4) * 150
        val p = at((i - 3) * 8.6f, 101.5f * u)
        drawCircle(Color(0xFFCC9E6B), 5.6f * u, p)
        lamp(p, 4.0f * u, if (yellow) Color(0xFFFFD114) else Color(0xFFFF1A12), rpm >= from)
    }
    label(digits, off(7f, 66f), 15 * u, if (rpm >= z.red) Color(0xFFBF0A05) else Color(0xFF121714), MEDIUM)
    pointerWithShadow(s.angle(rpm))
    drawCircle(Color(0xFF0F0F11), 12 * u)
    drawCircle(Color(0xFF38383D), 12 * u, style = Stroke(1.1f * u))
    drawCircle(Color(0xFF1C1C1F), 4 * u)
}

private fun DrawScope.pointerWithShadow(deg: Float) {
    drawLine(Color(0x99000000), center + Offset(1.5f * u, 2.5f * u), at(deg, 80 * u) + Offset(1.5f * u, 2.5f * u), 4 * u)
    pointer(deg, 0f, 80f, 2.3f, 1.5f, Color(0xFFF5F5ED))
}

// ------------------------------------------------------------------ Miami neon: sunset over the sea between two neon tubes

private const val MIAMI_R = 58f
private const val MIAMI_SEA = 9f

private fun miamiHalf(y: Float) = sqrt(maxOf(0f, MIAMI_R * MIAMI_R - y * y))

private fun DrawScope.miamiLeds(s: RpmScale, z: RpmZones, upTo: Float, lit: Boolean) {
    for (i in 0 until 50) {
        val v = s.max * i / 50f
        val w = s.max * (i + 1) / 50f
        if (lit && upTo < (v + w) / 2) break
        val a = s.angle(v) + 0.8f
        val b = s.angle(w) - 0.8f
        val f = (v / z.warn).coerceIn(0f, 1f)
        val color = zoneColor(v + 1, z, if (f < 0.5f) lerp(NeonCyan, NeonViolet, f * 2) else lerp(NeonViolet, NeonPink, f * 2 - 1), LedAmber, LedRed)
        val zone = v + 1 >= z.warn
        if (lit) piece(a - 0.7f, b + 0.7f, 84f, 101f, color.copy(alpha = 0.22f))
        piece(a, b, 94f, 99.5f, if (lit) color else color.copy(alpha = if (zone) 0.32f else 0.13f))
        piece(a, b, 86f, 92f, if (lit) color.light(0.25f) else color.copy(alpha = if (zone) 0.26f else 0.10f))
    }
}

internal fun DrawScope.miamiFace(s: RpmScale, z: RpmZones) {
    drawCircle(Color(0xFF0B0517), 107 * u)
    miamiLeds(s, z, 0f, false)
    clipPath(Path().apply { addOval(Rect(center, MIAMI_R * u)) }) {
        drawRect(
            Brush.verticalGradient(listOf(Color(0xFF120533), Color(0xFF471347), Color(0xFFE63380)), off(0f, -58f).y, off(0f, MIAMI_SEA).y),
            off(-58f, -58f), Size(116 * u, (58 + MIAMI_SEA) * u),
        )
        for (i in 0 until 14) drawCircle(Color(0x99FFFFFF), 0.7f * u, off(i * 37 % 80 - 40f, -48f + i * 17 % 24))
        // The sun, cut into stripes toward the sea.
        for (i in 0 until 26) {
            val y = -23f + i
            if (y + MIAMI_SEA - 3 > MIAMI_SEA - 1) break
            if (i > 9 && (i - 10) % 5 < 1 + (i - 10) / 6) continue
            val half = sqrt(maxOf(0f, 23 * 23 - y * y))
            drawRect(lerp(Color(0xFFFFEB40), Color(0xFFFF408C), i / 25f), off(-half, y + MIAMI_SEA - 3), Size(half * 2 * u, 1.15f * u))
        }
        drawRect(Brush.verticalGradient(listOf(Color(0xFF1A0538), Color(0xFF0D031F)), off(0f, MIAMI_SEA).y, off(0f, 58f).y), off(-58f, MIAMI_SEA), Size(116 * u, 50 * u))
        for (i in -7..7) drawLine(NeonPink.copy(alpha = 0.55f), off(i * 7.6f, MIAMI_SEA), off(i * 7.6f + i * 27f, MIAMI_SEA + 54), u)
    }
}

internal fun DrawScope.miamiLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String, t: Float) {
    val k = s.fraction(rpm)
    val over = rpm >= z.red
    miamiLeds(s, z, rpm, true)
    thousands(s, 74f, 16f, SLANTED, 1.15f) { if (it >= z.red) LedRed.light(0.3f) else if (rpm >= it) Color.White else lerp(NeonCyan, Color.White, 0.25f) }
    if (over) drawCircle(Color(0x66FF0D14), 58 * u)
    // A skyline that is an equaliser: it dances with the revs.
    for (i in 0 until 12) {
        val x = if (i < 6) -52 + i * 5.6f else 24 + (i - 6) * 5.6f
        val beat = 0.45f + 0.55f * abs(sin(t * (3.1f + i * 5 % 4 * 0.7f) + i * 1.7f))
        for (j in 0..(5 * (0.15f + 0.85f * k) * beat).roundToInt()) {
            drawRect((if (j >= 4) NeonPink else if (j >= 2) LedAmber else NeonCyan).copy(alpha = 0.9f), off(x, MIAMI_SEA - 4 - j * 4), Size(4.4f * u, 3 * u))
        }
    }
    // The grid runs toward you.
    for (i in 0 until 7) {
        val f = (i + part(t * 1.4f)) / 7
        val y = MIAMI_SEA + (MIAMI_R - MIAMI_SEA) * f * f
        drawLine(NeonPink.copy(alpha = 0.25f + 0.65f * f), off(-miamiHalf(y), y), off(miamiHalf(y), y), 1.2f * u)
    }
    drawLine(NeonCyan.light(0.4f), off(-miamiHalf(MIAMI_SEA), MIAMI_SEA), off(miamiHalf(MIAMI_SEA), MIAMI_SEA), 1.6f * u)
    for (side in listOf(-1f, 1f)) {
        val palm = Color(0xFF0D031A)
        val sway = sin(t * 1.1f + side) * 0.8f
        fun p(x: Float, y: Float) = off(side * x, y)
        polyline(palm, 3f, listOf(p(38f, 26f), p(36f, 8f), p(37f, -8f), p(40 + sway, -22f)))
        for ((x, y) in listOf(-17f to 3f, -14f to -7f, -4f to -12f, 6f to -8f, 10f to 3f, -8f to 9f)) {
            polyline(palm, 2.6f, listOf(p(40 + sway, -22f), p(40 + sway + x * 0.55f, -26 + y * 0.6f), p(40 + sway + x * 0.85f, -22 + y)))
        }
    }
    for ((r, neon) in listOf(104.5f to NeonPink, 62f to NeonCyan)) {
        val color = if (over) LedRed else neon
        drawCircle(color.copy(alpha = 0.16f), r * u, style = Stroke(8 * u))
        drawCircle(color.copy(alpha = 0.9f), r * u, style = Stroke(2.8f * u))
        drawCircle(color.light(0.7f), r * u, style = Stroke(u))
    }
    drawRect(Color(0xD1080312), off(-33f, 24f), Size(66 * u, 25 * u))
    drawRect(NeonCyan, off(-33f, 24f), Size(66 * u, 25 * u), style = Stroke(1.3f * u))
    sevenSegment(digits, off(0f, 36.5f), 17 * u, if (over) LedRed else NeonCyan, NeonCyan.copy(alpha = 0.07f))
}
