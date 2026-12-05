package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.obd.BmwModuleResult
import kotlinx.coroutines.launch

/**
 * Diagnostics tab: "BMW module scan" button and its result list. [enabled] / [onBusy] share the
 * tab's busy state, so it never runs at the same time as another adapter job.
 */
@Composable
fun BmwModuleScanSection(enabled: Boolean, onBusy: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<BmwModuleResult>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    Text(
        "Module scan: asks the main BMW computers (engine, gearbox, cluster, ABS…) to identify " +
            "themselves. Read-only – it only asks \"are you there\" and reads ID numbers; nothing in " +
            "the car is changed. Run it parked with the ignition on; it takes under a minute.",
        fontSize = 12.sp, color = AppColors.Dim,
    )
    OutlinedButton(enabled = enabled, onClick = {
        scope.launch {
            error = null
            onBusy("Scanning BMW modules…")
            try {
                results = ObdManager.bmwModuleScan { onBusy(it) }
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                onBusy(null)
            }
        }
    }) { Text("BMW module scan") }

    error?.let { Text(it, color = AppColors.Warn) }
    results?.let { list ->
        Column(
            Modifier.fillMaxWidth().panel(10.dp).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "${list.count { it.answered }} of ${list.size} modules answered",
                fontWeight = FontWeight.Bold,
            )
            for (r in list) {
                Column {
                    Row {
                        Text(
                            "${r.module.short} · ${r.module.name}",
                            fontSize = 13.sp, modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (r.answered) "✓ answers" else "– no answer",
                            fontSize = 13.sp, color = if (r.answered) AppColors.Good else AppColors.Dim,
                        )
                    }
                    for ((k, v) in r.info) Text("$k: $v", fontSize = 11.sp, color = AppColors.Dim)
                }
            }
            Text(
                "Saved in the diagnostic report (top of this tab) – send it so we know which BMW features are possible.",
                fontSize = 11.sp, color = AppColors.Dim,
            )
        }
    }
}
