package io.github.beaverdamdemo.dieselobd.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.data.Car
import io.github.beaverdamdemo.dieselobd.data.ClimbAnalysis
import io.github.beaverdamdemo.dieselobd.data.ClimbDetector
import io.github.beaverdamdemo.dieselobd.data.ClimbLog
import io.github.beaverdamdemo.dieselobd.data.CsvExporter
import io.github.beaverdamdemo.dieselobd.data.StoredClimb
import io.github.beaverdamdemo.dieselobd.data.Ride
import io.github.beaverdamdemo.dieselobd.data.RideReview
import io.github.beaverdamdemo.dieselobd.data.RpmLoadGrid
import io.github.beaverdamdemo.dieselobd.data.Sample
import io.github.beaverdamdemo.dieselobd.drive.DriveSync
import io.github.beaverdamdemo.dieselobd.obd.DerivedKeys
import io.github.beaverdamdemo.dieselobd.obd.Pids
import io.github.beaverdamdemo.dieselobd.obd.SAMPLE_VALUE_KEYS
import io.github.beaverdamdemo.dieselobd.obd.ValueDocs
import io.github.beaverdamdemo.dieselobd.obd.ValueGroup
import io.github.beaverdamdemo.dieselobd.obd.ValueOrder
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun decimalsFor(key: String): Int = Pids.byKey(key)?.decimals ?: when (key) {
    DerivedKeys.BOOST, DerivedKeys.BOOST_TARGET -> 2
    DerivedKeys.VOLTAGE -> 1
    else -> 1
}

/** Values the route preview can be coloured by. */
private val ROUTE_COLOR_KEYS = listOf(
    Pids.RPM.key to "RPM",
    Pids.SPEED.key to "Speed",
    Pids.PEDAL.key to "Pedal",
    Pids.LOAD.key to "Load",
    DerivedKeys.BOOST to "Boost",
)

