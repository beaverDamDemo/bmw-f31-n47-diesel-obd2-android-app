package io.github.beaverdamdemo.dieselobd.debug

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import io.github.beaverdamdemo.dieselobd.BuildConfig
import io.github.beaverdamdemo.dieselobd.ObdManager
import io.github.beaverdamdemo.dieselobd.PidState
import io.github.beaverdamdemo.dieselobd.obd.Pids
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One text file with everything needed to understand how the app behaved in the car:
 * phone/app info, connection details, the PID scan with raw replies, the BMW link test,
 * connection events, adapter traffic, the on-screen terminal and recent crashes.
 */
object DiagnosticReport {

    fun fileName(): String =
        "dieselscope_report_" + SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date()) + ".txt"

    fun build(context: Context): String = buildString {
        fun section(title: String) {
            appendLine()
            appendLine("==================== $title ====================")
        }
        fun granted(p: String) =
            if (ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED) "yes" else "NO"

        appendLine("DieselScope diagnostic report")
        appendLine("Created: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))

        section("App & phone")
        appendLine("App version: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})")
        appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Permissions: Bluetooth ${granted(Manifest.permission.BLUETOOTH_CONNECT)}, " +
            "location ${granted(Manifest.permission.ACCESS_FINE_LOCATION)}, " +
            "notifications ${granted(Manifest.permission.POST_NOTIFICATIONS)}")
        appendLine("Bluetooth on: ${ObdManager.bluetoothOn.value}   Auto-connect: ${ObdManager.autoConnect.value}")
        appendLine("Last adapter: ${ObdManager.lastDeviceName ?: "-"} (${ObdManager.lastDeviceAddress ?: "-"})")

        section("Connection")
        val c = ObdManager.connection.value
        appendLine("State: ${c.state}${if (c.reconnecting) " (reconnecting)" else ""} – ${c.message}")
        appendLine("Adapter: ${c.device.ifEmpty { "-" }}")
        appendLine("ELM version: ${c.elmVersion.ifEmpty { "-" }}")
        appendLine("Protocol: ${c.protocol.ifEmpty { "-" }}")
        appendLine("Engine: ${c.engine.label}   VIN: ${c.vin ?: "-"}")
        appendLine("Fast mode (response count): ${c.fastMode}")
        appendLine("Poll rate: %.2f Hz".format(Locale.US, ObdManager.pollHz.value))
        appendLine("Supported PIDs reported by the car: " +
            (if (c.supportedPids.isEmpty()) "-" else c.supportedPids.sorted().joinToString(" ") { "%02X".format(it) }))

        section("GPS & recording")
        val g = ObdManager.gps.value
        appendLine("GPS enabled: ${g.enabled}, fix: ${g.hasFix}, accuracy: ${g.accuracyM?.let { "%.0f m".format(Locale.US, it) } ?: "-"}")
        appendLine("Recording now: ${ObdManager.recording.value?.let { "ride ${it.rideId}, ${it.samples} samples" } ?: "no"}")
        val rides = runCatching { ObdManager.db.rides() }.getOrNull()
        appendLine("Rides stored: ${rides?.size ?: "?"}" +
            (rides?.firstOrNull()?.let { ", latest: ${it.sampleCount} samples, %.1f km".format(Locale.US, it.distanceKm) } ?: ""))

        section("PID scan (state / value now / raw adapter reply)")
        val info = ObdManager.pidInfo.value
        val live = ObdManager.live.value
        if (info.isEmpty()) appendLine("(not scanned yet – connect to the car first)")
        for (state in listOf(PidState.WORKING, PidState.NO_DATA, PidState.NOT_SUPPORTED, PidState.UNKNOWN)) {
            val pids = Pids.ALL.filter { (info[it.key]?.state ?: PidState.UNKNOWN) == state }
            if (pids.isEmpty() || info.isEmpty()) continue
            appendLine("-- $state (${pids.size})")
            for (p in pids) {
                val v = live[p.key]?.let { "%.${p.decimals}f %s".format(Locale.US, it.value, p.unit).trim() } ?: "-"
                appendLine("  %-14s %s  %-24s %-14s %s".format(Locale.US, p.key, p.request, p.label, v, info[p.key]?.detail.orEmpty()))
            }
        }

        section("BMW engine link test")
        appendLine(DebugLog.bmwTest ?: "(not run in this app session)")

        section("BMW module scan")
        appendLine(DebugLog.bmwModules ?: "(not run in this app session)")

        section("Connection events")
        DebugLog.events().ifEmpty { listOf("(none)") }.forEach { appendLine(it) }

        section("Adapter traffic: last connect (init, protocol, PID scan)")
        DebugLog.setupTraffic().ifEmpty { listOf("(none in this app session)") }.forEach { appendLine(it) }

        section("Adapter traffic: most recent")
        DebugLog.recentTraffic().ifEmpty { listOf("(none)") }.forEach { appendLine(it) }

        section("Terminal (as shown in the app)")
        ObdManager.terminal.value.ifEmpty { listOf("(empty)") }.forEach { appendLine(it) }

        section("Crashes (newest first)")
        val crashes = CrashLog.files()
        if (crashes.isEmpty()) appendLine("(none)")
        crashes.take(3).forEach { f ->
            appendLine("---- ${f.name}")
            appendLine(runCatching { f.readText() }.getOrElse { "(could not read: ${it.message})" })
        }
    }

    /** Writes the report to a location the user picked in the system "Save as" screen. */
    fun writeTo(context: Context, uri: Uri) {
        val text = build(context)
        val out = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("Could not open the chosen location for writing")
        out.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
        CrashLog.markSeen()
    }
}
