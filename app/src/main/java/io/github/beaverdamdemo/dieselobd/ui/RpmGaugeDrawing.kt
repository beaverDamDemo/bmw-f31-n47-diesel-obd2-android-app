package io.github.beaverdamdemo.dieselobd.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.CornerRadius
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
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/*
 * The drawing of every rev counter style. Each style has a face (scale, numerals: drawn once) and a
 * live part (needle, digits, lit segments: drawn every frame). All sizes are fractions of the dial
 * radius, so it looks the same on a phone and on a tablet.
 */

// ------------------------------------------------------------------ colours and fonts

private val Red = Color(0xFFE53935)
private val Amber = Color(0xFFFFB300)
private val GoldInk = Color(0xFF15110A)

private val SANS_BOLD: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
private val CONDENSED: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
private val CONDENSED_ITALIC: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
private val SERIF: Typeface = Typeface.create("serif", Typeface.NORMAL)

// ------------------------------------------------------------------ entry points

internal fun DrawScope.drawRpmFace(style: RpmStyle, scale: RpmScale, zones: RpmZones) = when (style) {
    RpmStyle.BAVARIAN -> bavarianFace(scale, zones)
    RpmStyle.GOLD -> goldFace(scale, zones)
    RpmStyle.MOBY_DICK -> mobyFace(scale, zones)
    RpmStyle.LED_RING -> ledRingFace(scale)
    RpmStyle.IVORY -> ivoryFace(scale, zones)
    RpmStyle.LED_DIAL -> ledDialFace(scale, zones)
    RpmStyle.CARBON -> carbonFace(scale, zones)
    RpmStyle.LED_TURBINE -> turbineFace(scale, zones)
    RpmStyle.WHITE_RACE -> whiteRaceFace(scale, zones)
    RpmStyle.COCKPIT -> cockpitFace(scale, zones)
    RpmStyle.LED_DOTS -> ledDotsFace(scale, zones)
    RpmStyle.TITANIUM -> titaniumFace(scale, zones)
    RpmStyle.HURACAN -> huracanFace(scale, zones)
    RpmStyle.FERRARI -> ferrariFace(scale, zones)
    RpmStyle.PORSCHE_992 -> porscheFace(scale, zones)
    RpmStyle.PORSCHE_962 -> porsche962Face(scale, zones)
    RpmStyle.F1_1985 -> f1Face(scale, zones)
    RpmStyle.F40 -> f40Face(scale, zones)
    RpmStyle.F50 -> f50Face(scale, zones)
    RpmStyle.EB110 -> eb110Face(scale, zones)
    RpmStyle.COCKPIT_FAN -> fanFace(scale, zones)
    RpmStyle.COCKPIT_HORIZON -> horizonFace(scale, zones)
}

internal fun DrawScope.drawRpmLive(style: RpmStyle, scale: RpmScale, zones: RpmZones, rpm: Float, peak: Float, hasValue: Boolean) {
    // Digits step in tens: single revs would only flicker.
    val digits = if (hasValue) ((rpm / 10).roundToInt() * 10).toString() else "----"
    when (style) {
        RpmStyle.BAVARIAN -> bavarianLive(scale, rpm, digits)
        RpmStyle.GOLD -> goldLive(scale, rpm)
        RpmStyle.MOBY_DICK -> mobyLive(scale, zones, rpm)
        RpmStyle.LED_RING -> ledRingLive(scale, zones, rpm, digits)
        RpmStyle.IVORY -> ivoryLive(scale, rpm)
        RpmStyle.LED_DIAL -> ledDialLive(scale, zones, rpm)
        RpmStyle.CARBON -> carbonLive(scale, rpm, digits)
        RpmStyle.LED_TURBINE -> turbineLive(scale, zones, rpm, digits)
        RpmStyle.WHITE_RACE -> whiteRaceLive(scale, rpm, digits)
        RpmStyle.COCKPIT -> cockpitLive(scale, zones, rpm, digits)
        RpmStyle.LED_DOTS -> ledDotsLive(scale, zones, rpm, digits)
        RpmStyle.TITANIUM -> titaniumLive(scale, zones, rpm)
        RpmStyle.HURACAN -> huracanLive(scale, zones, rpm, digits)
        RpmStyle.FERRARI -> ferrariLive(scale, rpm, digits)
        RpmStyle.PORSCHE_992 -> porscheLive(scale, zones, rpm, digits)
        RpmStyle.PORSCHE_962 -> porsche962Live(scale, zones, rpm, peak)
        RpmStyle.F1_1985 -> f1Live(scale, zones, rpm)
        RpmStyle.F40 -> f40Live(scale, rpm)
        RpmStyle.F50 -> f50Live(scale, zones, rpm, digits)
        RpmStyle.EB110 -> eb110Live(scale, rpm)
        RpmStyle.COCKPIT_FAN -> fanLive(scale, zones, rpm, digits)
        RpmStyle.COCKPIT_HORIZON -> horizonLive(scale, zones, rpm, digits)
    }
}

// ------------------------------------------------------------------ shared tools

/** Radius of the largest round dial that fits. */
private val DrawScope.dialR: Float get() = min(size.width, size.height) / 2f * 0.97f

/** Point at [deg] clockwise from 12 o'clock, [r] from the centre. */
private fun DrawScope.at(deg: Float, r: Float, c: Offset = center): Offset {
    val a = deg * PI.toFloat() / 180f
    return Offset(c.x + r * sin(a), c.y - r * cos(a))
}

private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

/** Text centred on [p]; [stretch] widens the letters. Only called from drawing (main thread), so one shared paint is enough. */
private fun DrawScope.label(text: String, p: Offset, sizePx: Float, color: Color, face: Typeface, stretch: Float = 1f) {
    textPaint.typeface = face
    textPaint.textScaleX = stretch
    textPaint.textSize = sizePx
    textPaint.color = color.toArgb()
    drawContext.canvas.nativeCanvas.drawText(text, p.x, p.y - (textPaint.ascent() + textPaint.descent()) / 2, textPaint)
}

/** Ticks every [step] rpm from [from] to [to], leaving out multiples of [skip]. */
private fun DrawScope.ticks(
    s: RpmScale, step: Int, outer: Float, inner: Float, width: Float, from: Int = 0, to: Int = s.max,
    skip: Int = 0, cap: StrokeCap = StrokeCap.Butt, color: (Int) -> Color,
) {
    for (rpm in from..to step step) {
        if (skip != 0 && rpm % skip == 0) continue
        val a = s.angle(rpm.toFloat())
        drawLine(color(rpm), at(a, inner), at(a, outer), width, cap)
    }
}

/** Numerals in thousands. */
private fun DrawScope.numerals(
    s: RpmScale, r: Float, sizePx: Float, face: Typeface, from: Int = 0, to: Int = s.max, stretch: Float = 1f,
    color: (Int) -> Color,
) {
    for (rpm in from..to step 1000) label("${rpm / 1000}", at(s.angle(rpm.toFloat()), r), sizePx, color(rpm), face, stretch)
}

/** Band along the scale, [r] = middle of the band. */
private fun DrawScope.band(s: RpmScale, from: Float, to: Float, r: Float, width: Float, color: Color, cap: StrokeCap = StrokeCap.Butt) {
    val a = s.angle(from)
    drawArc(
        color, a - 90f, s.angle(to) - a, useCenter = false,
        topLeft = center - Offset(r, r), size = Size(2 * r, 2 * r), style = Stroke(width, cap = cap),
    )
}

/** Warning lamp with a coloured glass dome, dark or lit. */
private fun DrawScope.lamp(p: Offset, lr: Float, color: Color, on: Boolean) {
    if (on) drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.6f), Color.Transparent), p, lr * 2.2f), lr * 2.2f, p)
    drawCircle(Color(0xFF0A0A0A), lr * 1.15f, p)
    val shade = if (on) 1f else 0.38f
    val glass = Color(color.red * shade, color.green * shade, color.blue * shade)
    drawCircle(Brush.radialGradient(listOf(if (on) Color.White else Color(0xFF9A8F88), glass, glass), p - Offset(lr * 0.3f, lr * 0.3f), lr * 1.3f), lr, p)
}

