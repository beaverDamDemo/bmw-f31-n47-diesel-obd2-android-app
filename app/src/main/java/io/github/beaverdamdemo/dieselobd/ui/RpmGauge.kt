package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beaverdamdemo.dieselobd.obd.EngineType
import kotlin.math.roundToInt

/**
 * Nothing but a rev counter, as large as the space allows, with a button to change its look.
 * @param rpm current engine speed, null when there is no fresh reading
 * @param redline red line set for the car, null = typical for the engine type
 */
@Composable
fun RpmGauge(rpm: Double?, engine: EngineType, redline: Int?, style: RpmStyle, onStyle: (RpmStyle) -> Unit, modifier: Modifier = Modifier) {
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

    Box(modifier.clip(RoundedCornerShape(10.dp)).semantics { contentDescription = description }) {
        // Two layers: the dial is kept as a picture (Offscreen), only the needle / digits are drawn every frame.
        Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) { drawRpmFace(style, scale, zones) }
        Canvas(Modifier.fillMaxSize().graphicsLayer()) { drawRpmLive(style, scale, zones, shown.value, peak.push(shown.value), hasValue) }

        Row(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StyleButton("‹", "Previous style") { onStyle(style.previous()) }
            StyleButton("${style.label}  ${style.ordinal + 1}/${RpmStyle.entries.size}  ›", "Next style") { onStyle(style.next()) }
        }
    }
}

/** A tell-tale needle: pushed up by the main needle, stays where it was left. Only used while drawing. */
private class RpmPeak {
    private var max = 0f
    fun push(rpm: Float): Float {
        if (rpm > max) max = rpm
        return max
    }
}

@Composable
private fun StyleButton(text: String, description: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.height(36.dp).clip(shape)
            .background(AppColors.TileBg.copy(alpha = 0.85f))
            .border(1.dp, AppColors.Border, shape)
            .clickable(onClickLabel = description, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AppColors.Text, maxLines = 1)
    }
}
