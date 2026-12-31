package io.github.beaverdamdemo.dieselobd.drive

import android.content.Context
import android.util.Log
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import io.github.beaverdamdemo.dieselobd.data.CsvExporter
import io.github.beaverdamdemo.dieselobd.data.Ride
import io.github.beaverdamdemo.dieselobd.data.RideDatabase
import io.github.beaverdamdemo.dieselobd.debug.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class DriveSyncStatus(
    val busy: Boolean = false,
    /** Finished rides not in Drive yet. */
    val pending: Int = 0,
    val uploaded: Int = 0,
    val lastUploadMs: Long? = null,
    /** Google needs the user to (re)confirm access: show the sign-in button. */
    val needsSignIn: Boolean = false,
    /** Last problem, e.g. offline; cleared by the next successful sync. */
    val error: String? = null,
)

/**
 * Backs up finished rides as CSV files to a "DieselScope rides" folder in the user's own Google
 * Drive (scope drive.file: the app sees only files it created). The website opens them from there.
 *
 * Runs after every ride, when the app comes to the front, and on "Sync now". Rides already
 * uploaded are remembered (and tagged in Drive), so nothing is uploaded twice. No network or
 * expired permission just leaves them pending for the next try.
 */
object DriveSync {
    const val FOLDER_NAME = "DieselScope rides"
    private const val TAG = "DriveSync"
    private const val PREFS = "drive_sync"
    private const val PREF_ENABLED = "enabled"
    private const val PREF_FOLDER = "folder_id"
    private const val PREF_UPLOADED = "uploaded" // set of ride keys
    private const val PREF_LAST_UPLOAD = "last_upload_ms"
    /** App property on each uploaded file: "<rideId>-<startMs>", unique even after a reinstall. */
    private const val PROP_RIDE = "dieselscopeRide"

    private lateinit var app: Context
    private lateinit var db: RideDatabase
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var job: Job? = null

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _status = MutableStateFlow(DriveSyncStatus())
    val status: StateFlow<DriveSyncStatus> = _status.asStateFlow()

    fun init(context: Context, database: RideDatabase) {
        app = context.applicationContext
        db = database
        _enabled.value = prefs().getBoolean(PREF_ENABLED, false)
        _status.update {
            it.copy(uploaded = uploadedKeys().size, lastUploadMs = prefs().getLong(PREF_LAST_UPLOAD, 0L).takeIf { t -> t > 0 })
        }
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun uploadedKeys(): Set<String> = prefs().getStringSet(PREF_UPLOADED, emptySet()).orEmpty()
    private fun key(r: Ride) = "${r.id}-${r.startMs}"

    /** True if this ride is in Drive already, so the website can open it from there. */
    fun isUploaded(ride: Ride): Boolean = key(ride) in uploadedKeys()

    /** Turns backup on (after the UI got Google's permission) or off. */
    fun setEnabled(on: Boolean) {
        prefs().edit().putBoolean(PREF_ENABLED, on).apply()
        _enabled.value = on
        if (on) {
            _status.update { it.copy(needsSignIn = false, error = null) }
            requestSync()
        } else {
            _status.update { it.copy(needsSignIn = false, error = null, pending = 0) }
        }
    }

    /** Asks Google for a drive.file token. If the result has a resolution, the user must confirm in the UI. */
    suspend fun authorize(context: Context): AuthorizationResult = suspendCancellableCoroutine { cont ->
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DriveRest.SCOPE_DRIVE_FILE)))
            .build()
        Identity.getAuthorizationClient(context).authorize(request)
            .addOnSuccessListener { cont.resume(it) }
            .addOnFailureListener { cont.resumeWithException(it) }
    }

    /** Starts a sync in the background unless one is already running. */
    fun requestSync() {
        if (!::app.isInitialized || !_enabled.value) return
        if (job?.isActive == true) return
        job = scope.launch {
            mutex.withLock {
                runCatching { sync() }.onFailure { e ->
                    Log.w(TAG, "Sync failed", e)
                    DebugLog.event("Drive sync failed: ${e.message}")
                    _status.update { it.copy(error = friendly(e)) }
                }
                _status.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun sync() {
        val done = uploadedKeys()
        val todo = db.rides().filter { it.endMs != null && it.sampleCount > 0 && key(it) !in done }
            .sortedBy { it.startMs }
        _status.update { it.copy(pending = todo.size) }
        if (todo.isEmpty()) {
            _status.update { it.copy(error = null) }
            return
        }
        _status.update { it.copy(busy = true) }

        val auth = authorize(app)
        if (auth.hasResolution()) {
            // Permission was revoked or never given on this device: the user has to confirm again.
            _status.update { it.copy(needsSignIn = true, error = null) }
            return
        }
        val token = auth.accessToken ?: throw IOException("Google returned no access token")
        _status.update { it.copy(needsSignIn = false) }
        val folder = folderId(token)

        var left = todo.size
        for (ride in todo) {
            if (!_enabled.value) return
            val k = key(ride)
            // Uploaded before but not remembered (e.g. app data cleared)? Then just remember it.
            if (DriveRest.findTagged(token, folder, PROP_RIDE, k) == null) {
                val car = db.car(ride.carId)
                val csv = CsvExporter.toCsv(db.samples(ride.id), ride, car)
                DriveRest.upload(
                    token, folder, CsvExporter.fileName(ride, car), "text/csv",
                    csv.toByteArray(Charsets.UTF_8), mapOf(PROP_RIDE to k),
                )
                DebugLog.event("Drive: uploaded ride ${ride.id}")
            }
            val now = System.currentTimeMillis()
            val all = uploadedKeys() + k
            prefs().edit().putStringSet(PREF_UPLOADED, all).putLong(PREF_LAST_UPLOAD, now).apply()
            left--
            _status.update { it.copy(pending = left, uploaded = all.size, lastUploadMs = now, error = null) }
        }
    }

    /** The backup folder: remembered id if still there, else found by name, else created. */
    private suspend fun folderId(token: String): String {
        prefs().getString(PREF_FOLDER, null)?.let { if (DriveRest.folderUsable(token, it)) return it }
        val id = DriveRest.findFolder(token, FOLDER_NAME) ?: DriveRest.createFolder(token, FOLDER_NAME)
        prefs().edit().putString(PREF_FOLDER, id).apply()
        return id
    }

    private fun friendly(e: Throwable): String = when {
        e is java.net.UnknownHostException || e is java.net.SocketTimeoutException || e is java.net.ConnectException ->
            "No internet – rides will be uploaded later."
        e is com.google.android.gms.common.api.ApiException ->
            "Google sign-in is not available (${e.statusCode}). Check the Google Cloud setup."
        else -> e.message ?: e.toString()
    }
}