/** Tapered needle with a counterweight. */
private fun DrawScope.needle(deg: Float, length: Float, tail: Float, base: Float, tip: Float, color: Color) {
    val c = center
    rotate(deg, c) {
        // Soft shadow first, so the needle lifts off the dial.
        for ((shift, paint) in listOf(base * 0.45f to Color.Black.copy(alpha = 0.3f), 0f to color)) {
            drawPath(
                Path().apply {
                    moveTo(c.x - base / 2 + shift, c.y + tail)
                    lineTo(c.x - tip / 2 + shift, c.y - length)
                    lineTo(c.x + tip / 2 + shift, c.y - length)
                    lineTo(c.x + base / 2 + shift, c.y + tail)
                    close()
                },
                paint,
            )
        }
    }
}

private fun DrawScope.hub(r: Float, light: Color, dark: Color) =
    drawCircle(Brush.linearGradient(listOf(light, dark), center - Offset(r, r), center + Offset(r, r)), r)

/** Metal ring around a dial. */
private fun DrawScope.bezel(r: Float, width: Float, light: Color, dark: Color) = drawCircle(
    Brush.linearGradient(listOf(light, dark, light), center - Offset(r, r), center + Offset(r, r)),
    r - width / 2, style = Stroke(width),
)

// Seven-segment digits: bit 0 = top, then clockwise, bit 6 = middle.
private val SEGMENTS = mapOf(
    '0' to 0x3F, '1' to 0x06, '2' to 0x5B, '3' to 0x4F, '4' to 0x66,
    '5' to 0x6D, '6' to 0x7D, '7' to 0x07, '8' to 0x7F, '9' to 0x6F, '-' to 0x40,
)

/** Four seven-segment digits, right-aligned like a real display, centred on [p]; [h] = digit height. */
private fun DrawScope.sevenSegment(text: String, p: Offset, h: Float, on: Color, off: Color) {
    val w = h * 0.52f
    val pitch = w * 1.32f
    val t = h * 0.12f
    val gap = t * 0.12f
    val x0 = p.x - (pitch * 3 + w) / 2
    val y0 = p.y - h / 2
    fun horizontal(x: Float, y: Float) = Path().apply {
        moveTo(x + gap, y); lineTo(x + t / 2 + gap, y - t / 2); lineTo(x + w - t / 2 - gap, y - t / 2)
        lineTo(x + w - gap, y); lineTo(x + w - t / 2 - gap, y + t / 2); lineTo(x + t / 2 + gap, y + t / 2); close()
    }
    fun vertical(x: Float, y: Float) = Path().apply {
        val l = h / 2
        moveTo(x, y + gap); lineTo(x + t / 2, y + t / 2 + gap); lineTo(x + t / 2, y + l - t / 2 - gap)
        lineTo(x, y + l - gap); lineTo(x - t / 2, y + l - t / 2 - gap); lineTo(x - t / 2, y + t / 2 + gap); close()
    }
    text.padStart(4).takeLast(4).forEachIndexed { i, ch ->
        val bits = SEGMENTS[ch] ?: 0
        val x = x0 + i * pitch
        val shapes = listOf(
            horizontal(x, y0), vertical(x + w, y0), vertical(x + w, y0 + h / 2), horizontal(x, y0 + h),
            vertical(x, y0 + h / 2), vertical(x, y0), horizontal(x, y0 + h / 2),
        )
        shapes.forEachIndexed { b, path -> drawPath(path, if (bits shr b and 1 == 1) on else off) }
    }
}

private fun zoneColor(rpm: Float, z: RpmZones, normal: Color, warn: Color = Amber, red: Color = Red) = when {
    rpm >= z.red -> red
    rpm >= z.warn -> warn
    else -> normal
}

// ------------------------------------------------------------------ 1 Night cluster: black dial, orange needle, small digits

private fun DrawScope.bavarianFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    drawCircle(Brush.radialGradient(listOf(Color(0xFF1C2026), Color(0xFF07080A)), center, r), r)
    bezel(r, r * 0.03f, Color(0xFFB9C0C7), Color(0xFF4A5057))
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.9f, r * 0.045f, Red)
    ticks(s, 100, r * 0.92f, r * 0.88f, r * 0.007f, skip = 500) { Color.White.copy(alpha = 0.6f) }
    ticks(s, 500, r * 0.92f, r * 0.84f, r * 0.012f, skip = 1000) { Color.White }
    ticks(s, 1000, r * 0.92f, r * 0.8f, r * 0.022f) { Color.White }
    numerals(s, r * 0.67f, r * 0.19f, SANS_BOLD) { if (it >= z.red) Red else Color.White }
    label("1/min × 1000", center + Offset(0f, -r * 0.3f), r * 0.075f, Color(0xFF9AA3AD), SANS_BOLD)
}

private fun DrawScope.bavarianLive(s: RpmScale, rpm: Float, digits: String) {
    val r = dialR
    label(digits, center + Offset(0f, r * 0.5f), r * 0.22f, Color(0xFFFF9A3C), CONDENSED)
    label("rpm", center + Offset(0f, r * 0.66f), r * 0.08f, Color(0xFF9AA3AD), CONDENSED)
    needle(s.angle(rpm), r * 0.86f, r * 0.16f, r * 0.05f, r * 0.014f, Color(0xFFFF5A1F))
    hub(r * 0.11f, Color(0xFF3A4048), Color(0xFF0C0E11))
}

// ------------------------------------------------------------------ 2 Gold: black scale, numerals and needle on gold

private fun DrawScope.goldFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    drawCircle(Color(0xFF0D0C0A), r)
    bezel(r, r * 0.05f, Color(0xFF4A4438), Color(0xFF14120E))
    drawCircle(
        Brush.radialGradient(listOf(Color(0xFFFFE07A), Color(0xFFF2BC2B), Color(0xFFBE8412)), center - Offset(r * 0.25f, r * 0.35f), r * 1.35f),
        r * 0.94f,
    )
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.865f, r * 0.05f, Color(0xFFB3170F))
    drawCircle(GoldInk, r * 0.9f, style = Stroke(r * 0.006f))
    ticks(s, 100, r * 0.89f, r * 0.84f, r * 0.008f, skip = 500) { GoldInk }
    ticks(s, 500, r * 0.89f, r * 0.8f, r * 0.014f, skip = 1000) { GoldInk }
    ticks(s, 1000, r * 0.89f, r * 0.76f, r * 0.032f) { GoldInk }
    numerals(s, r * 0.6f, r * 0.25f, CONDENSED) { GoldInk }
    label("RPM", center + Offset(0f, r * 0.42f), r * 0.12f, GoldInk, CONDENSED)
    label("× 1000", center + Offset(0f, r * 0.54f), r * 0.08f, GoldInk, CONDENSED)
}

private fun DrawScope.goldLive(s: RpmScale, rpm: Float) {
    val r = dialR
    needle(s.angle(rpm), r * 0.84f, r * 0.2f, r * 0.06f, r * 0.014f, GoldInk)
    hub(r * 0.12f, Color(0xFF3B352A), Color(0xFF0A0907))
}

// ------------------------------------------------------------------ 3 Porsche 935/78 "Moby Dick"

/*
 * After photos of the car's cockpit: deep black tube, matt black face, 0 at the bottom, small
 * numerals squeezed along the edge up to where the turbo wakes up, then big ones further in with
 * fine ticks every 200, "1/MIN x 1000" low in the middle, warning lamps on the panel above.
 * The real scale ends at 10 000; here it ends at 6000.
 */
private const val MOBY_STRETCH_FROM = 3000

private fun DrawScope.mobyLamp(right: Boolean): Offset = at(if (right) 45f else -45f, dialR * 1.22f)

