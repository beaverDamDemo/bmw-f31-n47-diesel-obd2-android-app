package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beaverdamdemo.dieselobd.data.RpmLoadGrid
import kotlin.math.sqrt

/**
 * RPM × load heat map: the brighter a cell, the more time the engine spent there.
 * [currentRpm]/[currentLoad] draw a dot at the engine's operating point right now (Live tab).
 * [mapHeight] fixes the map's height (ride page); null = fill the space given (Live tab).
 */
@Composable
fun RpmLoadMap(
    grid: RpmLoadGrid,
    title: String,
    modifier: Modifier = Modifier,
    mapHeight: Dp? = null,
    currentRpm: Double? = null,
    currentLoad: Double? = null,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = AppColors.Dim, fontSize = 10.sp)
    Column(modifier.panel(10.dp).padding(8.dp)) {
        Text(title, fontSize = 13.sp, color = AppColors.Accent)
        Text(
            grid.summary() ?: "No data yet – needs RPM and engine load.",
            fontSize = 11.sp, color = AppColors.Dim, lineHeight = 14.sp,
        )
        Canvas((if (mapHeight != null) Modifier.height(mapHeight) else Modifier.weight(1f)).fillMaxWidth().padding(top = 6.dp)) {
            val axisLeft = 30.dp.toPx()
            val axisBottom = 16.dp.toPx()
            val w = size.width - axisLeft
            val h = size.height - axisBottom
            if (w <= 0 || h <= 0) return@Canvas
            val cw = w / RpmLoadGrid.RPM_BINS
            val ch = h / RpmLoadGrid.LOAD_BINS

            // Cells: brightness = sqrt(time / busiest cell), so short visits still show.
            var max = 0.0
            for (r in 0 until RpmLoadGrid.RPM_BINS) for (l in 0 until RpmLoadGrid.LOAD_BINS) max = maxOf(max, grid.at(r, l))
            for (r in 0 until RpmLoadGrid.RPM_BINS) for (l in 0 until RpmLoadGrid.LOAD_BINS) {
                val x = axisLeft + r * cw
                val y = h - (l + 1) * ch
                drawRect(AppColors.Border.copy(alpha = 0.35f), Offset(x, y), Size(cw, ch), style = Stroke(1f))
                val s = grid.at(r, l)
                if (s <= 0 || max <= 0) continue
                val v = sqrt(s / max).toFloat()
                drawRect(AppColors.Accent.copy(alpha = 0.12f + 0.88f * v), Offset(x + 1, y + 1), Size(cw - 2, ch - 2))
            }

            // Axes: load 0/50/100 %, rpm every 1000.
            for (load in listOf(0, 50, 100)) {
                val y = h - load / 100f * h
                val t = measurer.measure("$load%", labelStyle)
                drawText(t, topLeft = Offset(axisLeft - t.size.width - 4.dp.toPx(), (y - t.size.height / 2f).coerceIn(0f, h - t.size.height)))
            }
            var rpm = 1000
            while (rpm <= RpmLoadGrid.RPM_MAX) {
                val x = axisLeft + ((rpm - RpmLoadGrid.RPM_MIN) / (RpmLoadGrid.RPM_MAX - RpmLoadGrid.RPM_MIN) * w).toFloat()
                val t = measurer.measure("${rpm / 1000}k", labelStyle)
                drawText(t, topLeft = Offset((x - t.size.width / 2f).coerceAtMost(size.width - t.size.width), h + 2.dp.toPx()))
                rpm += 1000
            }

            // Where the engine is right now.
            if (currentRpm != null && currentLoad != null && currentRpm >= RpmLoadGrid.MIN_RPM) {
                val fx = ((currentRpm - RpmLoadGrid.RPM_MIN) / (RpmLoadGrid.RPM_MAX - RpmLoadGrid.RPM_MIN)).coerceIn(0.0, 1.0)
                val fy = (currentLoad / 100.0).coerceIn(0.0, 1.0)
                val c = Offset(axisLeft + (fx * w).toFloat(), (h - fy * h).toFloat())
                drawCircle(AppColors.Amber.copy(alpha = 0.25f), radius = 14.dp.toPx(), center = c)
                drawCircle(AppColors.Amber, radius = 7.dp.toPx(), center = c)
                drawCircle(Color.White, radius = 7.dp.toPx(), center = c, style = Stroke(2.dp.toPx()))
            }
        }
    }
}
