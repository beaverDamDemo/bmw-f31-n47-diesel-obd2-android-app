package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.GaugeOptions
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.obd.EngineType
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Nothing but a rev counter, as large as the space allows, with a button to change its look.
 * @param rpm current engine speed, null when there is no fresh reading
 * In the free corners: boost and one value of the user's choice. The needle sweeps once after
 * connecting, the dial is blue while the engine is cold and dimmed at night.
 * @param redline red line set for the car, null = typical for the engine type
 */
@Composable
fun RpmGauge(
    rpm: Double?, engine: EngineType, redline: Int?, style: RpmStyle, onStyle: (RpmStyle) -> Unit,
    extras: GaugeExtras, options: GaugeOptions, onOptions: (GaugeOptions) -> Unit, modifier: Modifier = Modifier,
) {
    val scale = remember(style, engine, redline) { style.scale(engine, redline) }
    val zones = remember(engine, redline) { RpmZones.of(engine, redline) }
    // The car answers a few times per second; the spring turns those steps into a moving needle.
    val shown = animateFloatAsState(
        (rpm ?: 0.0).toFloat(),
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "rpm",
    )
    val hasValue = rpm != null
    // Highest revs shown since this view was opened, for dials with a tell-tale needle.
    val peak = remember(engine) { RpmPeak() }
    val description = if (rpm == null) "RPM: no value" else "RPM ${rpm.roundToInt()}"

    // Start-up sweep: once per connection, when the gauge is first seen.
    val connects by ObdManager.connects.collectAsStateWithLifecycle()
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(connects) {
        if (connects > ObdManager.sweptConnect) {
            ObdManager.sweptConnect = connects
            sweep.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
            sweep.animateTo(0f, tween(900, easing = FastOutSlowInEasing))
        }
    }
    // Flames and stars need a clock; 20 steps per second are enough and spare the battery.
    val clock = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(style.animated) {
        while (style.animated) {
            withFrameNanos { clock.floatValue = (it / 1_000_000 % 3_600_000) / 1000f }
            delay(40)
        }
    }
    val cold by animateFloatAsState(coldness(extras.coolantC), tween(1500), label = "cold")
    val dark = if (options.nightDim) extras.darkness else 0f
    val extra = GaugeExtra.byName(options.extra)

    BoxWithConstraints(modifier.clip(RoundedCornerShape(10.dp)).semantics { contentDescription = description }) {
        Box(
            Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
                // BlendMode.Color keeps the brightness and changes the colour, so every look stays readable.
                if (cold > 0f) drawRect(AppColors.Background)
                drawContent()
                if (cold > 0f) drawRect(COLD_BLUE, alpha = cold * 0.55f, blendMode = BlendMode.Color)
                if (dark > 0f) drawRect(Color.Black, alpha = dark * NIGHT_DIM)
            },
        ) {
        // Two layers: the dial is kept as a picture (Offscreen), only the needle / digits are drawn every frame.
        Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) { drawRpmFace(style, scale, zones) }
        Canvas(Modifier.fillMaxSize().graphicsLayer()) {
            // Under the needle, like a number printed on the dial.
            val gearOnTop = gearSpot(style).onTop
            if (extras.gearsKnown && !gearOnTop) drawRpmGear(style, extras.gear)
            val s = sweep.value
            val v = maxOf(shown.value, s * scale.max)
            drawRpmLive(style, scale, zones, v, peak.push(shown.value), hasValue || s > 0f, clock.floatValue)
            if (extras.gearsKnown && gearOnTop) drawRpmGear(style, extras.gear)
        }

        val room = with(LocalDensity.current) { cornerRoom(this@BoxWithConstraints.maxWidth.toPx(), this@BoxWithConstraints.maxHeight.toPx()).toDp() } - 10.dp
        val side = room.coerceAtMost(180.dp)
        if (side >= 72.dp) {
            if (extras.boostPeakBar != null) {
                val at = Modifier.align(Alignment.BottomStart).padding(5.dp)
                if (options.boost) BoostDial(extras.boostBar, extras.boostPeakBar, { sweep.value }, side, { onOptions(options.copy(boost = false)) }, at)
                else StyleButton("+ Boost", "Show the boost dial", at) { onOptions(options.copy(boost = true)) }
            }
            val at = Modifier.align(Alignment.BottomEnd).padding(5.dp)
            val next = { onOptions(options.copy(extra = extra.next().name)) }
            if (extra == GaugeExtra.NONE) StyleButton("+ Value", "Show a value", at, next)
            else ExtraValue(extra, extras.texts[extra], side, next, at)
        }
        }

        Column(Modifier.align(Alignment.TopStart).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StyleButton(if (options.nightDim) "☾ Auto" else "☾ Off", if (options.nightDim) "Turn night dimming off" else "Turn night dimming on") {
                onOptions(options.copy(nightDim = !options.nightDim))
            }
            if (cold > 0.05f) Text("Engine cold", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = COLD_TEXT)
        }

        Row(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StyleButton("‹", "Previous style") { onStyle(style.previous()) }
            StyleButton("${style.label}  ${style.ordinal + 1}/${RpmStyle.entries.size}  ›", "Next style") { onStyle(style.next()) }
        }
    }
}

private val COLD_BLUE = Color(0xFF1E88FF)
private val COLD_TEXT = Color(0xFF8CC4FF)
private const val NIGHT_DIM = 0.35f

/** A tell-tale needle: pushed up by the main needle, stays where it was left. Only used while drawing. */
private class RpmPeak {
    private var max = 0f
    fun push(rpm: Float): Float {
        if (rpm > max) max = rpm
        return max
    }
}

@Composable
private fun StyleButton(text: String, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier.height(36.dp).clip(shape)
            .background(AppColors.TileBg.copy(alpha = 0.85f))
            .border(1.dp, AppColors.Border, shape)
            .clickable(onClickLabel = description, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AppColors.Text, maxLines = 1)
    }
}
