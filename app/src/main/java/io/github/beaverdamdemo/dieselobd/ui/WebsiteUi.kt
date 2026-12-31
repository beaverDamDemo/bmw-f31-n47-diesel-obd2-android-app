package io.github.beaverdamdemo.dieselobd.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The ride viewer website (web/): map, linked charts, logbook, compare, hill climbs. */
const val RIDE_VIEWER_URL = "https://beaverdamdemo.github.io/bmw-f31-n47-diesel-obd2-android-app/"

/** Opens the website (or its demo ride) in the phone's browser. */
fun openRideViewer(context: Context, sample: Boolean = false) {
    val uri = Uri.parse(if (sample) "$RIDE_VIEWER_URL#sample" else RIDE_VIEWER_URL)
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        .onFailure { Toast.makeText(context, "No browser found to open the website", Toast.LENGTH_LONG).show() }
}

/** App tab: the website, with a way to send its address to a computer. */
@Composable
fun WebsiteSection() {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Ride analysis website", fontWeight = FontWeight.Bold)
        Text(
            "Rides on a big map with linked charts, a logbook, ride comparison and hill climbs. " +
                "Works best on a computer: share the link to open it there.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(modifier = Modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { openRideViewer(context) }) { Text("Open") }
            OutlinedButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "DieselScope ride viewer")
                    putExtra(Intent.EXTRA_TEXT, RIDE_VIEWER_URL)
                }
                runCatching { context.startActivity(Intent.createChooser(send, "Share website link")) }
            }) { Text("Share link") }
            TextButton(onClick = { openRideViewer(context, sample = true) }) { Text("See an example") }
        }
    }
}
