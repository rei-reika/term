package com.example.core.service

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
import com.example.MainActivity
import com.example.R

/**
 * Keeps active SSH sessions, Port Forwarding tunnels, and SFTP background transfers alive
 * with a minimal persistent notification.
 */
class ConnectionForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return START_NOT_STICKY
        }

        val summary = intent?.getStringExtra(EXTRA_SUMMARY) ?: "Active encrypted SSH connections"
        ensureChannel()
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(summary),
                serviceType
            )
        }.onFailure {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Active SSH & Tunnels",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps TermVault SSH sessions, port forwards, and SFTP transfers running"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(summary: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TermVault Active")
            .setContentText(summary)
            .setSmallIcon(R.drawable.ic_stat_terminal)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "termvault_connections"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_STOP = "com.example.termvault.ACTION_STOP_SERVICE"
        private const val EXTRA_SUMMARY = "extra_summary"

        fun updateOrStop(context: Context, activeCount: Int, summary: String) {
            if ("robolectric".equals(Build.FINGERPRINT, ignoreCase = true)) return
            if (activeCount <= 0) {
                val stop = Intent(context, ConnectionForegroundService::class.java).apply {
                    action = ACTION_STOP
                }
                runCatching { context.stopService(stop) }
                return
            }
            val start = Intent(context, ConnectionForegroundService::class.java).apply {
                putExtra(EXTRA_SUMMARY, summary)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(start)
                } else {
                    context.startService(start)
                }
            }
        }
    }
}
