package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The value shown beside the rev counter; a tap goes to the next. The enum name is what gets saved. */
enum class GaugeExtra(val label: String, val unit: String) {
    SPEED("Speed", "km/h"),
    GEAR("Gear", "estimated"),
    OUTSIDE("Outside", "°C"),
    COOLANT("Coolant", "°C"),
    TRIP("Trip time", "h:min"),
    NONE("", "");

    fun next(): GaugeExtra = entries[(ordinal + 1) % entries.size]

    companion object {
        fun byName(name: String?): GaugeExtra = entries.firstOrNull { it.name == name } ?: SPEED
    }
}

/** Live values for what surrounds the revs. */
data class GaugeExtras(
    /** Text of each [GaugeExtra]; missing = no value. */
    val texts: Map<GaugeExtra, String> = emptyMap(),
    /** Gear driven in (estimated); null = between gears. Only shown once [gearsKnown]: the car's gears are learned. */
    val gear: Int? = null,
    val gearsKnown: Boolean = false,
    val coolantC: Double? = null,
    val boostBar: Double? = null,
    val boostPeakBar: Double? = null,
    /** 0 = day, 1 = dark. */
    val darkness: Float = 0f,
)

/** 1 = stone cold, 0 = warm enough to rev ([RideReview][io.github.beaverdamdemo.dieselobd.data.RideReview] calls an engine below 70 °C cold). */
fun coldness(coolantC: Double?): Float = if (coolantC == null) 0f else ((75 - coolantC) / 35).coerceIn(0.0, 1.0).toFloat()

/**
 * Side of the largest square that fits into a bottom corner without touching the round dial,
 * in the unit of [w] and [h].
 */
fun cornerRoom(w: Float, h: Float): Float {
    val short = min(w, h)
    val long = maxOf(w, h)
    val beside = (long - short) / 2
    // The corner square's inner corner lies on the circle of radius r around the centre.
    val r = short / 2
    val d = 2 * r * r - (w / 2 - h / 2) * (w / 2 - h / 2)
    val corner = if (d >= 0) ((w + h) / 2 - sqrt(d)) / 2 else 0f
    return maxOf(beside, corner).coerceAtMost(short / 2)
}

private const val BOOST_FROM = -140f
private const val BOOST_SWEEP = 280f
private const val BOOST_MIN = -1f
private const val BOOST_MAX = 2f

private fun boostAngle(bar: Float) = BOOST_FROM + BOOST_SWEEP * ((bar - BOOST_MIN) / (BOOST_MAX - BOOST_MIN)).coerceIn(0f, 1f)

private fun DrawScope.polar(deg: Float, r: Float): Offset {
    val a = (deg - 90) * PI.toFloat() / 180
    return center + Offset(cos(a) * r, sin(a) * r)
}

/** Small boost dial: needle = now, amber mark = highest since connecting. [sweep] 0..1 overrides the needle at start-up. */
@Composable
fun BoostDial(bar: Double?, peak: Double?, sweep: () -> Float, side: Dp, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState((bar ?: 0.0).toFloat(), label = "boost")
    val sp = with(LocalDensity.current) { { f: Float -> (side * f).toSp() } }
    Box(
        modifier.size(side).clip(CircleShape).clickable(onClickLabel = "Hide the boost dial", onClick = onClick),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            drawCircle(Brush.radialGradient(listOf(AppColors.TileBg, AppColors.Background), center, r), r)
            drawCircle(AppColors.Border, r * 0.98f, style = Stroke(r * 0.04f))
            fun arc(from: Float, to: Float, c: Color) {
                val a = boostAngle(from)
                val rr = r * 0.84f
                drawArc(c, a - 90, boostAngle(to) - a, false, center - Offset(rr, rr), Size(rr * 2, rr * 2), style = Stroke(r * 0.06f))
            }
            arc(BOOST_MIN, 0f, AppColors.Border)
            arc(0f, BOOST_MAX, AppColors.Accent.copy(alpha = 0.55f))
            for (i in 0..6) {
                val v = BOOST_MIN + i * 0.5f
                drawLine(AppColors.Text, polar(boostAngle(v), r * 0.88f), polar(boostAngle(v), r * if (i % 2 == 0) 0.70f else 0.78f), r * 0.03f)
            }
            if (peak != null) drawLine(AppColors.Amber, polar(boostAngle(peak.toFloat()), r * 0.94f), polar(boostAngle(peak.toFloat()), r * 0.66f), r * 0.07f, StrokeCap.Round)
            val s = sweep()
            val v = if (s > 0f) maxOf(shown, BOOST_MIN + s * (BOOST_MAX - BOOST_MIN)) else shown
            if (bar != null || s > 0f) drawLine(Color.White, polar(boostAngle(v) + 180, r * 0.14f), polar(boostAngle(v), r * 0.68f), r * 0.05f, StrokeCap.Round)
            drawCircle(AppColors.Border, r * 0.11f)
        }
        Column(Modifier.fillMaxSize(), Arrangement.Bottom, Alignment.CenterHorizontally) {
            Text(bar?.let { "%.1f".format(it) } ?: "–", fontSize = sp(0.15f), lineHeight = sp(0.16f), fontWeight = FontWeight.Bold, color = AppColors.Text)
            Text("boost bar", fontSize = sp(0.08f), lineHeight = sp(0.11f), color = AppColors.Dim)
            Text(peak?.let { "max %.1f".format(it) } ?: "", fontSize = sp(0.08f), lineHeight = sp(0.13f), color = AppColors.Amber)
        }
    }
}

/** One big value; a tap shows the next kind. */
@Composable
fun ExtraValue(extra: GaugeExtra, text: String?, side: Dp, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    val sp = with(LocalDensity.current) { { f: Float -> (side * f).toSp() } }
    Column(
        modifier.size(side, side * 0.72f).clip(shape).background(AppColors.TileBg.copy(alpha = 0.9f)).border(1.dp, AppColors.Border, shape)
            .clickable(onClickLabel = "Show another value", onClick = onClick),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Text(extra.label, fontSize = sp(0.10f), lineHeight = sp(0.13f), color = AppColors.Dim)
        Text(text ?: "–", fontSize = sp(0.28f), lineHeight = sp(0.32f), fontWeight = FontWeight.Bold, color = AppColors.Text, maxLines = 1)
        Text(extra.unit, fontSize = sp(0.09f), lineHeight = sp(0.12f), color = AppColors.Dim)
    }
}
