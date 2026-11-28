package io.github.beaverdamdemo.dieselobd.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import io.github.beaverdamdemo.dieselobd.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A release published on GitHub that is newer than the installed app. */
data class Release(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val progress: Float) : UpdateState
    data class ReadyToInstall(val release: Release, val apk: File) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/**
 * Checks GitHub Releases ("latest" release of [BuildConfig.UPDATE_REPO]) for a newer version,
 * downloads its .apk asset and hands it to the Android installer.
 *
 * Release convention: tag = "v" + versionName (e.g. v0.2), one .apk asset attached.
 */
object Updater {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    val currentVersion: String get() = BuildConfig.VERSION_NAME
    val repo: String get() = BuildConfig.UPDATE_REPO
    val isConfigured: Boolean get() = repo.isNotBlank() && "/" in repo

    fun dismiss() {
        _state.value = UpdateState.Idle
    }

    suspend fun check() {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return
        if (!isConfigured) {
            _state.value = UpdateState.Failed("Updates are not configured (no GitHub repo set).")
            return
        }
        _state.value = UpdateState.Checking
        _state.value = try {
            val release = fetchLatest()
            if (release != null && isNewer(release.version, currentVersion)) UpdateState.Available(release)
            else UpdateState.UpToDate
        } catch (e: Exception) {
            UpdateState.Failed("Couldn't check for updates: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    suspend fun download(context: Context, release: Release) {
        _state.value = UpdateState.Downloading(release, 0f)
        _state.value = try {
            val file = withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val out = File(dir, "dieselscope-${release.version}.apk")
                val conn = open(release.apkUrl, accept = "application/octet-stream")
                try {
                    if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
                    val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSize
                    conn.inputStream.use { input ->
                        out.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastReported = 0f
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                done += n
                                if (total > 0) {
                                    val p = (done.toFloat() / total).coerceIn(0f, 1f)
                                    if (p - lastReported >= 0.01f) {
                                        lastReported = p
                                        _state.value = UpdateState.Downloading(release, p)
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                out
            }
            UpdateState.ReadyToInstall(release, file)
        } catch (e: Exception) {
            UpdateState.Failed("Download failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** True if Android lets this app open the package installer (user toggle "Install unknown apps"). */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    private suspend fun fetchLatest(): Release? = withContext(Dispatchers.IO) {
        val conn = open("https://api.github.com/repos/$repo/releases/latest", accept = "application/vnd.github+json")
        try {
            when (val code = conn.responseCode) {
                404 -> return@withContext null // repo has no releases yet
                in 200..299 -> Unit
                403, 429 -> throw IOException("GitHub rate limit, try again later")
                else -> throw IOException("GitHub HTTP $code")
            }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val assets = json.optJSONArray("assets")
            var apkUrl: String? = null
            var apkSize = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                        apkUrl = a.optString("browser_download_url")
                        apkSize = a.optLong("size")
                        break
                    }
                }
            }
            if (apkUrl.isNullOrBlank()) return@withContext null // release without an APK: ignore
            Release(
                version = json.optString("tag_name").removePrefix("v").removePrefix("V"),
                notes = json.optString("body").trim(),
                apkUrl = apkUrl,
                apkSize = apkSize,
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, accept: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "DieselScope-Android")
        }

    /** Compares dotted versions numerically: 0.10 > 0.9, 1.0 > 0.9.5. Non-numeric parts count as 0. */
    fun isNewer(remote: String, local: String): Boolean {
        val r = remote.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val l = local.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }
}
