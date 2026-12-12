package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.data.Ride
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private val dateFmt = SimpleDateFormat("EEE d.M.yyyy  HH:mm", Locale.getDefault())

/**
 * Rides tab: the list of rides, or the climb log, or one hill's comparison. The state lives in
 * the caller so Back from a ride opened here returns to the same place.
 */
@Composable
fun RidesScreen(
    onOpen: (Long) -> Unit,
    showClimbs: Boolean,
    onShowClimbs: (Boolean) -> Unit,
    openHill: Long?,
    onOpenHill: (Long?) -> Unit,
) {
    if (showClimbs && openHill != null) {
        HillCompareScreen(openHill, onBack = { onOpenHill(null) }, onOpenRide = onOpen)
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !showClimbs, onClick = { onShowClimbs(false) }, label = { Text("Rides") })
            FilterChip(selected = showClimbs, onClick = { onShowClimbs(true) }, label = { Text("Climbs") })
        }
        if (showClimbs) ClimbsList(onOpenRide = onOpen, onOpenHill = { onOpenHill(it) }) else RideList(onOpen)
    }
}

@Composable
private fun RideList(onOpen: (Long) -> Unit) {
    val version by ObdManager.ridesVersion.collectAsStateWithLifecycle()
    val recording by ObdManager.recording.collectAsStateWithLifecycle()
    var rides by remember { mutableStateOf<List<Ride>?>(null) }

    LaunchedEffect(version) {
        rides = withContext(Dispatchers.IO) { ObdManager.db.rides() }
    }

    val list = rides
    when {
        list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Loading…") }
        list.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("No rides yet.\nConnect on the Live tab and drive – rides are recorded automatically.", color = AppColors.Dim)
        }
        else -> LazyColumn(
            Modifier.fillMaxSize().padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(list, key = { it.id }) { ride ->
                val active = recording?.rideId == ride.id
                Column(
                    Modifier.fillMaxWidth()
                        .panel(10.dp)
                        .clickable(enabled = !active) { onOpen(ride.id) }
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(dateFmt.format(Date(ride.startMs)), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (active) Text("● RECORDING", color = AppColors.Rec, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    if (!active) {
                        Text(
                            "%s  •  %.1f km  •  max %s km/h  •  max %s rpm  •  %d samples".format(
                                formatDuration(ride.durationMs),
                                ride.distanceKm,
                                ride.maxSpeed?.let { "%.0f".format(it) } ?: "–",
                                ride.maxRpm?.let { "%.0f".format(it) } ?: "–",
                                ride.sampleCount,
                            ),
                            fontSize = 13.sp, color = AppColors.Dim,
                        )
                        if (ride.device.isNotEmpty()) Text(ride.device, fontSize = 11.sp, color = AppColors.Dim)
                    }
                }
            }
        }
    }
}
