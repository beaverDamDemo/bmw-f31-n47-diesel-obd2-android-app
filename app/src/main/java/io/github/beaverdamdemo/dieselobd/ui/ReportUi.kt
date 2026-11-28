package io.github.beaverdamdemo.dieselobd.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import io.github.beaverdamdemo.dieselobd.debug.CrashLog
import io.github.beaverdamdemo.dieselobd.debug.DiagnosticReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens the system "Save as" screen (Google Drive, phone storage…) and writes the diagnostic report there. */
class ReportSaver(val save: () -> Unit, val saving: Boolean)

@Composable
fun rememberReportSaver(): ReportSaver {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult // cancelled
        saving = true
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching { DiagnosticReport.writeTo(context, uri) }.exceptionOrNull()
            }
            saving = false
            Toast.makeText(
                context,
                if (error == null) "Report saved" else "Save failed: ${error.message}",
                Toast.LENGTH_LONG,
            ).show()
        }
    }
    return ReportSaver(save = { launcher.launch(DiagnosticReport.fileName()) }, saving = saving)
}

/** Shown once after the app crashed, so the crash details reach me. */
@Composable
fun CrashNoticeDialog() {
    var show by remember { mutableStateOf(CrashLog.hasUnseen()) }
    val saver = rememberReportSaver()
    if (!show) return
    AlertDialog(
        onDismissRequest = { },
        title = { Text("The app crashed last time") },
        text = {
            Text(
                "Sorry about that. The crash details were saved. Save a diagnostic report (to Google Drive or " +
                    "the phone) and send it, so the problem can be fixed.\n\n" +
                    "You can also do this later: Diagnostics tab → Save diagnostic report."
            )
        },
        confirmButton = {
            TextButton(onClick = { show = false; saver.save() }) { Text("Save report…") }
        },
        dismissButton = {
            TextButton(onClick = { show = false; CrashLog.markSeen() }) { Text("Later") }
        },
    )
}