private fun DrawScope.mobyFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    val white = Color(0xFFECEDE8)
    // Dark aluminium panel behind the dial.
    drawRoundRect(
        Brush.verticalGradient(listOf(Color(0xFF3A3F45), Color(0xFF1B1E22)), center.y - r, center.y + r),
        center - Offset(r * 1.03f, r * 1.03f), Size(r * 2.06f, r * 2.06f), CornerRadius(r * 0.16f),
    )
    drawCircle(Color(0xFF050505), r)
    bezel(r, r * 0.12f, Color(0xFF2B2C2E), Color(0xFF08080A))
    drawCircle(Color(0xFF6B6F73), r * 0.88f, style = Stroke(r * 0.008f))
    drawCircle(Color(0xFF111213), r * 0.875f)

    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.79f, r * 0.075f, Color(0xFFD32A20))
    ticks(s, 200, r * 0.83f, r * 0.775f, r * 0.014f, from = MOBY_STRETCH_FROM, skip = 1000) { white }
    ticks(s, 1000, r * 0.83f, r * 0.745f, r * 0.02f, from = MOBY_STRETCH_FROM) { white }
    numerals(s, r * 0.76f, r * 0.1f, SANS_BOLD, to = MOBY_STRETCH_FROM - 1000) { white }
    numerals(s, r * 0.58f, r * 0.2f, SANS_BOLD, from = MOBY_STRETCH_FROM) { white }
    label("1/MIN", center + Offset(0f, r * 0.31f), r * 0.085f, white, SANS_BOLD)
    label("x", center + Offset(0f, r * 0.385f), r * 0.07f, white, SANS_BOLD)
    label("1000", center + Offset(0f, r * 0.465f), r * 0.085f, white, SANS_BOLD)
}

private fun DrawScope.mobyLive(s: RpmScale, z: RpmZones, rpm: Float) {
    val r = dialR
    // The lamps work: amber from the amber zone, red in the red zone.
    lamp(mobyLamp(right = false), r * 0.09f, Amber, rpm >= z.warn)
    lamp(mobyLamp(right = true), r * 0.09f, Color(0xFFFF2A1F), rpm >= z.red)
    needle(s.angle(rpm), r * 0.76f, r * 0.14f, r * 0.045f, r * 0.022f, Color(0xFFF4F4EF))
    hub(r * 0.1f, Color(0xFF2A2B2D), Color(0xFF050505))
}

// ------------------------------------------------------------------ 4 LED ring around big digits

private const val LED_STEP = 100

private fun DrawScope.ledRing(s: RpmScale, z: RpmZones?, rpm: Float) {
    val r = dialR
    for (v in 0 until s.max step LED_STEP) {
        val lit = z != null && rpm > v
        if (z != null && !lit) break
        val a = s.angle(v + LED_STEP / 2f)
        val color = if (z == null) Color(0xFF1B222A) else zoneColor(v + LED_STEP / 2f, z, AppColors.Accent)
        if (lit) drawLine(color.copy(alpha = 0.25f), at(a, r * 0.76f), at(a, r * 0.96f), r * 0.06f, StrokeCap.Round)
        drawLine(color, at(a, r * 0.78f), at(a, r * 0.94f), r * 0.032f, StrokeCap.Round)
    }
}

private fun DrawScope.ledRingFace(s: RpmScale) {
    val r = dialR
    drawCircle(Color(0xFF090C10), r)
    ledRing(s, null, 0f)
    numerals(s, r * 0.65f, r * 0.12f, CONDENSED) { AppColors.Dim }
    label("RPM", center + Offset(0f, r * 0.36f), r * 0.11f, AppColors.Dim, CONDENSED)
}

private fun DrawScope.ledRingLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    ledRing(s, z, rpm)
    label(digits, center, dialR * 0.46f, zoneColor(rpm, z, Color.White), CONDENSED)
}

// ------------------------------------------------------------------ 5 Vintage ivory: 1950s, chrome and serif numerals

private fun DrawScope.ivoryFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    val ink = Color(0xFF2B241B)
    bezel(r, r * 0.08f, Color(0xFFF5F5F5), Color(0xFF6E6E70))
    drawCircle(Brush.radialGradient(listOf(Color(0xFFFBF3DC), Color(0xFFF1E4C0), Color(0xFFD8C493)), center, r * 0.93f), r * 0.925f)
    drawCircle(ink, r * 0.87f, style = Stroke(r * 0.005f))
    drawCircle(ink, r * 0.81f, style = Stroke(r * 0.005f))
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.84f, r * 0.055f, Color(0xFFA83226))
    ticks(s, 100, r * 0.87f, r * 0.81f, r * 0.005f, skip = 500) { ink }
    ticks(s, 500, r * 0.87f, r * 0.79f, r * 0.012f) { ink }
    for (rpm in 0..s.max step 1000) drawCircle(ink, r * 0.018f, at(s.angle(rpm.toFloat()), r * 0.755f))
    // Written out in full, as on old dials.
    for (rpm in 0..s.max step 1000) label("$rpm", at(s.angle(rpm.toFloat()), r * 0.55f), r * 0.125f, ink, SERIF)
    label("Revolutions", center + Offset(0f, -r * 0.27f), r * 0.085f, ink, SERIF)
    label("per minute", center + Offset(0f, r * 0.26f), r * 0.085f, ink, SERIF)
}

private fun DrawScope.ivoryLive(s: RpmScale, rpm: Float) {
    val r = dialR
    needle(s.angle(rpm), r * 0.8f, r * 0.22f, r * 0.028f, r * 0.006f, Color(0xFF2B241B))
    hub(r * 0.075f, Color(0xFFF2F2F2), Color(0xFF77777A))
}

// ------------------------------------------------------------------ 6 Dial + LEDs: a real needle, with a ring of lamps around the dial that fills up with the revs

private const val RIM_LED_STEP = 200

private fun DrawScope.rimLeds(s: RpmScale, draw: (rpm: Int, p: Offset) -> Unit) {
    for (rpm in 0..s.max step RIM_LED_STEP) draw(rpm, at(s.angle(rpm.toFloat()), dialR * 0.925f))
}

private fun DrawScope.ledDialFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    // Dark metal housing that carries the lamps.
    drawCircle(Brush.linearGradient(listOf(Color(0xFF3B4046), Color(0xFF15171A)), center - Offset(r, r), center + Offset(r, r)), r)
    drawCircle(Color(0xFF60666D), r * 0.995f, style = Stroke(r * 0.01f))
    rimLeds(s) { _, p ->
        drawCircle(Color(0xFF08090A), r * 0.034f, p)
        drawCircle(Color(0xFF262A2F), r * 0.025f, p)
    }
    // Recessed dial.
    drawCircle(Color.Black, r * 0.855f)
    drawCircle(Brush.radialGradient(listOf(Color(0xFF24282D), Color(0xFF0D0F11)), center, r * 0.84f), r * 0.835f)
    band(s, z.warn.toFloat(), z.red.toFloat(), r * 0.8f, r * 0.03f, Amber)
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.8f, r * 0.03f, Red)
    ticks(s, 100, r * 0.775f, r * 0.74f, r * 0.006f, skip = 500) { Color(0xFF9BA2AA) }
    ticks(s, 500, r * 0.775f, r * 0.71f, r * 0.012f, skip = 1000) { Color.White }
    ticks(s, 1000, r * 0.775f, r * 0.67f, r * 0.026f) { if (it >= z.red) Red else Color.White }
    numerals(s, r * 0.54f, r * 0.21f, SANS_BOLD) { if (it >= z.red) Red else Color.White }
    label("RPM", center + Offset(0f, r * 0.36f), r * 0.09f, Color(0xFFC4CAD0), CONDENSED)
    label("× 1000", center + Offset(0f, r * 0.46f), r * 0.065f, Color(0xFF8B96A3), CONDENSED)
}

private fun DrawScope.ledDialLive(s: RpmScale, z: RpmZones, rpm: Float) {
    val r = dialR
    rimLeds(s) { v, p ->
        if (v == 0 || rpm < v) return@rimLeds
        val c = zoneColor(v.toFloat(), z, Color(0xFF35E06A), red = Color(0xFFFF3126))
        drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.6f), Color.Transparent), p, r * 0.07f), r * 0.07f, p)
        drawCircle(Brush.radialGradient(listOf(lerp(c, Color.White, 0.7f), c), p, r * 0.026f), r * 0.026f, p)
    }
    needle(s.angle(rpm), r * 0.73f, r * 0.16f, r * 0.05f, r * 0.014f, Color(0xFFFF3B2A))
    hub(r * 0.1f, Color(0xFF555B62), Color(0xFF0B0C0E))
}

// ------------------------------------------------------------------ 7 Carbon: weave, red needle, digits in a window

