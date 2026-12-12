package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos

/** Background tint of the climbs marked on charts and the route. */
val ClimbShade = Color(0xFFFFB74D)

/**
 * Simple time-series line chart. [values] may contain NaN for missing samples (gaps).
 * Long series are reduced to min/max per pixel column so peaks are not lost.
 * [highlights] are sample index ranges shaded in the background (climbs).
 */
@Composable
fun LineChart(
    title: String, unit: String, values: FloatArray, color: Color, decimals: Int = 0,
    onInfo: (() -> Unit)? = null,
    highlights: List<IntRange> = emptyList(),
) {
    val finite = values.filter { !it.isNaN() }
    Column(
        Modifier.fillMaxWidth().panel(10.dp).padding(8.dp)
    ) {
        Row(if (onInfo != null) Modifier.clickable(onClick = onInfo) else Modifier) {
            Text(if (onInfo != null) "$title  ⓘ" else title, fontSize = 13.sp, color = color, modifier = Modifier.weight(1f))
            if (finite.isNotEmpty()) {
                Text(
                    "min %.${decimals}f  avg %.${decimals}f  max %.${decimals}f %s".format(
                        finite.min(), finite.average(), finite.max(), unit
                    ),
                    fontSize = 11.sp, color = AppColors.Dim,
                )
            }
        }
        if (finite.size < 2) {
            Text("no data", fontSize = 12.sp, color = AppColors.Dim)
            return@Column
        }
        val lo = finite.min()
        val hi = finite.max().let { if (it - lo < 1e-6f) lo + 1f else it }
        Canvas(Modifier.fillMaxWidth().height(90.dp).padding(top = 4.dp)) {
            val w = size.width
            val h = size.height
            fun y(v: Float) = h - (v - lo) / (hi - lo) * h
            val n = values.size
            for (r in highlights) {
                val x0 = r.first * w / (n - 1).coerceAtLeast(1)
                val x1 = r.last * w / (n - 1).coerceAtLeast(1)
                drawRect(ClimbShade.copy(alpha = 0.18f), Offset(x0, 0f), androidx.compose.ui.geometry.Size((x1 - x0).coerceAtLeast(1f), h))
            }
            val path = Path()
            var penDown = false
            val columns = w.toInt().coerceAtLeast(1)
            if (n <= columns) {
                for (i in 0 until n) {
                    val v = values[i]
                    if (v.isNaN()) { penDown = false; continue }
                    val x = i * w / (n - 1)
                    if (penDown) path.lineTo(x, y(v)) else path.moveTo(x, y(v))
                    penDown = true
                }
            } else {
                for (c in 0 until columns) {
                    val from = (c.toLong() * n / columns).toInt()
                    val to = ((c + 1).toLong() * n / columns).toInt().coerceAtMost(n)
                    var mn = Float.NaN
                    var mx = Float.NaN
                    for (i in from until to) {
                        val v = values[i]
                        if (v.isNaN()) continue
                        if (mn.isNaN() || v < mn) mn = v
                        if (mx.isNaN() || v > mx) mx = v
                    }
                    if (mn.isNaN()) { penDown = false; continue }
                    val x = c.toFloat()
                    if (penDown) path.lineTo(x, y(mn)) else path.moveTo(x, y(mn))
                    path.lineTo(x, y(mx))
                    penDown = true
                }
            }
            drawLine(AppColors.Dim.copy(alpha = 0.3f), Offset(0f, h), Offset(w, h))
            drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

/**
 * Route preview without map tiles: GPS points projected onto a plane, coloured by [colorValues]
 * (green = low, red = high). The real OpenStreetMap view comes in stage 3.
 */
@Composable
fun RoutePreview(
    lats: DoubleArray, lons: DoubleArray, colorValues: FloatArray, title: String,
    /** Points that belong to a climb: drawn with a wide outline underneath. */
    highlight: BooleanArray? = null,
) {
    Column(Modifier.fillMaxWidth().panel(10.dp).padding(8.dp)) {
        Text(title, fontSize = 13.sp, color = AppColors.Accent)
        if (lats.size < 2) {
            Text("No GPS points in this ride.", fontSize = 12.sp, color = AppColors.Dim)
            return@Column
        }
        val latMin = lats.min(); val latMax = lats.max()
        val lonMin = lons.min(); val lonMax = lons.max()
        val kx = cos(Math.toRadians((latMin + latMax) / 2))
        val finite = colorValues.filter { !it.isNaN() }
        val cLo = finite.minOrNull() ?: 0f
        val cHi = (finite.maxOrNull() ?: 1f).let { if (it - cLo < 1e-6f) cLo + 1f else it }
        Canvas(Modifier.fillMaxWidth().height(240.dp).padding(top = 6.dp)) {
            // At least ~50 m span so a stationary ride is drawn centered instead of in a corner.
            val spanX = ((lonMax - lonMin) * kx).coerceAtLeast(5e-4)
            val spanY = (latMax - latMin).coerceAtLeast(5e-4)
            val scale = minOf(size.width / spanX, size.height / spanY) * 0.95
            val offX = (size.width - spanX * scale) / 2
            val offY = (size.height - spanY * scale) / 2
            fun p(i: Int) = Offset(
                (offX + ((lons[i] - lonMin) * kx + (spanX - (lonMax - lonMin) * kx) / 2) * scale).toFloat(),
                (size.height - offY - ((lats[i] - latMin) + (spanY - (latMax - latMin)) / 2) * scale).toFloat(),
            )
            if (highlight != null) for (i in 1 until lats.size) {
                if (highlight.getOrElse(i) { false } && highlight.getOrElse(i - 1) { false }) {
                    drawLine(ClimbShade, p(i - 1), p(i), strokeWidth = 10.dp.toPx(), cap = StrokeCap.Round)
                }
            }
            for (i in 1 until lats.size) {
                val v = colorValues.getOrElse(i) { Float.NaN }
                val f = if (v.isNaN()) 0f else ((v - cLo) / (cHi - cLo)).coerceIn(0f, 1f)
                drawLine(heat(f), p(i - 1), p(i), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}

/** 0 = green, 0.5 = yellow, 1 = red. */
fun heat(f: Float): Color = if (f < 0.5f) {
    Color(red = f * 2, green = 0.8f, blue = 0.1f)
} else {
    Color(red = 1f, green = 0.8f * (1 - (f - 0.5f) * 2), blue = 0.1f)
}
