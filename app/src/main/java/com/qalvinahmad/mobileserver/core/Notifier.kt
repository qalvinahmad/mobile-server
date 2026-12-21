package com.qalvinahmad.mobileserver.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.qalvinahmad.mobileserver.MainActivity
import com.qalvinahmad.mobileserver.R

/** Notifications on the phone itself, for things worth knowing without Telegram. */
class Notifier(private val ctx: Context) {

    private val manager = ctx.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannel(
            NotificationChannel(UPDATES, "Updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "A new version of Mobile Server is available"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(TRAFFIC, "Traffic limits", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "The server used more traffic than a limit you set"
            },
        )
    }

    fun update(version: String) = post(UPDATES, UPDATE_ID, "Mobile Server $version is available", "Open Settings to download and install it.")

    fun trafficLimit(window: TrafficWindow, text: String) =
        post(TRAFFIC, TRAFFIC_ID + window.ordinal, "Traffic limit ${window.label} reached", text)

    fun clearTrafficLimit(window: TrafficWindow) = manager.cancel(TRAFFIC_ID + window.ordinal)

    private fun post(channel: String, id: Int, title: String, text: String) {
        val open = PendingIntent.getActivity(
            ctx,
            id,
            Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_server)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        // Without the notification permission this does nothing, which is fine.
        runCatching { manager.notify(id, notification) }
    }

    private companion object {
        const val UPDATES = "updates"
        const val TRAFFIC = "traffic"
        const val UPDATE_ID = 50
        const val TRAFFIC_ID = 60
    }
}