private fun DrawScope.carbonFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    clipPath(Path().apply { addOval(Rect(center, r)) }) {
        drawRect(Color(0xFF17181A))
        // Twill weave: every thread patch is shaded one way or the other.
        val cell = r / 22f
        val n = 23
        for (i in -n..n) for (j in -n..n) {
            val warp = Math.floorMod(i + j, 4) < 2
            val p = center + Offset(i * cell, j * cell)
            val shades = listOf(Color(0xFF33363A), Color(0xFF131415))
            drawRect(
                if (warp) Brush.verticalGradient(shades, p.y, p.y + cell) else Brush.horizontalGradient(shades.reversed(), p.x, p.x + cell),
                p, Size(cell * 0.94f, cell * 0.94f),
            )
        }
        drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)), center, r))
    }
    bezel(r, r * 0.035f, Color(0xFF7D1512), Color(0xFFE5392F))
    band(s, z.warn.toFloat(), z.red.toFloat(), r * 0.91f, r * 0.03f, Amber)
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.91f, r * 0.03f, Red)
    ticks(s, 250, r * 0.88f, r * 0.82f, r * 0.012f, skip = 1000) { Color(0xFFC9CDD2) }
    ticks(s, 1000, r * 0.88f, r * 0.76f, r * 0.03f) { if (it >= z.red) Red else Color.White }
    numerals(s, r * 0.62f, r * 0.24f, CONDENSED_ITALIC) { if (it >= z.red) Red else Color.White }
    val w = Size(r * 0.72f, r * 0.27f)
    val p = center + Offset(-w.width / 2, r * 0.47f)
    drawRoundRect(Color(0xFF050505), p, w, CornerRadius(r * 0.03f))
    drawRoundRect(Color(0xFF5A5E63), p, w, CornerRadius(r * 0.03f), style = Stroke(r * 0.008f))
}

private fun DrawScope.carbonLive(s: RpmScale, rpm: Float, digits: String) {
    val r = dialR
    sevenSegment(digits, center + Offset(0f, r * 0.605f), r * 0.18f, Color(0xFFFF4438), Color(0xFF1D0A09))
    needle(s.angle(rpm), r * 0.85f, r * 0.17f, r * 0.055f, r * 0.018f, Color(0xFFFF2D20))
    hub(r * 0.12f, Color(0xFF55595E), Color(0xFF0B0B0C))
}

// ------------------------------------------------------------------ 8 LED turbine: like the LED ring, but the blades get longer with the revs

private val TurbineGreen = Color(0xFF2EE6A0)

private fun DrawScope.blades(s: RpmScale, upTo: Float, color: (Float) -> Color) {
    val r = dialR
    for (v in 0 until s.max step LED_STEP) {
        if (v >= upTo) break
        val mid = v + LED_STEP / 2f
        val a = s.angle(mid)
        // Slanted: the outer end is a few degrees ahead, like a turbine wheel.
        val outer = r * (0.78f + 0.18f * s.fraction(mid))
        drawLine(color(mid), at(a, r * 0.7f), at(a + 5f, outer), r * 0.036f)
    }
}

private fun DrawScope.turbineFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    drawCircle(Brush.radialGradient(listOf(Color(0xFF0E1614), Color(0xFF070A0A)), center, r), r)
    blades(s, s.max.toFloat()) { zoneColor(it, z, Color(0xFF16241F), warn = Color(0xFF2E2410), red = Color(0xFF321413)) }
    drawCircle(Color(0xFF24352F), r * 0.66f, style = Stroke(r * 0.008f))
    numerals(s, r * 0.57f, r * 0.11f, CONDENSED) { if (it >= z.red) Red else Color(0xFF8FA79E) }
    label("RPM", center + Offset(0f, r * 0.33f), r * 0.1f, Color(0xFF8FA79E), CONDENSED)
}

private fun DrawScope.turbineLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    val r = dialR
    val c = zoneColor(rpm, z, TurbineGreen)
    // Light of the blades falling on the inner ring.
    if (rpm > LED_STEP) band(s, 0f, rpm, r * 0.66f, r * 0.016f, c)
    blades(s, rpm) { zoneColor(it, z, TurbineGreen) }
    label(digits, center, r * 0.42f, if (rpm >= z.warn) c else Color.White, CONDENSED)
}

// ------------------------------------------------------------------ 9 White race: white face, italic numerals, LCD window

private fun DrawScope.whiteRaceFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    val ink = Color(0xFF16181B)
    drawCircle(Color(0xFF101215), r)
    bezel(r, r * 0.05f, Color(0xFF5B6168), Color(0xFF16181B))
    drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFE4E7EA)), center, r), r * 0.94f)
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.86f, r * 0.11f, Color(0xFFE02020))
    ticks(s, 100, r * 0.91f, r * 0.86f, r * 0.007f, skip = 500) { ink }
    ticks(s, 500, r * 0.91f, r * 0.82f, r * 0.014f, skip = 1000) { ink }
    ticks(s, 1000, r * 0.91f, r * 0.78f, r * 0.026f) { ink }
    numerals(s, r * 0.64f, r * 0.23f, CONDENSED_ITALIC) { if (it >= z.red) Color(0xFFE02020) else ink }
    label("x1000 r/min", center + Offset(0f, -r * 0.28f), r * 0.08f, ink, CONDENSED_ITALIC)
    val w = Size(r * 0.66f, r * 0.26f)
    drawRoundRect(Color(0xFFB9C4B1), center + Offset(-w.width / 2, r * 0.4f), w, CornerRadius(r * 0.03f))
    drawRoundRect(ink, center + Offset(-w.width / 2, r * 0.4f), w, CornerRadius(r * 0.03f), style = Stroke(r * 0.012f))
}

private fun DrawScope.whiteRaceLive(s: RpmScale, rpm: Float, digits: String) {
    val r = dialR
    sevenSegment(digits, center + Offset(0f, r * 0.53f), r * 0.17f, Color(0xFF1B211A), Color(0xFFADB8A5))
    needle(s.angle(rpm), r * 0.86f, r * 0.18f, r * 0.05f, r * 0.016f, Color(0xFFE02020))
    hub(r * 0.11f, Color(0xFF4A4F55), Color(0xFF0E1012))
}

// ------------------------------------------------------------------ 10 Digital cockpit: a modern dashboard screen – light trail behind the pointer, digits in the middle

/** Light along the scale that fades out behind the pointer; [mid] = middle radius of the band. */
private fun DrawScope.trail(s: RpmScale, rpm: Float, mid: Float, width: Float, color: Color, peak: Float = 0.75f) {
    val a = s.angle(rpm)
    val swept = a - s.angle(0f)
    if (swept < 0.5f) return
    // Turned so that the pointer is at 3 o'clock, where a sweep gradient begins and ends.
    rotate(a - 90f, center) {
        drawArc(
            Brush.sweepGradient(0f to Color.Transparent, 1f - swept / 360f to color.copy(alpha = 0.06f), 1f to color.copy(alpha = peak), center = center),
            360f - swept, swept, useCenter = false,
            topLeft = center - Offset(mid, mid), size = Size(2 * mid, 2 * mid), style = Stroke(width),
        )
    }
}

/** Numerals of a screen: the one the pointer is passing grows and lights up. */
private fun DrawScope.growingNumerals(s: RpmScale, z: RpmZones, rpm: Float, r: Float, sizePx: Float) {
    for (v in 0..s.max step 1000) {
        val near = (1f - abs(rpm - v) / 700f).coerceIn(0f, 1f)
        val base = if (v >= z.red) Color(0xFFFF6B62) else Color(0xFFA9BCD3)
        label("${v / 1000}", at(s.angle(v.toFloat()), r), sizePx * (1f + 0.55f * near), lerp(base, Color.White, near), CONDENSED)
    }
}

private fun DrawScope.cockpitFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    drawRect(Brush.radialGradient(listOf(Color(0xFF13233A), Color(0xFF070B12)), center, r * 1.5f))
    band(s, 0f, s.max.toFloat(), r * 0.8f, r * 0.24f, Color(0xFF0C1522))
    band(s, 0f, z.red.toFloat(), r * 0.935f, r * 0.014f, Color(0xFF8FA6C2))
    band(s, z.warn.toFloat(), z.red.toFloat(), r * 0.935f, r * 0.03f, Amber)
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.935f, r * 0.03f, Red)
    ticks(s, 100, r * 0.915f, r * 0.89f, r * 0.005f, skip = 500) { Color(0xFF5F7590) }
    ticks(s, 500, r * 0.915f, r * 0.87f, r * 0.01f) { if (it >= z.red) Red else Color(0xFFD5E2F2) }
    drawCircle(Brush.verticalGradient(listOf(Color(0xFF17263B), Color(0xFF0A111C)), center.y - r / 2, center.y + r / 2), r * 0.47f)
    drawCircle(Color(0xFF38506E), r * 0.47f, style = Stroke(r * 0.008f))
    label("RPM", center + Offset(0f, r * 0.2f), r * 0.085f, Color(0xFF8FA6C2), CONDENSED)
}

