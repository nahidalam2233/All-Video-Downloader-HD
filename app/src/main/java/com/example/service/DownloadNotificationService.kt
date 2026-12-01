package com.example.service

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
import androidx.core.app.ServiceCompat
import com.example.AvdApplication
import com.example.MainActivity
import com.example.R

class DownloadNotificationService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                releaseLocks()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_ALL -> {
                (application as? AvdApplication)?.downloadRepository?.pauseAll()
                releaseLocks()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                acquireLocks()
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: getString(R.string.topbar_title)
                val statusText = intent?.getStringExtra(EXTRA_STATUS) ?: "Downloading in background…"
                val progress = intent?.getIntExtra(EXTRA_PROGRESS, -1) ?: -1
                val notification = buildNotification(title, statusText, progress)

                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                }
                runCatching {
                    ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
                }.onFailure {
                    releaseLocks()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }

    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AllVideoHD::DownloadWakeLock")
                .apply {
                    setReferenceCounted(false)
                    acquire(4 * 60 * 60 * 1000L)
                }
        }
        if (wifiLock?.isHeld != true) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(lockMode, "AllVideoHD::DownloadWifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
    }

    private fun buildNotification(title: String, statusText: String, progress: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseAllIntent = Intent(this, DownloadNotificationService::class.java).apply {
            action = ACTION_PAUSE_ALL
        }
        val pauseAllPending = PendingIntent.getService(
            this,
            1,
            pauseAllIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(statusText)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(android.R.drawable.ic_media_pause, "Pause All", pauseAllPending)

        if (progress in 0..100) {
            builder.setProgress(100, progress, false)
        } else {
            builder.setProgress(100, 0, true)
        }
        return builder.build()
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val activeChannel = NotificationChannel(
                    CHANNEL_ID,
                    "Active Downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows real-time progress while downloads continue in the background"
                }
                nm.createNotificationChannel(activeChannel)
            }
            if (nm.getNotificationChannel(COMPLETE_CHANNEL_ID) == null) {
                val completeChannel = NotificationChannel(
                    COMPLETE_CHANNEL_ID,
                    "Completed Downloads",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifies when background video downloads complete"
                }
                nm.createNotificationChannel(completeChannel)
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "downloads_channel"
        private const val COMPLETE_CHANNEL_ID = "downloads_complete_channel"
        private const val NOTIFICATION_ID = 4041
        private const val ACTION_UPDATE = "com.example.action.UPDATE_DOWNLOAD"
        private const val ACTION_STOP = "com.example.action.STOP_DOWNLOAD"
        private const val ACTION_PAUSE_ALL = "com.example.action.PAUSE_ALL"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_STATUS = "extra_status"
        private const val EXTRA_PROGRESS = "extra_progress"

        fun updateProgress(context: Context, title: String, statusText: String, progressPercent: Int) {
            val intent = Intent(context, DownloadNotificationService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_STATUS, statusText)
                putExtra(EXTRA_PROGRESS, progressPercent)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun notifyCompleted(context: Context, title: String, sizeText: String) {
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    nm.getNotificationChannel(COMPLETE_CHANNEL_ID) == null
                ) {
                    val ch = NotificationChannel(
                        COMPLETE_CHANNEL_ID,
                        "Completed Downloads",
                        NotificationManager.IMPORTANCE_DEFAULT
                    )
                    nm.createNotificationChannel(ch)
                }
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val pending = PendingIntent.getActivity(
                    context,
                    2,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notif = NotificationCompat.Builder(context, COMPLETE_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Download Complete")
                    .setContentText("$title • $sizeText")
                    .setContentIntent(pending)
                    .setAutoCancel(true)
                    .build()
                nm.notify((System.currentTimeMillis() % 100000).toInt() + 5000, notif)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, DownloadNotificationService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
