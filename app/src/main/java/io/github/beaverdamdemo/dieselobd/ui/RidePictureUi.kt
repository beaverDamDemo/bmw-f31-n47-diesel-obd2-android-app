package io.github.beaverdamdemo.dieselobd.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.data.Car
import io.github.beaverdamdemo.dieselobd.data.Ride
import io.github.beaverdamdemo.dieselobd.data.Sample
import io.github.beaverdamdemo.dieselobd.data.SharedRoute
import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.EngineType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.max
import kotlin.math.min

/** What goes on the picture of a ride. Never the VIN, the time of day or a place name. */
private class PictureData(
    val carName: String?,
    val date: String,
    val stats: List<Pair<String, String>>,
    val route: List<List<Pair<Double, Double>>>,
    val style: RpmStyle,
    val engine: EngineType,
    val redline: Int?,
    val maxRpm: Float,
)

private const val W = 1080
private const val H = 1350

private fun DrawScope.text(s: String, x: Float, y: Float, px: Float, color: Color, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT, maxWidth: Float = W - 120f) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = px; this.color = color.toArgb(); textAlign = align
        typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }
    val w = p.measureText(s)
    if (w > maxWidth) p.textSize = px * maxWidth / w
    drawContext.canvas.nativeCanvas.drawText(s, x, y, p)
}

private fun draw(d: PictureData): ImageBitmap {
    val image = ImageBitmap(W, H)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(W.toFloat(), H.toFloat())) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF16232F), AppColors.Background)))
        text(d.carName ?: "My drive", 60f, 105f, 58f, AppColors.Text, bold = true)
        text(d.date, 60f, 160f, 34f, AppColors.Dim)

        val gauge = if (d.route.isEmpty()) 760f else 430f
        if (d.route.isNotEmpty()) {
            val xs = d.route.flatten().map { it.first }; val ys = d.route.flatten().map { it.second }
            val box = Size(960f, 480f); val top = 210f
            val k = min(box.width / max(xs.max() - xs.min(), 1.0), box.height / max(ys.max() - ys.min(), 1.0)).toFloat()
            val cx = (xs.max() + xs.min()) / 2; val cy = (ys.max() + ys.min()) / 2
            val path = Path()
            for (piece in d.route) piece.forEachIndexed { i, (x, y) ->
                val p = Offset(W / 2f + ((x - cx) * k).toFloat(), top + box.height / 2 - ((y - cy) * k).toFloat())
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            for ((w, a) in listOf(34f to 0.10f, 20f to 0.18f, 8f to 1f)) {
                drawPath(path, AppColors.Accent, alpha = a, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        // The rev counter look in use, needle at the highest revs of the ride.
        val gaugeTop = if (d.route.isEmpty()) 210f else 725f
        val left = if (d.route.isEmpty()) (W - gauge) / 2 else 50f
        val scale = d.style.scale(d.engine, d.redline); val zones = RpmZones.of(d.engine, d.redline)
        inset(left, gaugeTop, W - left - gauge, H - gaugeTop - gauge) {
            drawRpmFace(d.style, scale, zones)
            drawRpmLive(d.style, scale, zones, d.maxRpm, d.maxRpm, true)
        }
        if (d.route.isEmpty()) {
            val step = (W - 120f) / d.stats.size.coerceAtLeast(1)
            d.stats.forEachIndexed { i, (k, v) ->
                text(v, 60f + step * (i + 0.5f), 1100f, 56f, AppColors.Text, true, Paint.Align.CENTER, step - 16f)
                text(k, 60f + step * (i + 0.5f), 1150f, 30f, AppColors.Dim, align = Paint.Align.CENTER, maxWidth = step - 16f)
            }
        } else {
            val rows = (d.stats.size + 1) / 2
            d.stats.forEachIndexed { i, (k, v) ->
                val x = 540f + (i % 2) * 250f; val y = 725f + 215f - rows * 75f + (i / 2) * 150f + 70f
                text(v, x, y, 58f, AppColors.Text, true, maxWidth = 235f)
                text(k, x, y + 42f, 30f, AppColors.Dim, maxWidth = 235f)
            }
        }
        text("DIESELSCOPE", W / 2f, H - 60f, 34f, AppColors.Accent, true, Paint.Align.CENTER)
    }
    return image
}

private fun share(context: Context, image: Bitmap): Intent {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val file = File(dir, "dieselscope_ride.png")
    file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("", uri) // Shows the picture in the share sheet.
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, "Share ride picture")
}

/** Preview of the ride picture with what to show on it, and Share. */
@Composable
fun RidePictureDialog(ride: Ride, samples: List<Sample>, car: Car?, climbedM: Double, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCar by remember { mutableStateOf(true) }
    var showSpeed by remember { mutableStateOf(false) }
    var showRoute by remember { mutableStateOf(true) }
    val route by produceState<List<List<Pair<Double, Double>>>?>(null) { value = withContext(Dispatchers.Default) { SharedRoute.of(samples) } }
    val image by produceState<ImageBitmap?>(null, route, showCar, showSpeed, showRoute) {
        val r = route ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val boost = samples.mapNotNull { it.values[DerivedKeys.BOOST] }.maxOrNull()
            val min = ride.durationMs / 60_000
            draw(
                PictureData(
                    carName = car?.label?.takeIf { showCar },
                    date = DateFormat.getDateInstance(DateFormat.LONG).format(Date(ride.startMs)),
                    stats = listOfNotNull(
                        "distance" to "%.0f km".format(ride.distanceKm),
                        "driving time" to if (min >= 60) "%d h %02d".format(min / 60, min % 60) else "$min min",
                        ("climbed" to "%.0f m".format(climbedM)).takeIf { climbedM >= 1 },
                        boost?.takeIf { it > 0.1 }?.let { "top boost" to "%.1f bar".format(it) },
                        ride.maxSpeed?.takeIf { showSpeed }?.let { "top speed" to "%.0f km/h".format(it) },
                    ),
                    route = if (showRoute) r else emptyList(),
                    style = RpmStyle.byName(ObdManager.rpmStyle.value),
                    engine = car?.engine ?: EngineType.UNKNOWN, redline = car?.redline,
                    maxRpm = (ride.maxRpm ?: 0.0).toFloat(),
                ),
            )
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Ride picture") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                image?.let { Image(it, "Picture of the ride", Modifier.fillMaxWidth().heightIn(max = 380.dp)) } ?: Text("Drawing…")
                if (route?.isEmpty() == true) Text("No route: the ride is too short or has no GPS.", fontSize = 13.sp, color = AppColors.Dim)
                else {
                    Option("Route", showRoute) { showRoute = it }
                    Text("The first and last kilometre around the start and the end are left out.", fontSize = 12.sp, color = AppColors.Dim)
                }
                Option("Car name", showCar) { showCar = it }
                Option("Top speed", showSpeed) { showSpeed = it }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val img = image ?: return@TextButton
                    scope.launch {
                        val intent = withContext(Dispatchers.IO) { share(context, img.asAndroidBitmap()) }
                        context.startActivity(intent)
                    }
                },
                enabled = image != null,
            ) { Text("Share") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
private fun Option(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, onChange)
        Text(label)
    }
}