private fun DrawScope.cockpitLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    val r = dialR
    val c = zoneColor(rpm, z, Color(0xFF3FA9FF))
    val a = s.angle(rpm)
    trail(s, rpm, r * 0.8f, r * 0.24f, c)
    growingNumerals(s, z, rpm, r * 0.77f, r * 0.13f)
    drawLine(c.copy(alpha = 0.35f), at(a, r * 0.49f), at(a, r * 0.93f), r * 0.05f, StrokeCap.Round)
    drawLine(Color.White, at(a, r * 0.49f), at(a, r * 0.93f), r * 0.018f, StrokeCap.Round)
    label(digits, center - Offset(0f, r * 0.02f), r * 0.31f, if (rpm >= z.warn) c else Color.White, CONDENSED)
}

// ------------------------------------------------------------------ 11 LED dots: like the LED ring, made of three rows of round lamps

private val DotRows = listOf(0.77f to 0.017f, 0.845f to 0.021f, 0.93f to 0.026f) // Radius, dot size.
private val IceWhite = Color(0xFFDCEBFF)

private fun DrawScope.ledDots(s: RpmScale, upTo: Float, color: (Float) -> Color) {
    val r = dialR
    for (v in 0 until s.max step LED_STEP) {
        if (v >= upTo) break
        val mid = v + LED_STEP / 2f
        val a = s.angle(mid)
        val c = color(mid)
        for ((row, dot) in DotRows) drawCircle(c, r * dot, at(a, r * row))
    }
}

private fun DrawScope.ledDotsFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    drawCircle(Color(0xFF08090C), r)
    ledDots(s, s.max.toFloat()) { zoneColor(it, z, Color(0xFF1C2026), warn = Color(0xFF33280F), red = Color(0xFF381615)) }
    numerals(s, r * 0.65f, r * 0.12f, CONDENSED) { if (it >= z.red) Red else Color(0xFF99A3B0) }
    label("RPM", center + Offset(0f, r * 0.36f), r * 0.11f, Color(0xFF99A3B0), CONDENSED)
}

private fun DrawScope.ledDotsLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    val r = dialR
    // Soft light behind the lit lamps, coloured by zone.
    fun glow(from: Int, to: Int, c: Color) {
        val end = min(rpm, to.toFloat())
        if (end > from) band(s, from.toFloat(), end, r * 0.855f, r * 0.24f, c.copy(alpha = 0.13f))
    }
    glow(0, z.warn, Color(0xFF6FA8FF)); glow(z.warn, z.red, Amber); glow(z.red, s.max, Red)
    ledDots(s, rpm) { zoneColor(it, z, IceWhite) }
    label(digits, center, r * 0.46f, zoneColor(rpm, z, Color.White), CONDENSED)
}

// ------------------------------------------------------------------ 12 Titanium: brushed metal dial with a needle, and a light around the edge that changes colour

private fun DrawScope.titaniumFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    val ink = Color(0xFF14171A)
    drawCircle(Color(0xFF0B0D0F), r)
    // Brushed in circles: light and dark reflections alternate around the dial.
    val light = Color(0xFFC3C8CD)
    val dark = Color(0xFF7E858C)
    val brushed = Brush.sweepGradient(listOf(dark, light, dark, light, dark, light, dark), center)
    drawCircle(brushed, r * 0.88f)
    // A sweep gradient leaves a hairline where it starts (3 o'clock). The pattern repeats every
    // 120 degrees, so a slice of it turned by that much covers the line without showing.
    rotate(120f, center) {
        drawArc(brushed, -140f, 40f, useCenter = true, topLeft = center - Offset(r * 0.88f, r * 0.88f), size = Size(r * 1.76f, r * 1.76f))
    }
    var ring = 0.1f
    while (ring < 0.87f) {
        drawCircle(Color.Black.copy(alpha = 0.07f), r * ring, style = Stroke(r * 0.004f))
        ring += 0.016f
    }
    drawCircle(Color(0xFF2B2F34), r * 0.88f, style = Stroke(r * 0.02f))
    band(s, z.warn.toFloat(), z.red.toFloat(), r * 0.835f, r * 0.045f, Color(0xFFF2A100))
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.835f, r * 0.045f, Color(0xFFC81E1E))
    ticks(s, 100, r * 0.855f, r * 0.81f, r * 0.007f, skip = 500) { ink }
    ticks(s, 500, r * 0.855f, r * 0.78f, r * 0.014f, skip = 1000) { ink }
    ticks(s, 1000, r * 0.855f, r * 0.74f, r * 0.028f) { ink }
    numerals(s, r * 0.6f, r * 0.23f, CONDENSED) { if (it >= z.red) Color(0xFFB01616) else ink }
    label("RPM × 1000", center + Offset(0f, r * 0.45f), r * 0.085f, ink, CONDENSED)
}

private fun DrawScope.titaniumLive(s: RpmScale, z: RpmZones, rpm: Float) {
    val r = dialR
    // Light tube in the edge: lit all the way round, white, then amber, then red.
    val c = zoneColor(rpm, z, Color(0xFFBFE3FF), red = Color(0xFFFF2D20))
    for ((w, alpha) in listOf(0.09f to 0.18f, 0.06f to 0.3f, 0.022f to 1f)) {
        drawCircle(c.copy(alpha = alpha), r * 0.945f, style = Stroke(r * w))
    }
    needle(s.angle(rpm), r * 0.82f, r * 0.18f, r * 0.055f, r * 0.014f, Color(0xFFE8400C))
    hub(r * 0.11f, Color(0xFF4B5157), Color(0xFF0D0F11))
}

// ------------------------------------------------------------------ 13 Lamborghini: after the screen of a Huracán

/*
 * White double ring open at the lower right, angular wide numerals inside it, red end of the scale,
 * a red pointer that only touches the ring. Hexagons as everywhere in that car.
 */
private fun DrawScope.hexagon(c: Offset, r: Float) = Path().apply {
    for (i in 0 until 6) at(i * 60f + 30f, r, c).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
    close()
}

private fun DrawScope.huracanFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    drawCircle(Color(0xFF07080A), r)
    // Honeycomb, fading out towards the middle.
    clipPath(Path().apply { addOval(Rect(center, r * 0.99f)) }) {
        val h = r * 0.15f
        val dx = h * 1.5f
        val dy = h * 1.732f
        for (i in -7..7) for (j in -7..7) {
            val p = center + Offset(i * dx, j * dy + if (i % 2 == 0) 0f else dy / 2)
            drawPath(hexagon(p, h), Color(0xFF1D232B), style = Stroke(r * 0.006f))
        }
        drawCircle(Brush.radialGradient(0f to Color(0xFF07080A), 0.6f to Color(0xE607080A), 1f to Color.Transparent, center = center, radius = r), r)
    }
    val end = s.max.toFloat()
    band(s, 0f, z.red.toFloat(), r * 0.95f, r * 0.014f, Color.White)
    band(s, 0f, z.red.toFloat(), r * 0.86f, r * 0.008f, Color.White)
    band(s, z.warn.toFloat(), z.red.toFloat(), r * 0.905f, r * 0.05f, Amber.copy(alpha = 0.85f))
    band(s, z.red.toFloat(), end, r * 0.95f, r * 0.014f, Red)
    band(s, z.red.toFloat(), end, r * 0.905f, r * 0.05f, Red)
    band(s, z.red.toFloat(), end, r * 0.86f, r * 0.008f, Red)
    ticks(s, 100, r * 0.95f, r * 0.915f, r * 0.006f, skip = 500) { Color.White }
    ticks(s, 500, r * 0.95f, r * 0.89f, r * 0.01f, skip = 1000) { Color.White }
    ticks(s, 1000, r * 0.95f, r * 0.83f, r * 0.018f) { Color.White }
    numerals(s, r * 0.7f, r * 0.17f, SANS_BOLD, stretch = 1.15f) { if (it >= z.red) Color(0xFFFF453A) else Color.White }
    label("RPM × 1000", center + Offset(0f, -r * 0.36f), r * 0.06f, Color(0xFFB8C0C8), SANS_BOLD, 1.15f)
    drawPath(hexagon(center, r * 0.3f), Color(0xFF0B0D10))
}

