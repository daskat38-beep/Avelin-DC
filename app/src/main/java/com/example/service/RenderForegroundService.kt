package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class RenderForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "avelin_media_render_channel"
        private const val NOTIFICATION_ID = 4108
        const val ACTION_START_OR_UPDATE = "com.example.action.RENDER_START_OR_UPDATE"
        const val ACTION_CANCEL_RENDER = "com.example.action.RENDER_CANCEL"
        const val ACTION_STOP_SERVICE = "com.example.action.RENDER_STOP"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_PROGRESS = "extra_progress"
        const val EXTRA_MAX = "extra_max"
        const val EXTRA_DETAIL = "extra_detail"

        private val _cancelRequested = MutableStateFlow(false)
        val cancelRequested: StateFlow<Boolean> = _cancelRequested.asStateFlow()

        fun startOrUpdate(
            context: Context,
            title: String,
            detail: String,
            progress: Int,
            max: Int
        ) {
            _cancelRequested.value = false
            val intent = Intent(context, RenderForegroundService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_DETAIL, detail)
                putExtra(EXTRA_PROGRESS, progress)
                putExtra(EXTRA_MAX, max)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, RenderForegroundService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            runCatching {
                context.startService(intent)
            }
        }

        fun resetCancelFlag() {
            _cancelRequested.value = false
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_RENDER -> {
                _cancelRequested.value = true
                stopForegroundCompat()
                stopSelf()
            }
            ACTION_STOP_SERVICE -> {
                stopForegroundCompat()
                stopSelf()
            }
            else -> {
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Avelin Code Media Engine"
                val detail = intent?.getStringExtra(EXTRA_DETAIL) ?: "Rendering video frames locally…"
                val progress = intent?.getIntExtra(EXTRA_PROGRESS, 0) ?: 0
                val max = intent?.getIntExtra(EXTRA_MAX, 100) ?: 100
                val notification = buildNotification(title, detail, progress, max)
                val fgsType = if (Build.VERSION.SDK_INT >= 35) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                } else {
                    0
                }
                runCatching {
                    ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        _cancelRequested.value = true
        stopForegroundCompat()
        stopSelf()
        super.onTimeout(startId, fgsType)
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Local Video Rendering",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows progress while rendering animations and encoding MP4 locally"
                }
                mgr.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(
        title: String,
        detail: String,
        progress: Int,
        max: Int
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, RenderForegroundService::class.java).apply { action = ACTION_CANCEL_RENDER },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(max.coerceAtLeast(1), progress.coerceIn(0, max.coerceAtLeast(1)), max <= 0)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.cancel_job), cancelIntent)
            .build()
    }
}
