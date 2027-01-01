package io.github.beaverdamdemo.dieselobd.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.data.CsvExporter
import io.github.beaverdamdemo.dieselobd.data.RideReview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shown when a ride has ended (automatically or with STOP). The ride is already stored on the
 * phone (Rides tab); this offers to save a CSV copy via the system Save screen – Google Drive,
 * phone storage, etc.
 */
@Composable
fun RideSavedDialog(onOpenRide: (Long) -> Unit) {
    val done by ObdManager.finishedRide.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val rideId = done?.rideId
        if (uri == null || rideId == null) return@rememberLauncherForActivityResult // Cancelled: keep the dialog.
        saving = true
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    val ride = ObdManager.db.ride(rideId) ?: error("Ride not found")
                    CsvExporter.writeTo(context, uri, ride, ObdManager.db.samples(rideId), ObdManager.db.car(ride.carId))
                }.exceptionOrNull()
            }
            saving = false
            Toast.makeText(context, if (error == null) "Saved" else "Save failed: ${error.message}", Toast.LENGTH_LONG).show()
            if (error == null) ObdManager.clearFinishedRide()
        }
    }

    val ride = done ?: return
    AlertDialog(
        onDismissRequest = { if (!saving) ObdManager.clearFinishedRide() },
        title = { Text("Ride saved") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "%s  •  %.1f km  •  %d gear changes".format(formatDuration(ride.durationMs), ride.distanceKm, ride.gearShifts),
                    fontWeight = FontWeight.Bold,
                )
                for (b in ride.badges) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BadgeIcon(b, earned = true)
                        Column {
                            Text("New badge", fontSize = 12.sp, color = AppColors.Amber)
                            Text(b.title, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                ride.review?.let { DriveReviewPanel(it) }
                Text(
                    "The ride and this review are stored on the phone (Rides tab). Save a CSV copy somewhere else too?",
                    fontSize = 13.sp,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    scope.launch {
                        val name = withContext(Dispatchers.IO) {
                            ObdManager.db.ride(ride.rideId)?.let { CsvExporter.fileName(it, ObdManager.db.car(it.carId)) }
                        } ?: return@launch
                        saveLauncher.launch(name)
                    }
                },
                enabled = !saving,
            ) { Text(if (saving) "Saving…" else "Save to…") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { ObdManager.clearFinishedRide(); onOpenRide(ride.rideId) }, enabled = !saving) { Text("Open") }
                TextButton(onClick = { ObdManager.clearFinishedRide() }, enabled = !saving) { Text("Later") }
            }
        },
    )
}

/** The drive review as a compact list: bold title, then the numbers. */
@Composable
fun DriveReviewPanel(review: RideReview, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((title, text) in review.lines()) {
            Column {
                Text(
                    title.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    color = if (title == "Driving style") styleColor(review.score) else AppColors.Dim,
                )
                Text(text, fontSize = 13.sp)
            }
        }
    }
}

private fun styleColor(score: Int) = when {
    score < 30 -> AppColors.Good
    score < 55 -> AppColors.Warn
    else -> AppColors.Bad
}
