package com.qalvinahmad.mobileserver.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.qalvinahmad.mobileserver.MobileServerApp
import com.qalvinahmad.mobileserver.MainActivity
import com.qalvinahmad.mobileserver.R
import com.qalvinahmad.mobileserver.core.ServerController
import com.qalvinahmad.mobileserver.core.ServerState
import com.qalvinahmad.mobileserver.core.SvcStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the proot processes and the tunnel alive while the screen is off. */
class ServerService : Service() {

    companion object {
        private const val CHANNEL = "server"
        private const val NOTIFICATION_ID = 42
        private const val REFUSED_NOTIFICATION_ID = 43

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, ServerService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ServerService::class.java))
        }

        /** The server is down and only opening the app can bring it back. */
        fun notifyRefused(ctx: Context) {
            createChannel(ctx)
            val notification = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_server)
                .setContentTitle("Server is down")
                .setContentText("Android did not allow starting it. Tap to start it again.")
                .setContentIntent(openApp(ctx))
                .setAutoCancel(true)
                .build()
            ctx.getSystemService(NotificationManager::class.java)
                .notify(REFUSED_NOTIFICATION_ID, notification)
        }

        private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
            ctx,
            0,
            Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        private fun createChannel(ctx: Context) {
            val channel = NotificationChannel(
                CHANNEL,
                ctx.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = ctx.getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private lateinit var controller: ServerController
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collector: Job? = null
    private var inForeground = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        controller = (application as MobileServerApp).controller
        createChannel(this)
        // Android 12+ can refuse this when it recreates the service in the background.
        // onStartCommand decides what to do about it.
        inForeground = try {
            startForegroundCompat(buildNotification(controller.state.value))
            true
        } catch (e: IllegalStateException) {
            false
        }
        if (!inForeground) return
        getSystemService(NotificationManager::class.java).cancel(REFUSED_NOTIFICATION_ID)

        val power = getSystemService(PowerManager::class.java)
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MobileServer:server").apply {
            setReferenceCounted(false)
            acquire()
        }
        @Suppress("DEPRECATION")
        wifiLock = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MobileServer:wifi")
            .apply {
                setReferenceCounted(false)
                acquire()
            }

        collector = scope.launch {
            controller.state.collect { state ->
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(state))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) {
            // Every startForegroundService() call has to be answered, also when already running.
            startForegroundCompat(buildNotification(controller.state.value))
        } else {
            // Android recreated the service after killing the process.
            if (inForeground) controller.resumeInterrupted(this) else controller.resumeRefused()
            if (!controller.state.value.running) {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return if (controller.settings.autoStart) START_STICKY else START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        collector?.cancel()
        scope.cancel()
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun buildNotification(state: ServerState): Notification {
        val running = state.services.count { it.status == SvcStatus.RUNNING }
        val total = state.services.size
        val text = when {
            state.services.isEmpty() -> "Server is running"
            running == 0 -> "Starting services…"
            else -> "$running of $total services running"
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_server)
            .setContentTitle("Mobile Server")
            .setContentText(text)
            .setContentIntent(openApp(this))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}
