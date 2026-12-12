package io.github.beaverdamdemo.dieselobd.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.auth.api.identity.Identity
import io.github.beaverdamdemo.dieselobd.drive.DriveSync
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Website that opens rides straight from Google Drive. */
const val RIDE_VIEWER_URL = "https://beaverdamdemo.github.io/bmw-f31-n47-diesel-obd2-android-app/"

/**
 * App tab: "Back up rides to Google Drive". Turning it on asks Google for access (account
 * chooser + consent the first time); after that every finished ride is uploaded by itself.
 */
@Composable
fun DriveSyncSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled by DriveSync.enabled.collectAsStateWithLifecycle()
    val st by DriveSync.status.collectAsStateWithLifecycle()
    var signInError by remember { mutableStateOf<String?>(null) }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) {
            signInError = "Google sign-in was cancelled."
            return@rememberLauncherForActivityResult
        }
        runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(res.data) }
            .onSuccess { DriveSync.setEnabled(true) }
            .onFailure { signInError = "Google sign-in failed: ${it.message}" }
    }

    /** Gets Drive permission (showing Google's screens only if needed), then turns backup on. */
    fun signIn() {
        signInError = null
        scope.launch {
            try {
                val result = DriveSync.authorize(context)
                val pending = result.pendingIntent
                if (result.hasResolution() && pending != null) {
                    consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                } else {
                    DriveSync.setEnabled(true)
                }
            } catch (e: Exception) {
                signInError = "Google sign-in is not available: ${e.message}"
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Back up rides to Google Drive", fontWeight = FontWeight.Bold)
            Text(
                "Every finished ride is uploaded as a CSV to the \"${DriveSync.FOLDER_NAME}\" folder in your own " +
                    "Google Drive. Open them on the ride viewer website with \"Open from Google Drive\". " +
                    "The app can only see files it created there, nothing else in your Drive.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = enabled, onCheckedChange = { on -> if (on) signIn() else DriveSync.setEnabled(false) })
    }

    signInError?.let { Text(it, fontSize = 13.sp, color = AppColors.Warn) }
    if (!enabled) return

    val time = SimpleDateFormat("d.M. HH:mm", Locale.getDefault())
    val line = when {
        st.needsSignIn -> null
        st.busy -> "Uploading… ${st.pending} ride(s) left"
        st.error != null -> st.error
        st.pending > 0 -> "${st.pending} ride(s) waiting to upload"
        else -> "All rides are in Drive (${st.uploaded})" +
            (st.lastUploadMs?.let { " • last upload ${time.format(Date(it))}" } ?: "")
    }
    line?.let { Text(it, fontSize = 13.sp, color = if (st.error != null) AppColors.Warn else AppColors.Good) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (st.needsSignIn) {
            Text("Google needs you to confirm Drive access again.", fontSize = 13.sp, color = AppColors.Warn)
            Button(onClick = { signIn() }) { Text("Sign in to Google Drive") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { DriveSync.requestSync() }, enabled = !st.busy) { Text("Sync now") }
            OutlinedButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RIDE_VIEWER_URL))) }
            }) { Text("Open ride viewer") }
        }
    }
}
