package dev.skyfall.portal.transport

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import dev.skyfall.portal.R
import dev.skyfall.portal.SkyfallApp
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.config.EndpointNormalizer
import dev.skyfall.portal.core.JsonPayloadBuilder
import dev.skyfall.portal.events.DeviceEvent
import dev.skyfall.portal.events.DeviceEventBus
import dev.skyfall.portal.streaming.WebRtcStreamManager
import dev.skyfall.portal.ui.MainActivity
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Foreground outbound WebSocket uplink connecting the Android device to Skyfall Studio
 * or any compatible cloud orchestrator behind NAT/firewalls.
 */
class ReverseUplinkService : Service() {

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val rpcExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "SkyfallReverseRpc").apply { isDaemon = true }
    }

    private val generationCounter = AtomicLong(0)
    private val destroyed = AtomicBoolean(false)

    @Volatile
    private var activeSocket: WebSocket? = null

    @Volatile
    private var reconnectAttempt = 0

    private val eventListener = DeviceEventBus.Listener { event ->
        forwardEvent(event)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        DeviceEventBus.registerListener(eventListener)
        WebRtcStreamManager.signalingSink = object : WebRtcStreamManager.SignalingSink {
            override fun sendSignal(method: String, params: JSONObject) {
                val frame = JSONObject().put("method", method).put("params", params)
                sendUnsolicitedJson(frame.toString())
            }
        }
    }

    // The developer manifest declares this service type; Hands-Free removes this service.
    @android.annotation.SuppressLint("ForegroundServiceType")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification("Connecting to reverse uplink...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (intent?.action == ACTION_STOP) {
            stopUplink()
            stopSelf()
            return START_NOT_STICKY
        }

        if (ConfigStore.reverseEnabled) {
            connectNow()
        } else {
            stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        destroyed.set(true)
        if (instance === this) instance = null
        DeviceEventBus.unregisterListener(eventListener)
        WebRtcStreamManager.signalingSink = null
        WebRtcStreamManager.stopSharing("uplink_closed")
        mainHandler.removeCallbacksAndMessages(null)
        activeSocket?.close(1000, "Service stopped")
        activeSocket = null
        isConnected = false
        connectionStateLabel = "Disconnected"
        rpcExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun stopUplink() {
        generationCounter.incrementAndGet()
        mainHandler.removeCallbacksAndMessages(null)
        activeSocket?.close(1000, "Stopped by user")
        activeSocket = null
        isConnected = false
        connectionStateLabel = "Disconnected"
    }

    @Synchronized
    private fun connectNow() {
        if (destroyed.get() || !ConfigStore.reverseEnabled) return

        val rawUrl = ConfigStore.reverseUrl
        val expandedUrl = EndpointNormalizer.expandDeviceTemplate(rawUrl, ConfigStore.deviceId)
        if (!EndpointNormalizer.isValidWsUrl(expandedUrl)) {
            connectionStateLabel = "Invalid uplink URL"
            return
        }

        val gen = generationCounter.incrementAndGet()
        isConnected = false
        if (activeSocket != null) WebRtcStreamManager.stopSharing("uplink_closed")
        activeSocket?.close(1000, "Reconnecting")
        connectionStateLabel = "Connecting"

        val reqBuilder = Request.Builder().url(expandedUrl)
        val token = ConfigStore.reverseToken
        if (token.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $token")
        }
        reqBuilder.header("X-Device-ID", ConfigStore.deviceId)
        reqBuilder.header("X-Device-Name", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
        reqBuilder.header("X-Device-Country", Locale.getDefault().country)
        if (ConfigStore.reverseServiceKey.isNotBlank()) {
            reqBuilder.header("X-Remote-Device-Key", ConfigStore.reverseServiceKey)
        }

        activeSocket = client.newWebSocket(
            reqBuilder.build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (gen != generationCounter.get()) {
                        webSocket.close(1000, "Stale generation")
                        return
                    }
                    reconnectAttempt = 0
                    isConnected = true
                    connectionStateLabel = "Connected"
                    updateNotification("Connected: ${EndpointNormalizer.redactSecrets(expandedUrl)}")
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (gen != generationCounter.get()) return
                    handleIncomingMessage(webSocket, text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    handleDisconnect(gen, "Closed ($code)")
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    handleDisconnect(gen, t.message ?: "Connection failed")
                }
            },
        )
    }

    private fun handleDisconnect(gen: Long, reason: String) {
        if (gen != generationCounter.get()) return
        isConnected = false
        WebRtcStreamManager.stopSharing("uplink_closed")
        connectionStateLabel = "Reconnecting ($reason)"
        if (!destroyed.get() && ConfigStore.reverseEnabled) {
            val delay = ReverseReconnectPolicy.nextDelayMs(reconnectAttempt++)
            mainHandler.postDelayed({ connectNow() }, delay)
        }
    }

    private fun handleIncomingMessage(webSocket: WebSocket, text: String) {
        rpcExecutor.execute {
            if (!ConfigStore.reverseEnabled || webSocket !== activeSocket || !isConnected || destroyed.get()) return@execute
            val json = runCatching { JSONObject(text) }.getOrNull() ?: return@execute
            val id = if (json.has("id") && !json.isNull("id")) json.get("id") else null
            val method = json.optString("method")
            if (method.isBlank()) return@execute
            val params = json.optJSONObject("params") ?: JSONObject()

            try {
                val outcome = ActionExecutor.execute(this, method, params, TransportKind.REVERSE_WS)
                val value = when (outcome) {
                    is ActionOutcome.JsonResult -> outcome.value
                    is ActionOutcome.BinaryResult -> android.util.Base64.encodeToString(
                        outcome.bytes,
                        android.util.Base64.NO_WRAP,
                    )
                }
                if (id != null) {
                    webSocket.send(JsonPayloadBuilder.rpcSuccess(id, value).toString())
                }
            } catch (e: Exception) {
                if (id != null) {
                    webSocket.send(JsonPayloadBuilder.rpcError(id, e.message ?: "Execution error").toString())
                }
            }
        }
    }

    private fun forwardEvent(event: DeviceEvent) {
        val sock = activeSocket ?: return
        if (!isConnected || !ConfigStore.reverseEnabled) return
        runCatching {
            sock.send(event.toRpcEnvelope().toString())
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), piFlags)
        return NotificationCompat.Builder(this, SkyfallApp.CHANNEL_REVERSE)
            .setSmallIcon(R.drawable.ic_skyfall_mark)
            .setContentTitle("Skyfall Reverse Uplink")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 4103
        const val ACTION_START = "dev.skyfall.portal.REVERSE_START"
        const val ACTION_STOP = "dev.skyfall.portal.REVERSE_STOP"

        @Volatile
        private var instance: ReverseUplinkService? = null

        @Volatile
        var isConnected: Boolean = false
            private set

        @Volatile
        var connectionStateLabel: String = "Disconnected"
            private set

        fun start(context: Context) {
            val intent = Intent(context, ReverseUplinkService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ReverseUplinkService::class.java))
        }

        fun sendUnsolicitedJson(payload: String): Boolean {
            val sock = instance?.activeSocket ?: return false
            if (!isConnected) return false
            return sock.send(payload)
        }
    }
}
