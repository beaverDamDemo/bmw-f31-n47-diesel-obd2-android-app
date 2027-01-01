package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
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

/** The parts of the Rides tab. */
enum class RidesSection(val label: String) { RIDES("Rides"), CLIMBS("Climbs"), EFFICIENCY("Efficiency"), BADGES("Badges") }

/**
 * Rides tab: the list of rides, the climb log (or one hill's comparison), the efficiency map or the badges.
 * The state lives in the caller so Back from a ride opened here returns to the same place.
 */
@Composable
fun RidesScreen(
    onOpen: (Long) -> Unit,
    section: RidesSection,
    onSection: (RidesSection) -> Unit,
    openHill: Long?,
    onOpenHill: (Long?) -> Unit,
) {
    if (section == RidesSection.CLIMBS && openHill != null) {
        HillCompareScreen(openHill, onBack = { onOpenHill(null) }, onOpenRide = onOpen)
        return
    }
    // The sections can be swiped as well as tapped; past the last one the swipe moves to the next tab.
    val pager = rememberPagerState(initialPage = section.ordinal, pageCount = { RidesSection.entries.size })
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager.currentPage) { onSection(RidesSection.entries[pager.currentPage]) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in RidesSection.entries) {
                FilterChip(
                    selected = pager.currentPage == s.ordinal,
                    onClick = { scope.launch { pager.animateScrollToPage(s.ordinal) } },
                    label = { Text(s.label) },
                )
            }
        }
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { RidesSection.entries[it].name }) { page ->
            when (RidesSection.entries[page]) {
                RidesSection.RIDES -> RideList(onOpen)
                RidesSection.CLIMBS -> ClimbsList(onOpenRide = onOpen, onOpenHill = { onOpenHill(it) })
                RidesSection.EFFICIENCY -> EfficiencyScreen()
                RidesSection.BADGES -> BadgesScreen(onOpenRide = onOpen)
            }
        }
    }
}

@Composable
private fun RideList(onOpen: (Long) -> Unit) {
    val version by ObdManager.ridesVersion.collectAsStateWithLifecycle()
    val recording by ObdManager.recording.collectAsStateWithLifecycle()
    var rides by remember { mutableStateOf<List<Ride>?>(null) }
    var carLabels by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }

    LaunchedEffect(version) {
        rides = withContext(Dispatchers.IO) {
            carLabels = ObdManager.db.cars().associate { it.id to it.label }
            ObdManager.db.rides()
        }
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
                        // The car if known, else the adapter it was recorded with.
                        (ride.carId?.let { carLabels[it] } ?: ride.device.takeIf { it.isNotEmpty() })
                            ?.let { Text(it, fontSize = 11.sp, color = AppColors.Dim) }
                    }
                }
            }
        }
    }
}
