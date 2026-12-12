package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.hypot

/** One dot: [id] identifies it when tapped; [hollow] = drawn as a ring (e.g. not comparable). */
data class ScatterPoint(val id: Long, val x: Double, val y: Double, val color: Color, val hollow: Boolean = false)

/**
 * Dots on two axes, with the min/max of each axis written at the ends. The dot with
 * [selectedId] gets a white ring; tapping near a dot reports its id.
 */
@Composable
fun ScatterChart(
    title: String,
    xLabel: String,
    yLabel: String,
    points: List<ScatterPoint>,
    selectedId: Long?,
    onSelect: (Long) -> Unit,
    xFormat: (Double) -> String = { "%.0f".format(it) },
    yFormat: (Double) -> String = { "%.0f".format(it) },
    footer: String? = null,
) {
    Column(Modifier.fillMaxWidth().panel(10.dp).padding(8.dp)) {
        Text(title, fontSize = 13.sp, color = AppColors.Accent)
        if (points.size < 2) {
            Text("Needs at least 2 attempts with these values.", fontSize = 12.sp, color = AppColors.Dim)
            return@Column
        }
        val xs = points.map { it.x }
        val ys = points.map { it.y }
        // A little room around the dots so none sits on the edge.
        fun range(v: List<Double>): Pair<Double, Double> {
            val lo = v.min(); val hi = v.max()
            val pad = ((hi - lo).takeIf { it > 1e-9 } ?: (kotlin.math.abs(lo) * 0.1 + 1)) * 0.12
            return (lo - pad) to (hi + pad)
        }
        val (x0, x1) = range(xs)
        val (y0, y1) = range(ys)
        Text("↑ $yLabel   ${yFormat(ys.max())} … ${yFormat(ys.min())}", fontSize = 11.sp, color = AppColors.Dim, modifier = Modifier.padding(top = 2.dp))
        Canvas(
            Modifier.fillMaxWidth().height(180.dp).padding(vertical = 6.dp).pointerInput(points) {
                detectTapGestures { tap ->
                    val w = size.width.toFloat(); val h = size.height.toFloat()
                    points.minByOrNull { p ->
                        val px = ((p.x - x0) / (x1 - x0) * w).toFloat()
                        val py = (h - (p.y - y0) / (y1 - y0) * h).toFloat()
                        hypot(px - tap.x, py - tap.y)
                    }?.let { onSelect(it.id) }
                }
            }
        ) {
            val w = size.width; val h = size.height
            drawLine(AppColors.Dim.copy(alpha = 0.4f), Offset(0f, h), Offset(w, h))
            drawLine(AppColors.Dim.copy(alpha = 0.4f), Offset(0f, 0f), Offset(0f, h))
            val r = 6.dp.toPx()
            for (p in points.sortedBy { it.id == selectedId }) {
                val c = Offset(((p.x - x0) / (x1 - x0) * w).toFloat(), (h - (p.y - y0) / (y1 - y0) * h).toFloat())
                if (p.hollow) drawCircle(p.color, r, c, style = Stroke(2.dp.toPx()))
                else drawCircle(p.color, r, c)
                if (p.id == selectedId) drawCircle(Color.White, r + 4.dp.toPx(), c, style = Stroke(2.dp.toPx()))
            }
        }
        Row {
            Text(xFormat(xs.min()), fontSize = 11.sp, color = AppColors.Dim)
            Text("$xLabel →", fontSize = 11.sp, color = AppColors.Dim, modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text(xFormat(xs.max()), fontSize = 11.sp, color = AppColors.Dim)
        }
        footer?.let { Text(it, fontSize = 11.sp, color = AppColors.Dim, modifier = Modifier.padding(top = 4.dp)) }
    }
}