private fun DrawScope.huracanLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    val r = dialR
    val c = zoneColor(rpm, z, Color.White)
    drawPath(hexagon(center, r * 0.3f), c, style = Stroke(r * 0.012f))
    label(digits, center, r * 0.2f, c, SANS_BOLD, 0.95f)
    val a = s.angle(rpm)
    drawLine(Color(0x55FF2A1F), at(a, r * 0.5f), at(a, r * 0.97f), r * 0.05f)
    drawLine(Color(0xFFFF2A1F), at(a, r * 0.5f), at(a, r * 0.97f), r * 0.022f)
}

// ------------------------------------------------------------------ 14 Ferrari: after the rev counter of an 812 Superfast

/*
 * Yellow face in a deep dark housing, white ticks on a black ring, wide white numerals, fine rings
 * inside, needle half black and half silver with a red core, digits in a shield-shaped window.
 */
private fun DrawScope.ferrariShield(): Path {
    val r = dialR
    fun p(x: Float, y: Float) = center + Offset(x * r, y * r)
    return Path().apply {
        p(0.13f, 0.12f).let { moveTo(it.x, it.y) }
        p(0.7f, 0.12f).let { lineTo(it.x, it.y) }
        val c = p(0.68f, 0.4f)
        val e = p(0.4f, 0.59f)
        quadraticTo(c.x, c.y, e.x, e.y)
        p(0.13f, 0.47f).let { lineTo(it.x, it.y) }
        close()
    }
}

private fun DrawScope.ferrariFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    val white = Color(0xFFF7F7F2)
    // Housing: a deep tube with a light upper edge.
    drawCircle(Brush.verticalGradient(listOf(Color(0xFF85888C), Color(0xFF2A2C2F), Color(0xFF17181A)), center.y - r, center.y + r), r)
    drawCircle(Brush.verticalGradient(listOf(Color(0xFF1B1C1E), Color(0xFF3A3632)), center.y - r, center.y + r), r * 0.96f)
    drawCircle(Color(0xFFA9ACB0), r * 0.865f, style = Stroke(r * 0.012f))
    drawCircle(Color(0xFF0B0B0B), r * 0.86f)
    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFD21F), Color(0xFFF2B705), Color(0xFFC98F00)), center - Offset(0f, r * 0.2f), r * 1.05f), r * 0.77f)

    ticks(s, 100, r * 0.84f, r * 0.795f, r * 0.009f, skip = 1000) { if (it >= z.red) Color(0xFFFF4A3D) else white }
    ticks(s, 1000, r * 0.85f, r * 0.78f, r * 0.018f) { if (it >= z.red) Color(0xFFFF4A3D) else white }
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.75f, r * 0.03f, Color(0xFFD9200F))
    for (ring in listOf(0.43f, 0.45f, 0.47f, 0.49f)) band(s, 0f, s.max.toFloat(), r * ring, r * 0.005f, white)
    ticks(s, 1000, r * 0.49f, r * 0.43f, r * 0.006f) { white }
    // White on yellow needs an edge to stay readable in sunlight.
    for (v in 0..s.max step 1000) {
        val p = at(s.angle(v.toFloat()), r * 0.61f)
        label("${v / 1000}", p + Offset(r * 0.008f, r * 0.01f), r * 0.2f, Color(0x99402C00), SANS_BOLD, 1.25f)
        label("${v / 1000}", p, r * 0.2f, if (v >= z.red) Color(0xFFD9200F) else white, SANS_BOLD, 1.25f)
    }
    label("RPM", center + Offset(r * 0.27f, -r * 0.09f), r * 0.07f, Color(0xFF2A2000), SANS_BOLD, 1.2f)
    label("x 1000", center + Offset(r * 0.27f, -r * 0.02f), r * 0.05f, Color(0xFF2A2000), SANS_BOLD, 1.2f)
    drawPath(ferrariShield(), Color(0xFF170B09))
    drawPath(ferrariShield(), Color(0xFFB9BCC0), style = Stroke(r * 0.012f))
}

private fun DrawScope.ferrariLive(s: RpmScale, rpm: Float, digits: String) {
    val r = dialR
    label(digits, center + Offset(r * 0.385f, r * 0.29f), r * 0.21f, Color(0xFFFF4A2E), CONDENSED)
    val a = s.angle(rpm)
    needle(a, r * 0.8f, r * 0.24f, r * 0.05f, r * 0.026f, Color(0xFFD5D8DB))
    drawLine(Color(0xFF101010), at(a, -r * 0.24f), at(a, r * 0.32f), r * 0.05f)
    drawLine(Color(0xFFE0200F), at(a, r * 0.4f), at(a, r * 0.74f), r * 0.016f)
    drawCircle(Color(0xFF101010), r * 0.09f)
}

// ------------------------------------------------------------------ 15 Porsche 911: after the rev counter in the middle of a 992

/*
 * Matt black in steps, a dense ring of fine ticks, wide numerals close to it, glossy inner disc with
 * the digits, silver needle and hub, "1/min × 1000" at the very bottom.
 */
private fun DrawScope.porscheFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    val white = Color(0xFFF3F4EE)
    drawCircle(Brush.verticalGradient(listOf(Color(0xFF4A4D51), Color(0xFF1C1D1F), Color(0xFF36383B)), center.y - r, center.y + r), r)
    drawCircle(Color(0xFF0C0C0D), r * 0.96f)
    drawCircle(Color(0xFF2C2E30), r * 0.9f, style = Stroke(r * 0.01f))
    // Step with fine grooves that carries the numerals.
    drawCircle(Color(0xFF1B1C1E), r * 0.76f)
    var groove = 0.58f
    while (groove < 0.76f) {
        drawCircle(Color(0xFF101112), r * groove, style = Stroke(r * 0.005f))
        groove += 0.018f
    }
    drawCircle(Color(0xFF050506), r * 0.55f)
    drawCircle(Brush.verticalGradient(listOf(Color(0xFF7D8186), Color(0xFF26282A), Color(0xFFB9BDC1)), center.y - r * 0.55f, center.y + r * 0.55f), r * 0.55f, style = Stroke(r * 0.012f))

    ticks(s, 100, r * 0.87f, r * 0.81f, r * 0.009f, skip = 1000) { if (it >= z.red) Red else if (it >= z.warn) Amber else white }
    ticks(s, 1000, r * 0.88f, r * 0.77f, r * 0.03f) { if (it >= z.red) Red else white }
    numerals(s, r * 0.66f, r * 0.13f, SANS_BOLD, stretch = 1.2f) { if (it >= z.red) Color(0xFFFF5147) else white }
    label("1/min × 1000", center + Offset(0f, r * 0.84f), r * 0.05f, Color(0xFFC9CCCF), SANS_BOLD, 1.1f)
    label("rpm", center + Offset(0f, r * 0.43f), r * 0.07f, Color(0xFFC9CCCF), SANS_BOLD, 1.1f)
}

private fun DrawScope.porscheLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    val r = dialR
    label(digits, center + Offset(0f, r * 0.29f), r * 0.2f, zoneColor(rpm, z, Color.White), SANS_BOLD, 1.05f)
    needle(s.angle(rpm), r * 0.84f, r * 0.2f, r * 0.042f, r * 0.018f, Color(0xFFE9EBED))
    hub(r * 0.085f, Color(0xFFF2F3F4), Color(0xFF5E6368))
}

// ------------------------------------------------------------------ 16 Porsche 962

/*
 * After photos of the car's cockpit: slate grey face, yellow scale and needle, large matt black hub,
 * "x 1000 RPM" written at a slant in the free corner. The red needle is a tell-tale: it stays at the
 * highest revs reached. The real scale ends at 10 000.
 */
private val RaceYellow = Color(0xFFE8C21E)

