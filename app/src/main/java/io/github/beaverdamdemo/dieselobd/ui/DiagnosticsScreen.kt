package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ConnState
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.obd.DtcDescriptions
import io.github.beaverdamdemo.dieselobd.obd.DtcReport
import io.github.beaverdamdemo.dieselobd.obd.FreezeFrameValue
import kotlinx.coroutines.launch

@Composable
fun DiagnosticsScreen() {
    val conn by ObdManager.connection.collectAsStateWithLifecycle()
    val terminal by ObdManager.terminal.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val connected = conn.state == ConnState.CONNECTED

    var busy by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<DtcReport?>(null) }
    var freeze by remember { mutableStateOf<List<FreezeFrameValue>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var command by remember { mutableStateOf("") }
    var logPolling by remember { mutableStateOf(ObdManager.logPollingTraffic) }
    val reportSaver = rememberReportSaver()

    fun run(label: String, block: suspend () -> Unit) {
        scope.launch {
            busy = label
            message = null
            try {
                block()
            } catch (e: Exception) {
                message = "Error: ${e.message}"
            } finally {
                busy = null
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Diagnostic report: works connected or not (after a failed connect it holds the reason).
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = reportSaver.save, enabled = !reportSaver.saving) {
                Text(if (reportSaver.saving) "Saving…" else "Save diagnostic report…")
            }
            Text(
                "Adapter, protocol, PID scan, BMW test, logs and crashes in one file – save it to Drive and send it.",
                fontSize = 12.sp, color = AppColors.Dim, modifier = Modifier.weight(1f),
            )
        }
        if (!connected) {
            Text("Connect to the car on the Live tab first.", color = AppColors.Warn)
        }
        Text(
            "Standard OBD2 codes from the engine computer (DDE). BMW-specific codes from other modules " +
                "(airbag, ABS, gearbox…) are not visible through standard OBD2.",
            fontSize = 12.sp, color = AppColors.Dim,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = connected && busy == null, onClick = {
                run("Reading codes…") { report = ObdManager.runDiagnostics { it.readCodes() } }
            }) { Text("Read codes") }
            OutlinedButton(enabled = connected && busy == null, onClick = {
                run("Reading freeze frame…") { freeze = ObdManager.runDiagnostics { it.readFreezeFrame() } }
            }) { Text("Freeze frame") }
            OutlinedButton(enabled = connected && busy == null, onClick = { confirmClear = true }) {
                Text("Clear", color = AppColors.Bad)
            }
        }
        Text(
            "BMW-only engine data (injector corrections, DPF…) needs BMW addressing. This test checks " +
                "whether your adapter can do it; the details go to the terminal log below.",
            fontSize = 12.sp, color = AppColors.Dim,
        )
        OutlinedButton(enabled = connected && busy == null, onClick = {
            run("Testing BMW link…") { message = ObdManager.bmwLinkTest() }
        }) { Text("BMW engine link test") }
        BmwModuleScanSection(enabled = connected && busy == null, onBusy = { busy = it })
        busy?.let { Text(it, color = AppColors.Accent) }
        message?.let { Text(it, color = AppColors.Warn) }

        report?.let { ReportView(it) }
        freeze?.let { FreezeView(it) }

        // ---- Raw terminal
        Text("Terminal", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        Text(
            "Send ELM327 / OBD commands directly, e.g. ATRV, ATI, 0100, 010C, 03.",
            fontSize = 12.sp, color = AppColors.Dim,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it.uppercase() },
                singleLine = true,
                label = { Text("Command") },
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    val c = command
                    if (connected && c.isNotBlank()) scope.launch { ObdManager.rawCommand(c) }
                }),
            )
            Button(enabled = connected && command.isNotBlank(), onClick = {
                val c = command
                scope.launch { ObdManager.rawCommand(c) }
            }) { Text("Send") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = logPolling, onCheckedChange = { logPolling = it; ObdManager.logPollingTraffic = it })
            Text("Also log live polling traffic", fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { ObdManager.clearTerminal() }) { Text("Clear log") }
        }
        Text(
            if (terminal.isEmpty()) "(empty)" else terminal.takeLast(80).joinToString("\n"),
            fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Color(0xFFB0BEC5),
            modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp)
                .panel(10.dp).padding(8.dp),
        )

        // Temporary: checks the Google Drive plan for syncing rides to the website.
        DriveTestSection()
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear fault codes?") },
            text = {
                Text(
                    "This erases stored codes and the freeze frame, and resets the emission readiness monitors. " +
                        "It does NOT fix the fault – if it is still there, the code will come back. " +
                        "Do this with the engine off and ignition on."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    run("Clearing codes…") {
                        val ok = ObdManager.runDiagnostics { it.clearCodes() }
                        message = if (ok) "Codes cleared." else "The car did not confirm the clear request."
                        report = null
                        freeze = null
                    }
                }) { Text("Clear codes", color = AppColors.Bad) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ReportView(r: DtcReport) {
    Column(
        Modifier.fillMaxWidth().panel(10.dp).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val mil = when (r.milOn) {
            true -> "Check engine light: ON" to AppColors.Bad
            false -> "Check engine light: off" to AppColors.Good
            null -> "Check engine light: unknown" to AppColors.Dim
        }
        Text(mil.first, color = mil.second, fontWeight = FontWeight.Bold)
        r.reportedCount?.let { Text("Engine computer reports $it stored code(s)", fontSize = 12.sp, color = AppColors.Dim) }
        CodeList("Stored (confirmed)", r.stored)
        CodeList("Pending (not yet confirmed)", r.pending)
        if (r.permanentUnsupported) {
            Text("Permanent: not supported by this car", fontSize = 12.sp, color = AppColors.Dim)
        } else {
            CodeList("Permanent", r.permanent)
        }
    }
}

@Composable
private fun CodeList(title: String, codes: List<String>) {
    Text("$title: ${if (codes.isEmpty()) "none" else codes.size}", fontWeight = FontWeight.Medium)
    for (c in codes) {
        Row(Modifier.padding(start = 8.dp)) {
            Text(c, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = AppColors.Warn, modifier = Modifier.padding(end = 8.dp))
            Text(DtcDescriptions.describe(c), fontSize = 13.sp)
        }
    }
}

@Composable
private fun FreezeView(values: List<FreezeFrameValue>) {
    Column(Modifier.fillMaxWidth().panel(10.dp).padding(10.dp)) {
        Text("Freeze frame", fontWeight = FontWeight.Bold)
        if (values.isEmpty()) Text("No freeze frame stored.", fontSize = 13.sp, color = AppColors.Dim)
        for (v in values) {
            Row {
                Text(v.label, modifier = Modifier.weight(1f), fontSize = 13.sp, color = AppColors.Dim)
                Text(v.value, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}
