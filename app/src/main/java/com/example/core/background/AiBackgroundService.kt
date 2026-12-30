package com.example.core.background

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R

class AiBackgroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var calledStartForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        // Always satisfy startForegroundService() contract immediately on creation
        // so rapid stop() calls never trigger ForegroundServiceDidNotStartInTimeException.
        promoteToForeground(buildNotification(this, DEFAULT_TITLE, DEFAULT_TEXT))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val shouldStop = synchronized(stateLock) {
            intent == null || intent.action == ACTION_STOP || pendingStop
        }

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: lastTitle
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: lastText

        // Ensure startForeground() has been called on this Service instance before stopping or continuing.
        if (!calledStartForeground) {
            promoteToForeground(buildNotification(this, title, text))
        }

        if (shouldStop) {
            shutdownSelf()
            return START_NOT_STICKY
        }

        synchronized(stateLock) {
            lastTitle = title
            lastText = text
            isServiceRunning = true
            isStartPending = false
        }

        promoteToForeground(buildNotification(this, title, text))
        acquireWakeLock()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        shutdownSelf()
    }

    override fun onDestroy() {
        releaseWakeLock()
        synchronized(stateLock) {
            isServiceRunning = false
            isStartPending = false
            pendingStop = false
        }
        calledStartForeground = false
        super.onDestroy()
    }

    private fun promoteToForeground(notification: Notification) {
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrDefault(false)
        if (started) {
            calledStartForeground = true
        }
    }

    private fun shutdownSelf() {
        releaseWakeLock()
        synchronized(stateLock) {
            isServiceRunning = false
            isStartPending = false
            pendingStop = false
        }
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        runCatching {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DroidForge::AiCodingWakeLock").apply {
                setReferenceCounted(false)
                acquire(20 * 60 * 1000L) // Safety 20-minute cap
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    companion object {
        private const val CHANNEL_ID = "droidforge_ai_bg"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_STOP = "com.example.action.STOP_AI_BG"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_TEXT = "extra_text"
        private const val DEFAULT_TITLE = "DroidForge đang chạy ngầm"
        private const val DEFAULT_TEXT = "AI đang đọc và chỉnh sửa mã nguồn..."

        private val stateLock = Any()
        @Volatile private var isServiceRunning = false
        @Volatile private var isStartPending = false
        @Volatile private var pendingStop = false
        @Volatile private var lastTitle = DEFAULT_TITLE
        @Volatile private var lastText = DEFAULT_TEXT

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        "AI & Git Chạy Ngầm",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Giữ AI sửa mã nguồn và đẩy Git hoạt động khi ẩn ứng dụng hoặc tắt màn hình"
                    }
                    nm.createNotificationChannel(channel)
                }
            }
        }

        private fun buildNotification(context: Context, title: String, text: String): Notification {
            ensureChannel(context)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPending = PendingIntent.getActivity(
                context,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val stopIntent = Intent(context, AiBackgroundService::class.java).apply {
                action = ACTION_STOP
            }
            val stopPending = PendingIntent.getService(
                context,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher_round)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPending)
                .addAction(0, "Dừng chạy ngầm", stopPending)
                .build()
        }

        fun startOrUpdate(context: Context, title: String, text: String) {
            val appContext = context.applicationContext
            val alreadyRunningOrPending: Boolean
            synchronized(stateLock) {
                lastTitle = title
                lastText = text
                pendingStop = false
                if (isServiceRunning) {
                    alreadyRunningOrPending = true
                } else if (isStartPending) {
                    alreadyRunningOrPending = true
                } else {
                    isStartPending = true
                    alreadyRunningOrPending = false
                }
            }

            if (alreadyRunningOrPending) {
                // Avoid re-arming Android's startForegroundService() watchdog on rapid updates.
                runCatching {
                    val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    nm?.notify(NOTIFICATION_ID, buildNotification(appContext, title, text))
                }
                return
            }

            val intent = Intent(appContext, AiBackgroundService::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_TEXT, text)
            }
            val launched = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appContext.startForegroundService(intent)
                } else {
                    appContext.startService(intent)
                }
                true
            }.getOrDefault(false)

            if (!launched) {
                synchronized(stateLock) {
                    isStartPending = false
                    pendingStop = false
                }
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            val shouldCallStopService = synchronized(stateLock) {
                when {
                    !isServiceRunning && !isStartPending -> false
                    isStartPending && !isServiceRunning -> {
                        // Let onCreate() + onStartCommand() satisfy startForeground() first and self-stop.
                        pendingStop = true
                        false
                    }
                    else -> {
                        pendingStop = true
                        isServiceRunning = false
                        true
                    }
                }
            }
            if (!shouldCallStopService) return

            runCatching {
                appContext.stopService(Intent(appContext, AiBackgroundService::class.java))
            }
        }
    }
}