private fun DrawScope.porsche962Face(s: RpmScale, z: RpmZones) {
    val r = dialR
    drawRect(Brush.verticalGradient(listOf(Color(0xFF1D2024), Color(0xFF0C0D0F))))
    drawCircle(Color(0xFF060607), r)
    bezel(r * 0.985f, r * 0.09f, Color(0xFF34373B), Color(0xFF0A0A0B))
    drawCircle(Color(0xFFB4B9BD), r * 0.885f, style = Stroke(r * 0.012f))
    drawCircle(Brush.linearGradient(listOf(Color(0xFF474D53), Color(0xFF30353A)), center - Offset(r, r), center + Offset(r, r)), r * 0.878f)
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.85f, r * 0.03f, Color(0xFFE5341F))
    ticks(s, 250, r * 0.83f, r * 0.77f, r * 0.012f, skip = 1000) { RaceYellow }
    ticks(s, 1000, r * 0.83f, r * 0.72f, r * 0.022f) { RaceYellow }
    numerals(s, r * 0.59f, r * 0.17f, SANS_BOLD) { RaceYellow }
    val p = at(138f, r * 0.52f)
    rotate(-38f, p) { label("x 1000 RPM", p, r * 0.085f, RaceYellow, SANS_BOLD) }
}

private fun DrawScope.porsche962Live(s: RpmScale, z: RpmZones, rpm: Float, peak: Float) {
    val r = dialR
    lamp(mobyLamp(right = false), r * 0.09f, Amber, rpm >= z.warn)
    lamp(mobyLamp(right = true), r * 0.09f, Color(0xFFFF2A1F), rpm >= z.red)
    needle(s.angle(peak), r * 0.8f, 0f, r * 0.05f, r * 0.04f, Color(0xFFFF4326))
    needle(s.angle(rpm), r * 0.8f, 0f, r * 0.05f, r * 0.03f, Color(0xFFFFE03A))
    hub(r * 0.2f, Color(0xFF1C1D1F), Color(0xFF070708))
}

// ------------------------------------------------------------------ 17 Formula 1, 1985: after the cockpit of a McLaren MP4/2

/*
 * Olive grey face with long yellow strokes, bolted into a plain black panel between four lamps. Here
 * the lamps come on one after the other as the revs near the red zone.
 */
private fun DrawScope.f1Face(s: RpmScale, z: RpmZones) {
    val r = dialR
    drawRect(Color(0xFF101112))
    drawCircle(Color(0xFF050505), r)
    bezel(r * 0.98f, r * 0.05f, Color(0xFF4A4D50), Color(0xFF151617))
    drawCircle(Brush.radialGradient(listOf(Color(0xFF6E705C), Color(0xFF55574A), Color(0xFF3B3D35)), center - Offset(r * 0.2f, r * 0.3f), r * 1.2f), r * 0.93f)
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.895f, r * 0.05f, Color(0xFFE0301E))
    ticks(s, 100, r * 0.87f, r * 0.83f, r * 0.008f, from = 2000, skip = 500) { RaceYellow }
    ticks(s, 500, r * 0.87f, r * 0.78f, r * 0.016f, from = 2000, skip = 1000) { RaceYellow }
    ticks(s, 1000, r * 0.87f, r * 0.7f, r * 0.03f) { RaceYellow }
    numerals(s, r * 0.61f, r * 0.12f, CONDENSED, to = 1000) { RaceYellow }
    numerals(s, r * 0.55f, r * 0.26f, CONDENSED, from = 2000) { RaceYellow }
    label("RPM x 1000", center + Offset(0f, r * 0.34f), r * 0.085f, RaceYellow, CONDENSED)
}

private fun DrawScope.f1Live(s: RpmScale, z: RpmZones, rpm: Float) {
    val r = dialR
    val green = Color(0xFF3BE070)
    lamp(at(-135f, r * 1.22f), r * 0.09f, green, rpm >= z.warn - 600)
    lamp(at(135f, r * 1.22f), r * 0.09f, green, rpm >= z.warn - 300)
    lamp(at(45f, r * 1.22f), r * 0.09f, Amber, rpm >= z.warn)
    lamp(at(-45f, r * 1.22f), r * 0.09f, Color(0xFFFF2A1F), rpm >= z.red)
    needle(s.angle(rpm), r * 0.82f, r * 0.14f, r * 0.05f, r * 0.02f, Color(0xFFFFF0A0))
    hub(r * 0.13f, Color(0xFF3E403A), Color(0xFF141513))
}

// ------------------------------------------------------------------ 18 Ferrari F40

/*
 * Plain black instrument with tall narrow white numerals, long white strokes and a white needle, set
 * in the blue-grey cloth that covers the whole dashboard of the car.
 */
private fun DrawScope.f40Face(s: RpmScale, z: RpmZones) {
    val r = dialR
    val white = Color(0xFFF1F2EE)
    val stroke = { v: Int -> if (v >= z.red) Color(0xFFFF4A26) else if (v >= z.warn) Amber else white }
    drawRect(Brush.verticalGradient(listOf(Color(0xFF5C5E6B), Color(0xFF3A3B45))))
    // Fibres of the cloth; the fixed seed keeps the pattern the same at every redraw.
    val random = Random(40)
    for (color in listOf(Color(0x16FFFFFF), Color(0x24000000))) repeat(3500) {
        val p = Offset(random.nextFloat() * size.width, random.nextFloat() * size.height)
        val turn = random.nextFloat() * 2 * PI.toFloat()
        drawLine(color, p, p + Offset(cos(turn), sin(turn)) * (r * 0.022f), r * 0.005f)
    }
    drawCircle(Color(0xFF0B0B0C), r)
    bezel(r * 0.99f, r * 0.08f, Color(0xFF3C3E42), Color(0xFF0D0D0E))
    drawCircle(Color(0xFF75797E), r * 0.905f, style = Stroke(r * 0.006f))
    drawCircle(Brush.radialGradient(listOf(Color(0xFF1B1B1D), Color(0xFF101011)), center, r * 0.9f), r * 0.9f)
    ticks(s, 250, r * 0.86f, r * 0.79f, r * 0.01f, skip = 500, color = stroke)
    ticks(s, 500, r * 0.86f, r * 0.76f, r * 0.016f, skip = 1000, color = stroke)
    ticks(s, 1000, r * 0.86f, r * 0.72f, r * 0.026f, color = stroke)
    numerals(s, r * 0.57f, r * 0.25f, CONDENSED, stretch = 0.85f) { white }
    label("giri/min", center + Offset(0f, r * 0.4f), r * 0.085f, white, CONDENSED)
    label("x 1000", center + Offset(0f, r * 0.5f), r * 0.07f, white, CONDENSED)
}

private fun DrawScope.f40Live(s: RpmScale, rpm: Float) {
    val r = dialR
    needle(s.angle(rpm), r * 0.82f, r * 0.2f, r * 0.04f, r * 0.024f, Color(0xFFF7F7F3))
    hub(r * 0.07f, Color(0xFF2C2D2F), Color(0xFF0B0B0C))
}

// ------------------------------------------------------------------ 19 Ferrari F50

/*
 * After a photo of the lit instrument: no dial at all, only glowing marks on black. They go from green
 * to yellow-green, then yellow, then red. Slanted wide numerals count hundreds, small ones in between,
 * a silver needle from a black hub. The digits take the place of the car's gear display.
 */
private val WIDE_ITALIC: Typeface = Typeface.create("sans-serif-medium", Typeface.ITALIC)

private fun f50Color(rpm: Int, z: RpmZones): Color = when {
    rpm >= z.red -> Color(0xFFFF3A22)
    rpm >= z.warn -> Color(0xFFFFE62E)
    else -> lerp(Color(0xFF22E56A), Color(0xFFB9F02C), rpm.toFloat() / z.warn)
}

private fun DrawScope.f50Face(s: RpmScale, z: RpmZones) {
    val r = dialR
    drawRect(Color(0xFF030404))
    drawCircle(Brush.radialGradient(0f to Color(0xFF0B0E0D), 0.8f to Color(0xFF070908), 1f to Color.Transparent, center = center, radius = r), r)
    val color = { v: Int -> f50Color(v, z) }
    // Wide faint strokes under the sharp ones: the glow of the backlight.
    ticks(s, 500, r * 0.98f, r * 0.89f, r * 0.045f) { color(it).copy(alpha = 0.14f) }
    ticks(s, 100, r * 0.97f, r * 0.92f, r * 0.009f, skip = 500, color = color)
    ticks(s, 500, r * 0.97f, r * 0.9f, r * 0.014f, color = color)
    band(s, z.warn.toFloat(), z.red.toFloat(), r * 0.87f, r * 0.018f, color(z.warn))
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.87f, r * 0.018f, color(z.red))
    // Smaller numerals when a high red line makes the scale longer, or they would touch.
    val fit = (7000f / s.max).coerceAtMost(1f)
    for (v in 0..s.max step 500) {
        val big = v % 1000 == 0
        label("${v / 100}", at(s.angle(v.toFloat()), r * if (big) 0.7f else 0.75f), r * fit * if (big) 0.15f else 0.085f, color(v), WIDE_ITALIC, 1.3f)
    }
    // The numerals count hundreds, the digits show full revs: each gets its own label.
    label("x 100", center + Offset(0f, -r * 0.32f), r * 0.075f, color(0), WIDE_ITALIC, 1.2f)
    label("rpm", center + Offset(r * 0.46f, r * 0.5f), r * 0.075f, color(0), WIDE_ITALIC, 1.2f)
}

