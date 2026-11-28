package io.github.beaverdamdemo.dieselobd.debug

import android.content.Context
import android.os.Build
import io.github.beaverdamdemo.dieselobd.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves a file for every crash (uncaught exception) so it survives the app restart.
 * The next start shows "the app crashed last time" and the diagnostic report includes the files.
 */
object CrashLog {
    private const val KEEP = 5
    private const val PREFS = "crash_log"
    private const val KEY_UNSEEN = "unseen"

    private lateinit var dir: File
    private lateinit var appContext: Context

    fun install(context: Context) {
        appContext = context.applicationContext
        dir = File(context.filesDir, "crashes").apply { mkdirs() }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { save(thread, error) }
            // Let Android do its normal thing (close the app, "keeps stopping" dialog).
            previous?.uncaughtException(thread, error)
        }
    }

    private fun save(thread: Thread, error: Throwable) {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val text = buildString {
            appendLine("Crash at $stamp")
            appendLine("App ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Thread: ${thread.name}")
            appendLine()
            appendLine(trace)
            appendLine("Last events before the crash:")
            DebugLog.events().takeLast(40).forEach { appendLine("  $it") }
        }
        File(dir, "crash_$stamp.txt").writeText(text)
        // commit(), not apply(): the process is about to die.
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_UNSEEN, true).commit()
        files().drop(KEEP).forEach { it.delete() }
    }

    /** Crash files, newest first. */
    fun files(): List<File> =
        dir.listFiles { f -> f.name.startsWith("crash_") }.orEmpty().sortedByDescending { it.name }

    fun hasUnseen(): Boolean =
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_UNSEEN, false)

    fun markSeen() {
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_UNSEEN, false).apply()
    }
}
