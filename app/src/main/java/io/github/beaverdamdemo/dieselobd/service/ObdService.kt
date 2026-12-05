package io.github.beaverdamdemo.dieselobd.service

import io.github.beaverdamdemo.dieselobd.R
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.github.beaverdamdemo.dieselobd.ConnState
import io.github.beaverdamdemo.dieselobd.MainActivity
import io.github.beaverdamdemo.dieselobd.ObdManager
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Foreground service: keeps the app alive while connected so polling and recording continue
 * with the screen off or another app in front. All real work happens in [ObdManager].
 */
class ObdService : LifecycleService() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent?.action == ACTION_DISCONNECT) {
            ObdManager.disconnect()
            return START_NOT_STICKY
        }

        createChannel()
        var types = 0
        if (granted(Manifest.permission.BLUETOOTH_CONNECT)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        try {
            startForeground(NOTIFICATION_ID, buildNotification("Connecting…"), types)
        } catch (e: Exception) {
            Log.w("ObdService", "startForeground failed", e)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!observing) {
            observing = true
            lifecycleScope.launch {
                combine(ObdManager.connection, ObdManager.recording, ObdManager.dpfRegen) { c, r, d -> Triple(c, r, d.active) }.collect { (c, r, regen) ->
                    if (c.state == ConnState.DISCONNECTED || c.state == ConnState.ERROR) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        return@collect
                    }
                    val text = buildString {
                        append(c.device).append(" – ").append(c.message)
                        if (r != null) {
                            val s = (System.currentTimeMillis() - r.startMs) / 1000
                            append(" • REC %d:%02d • %.1f km".format(s / 60, s % 60, r.distanceKm))
                        }
                        if (regen) append(" • ⚠ DPF regenerating – don't switch off")
                    }
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
                }
            }
        }
        return START_NOT_STICKY
    }

    private var observing = false

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "OBD connection", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val disconnect = PendingIntent.getService(
            this, 1, Intent(this, ObdService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Disconnect", disconnect)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "obd"
        private const val NOTIFICATION_ID = 1
        const val ACTION_DISCONNECT = "io.github.beaverdamdemo.dieselobd.DISCONNECT"
    }
}
