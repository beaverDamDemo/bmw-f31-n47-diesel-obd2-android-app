package io.github.beaverdamdemo.dieselobd.drive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Minimal Google Drive REST v3 calls with an OAuth access token (scope drive.file).
 * Plain HttpURLConnection on purpose: no Drive client library needed for these few calls.
 *
 * With drive.file the app only sees files it created itself (or that the user picked for it),
 * never the rest of the user's Drive.
 */
object DriveRest {
    const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    private const val FOLDER_MIME = "application/vnd.google-apps.folder"
    private const val API = "https://www.googleapis.com/drive/v3/files"
    private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"

    /** Thrown for HTTP errors; [code] lets callers tell "not found" / "no access" apart. */
    class DriveHttpException(val code: Int, message: String) : IOException(message)

    /** Id of a folder with this name in the Drive root that this app created, or null. */
    suspend fun findFolder(token: String, name: String): String? = withContext(Dispatchers.IO) {
        val q = "name = '${escape(name)}' and mimeType = '$FOLDER_MIME' and 'root' in parents and trashed = false"
        firstId(get("$API?q=${enc(q)}&fields=${enc("files(id)")}&pageSize=1", token))
    }

    suspend fun createFolder(token: String, name: String): String = withContext(Dispatchers.IO) {
        val conn = open(API + "?fields=id", token)
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        val meta = JSONObject().put("name", name).put("mimeType", FOLDER_MIME)
        conn.outputStream.use { it.write(meta.toString().toByteArray(Charsets.UTF_8)) }
        JSONObject(read(conn)).getString("id")
    }

    /** True if the folder still exists and is not in the trash. */
    suspend fun folderUsable(token: String, id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            !JSONObject(get("$API/$id?fields=trashed", token)).optBoolean("trashed")
        } catch (e: DriveHttpException) {
            if (e.code == 404 || e.code == 403) false else throw e
        }
    }

    /** Id of a non-trashed file in [folderId] tagged with app property [key] = [value], or null. */
    suspend fun findTagged(token: String, folderId: String, key: String, value: String): String? = withContext(Dispatchers.IO) {
        val q = "'$folderId' in parents and appProperties has { key='$key' and value='${escape(value)}' } and trashed = false"
        firstId(get("$API?q=${enc(q)}&fields=${enc("files(id)")}&pageSize=1", token))
    }

    /**
     * Uploads [bytes] as a new file in [folderId] (resumable upload, so long rides of several MB
     * are fine). [appProperties] are private tags used to recognise the file later. Returns its id.
     */
    suspend fun upload(
        token: String, folderId: String, name: String, mime: String, bytes: ByteArray,
        appProperties: Map<String, String> = emptyMap(),
    ): String = withContext(Dispatchers.IO) {
        val meta = JSONObject()
            .put("name", name)
            .put("mimeType", mime)
            .put("parents", org.json.JSONArray().put(folderId))
            .put("appProperties", JSONObject(appProperties))
        // 1) start the session
        val start = open("$UPLOAD?uploadType=resumable&fields=id", token)
        start.requestMethod = "POST"
        start.doOutput = true
        start.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        start.setRequestProperty("X-Upload-Content-Type", mime)
        start.setRequestProperty("X-Upload-Content-Length", bytes.size.toString())
        start.outputStream.use { it.write(meta.toString().toByteArray(Charsets.UTF_8)) }
        val session = try {
            if (start.responseCode !in 200..299) read(start) // Throws with Drive's error message.
            start.getHeaderField("Location") ?: throw IOException("Drive gave no upload address")
        } finally {
            start.disconnect()
        }
        // 2) send the data
        val put = (URL(session).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            requestMethod = "PUT"
            doOutput = true
            setFixedLengthStreamingMode(bytes.size)
            setRequestProperty("Content-Type", mime)
        }
        put.outputStream.use { it.write(bytes) }
        JSONObject(read(put)).getString("id")
    }

    // ---- Used by the developer cross-client test on the Diagnostics tab (DriveTestUi.kt). ----

    data class DriveFile(val id: String, val name: String, val createdTime: String)

    /** Creates a small text file in the root of the user's Drive; returns its id. */
    suspend fun createTextFile(token: String, name: String, text: String): String = withContext(Dispatchers.IO) {
        val boundary = "dieselscope-${System.nanoTime()}"
        val meta = JSONObject().put("name", name).put("mimeType", "text/plain").toString()
        val body = buildString {
            append("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n")
            append("--$boundary\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\n$text\r\n")
            append("--$boundary--\r\n")
        }.toByteArray(Charsets.UTF_8)
        val conn = open("$UPLOAD?uploadType=multipart&fields=id", token)
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        conn.outputStream.use { it.write(body) }
        JSONObject(read(conn)).getString("id")
    }

    /** Files visible to this app (newest first). */
    suspend fun listFiles(token: String): List<DriveFile> = withContext(Dispatchers.IO) {
        val json = get("$API?q=${enc("trashed = false")}&fields=${enc("files(id,name,createdTime)")}&orderBy=createdTime%20desc&pageSize=50", token)
        val files = JSONObject(json).optJSONArray("files")
        List(files?.length() ?: 0) { i ->
            val f = files!!.getJSONObject(i)
            DriveFile(f.getString("id"), f.optString("name"), f.optString("createdTime"))
        }
    }

    private fun get(url: String, token: String): String = read(open(url, token))

    private fun firstId(json: String): String? =
        JSONObject(json).optJSONArray("files")?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotEmpty() }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Escapes a value for a Drive query string literal. */
    private fun escape(s: String) = s.replace("\\", "\\\\").replace("'", "\\'")

    private fun open(url: String, token: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer $token")
        }

    private fun read(conn: HttpURLConnection): String {
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val msg = runCatching { JSONObject(err).getJSONObject("error").getString("message") }.getOrNull()
                throw DriveHttpException(code, "Drive HTTP $code: ${msg ?: err.take(300)}")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
