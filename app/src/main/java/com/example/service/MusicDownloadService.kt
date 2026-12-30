package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.AppContainer
import com.example.MainActivity
import com.example.download.formatSpeed

class MusicDownloadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = AppContainer.get(applicationContext)
        when (intent?.action) {
            ACTION_PAUSE_ALL -> {
                container.downloadOrchestrator.pauseAll()
                return START_NOT_STICKY
            }
            ACTION_RESUME_ALL -> {
                container.downloadOrchestrator.resumeAll()
                return START_NOT_STICKY
            }
            ACTION_STOP_SERVICE -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val activeCount = intent?.getIntExtra(EXTRA_ACTIVE_COUNT, 0) ?: 0
                val queuedCount = intent?.getIntExtra(EXTRA_QUEUED_COUNT, 0) ?: 0
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Downloading audio..."
                val progress = intent?.getIntExtra(EXTRA_PROGRESS, 0) ?: 0
                val speedBytes = intent?.getLongExtra(EXTRA_SPEED_BYTES, 0L) ?: 0L
                val isWaiting = intent?.getBooleanExtra(EXTRA_IS_WAITING, false) ?: false

                createNotificationChannel()
                val notification = buildNotification(
                    title = title,
                    activeCount = activeCount,
                    queuedCount = queuedCount,
                    progress = progress,
                    speedBytes = speedBytes,
                    isWaiting = isWaiting
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(
        title: String,
        activeCount: Int,
        queuedCount: Int,
        progress: Int,
        speedBytes: Long,
        isWaiting: Boolean
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_DOWNLOADS_TAB, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseAllIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, MusicDownloadService::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val resumeAllIntent = PendingIntent.getService(
            this,
            12,
            Intent(this, MusicDownloadService::class.java).setAction(ACTION_RESUME_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val totalPending = (activeCount + queuedCount).coerceAtLeast(1)
        val contentTitle = if (isWaiting) {
            "Waiting for connection ($totalPending)"
        } else if (totalPending > 1) {
            "Downloading $totalPending songs • ${formatSpeed(speedBytes)}"
        } else {
            "$title • ${formatSpeed(speedBytes)}"
        }

        val contentText = if (isWaiting) {
            "Progress saved — will resume automatically"
        } else {
            "$progress% complete • $title"
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(contentTitle)
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(!isWaiting)
            .setProgress(100, progress.coerceIn(0, 100), !isWaiting && progress == 0)

        if (isWaiting) {
            builder.addAction(android.R.drawable.ic_media_play, "Resume", resumeAllIntent)
        } else {
            builder.addAction(android.R.drawable.ic_media_pause, "Pause All", pauseAllIntent)
        }

        return builder.build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ASD MUSIC Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Background download progress and resume controls"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "asd_music_downloads"
        const val NOTIFICATION_ID = 4901
        const val ACTION_UPDATE = "com.example.action.DOWNLOAD_UPDATE"
        const val ACTION_PAUSE_ALL = "com.example.action.DOWNLOAD_PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.example.action.DOWNLOAD_RESUME_ALL"
        const val ACTION_STOP_SERVICE = "com.example.action.DOWNLOAD_STOP_SERVICE"
        const val EXTRA_TITLE = "extra_dl_title"
        const val EXTRA_ACTIVE_COUNT = "extra_dl_active"
        const val EXTRA_QUEUED_COUNT = "extra_dl_queued"
        const val EXTRA_PROGRESS = "extra_dl_progress"
        const val EXTRA_SPEED_BYTES = "extra_dl_speed"
        const val EXTRA_IS_WAITING = "extra_dl_waiting"
        const val EXTRA_OPEN_DOWNLOADS_TAB = "extra_open_downloads_tab"
    }
}
