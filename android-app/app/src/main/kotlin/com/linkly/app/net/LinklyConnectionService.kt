package com.linkly.app.net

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
import androidx.core.content.ContextCompat
import com.linkly.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class LinklyConnectionService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var collectorJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = LinklyTransportManager.getInstance(applicationContext)

        if (intent?.action == ACTION_DISCONNECT) {
            manager.disconnectByUser()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val initialNotif = buildNotification(manager.state.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, initialNotif)
        }

        if (collectorJob == null) {
            collectorJob = serviceScope.launch {
                val nm = getSystemService(NotificationManager::class.java)
                manager.state.collectLatest { state ->
                    if (state.phase == ConnectionPhase.DISCONNECTED && manager.isUserDisconnected()) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        nm?.notify(NOTIFICATION_ID, buildNotification(state))
                    }
                }
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        collectorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Linkly PC Connection",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps your Android device paired to your Windows PC without idle drops."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(state: TransportUiState): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val disconnectIntent = Intent(this, LinklyConnectionService::class.java).apply {
            action = ACTION_DISCONNECT
        }
        val disconnectPending = PendingIntent.getService(
            this,
            101,
            disconnectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val modeTag = when (state.mode) {
            TransportMode.USB_TCP -> "USB"
            TransportMode.WIFI_UDP -> "Wi-Fi"
            TransportMode.REMOTE_WSS -> "Remote"
        }

        val title = when (state.phase) {
            ConnectionPhase.CONNECTED -> {
                val target = state.targetName.ifBlank { "Windows PC" }
                "Connected · $modeTag ($target)"
            }
            ConnectionPhase.RECONNECTING -> "Reconnecting..."
            ConnectionPhase.CONNECTING -> "Connecting to PC..."
            ConnectionPhase.DISCONNECTED -> "Disconnected"
        }

        val text = when (state.phase) {
            ConnectionPhase.CONNECTED ->
                "RTT %.1fms · Heartbeat active (3s)".format(state.latency.rttMs)
            ConnectionPhase.RECONNECTING -> state.statusLabel
            else -> state.statusLabel
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Disconnect",
                disconnectPending
            )
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "linkly_connection_channel"
        private const val NOTIFICATION_ID = 4820
        const val ACTION_DISCONNECT = "com.linkly.app.action.DISCONNECT"

        fun startOrUpdate(context: Context) {
            val intent = Intent(context, LinklyConnectionService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, LinklyConnectionService::class.java)
            runCatching {
                context.applicationContext.stopService(intent)
            }
        }
    }
}
