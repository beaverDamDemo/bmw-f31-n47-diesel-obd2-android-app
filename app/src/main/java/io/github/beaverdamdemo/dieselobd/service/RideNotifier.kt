package io.github.beaverdamdemo.dieselobd.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.beaverdamdemo.dieselobd.FinishedRide
import io.github.beaverdamdemo.dieselobd.MainActivity
import io.github.beaverdamdemo.dieselobd.ui.formatDuration

/**
 * "Ride saved" notification, shown when a ride ends while the app is in the background
 * (e.g. automatic stop with the phone in a holder, screen off). Tapping it opens the app,
 * which then offers "Save to…" for that ride.
 */
object RideNotifier {
    private const val CHANNEL_ID = "rides"
    private const val NOTIFICATION_ID = 2
    const val EXTRA_RIDE_ID = "io.github.beaverdamdemo.dieselobd.RIDE_ID"

    fun rideSaved(context: Context, ride: FinishedRide) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Saved rides", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(
            context, 2,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_RIDE_ID, ride.rideId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = "%s • %.1f km • %d gear changes – tap to save a copy (e.g. Google Drive)".format(
            formatDuration(ride.durationMs), ride.distanceKm, ride.gearShifts,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Ride saved")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }
}