private fun DrawScope.f50Live(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    val r = dialR
    sevenSegment(digits, center + Offset(r * 0.46f, r * 0.32f), r * 0.17f, f50Color(rpm.roundToInt().coerceAtLeast(0), z), Color(0xFF0D1410))
    needle(s.angle(rpm), r * 0.9f, 0f, r * 0.05f, r * 0.026f, Color(0xFFC9CDD0))
    hub(r * 0.13f, Color(0xFF1D1F21), Color(0xFF060607))
    drawArc(
        Color(0xFFFFE62E), -150f, 120f, useCenter = false,
        topLeft = center - Offset(r * 0.13f, r * 0.13f), size = Size(r * 0.26f, r * 0.26f), style = Stroke(r * 0.012f),
    )
}

// ------------------------------------------------------------------ 20 Bugatti EB110

/*
 * Black dial sunk into burr walnut. The numerals count hundreds (10, 20, 30…), the strokes turn amber
 * and then red, the white needle starts at the middle without a visible hub.
 */
private fun DrawScope.eb110Face(s: RpmScale, z: RpmZones) {
    val r = dialR
    val white = Color(0xFFF2F2EE)
    drawRect(Brush.linearGradient(listOf(Color(0xFF7A3518), Color(0xFF5A2210), Color(0xFF83401C)), Offset.Zero, Offset(size.width, size.height)))
    // Burr figure: light and dark clouds from large to small. Fixed seed: same wood at every redraw.
    val random = Random(110)
    for ((count, cloudR) in listOf(120 to 0.22f, 500 to 0.09f, 1800 to 0.03f)) repeat(count) {
        val p = Offset(random.nextFloat() * size.width, random.nextFloat() * size.height)
        val cloud = r * cloudR * (0.5f + random.nextFloat())
        val color = if (random.nextInt(5) < 2) Color(0x50C47434) else Color(0x5C2A0D05)
        drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), p, cloud), cloud, p)
    }
    drawCircle(Color(0x66000000), r)
    drawCircle(Color(0xFF070708), r * 0.985f)
    bezel(r * 0.985f, r * 0.05f, Color(0xFF54575B), Color(0xFF0B0B0C))
    drawCircle(Brush.radialGradient(listOf(Color(0xFF17181B), Color(0xFF0B0C0E)), center, r * 0.93f), r * 0.93f)
    val stroke = { v: Int -> if (v >= z.red) Color(0xFFF0301E) else if (v >= z.warn) Amber else white }
    ticks(s, 100, r * 0.88f, r * 0.82f, r * 0.012f, skip = 500, color = stroke)
    ticks(s, 500, r * 0.88f, r * 0.79f, r * 0.018f, color = stroke)
    for (v in 0..s.max step 1000) label("${v / 100}", at(s.angle(v.toFloat()), r * 0.65f), r * 0.16f, white, SANS_BOLD)
    label("rpm x 100", center + Offset(0f, -r * 0.3f), r * 0.075f, white, SANS_BOLD)
}

private fun DrawScope.eb110Live(s: RpmScale, rpm: Float) {
    val r = dialR
    needle(s.angle(rpm), r * 0.84f, r * 0.04f, r * 0.045f, r * 0.02f, Color(0xFFF7F7F3))
}

// ------------------------------------------------------------------ 21 Violet cockpit: like the digital cockpit, the light fills the whole dial like a fan

private fun DrawScope.fanFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    drawRect(Brush.radialGradient(listOf(Color(0xFF241640), Color(0xFF09060F)), center, r * 1.5f))
    drawCircle(Color(0xFF0D0818), r * 0.9f)
    band(s, 0f, z.red.toFloat(), r * 0.95f, r * 0.02f, Color(0xFF6A4FA8))
    band(s, z.warn.toFloat(), z.red.toFloat(), r * 0.95f, r * 0.04f, Amber)
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.95f, r * 0.04f, Red)
    ticks(s, 250, r * 0.9f, r * 0.87f, r * 0.007f, skip = 1000) { Color(0xFF8F7AC4) }
    ticks(s, 1000, r * 0.9f, r * 0.84f, r * 0.014f) { if (it >= z.red) Red else Color(0xFFE2D8FF) }
    label("RPM", center + Offset(0f, r * 0.62f), r * 0.09f, Color(0xFFA796DB), CONDENSED)
}

private fun DrawScope.fanLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    val r = dialR
    val c = zoneColor(rpm, z, Color(0xFFA45CFF))
    trail(s, rpm, r * 0.58f, r * 0.64f, c, peak = 0.6f)
    trail(s, rpm, r * 0.95f, r * 0.04f, c, peak = 1f)
    growingNumerals(s, z, rpm, r * 0.73f, r * 0.13f)
    val a = s.angle(rpm)
    drawLine(c.copy(alpha = 0.4f), at(a, r * 0.3f), at(a, r * 0.97f), r * 0.05f)
    drawLine(Color.White, at(a, r * 0.3f), at(a, r * 0.97f), r * 0.016f)
    // Dark disc on top, so the digits stay readable in front of the light.
    drawCircle(Color(0xFF0D0818), r * 0.36f)
    drawCircle(c, r * 0.36f, style = Stroke(r * 0.012f))
    label(digits, center, r * 0.26f, if (rpm >= z.warn) c else Color.White, CONDENSED)
}

// ------------------------------------------------------------------ 22 Horizon cockpit: like the digital cockpit, a half circle with very large digits below it

private val HorizonTeal = Color(0xFF19D3C5)

private fun DrawScope.horizonFace(s: RpmScale, z: RpmZones) {
    val r = dialR
    drawRect(Brush.verticalGradient(0f to Color(0xFF051014), 0.55f to Color(0xFF0B2A30), 0.56f to Color(0xFF071519), 1f to Color(0xFF04090B)))
    band(s, 0f, s.max.toFloat(), r * 0.86f, r * 0.17f, Color(0xFF0A1C21))
    band(s, 0f, z.red.toFloat(), r * 0.965f, r * 0.012f, Color(0xFF7FB3B5))
    band(s, z.warn.toFloat(), z.red.toFloat(), r * 0.965f, r * 0.03f, Amber)
    band(s, z.red.toFloat(), s.max.toFloat(), r * 0.965f, r * 0.03f, Red)
    ticks(s, 100, r * 0.945f, r * 0.92f, r * 0.005f, skip = 500) { Color(0xFF5C8588) }
    ticks(s, 500, r * 0.945f, r * 0.9f, r * 0.01f) { if (it >= z.red) Red else Color(0xFFD3EEEE) }
    label("RPM", center + Offset(0f, r * 0.38f), r * 0.1f, Color(0xFF7FB3B5), CONDENSED)
}

private fun DrawScope.horizonLive(s: RpmScale, z: RpmZones, rpm: Float, digits: String) {
    val r = dialR
    val c = zoneColor(rpm, z, HorizonTeal)
    trail(s, rpm, r * 0.86f, r * 0.17f, c)
    growingNumerals(s, z, rpm, r * 0.66f, r * 0.13f)
    val a = s.angle(rpm)
    drawLine(c.copy(alpha = 0.4f), at(a, r * 0.76f), at(a, r * 0.98f), r * 0.055f, StrokeCap.Round)
    drawLine(Color.White, at(a, r * 0.76f), at(a, r * 0.98f), r * 0.022f, StrokeCap.Round)
    label(digits, center + Offset(0f, r * 0.08f), r * 0.5f, if (rpm >= z.warn) c else Color.White, CONDENSED)
}