@Composable
fun RideDetailScreen(rideId: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ride by remember { mutableStateOf<Ride?>(null) }
    var car by remember { mutableStateOf<Car?>(null) }
    var samples by remember { mutableStateOf<List<Sample>?>(null) }
    var review by remember { mutableStateOf<RideReview?>(null) }
    var rpmLoad by remember { mutableStateOf<RpmLoadGrid?>(null) }
    var picture by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var routeKey by remember { mutableStateOf(Pids.RPM.key) }
    var saving by remember { mutableStateOf(false) }
    /** "Analyse on the web" without Drive: open the website once the CSV is saved. */
    var webAfterSave by rememberSaveable { mutableStateOf(false) }
    val driveOn by DriveSync.enabled.collectAsStateWithLifecycle()
    val driveStatus by DriveSync.status.collectAsStateWithLifecycle()
    var infoKey by remember { mutableStateOf<String?>(null) }
    var climbs by remember { mutableStateOf<List<StoredClimb>>(emptyList()) }
    var hillNames by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var altitude by remember { mutableStateOf<ClimbAnalysis?>(null) }

    // System "Save as" screen: the side menu lists phone storage, Google Drive, etc.
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        val openWeb = webAfterSave
        webAfterSave = false
        val s = samples ?: return@rememberLauncherForActivityResult
        val r = ride ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult // user cancelled
        saving = true
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching { CsvExporter.writeTo(context, uri, r, s, car) }.exceptionOrNull()
            }
            saving = false
            Toast.makeText(
                context,
                when {
                    error != null -> "Save failed: ${error.message}"
                    openWeb -> "Saved. On the website tap \"Choose files\" and pick it."
                    else -> "Saved"
                },
                Toast.LENGTH_LONG,
            ).show()
            if (openWeb && error == null) openRideViewer(context)
        }
    }

    LaunchedEffect(rideId) {
        withContext(Dispatchers.IO) {
            ride = ObdManager.db.ride(rideId)
            car = ObdManager.db.car(ride?.carId)
            samples = ObdManager.db.samples(rideId)
            review = samples?.let { RideReview.from(it) }
            rpmLoad = samples?.let { RpmLoadGrid.fromSamples(it) }
            // Rides from before the climb log (or an older detector) are analysed now.
            val needs = ride?.let { r -> r.endMs != null && rideId in ObdManager.db.ridesNeedingClimbs(ClimbDetector.VERSION) } == true
            if (needs) runCatching { ClimbLog.detect(ObdManager.db, rideId) }
            climbs = ObdManager.db.climbs(rideId)
            hillNames = ObdManager.db.hillNames()
            altitude = samples?.let { ClimbDetector.analyse(it) }
        }
    }

    val r = ride
    val s = samples
    if (r == null || s == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Loading…") }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Back") }
            Text(
                SimpleDateFormat("EEE d.M.yyyy HH:mm", Locale.getDefault()).format(Date(r.startMs)),
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
            )
        }
        car?.let { Text(it.label, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
        Text(
            "Duration %s  •  %.1f km  •  max %s km/h  •  max %s rpm  •  %d samples".format(
                formatDuration(r.durationMs), r.distanceKm,
                r.maxSpeed?.let { "%.0f".format(it) } ?: "–",
                r.maxRpm?.let { "%.0f".format(it) } ?: "–",
                s.size,
            ),
            fontSize = 13.sp, color = AppColors.Dim,
        )
        review?.let { DriveReviewPanel(it, Modifier.fillMaxWidth().panel(10.dp).padding(10.dp)) }
        // Sample index ranges of the climbs, for shading charts and the route.
        val climbRanges = climbs.map { c ->
            val a = s.indexOfFirst { it.tMs >= c.stats.startMs }.coerceAtLeast(0)
            val b = s.indexOfLast { it.tMs <= c.stats.endMs }.coerceAtLeast(a)
            a..b
        }
        if (climbs.isNotEmpty()) RideClimbsPanel(climbs, hillNames, Modifier.fillMaxWidth().panel(10.dp).padding(10.dp))
        rpmLoad?.takeIf { it.totalS > 0 }?.let {
            RpmLoadMap(it, "RPM × load – where the engine spent its time", Modifier.fillMaxWidth(), mapHeight = 200.dp)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    val intent = withContext(Dispatchers.IO) { CsvExporter.shareIntent(context, r, s, car) }
                    context.startActivity(intent)
                }
            }, enabled = s.isNotEmpty()) { Text("Share CSV") }
            OutlinedButton(
                onClick = { webAfterSave = false; saveLauncher.launch(CsvExporter.fileName(r, car)) },
                enabled = s.isNotEmpty() && !saving,
            ) { Text(if (saving) "Saving…" else "Save to…") }
            OutlinedButton(onClick = { confirmDelete = true }) { Text("Delete", color = AppColors.Bad) }
        }
        Button(onClick = { picture = true }, enabled = s.isNotEmpty() && r.endMs != null) { Text("Share a ride picture") }
        // The website can't receive a ride from the app, so it comes from Drive or from a saved file.
        val viaDrive = driveOn && !driveStatus.needsSignIn && r.endMs != null
        Column {
            OutlinedButton(
                onClick = {
                    if (viaDrive) {
                        val ready = DriveSync.isUploaded(r)
                        if (!ready) DriveSync.requestSync()
                        Toast.makeText(
                            context,
                            if (ready) "Tap \"Open from Google Drive\" and pick this ride."
                            else "This ride is still uploading. It will be under \"Open from Google Drive\" once that is done.",
                            Toast.LENGTH_LONG,
                        ).show()
                        openRideViewer(context)
                    } else {
                        webAfterSave = true
                        saveLauncher.launch(CsvExporter.fileName(r, car))
                    }
                },
                enabled = s.isNotEmpty() && !saving,
            ) { Text("Analyse on the web") }
            Text(
                if (viaDrive) "Opens the website, where this ride is under \"Open from Google Drive\"."
                else "Saves the CSV, then opens the website, where you choose that file.",
                fontSize = 12.sp, color = AppColors.Dim,
            )
        }

        // Route preview, coloured by the selected value.
        val gpsIdx = s.indices.filter { s[it].lat != null && s[it].lon != null }
        val gpsSamples = gpsIdx.map { s[it] }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ROUTE_COLOR_KEYS.forEach { (k, label) ->
                FilterChip(selected = routeKey == k, onClick = { routeKey = k }, label = { Text(label, fontSize = 12.sp) })
            }
        }
        RoutePreview(
            lats = gpsSamples.map { it.lat!! }.toDoubleArray(),
            lons = gpsSamples.map { it.lon!! }.toDoubleArray(),
            colorValues = gpsSamples.map { (it.values[routeKey] ?: Double.NaN).toFloat() }.toFloatArray(),
            title = "Route (${gpsSamples.size} GPS points) – green = low, red = high" +
                if (climbs.isNotEmpty()) ", climbs outlined orange" else "",
            highlight = if (climbs.isEmpty()) null else BooleanArray(gpsIdx.size) { j -> climbRanges.any { gpsIdx[j] in it } },
        )

        // Altitude used to find climbs (smoothed), with the climbs shaded.
        altitude?.takeIf { a -> a.altitude.any { !it.isNaN() } }?.let { a ->
            LineChart(
                "Altitude (${a.source.label}, smoothed)", "m", a.altitude.map { it.toFloat() }.toFloatArray(),
                ClimbShade, 0, highlights = climbRanges,
            )
        }

        // A chart for every value recorded in this ride, in the logical order (RPM first),
        // with a small header per topic. Counters (odometer, distances…) are skipped.
        var lastGroup: ValueGroup? = null
        for (key in SAMPLE_VALUE_KEYS) {
            val group = ValueOrder.group(key)
            if (group == ValueGroup.COUNTERS) continue
            val values = s.map { (it.values[key] ?: Double.NaN).toFloat() }.toFloatArray()
            if (values.none { !it.isNaN() }) continue
            if (group != lastGroup) {
                Text(group.label.uppercase(), fontSize = 11.sp, color = AppColors.Dim, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 4.dp))
                lastGroup = group
            }
            val doc = ValueDocs.forKey(key)
            LineChart(doc?.name ?: key, doc?.unit.orEmpty(), values, AppColors.group(group), decimalsFor(key), onInfo = { infoKey = key }, highlights = climbRanges)
        }
    }

    if (picture) RidePictureDialog(r, s, car, climbs.sumOf { it.stats.gainM }) { picture = false }

    infoKey?.let { ValueInfoDialog(it) { infoKey = null } }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ride?") },
            text = { Text("This removes the ride and all its samples permanently.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        withContext(Dispatchers.IO) { ObdManager.db.deleteRide(rideId) }
                        ObdManager.notifyRidesChanged()
                        onBack()
                    }
                }) { Text("Delete", color = AppColors.Bad) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
