package dev.skyfall.portal.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.skyfall.portal.R
import dev.skyfall.portal.SkyfallApp
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.transport.ReverseUplinkService
import dev.skyfall.portal.ui.MainActivity

/**
 * Explicit foreground host allowing Skyfall local HTTP and WebSocket servers
 * to stay reachable when AccessibilityService is intentionally disabled (No-A11y Mode).
 */
class PortalDaemonService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    // The developer manifest declares this service type; Hands-Free removes this service.
    @android.annotation.SuppressLint("ForegroundServiceType")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), piFlags)
        return NotificationCompat.Builder(this, SkyfallApp.CHANNEL_SERVERS)
            .setSmallIcon(R.drawable.ic_skyfall_mark)
            .setContentTitle("Skyfall Local Servers Running")
            .setContentText("HTTP :${ConfigStore.httpPort}  •  WS :${ConfigStore.wsPort} (No-A11y Mode)")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 4101

        fun start(context: Context) {
            val intent = Intent(context, PortalDaemonService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PortalDaemonService::class.java))
        }
    }
}

class BootRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            ConfigStore.init(context)
            if (ConfigStore.reconnectAfterRestart &&
                ConfigStore.reverseEnabled &&
                ConfigStore.hasReverseCredentials()
            ) {
                ReverseUplinkService.start(context)
            }
            if (ConfigStore.noAccessibilityMode &&
                (ConfigStore.httpServerEnabled || ConfigStore.wsServerEnabled)
            ) {
                ServerLifecycleManager.syncLocalServers(context)
            }
        }
    }
}
