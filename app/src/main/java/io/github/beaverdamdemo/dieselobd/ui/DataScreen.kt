package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ConnState
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.PidState
import io.github.beaverdamdemo.dieselobd.obd.Pid
import io.github.beaverdamdemo.dieselobd.obd.Pids
import io.github.beaverdamdemo.dieselobd.obd.ValueOrder
import kotlinx.coroutines.launch

/**
 * Every PID the app knows, grouped by whether this car answers it. Working ones show the
 * live value; the others show what the adapter replied, which helps when debugging.
 */
@Composable
fun DataScreen() {
    val info by ObdManager.pidInfo.collectAsStateWithLifecycle()
    val live by ObdManager.live.collectAsStateWithLifecycle()
    val conn by ObdManager.connection.collectAsStateWithLifecycle()
    val scanning by ObdManager.scanning.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var infoKey by remember { mutableStateOf<String?>(null) }

    val groups = listOf(
        PidState.WORKING to "Working",
        PidState.NO_DATA to "Supported by the car, but no data",
        PidState.NOT_SUPPORTED to "Not available on this car",
        PidState.UNKNOWN to "Not checked yet",
    ).map { (state, title) ->
        Triple(state, title, Pids.ALL.filter { (info[it.key]?.state ?: PidState.UNKNOWN) == state })
    }.filter { it.third.isNotEmpty() }

    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val working = groups.firstOrNull { it.first == PidState.WORKING }?.third?.size ?: 0
            Text(
                when {
                    scanning -> conn.message
                    info.isEmpty() -> "Connect to see which data your car provides."
                    else -> "$working of ${Pids.ALL.size} values available. The Live tab shows the most important ones."
                },
                fontSize = 13.sp, color = AppColors.Dim, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = { scope.launch { ObdManager.rescanPids() } },
                enabled = conn.state == ConnState.CONNECTED && !scanning,
            ) { Text(if (scanning) "Scanning…" else "Re-scan") }
        }

        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for ((state, title, pids) in groups) {
                item(key = "h_$state") {
                    Text(
                        "$title (${pids.size})",
                        fontWeight = FontWeight.Bold, fontSize = 14.sp,
                        color = when (state) {
                            PidState.WORKING -> AppColors.Good
                            PidState.NO_DATA -> AppColors.Warn
                            else -> AppColors.Dim
                        },
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                }
                // Pids.ALL is already in the logical order; show a small topic header per group.
                for ((group, groupPids) in pids.groupBy { ValueOrder.group(it.key) }) {
                    item(key = "g_${state}_$group") {
                        Text(
                            group.label.uppercase(), fontSize = 11.sp, color = AppColors.Dim,
                            fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
                        )
                    }
                    items(groupPids, key = { it.key }) { pid ->
                        val value = live[pid.key]
                        val right = when (state) {
                            PidState.WORKING -> value?.let { "%.${pid.decimals}f %s".format(it.value, pid.unit).trim() } ?: "—"
                            else -> info[pid.key]?.detail.orEmpty()
                        }
                        PidRow(pid, right, highlight = state == PidState.WORKING, onClick = { infoKey = pid.key })
                    }
                }
            }
        }
    }
    infoKey?.let { ValueInfoDialog(it) { infoKey = null } }
}

@Composable
private fun PidRow(pid: Pid, right: String, highlight: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).background(AppColors.TileBg, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(pid.label, fontSize = 14.sp)
            Text("PID %02X  •  tap for details".format(pid.code), fontSize = 11.sp, color = AppColors.Dim)
        }
        Text(
            right,
            fontSize = if (highlight) 16.sp else 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal,
            color = if (highlight) Color.White else AppColors.Dim,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
