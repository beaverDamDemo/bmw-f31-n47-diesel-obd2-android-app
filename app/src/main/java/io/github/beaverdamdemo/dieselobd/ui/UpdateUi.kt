package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.ui.res.stringResource
import io.github.beaverdamdemo.dieselobd.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.update.Release
import io.github.beaverdamdemo.dieselobd.update.UpdateState
import io.github.beaverdamdemo.dieselobd.update.Updater
import kotlinx.coroutines.launch

/**
 * Shows update results: a snackbar for "up to date" / errors, dialogs for
 * "update available", download progress and install. Place once in the app root.
 */
@Composable
fun UpdateDialogs(snackbar: SnackbarHostState) {
    val state by Updater.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(state) {
        when (val s = state) {
            UpdateState.UpToDate -> snackbar.showSnackbar(
                "No updates available – you have the latest version (v${Updater.currentVersion}).",
                duration = SnackbarDuration.Short,
            )
            is UpdateState.Failed -> snackbar.showSnackbar(s.message, duration = SnackbarDuration.Short)
            is UpdateState.ReadyToInstall ->
                if (Updater.canInstall(context)) Updater.install(context, s.apk)
            else -> Unit
        }
    }

    when (val s = state) {
        is UpdateState.Available -> AlertDialog(
            onDismissRequest = { Updater.dismiss() },
            title = { Text("Update available") },
            text = { ReleaseInfo(s.release) },
            confirmButton = {
                Button(onClick = { scope.launch { Updater.download(context, s.release) } }) { Text("Update now") }
            },
            dismissButton = { TextButton(onClick = { Updater.dismiss() }) { Text("Later") } },
        )

        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Downloading v${s.release.version}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    Text("${(s.progress * 100).toInt()} %")
                }
            },
            confirmButton = {},
        )

        is UpdateState.ReadyToInstall -> {
            val allowed = Updater.canInstall(context)
            AlertDialog(
                onDismissRequest = { Updater.dismiss() },
                title = { Text("Install v${s.release.version}") },
                text = {
                    Text(
                        if (allowed) "The update is downloaded. Tap Install and confirm in the Android installer. " +
                            "Your rides and settings are kept."
                        else "Android needs your permission once: turn on \"Allow from this source\" for DieselScope, " +
                            "come back and tap Install."
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        if (Updater.canInstall(context)) Updater.install(context, s.apk)
                        else Updater.openInstallPermissionSettings(context)
                    }) { Text(if (allowed) "Install" else "Open settings") }
                },
                dismissButton = { TextButton(onClick = { Updater.dismiss() }) { Text("Later") } },
            )
        }

        else -> Unit
    }
}

@Composable
private fun ReleaseInfo(release: Release) {
    Column(
        Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("New version v${release.version} is ready (you have v${Updater.currentVersion}).")
        if (release.apkSize > 0) Text("Download size: %.1f MB".format(release.apkSize / 1_048_576.0), fontSize = 13.sp)
        if (release.notes.isNotBlank()) {
            Text("What's new:", fontWeight = FontWeight.Bold)
            Text(release.notes, fontSize = 13.sp)
        }
    }
}

/** "App" tab: version info and a manual update check. */
@Composable
fun AppScreen() {
    val state by Updater.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val busy = state is UpdateState.Checking || state is UpdateState.Downloading

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)

        val auto by ObdManager.autoConnect.collectAsStateWithLifecycle()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Connect automatically", fontWeight = FontWeight.Bold)
                Text(
                    "When the app opens, connect to the last used adapter" +
                        (ObdManager.lastDeviceName?.let { " ($it)" } ?: "") +
                        " and offer to turn on Bluetooth if it is off.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = auto, onCheckedChange = { ObdManager.setAutoConnect(it) })
        }
        HorizontalDivider()

        val autoRec by ObdManager.autoRecord.collectAsStateWithLifecycle()
        val stopMin by ObdManager.autoStopMinutes.collectAsStateWithLifecycle()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Record rides automatically", fontWeight = FontWeight.Bold)
                Text(
                    "Start recording when the car starts moving; stop when it has stood still for " +
                        "$stopMin min (red lights don't end the ride) or the engine is switched off. " +
                        "Standing time at the end is cut off. START/STOP still work by hand.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = autoRec, onCheckedChange = { ObdManager.setAutoRecord(it) })
        }
        if (autoRec) {
            Text("Stop after standing still for", fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ObdManager.AUTO_STOP_CHOICES_MIN.forEach { m ->
                    FilterChip(selected = stopMin == m, onClick = { ObdManager.setAutoStopMinutes(m) }, label = { Text("$m min") })
                }
            }
        }
        HorizontalDivider()

        Text("Installed version: v${Updater.currentVersion}")
        Text(
            if (Updater.isConfigured) "Updates from: github.com/${Updater.repo}" else "Updates: not configured",
            fontSize = 13.sp,
        )

        Button(onClick = { scope.launch { Updater.check() } }, enabled = busy.not()) {
            Text(if (state is UpdateState.Checking) "Checking…" else "Check for updates")
        }

        val status = when (val s = state) {
            UpdateState.Checking -> "Checking GitHub…"
            UpdateState.UpToDate -> "No updates available – you have the latest version."
            is UpdateState.Available -> "Update available: v${s.release.version}"
            is UpdateState.Downloading -> "Downloading v${s.release.version}…"
            is UpdateState.ReadyToInstall -> "v${s.release.version} downloaded, waiting for install."
            is UpdateState.Failed -> s.message
            UpdateState.Idle -> null
        }
        if (status != null) Text(status, color = if (state is UpdateState.Failed) AppColors.Warn else MaterialTheme.colorScheme.onSurface)

        Text(
            "The app checks for updates every time it starts.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
