package io.github.beaverdamdemo.dieselobd.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import io.github.beaverdamdemo.dieselobd.drive.DriveRest
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Developer test for the "rides in the user's own Google Drive" plan: does a file created by
 * this Android app (scope drive.file) show up for the web viewer's OAuth client in the same
 * Google Cloud project, and the other way round? Upload here, list on web/drive-test.html.
 */
@Composable
fun DriveTestSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf<String?>(null) }
    var pendingAction by remember { mutableStateOf<(suspend (String) -> Unit)?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf<List<DriveRest.DriveFile>?>(null) }

    fun runWithToken(t: String, action: suspend (String) -> Unit) {
        scope.launch {
            try { action(t) } catch (e: Exception) { status = "Error: ${e.message}" }
        }
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val action = pendingAction
        pendingAction = null
        if (res.resultCode != Activity.RESULT_OK) {
            status = "Google sign-in / permission was cancelled."
            return@rememberLauncherForActivityResult
        }
        try {
            val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(res.data)
            val t = result.accessToken ?: error("no access token returned")
            token = t
            if (action != null) runWithToken(t, action)
        } catch (e: Exception) {
            status = "Error: ${e.message}"
        }
    }

    /** Gets a drive.file token (showing Google's account/consent screen if needed), then runs [action]. */
    fun withDrive(action: suspend (String) -> Unit) {
        status = "Asking Google for Drive access…"
        scope.launch {
            try {
                val result = authorize(context)
                if (result.hasResolution()) {
                    pendingAction = action
                    consent.launch(IntentSenderRequest.Builder(result.pendingIntent!!.intentSender).build())
                } else {
                    val t = result.accessToken ?: error("no access token returned")
                    token = t
                    action(t)
                }
            } catch (e: Exception) {
                status = "Error: ${e.message}"
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().panel(10.dp).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Google Drive test (developer)", fontWeight = FontWeight.Bold)
        Text(
            "Checks whether files this app creates in your Drive are visible to the website, and the other way " +
                "round. 1) Create a test file here. 2) On the website's drive-test page, list files. " +
                "3) Create one there, then List here.",
            fontSize = 12.sp, color = AppColors.Dim,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                withDrive { t ->
                    val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                    val name = "DieselScope cross-client test (Android) $stamp.txt"
                    val id = DriveRest.createTextFile(
                        t, name, "Created by the DieselScope Android app (${Build.MODEL}) at $stamp.\n",
                    )
                    status = "Created \"$name\" (id $id). Now list files on the website."
                }
            }) { Text("Create test file") }
            OutlinedButton(onClick = {
                withDrive { t ->
                    files = DriveRest.listFiles(t)
                    status = "This app can see ${files!!.size} file(s) in your Drive."
                }
            }) { Text("List files") }
        }
        status?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Error")) AppColors.Bad else AppColors.Accent) }
        files?.let { list ->
            for (f in list) {
                Text(
                    "${f.createdTime.take(19).replace('T', ' ')}  ${f.name}",
                    fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                )
            }
        }
        if (token != null) Text("Signed in (drive.file).", fontSize = 11.sp, color = AppColors.Dim)
    }
}

private suspend fun authorize(context: Context): AuthorizationResult = suspendCancellableCoroutine { cont ->
    val request = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(DriveRest.SCOPE_DRIVE_FILE)))
        .build()
    Identity.getAuthorizationClient(context).authorize(request)
        .addOnSuccessListener { cont.resume(it) }
        .addOnFailureListener { cont.resumeWithException(it) }
}
