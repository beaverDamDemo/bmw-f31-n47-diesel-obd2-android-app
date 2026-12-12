package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.data.ClimbLog
import io.github.beaverdamdemo.dieselobd.data.ClimbStats
import io.github.beaverdamdemo.dieselobd.data.StoredClimb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val climbDateFmt = SimpleDateFormat("EEE d.M.yyyy  HH:mm", Locale.getDefault())

/** The shape of the climb: height, length, grade. */
fun climbShape(c: ClimbStats): String =
    "+%.0f m over %.1f km (%.1f %%)".format(c.gainM, c.lengthM / 1000, c.avgGradePct)

/** How it was driven and what it cost, in one or two short lines. */
fun climbResult(c: ClimbStats): String = buildList {
    add(formatDuration((c.durationS * 1000).toLong()))
    c.fuelMl?.let { add("%.0f mL fuel".format(it)) }
    c.avgKmh?.let { add("avg %.0f km/h".format(it)) }
    if (c.entryKmh != null && c.exitKmh != null) add("in %.0f → out %.0f km/h".format(c.entryKmh, c.exitKmh))
}.joinToString("  •  ")

fun climbStyle(c: ClimbStats): String = buildList {
    c.avgRpm?.let { add("%.0f rpm".format(it)) }
    c.rpmPerKmh?.let { add("%.0f rpm per km/h".format(it)) }
    c.avgPedal?.let { add("pedal %.0f %%".format(it)) }
    if (c.fullThrottleS >= 1) add("full throttle ${formatDuration((c.fullThrottleS * 1000).toLong())}")
    c.richShare?.let { if (it >= 0.01) add("rich %.0f %%".format(it * 100)) }
    if (c.gearShifts > 0) add("${c.gearShifts} shift${if (c.gearShifts == 1) "" else "s"}")
    if (c.stoppedS >= 3) add("stopped ${formatDuration((c.stoppedS * 1000).toLong())}")
}.joinToString("  •  ")

/**
 * The climb log: every climb found in the rides, grouped by hill, newest hill activity first.
 * Within a hill the attempt with the least fuel (or, without fuel data, the quickest) is marked.
 */
@Composable
fun ClimbsList(onOpenRide: (Long) -> Unit) {
    val version by ObdManager.ridesVersion.collectAsStateWithLifecycle()
    var climbs by remember { mutableStateOf<List<StoredClimb>?>(null) }
    var names by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var reload by remember { mutableIntStateOf(0) }
    var renaming by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(version, reload) {
        withContext(Dispatchers.IO) {
            // Rides recorded before the climb log existed are analysed the first time.
            ClimbLog.ensureAll(ObdManager.db, skipRideId = ObdManager.recording.value?.rideId)
            climbs = ObdManager.db.climbs()
            names = ObdManager.db.hillNames()
        }
    }

    val list = climbs
    when {
        list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Looking for climbs in your rides…") }
        list.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                "No climbs yet.\nA climb is at least %.0f m up over at least %.0f m of road, averaging %.0f %% or more. ".format(
                    io.github.beaverdamdemo.dieselobd.data.ClimbDetector.MIN_GAIN_M,
                    io.github.beaverdamdemo.dieselobd.data.ClimbDetector.MIN_LENGTH_M,
                    io.github.beaverdamdemo.dieselobd.data.ClimbDetector.MIN_GRADE_PCT,
                ) + "They are found automatically after every ride.",
                color = AppColors.Dim,
            )
        }
        else -> {
            // Hills ordered by their latest attempt; climbs without GPS go last as one group.
            val groups = list.groupBy { it.hillId }.entries.sortedWith(
                compareBy<Map.Entry<Long?, List<StoredClimb>>> { it.key == null }.thenByDescending { e -> e.value.maxOf { it.stats.startMs } }
            )
            LazyColumn(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((hillId, attempts) in groups) {
                    item(key = "hill-$hillId") {
                        val name = hillId?.let { names[it] } ?: "Climbs without GPS position"
                        val c = attempts.first().stats
                        Column(
                            Modifier.fillMaxWidth().padding(top = 8.dp)
                                .then(if (hillId != null) Modifier.clickable { renaming = hillId to name } else Modifier)
                        ) {
                            Text(if (hillId != null) "$name  ✎" else name, fontWeight = FontWeight.Bold, color = AppColors.Accent)
                            Text(
                                (if (hillId != null) climbShape(c) + "  •  " else "") +
                                    "${attempts.size} attempt${if (attempts.size == 1) "" else "s"}",
                                fontSize = 12.sp, color = AppColors.Dim,
                            )
                        }
                    }
                    val best = if (attempts.size < 2) null else
                        attempts.filter { it.stats.fuelMl != null }.minByOrNull { it.stats.fuelMl!! }
                            ?: attempts.minByOrNull { it.stats.durationS }
                    items(attempts, key = { "climb-${it.id}" }) { a ->
                        ClimbCard(a, isBest = a == best, showShape = hillId == null) { onOpenRide(a.rideId) }
                    }
                }
            }
        }
    }

    renaming?.let { (id, current) ->
        var text by remember(id) { mutableStateOf(current) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Name this hill") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    val newName = text.trim()
                    renaming = null
                    if (newName.isNotEmpty()) scope.launch {
                        withContext(Dispatchers.IO) { ObdManager.db.renameHill(id, newName) }
                        reload++
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ClimbCard(climb: StoredClimb, isBest: Boolean, showShape: Boolean, onClick: () -> Unit) {
    val c = climb.stats
    Column(Modifier.fillMaxWidth().panel(10.dp).clickable(onClick = onClick).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(climbDateFmt.format(Date(c.startMs)), fontWeight = FontWeight.Medium, fontSize = 14.sp, modifier = Modifier.weight(1f))
            if (isBest) Text(if (c.fuelMl != null) "★ least fuel" else "★ quickest", fontSize = 12.sp, color = AppColors.Amber)
        }
        if (showShape) Text(climbShape(c), fontSize = 12.sp, color = AppColors.Dim)
        Text(climbResult(c), fontSize = 13.sp)
        climbStyle(c).takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 12.sp, color = AppColors.Dim) }
    }
}

/** The climbs of one ride, for the ride page. */
@Composable
fun RideClimbsPanel(climbs: List<StoredClimb>, names: Map<Long, String>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Climbs in this ride", fontSize = 13.sp, color = AppColors.Accent)
        for ((i, climb) in climbs.sortedBy { it.stats.startMs }.withIndex()) {
            val c = climb.stats
            val name = climb.hillId?.let { names[it] } ?: "Climb ${i + 1}"
            Text("$name  ·  ${climbShape(c)}", fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
            Text(climbResult(c), fontSize = 12.sp)
            climbStyle(c).takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 12.sp, color = AppColors.Dim) }
        }
    }
}
