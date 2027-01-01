package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.data.Badge
import io.github.beaverdamdemo.dieselobd.data.BadgeLog
import io.github.beaverdamdemo.dieselobd.data.BadgeState
import io.github.beaverdamdemo.dieselobd.data.BadgeTotals
import io.github.beaverdamdemo.dieselobd.data.EarnedBadge
import io.github.beaverdamdemo.dieselobd.data.Ride
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private fun date(ms: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))

/** Rides tab → Badges: records of all rides, then every badge, earned ones first. */
@Composable
fun BadgesScreen(onOpenRide: (Long) -> Unit) {
    val version by ObdManager.ridesVersion.collectAsStateWithLifecycle()
    val state by produceState<BadgeState?>(null, version) {
        value = withContext(Dispatchers.IO) { runCatching { BadgeLog.update(ObdManager.db, ObdManager.recording.value?.rideId) }.getOrNull() } ?: value
    }
    val s = state
    if (s == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Counting your rides…") }
        return
    }
    val badges = Badge.entries.sortedBy { it !in s.earned }
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.fillMaxSize().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { Records(s.totals, onOpenRide) }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text("${s.earned.size} of ${Badge.entries.size} badges", fontWeight = FontWeight.Bold)
        }
        items(badges, key = { it.name }) { BadgeCard(it, s.earned[it], it.value(s.totals)) }
    }
}

@Composable
private fun Records(t: BadgeTotals, onOpenRide: (Long) -> Unit) {
    val rows = listOfNotNull(
        t.longestRide?.let { Triple("Longest drive", "%.0f km".format(t.longestKm), it) },
        t.highestRide?.let { Triple("Highest point", "%.0f m".format(t.highestM), it) },
        t.climbRide?.let { Triple("Biggest climb", "+%.0f m".format(t.biggestClimbM), it) },
        t.coldestRide?.let { Triple("Coldest start", "%.0f °C".format(t.coldestC), it) },
        t.smoothestRide?.let { Triple("Smoothest drive", "score ${t.smoothest} (0 = calm)", it) },
    )
    Column(Modifier.fillMaxWidth().panel(10.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Your records", fontWeight = FontWeight.Bold)
        Text("%d rides  •  %.0f km  •  %.0f m climbed".format(t.rides, t.km, t.climbedM), fontSize = 13.sp, color = AppColors.Dim)
        for ((label, value, ride: Ride) in rows) {
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open this ride") { onOpenRide(ride.id) }.padding(vertical = 5.dp)) {
                Text(label, Modifier.weight(1f), fontSize = 14.sp)
                Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(date(ride.startMs), Modifier.padding(start = 12.dp), fontSize = 12.sp, color = AppColors.Dim)
            }
        }
    }
}

@Composable
private fun BadgeCard(b: Badge, earned: EarnedBadge?, value: Double) {
    Column(
        Modifier.fillMaxWidth().panel(10.dp).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        BadgeIcon(b, earned != null)
        Text(b.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = if (earned != null) AppColors.Text else AppColors.Dim)
        Text(b.how, fontSize = 12.sp, lineHeight = 15.sp, textAlign = TextAlign.Center, color = AppColors.Dim, minLines = 2)
        if (earned != null) Text(date(earned.atMs), fontSize = 12.sp, color = AppColors.Amber)
        else if (b.progress) {
            val v = value.coerceIn(0.0, b.target)
            LinearProgressIndicator(progress = { (v / b.target).toFloat() }, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp))
            Text("%.0f of %.0f %s".format(kotlin.math.floor(v), b.target, b.unit), fontSize = 12.sp, color = AppColors.Dim)
        } else Text("Not yet", fontSize = 12.sp, color = AppColors.Dim)
    }
}

@Composable
fun BadgeIcon(b: Badge, earned: Boolean) {
    Box(
        Modifier.size(56.dp).clip(CircleShape)
            .background(if (earned) AppColors.Amber.copy(alpha = 0.16f) else AppColors.Background)
            .border(2.dp, if (earned) AppColors.Amber else AppColors.Border, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Text(b.icon, Modifier.alpha(if (earned) 1f else 0.3f), fontSize = 26.sp) }
}
