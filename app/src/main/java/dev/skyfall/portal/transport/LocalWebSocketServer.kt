package dev.skyfall.portal.transport

import android.content.Context
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.JsonPayloadBuilder
import dev.skyfall.portal.events.DeviceEvent
import dev.skyfall.portal.events.DeviceEventBus
import dev.skyfall.portal.events.DeviceEventType
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Local JSON-RPC and live event streaming WebSocket server.
 * Supports Bearer/query-token auth, ?eventFormat=rpc vs raw event frames,
 * raw PING/PONG frames, and binary frame replies for files/download.
 */
class LocalWebSocketServer(
    private val context: Context,
    port: Int,
) : WebSocketServer(InetSocketAddress("127.0.0.1", port)) {

    private val clientRpcFormat = ConcurrentHashMap<WebSocket, Boolean>()
    private val rpcExecutor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "SkyfallWsRpc").apply { isDaemon = true }
    }

    private val eventListener = DeviceEventBus.Listener { event ->
        broadcastEvent(event)
    }

    init {
        isReuseAddr = true
    }

    override fun onStart() {
        DeviceEventBus.registerListener(eventListener)
    }

    override fun stop(timeout: Int) {
        DeviceEventBus.unregisterListener(eventListener)
        rpcExecutor.shutdownNow()
        super.stop(timeout)
    }

    override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
        val descriptor = handshake.resourceDescriptor.orEmpty()
        val queryMap = parseQuery(descriptor)
        val tokenFromQuery = queryMap["token"].orEmpty()
        val authHeader = handshake.getFieldValue("Authorization").orEmpty()
        val tokenFromHeader = if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
            authHeader.substring("Bearer ".length).trim()
        } else {
            ""
        }
        val token = tokenFromQuery.ifBlank { tokenFromHeader }
        if (token.isBlank() || token != ConfigStore.authToken) {
            conn.close(1008, "Unauthorized")
            return
        }
        val useRpcEvents = queryMap["eventFormat"].equals("rpc", ignoreCase = true)
        clientRpcFormat[conn] = useRpcEvents
    }

    override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
        clientRpcFormat.remove(conn)
    }

    override fun onMessage(conn: WebSocket, message: String) {
        if (!clientRpcFormat.containsKey(conn)) return
        val trimmed = message.trim()
        if (trimmed.isEmpty()) return

        rpcExecutor.execute {
            val json = runCatching { JSONObject(trimmed) }.getOrNull()
            if (json == null) {
                conn.send(JsonPayloadBuilder.rpcError(null, "Malformed JSON payload").toString())
                return@execute
            }

            if (!json.has("method") && json.optString("type").equals("PING", ignoreCase = true)) {
                val pong = DeviceEvent(DeviceEventType.PONG, System.currentTimeMillis(), JSONObject().put("reply", "pong"))
                val out = JSONObject()
                    .put("type", "PONG")
                    .put("timestamp", pong.timestamp)
                    .put("payload", "pong")
                conn.send(out.toString())
                return@execute
            }

            val id = if (json.has("id") && !json.isNull("id")) json.get("id") else null
            val method = json.optString("method")
            if (method.isBlank()) {
                conn.send(JsonPayloadBuilder.rpcError(id, "Missing RPC method").toString())
                return@execute
            }
            val params = json.optJSONObject("params") ?: JSONObject()

            try {
                when (val outcome = ActionExecutor.execute(context, method, params, TransportKind.LOCAL_WS)) {
                    is ActionOutcome.JsonResult -> {
                        conn.send(JsonPayloadBuilder.rpcSuccess(id, outcome.value).toString())
                    }
                    is ActionOutcome.BinaryResult -> {
                        val reqIdStr = (id?.toString() ?: "").padEnd(36, ' ').take(36)
                        val idBytes = reqIdStr.toByteArray(StandardCharsets.UTF_8)
                        val frame = ByteBuffer.allocate(idBytes.size + outcome.bytes.size).apply {
                            put(idBytes)
                            put(outcome.bytes)
                            flip()
                        }
                        conn.send(frame)
                    }
                }
            } catch (e: Exception) {
                conn.send(JsonPayloadBuilder.rpcError(id, e.message ?: "Execution failed").toString())
            }
        }
    }

    override fun onError(conn: WebSocket?, ex: Exception?) = Unit

    private fun broadcastEvent(event: DeviceEvent) {
        val rawStr by lazy { event.toRawJson().toString() }
        val rpcStr by lazy { event.toRpcEnvelope().toString() }
        for ((conn, useRpc) in clientRpcFormat) {
            if (!conn.isOpen) continue
            runCatching {
                conn.send(if (useRpc) rpcStr else rawStr)
            }
        }
    }

    private fun parseQuery(resourceDescriptor: String): Map<String, String> {
        val idx = resourceDescriptor.indexOf('?')
        if (idx < 0 || idx == resourceDescriptor.length - 1) return emptyMap()
        val query = resourceDescriptor.substring(idx + 1)
        val map = mutableMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isBlank()) continue
            val eq = pair.indexOf('=')
            val k = URLDecoder.decode(if (eq >= 0) pair.substring(0, eq) else pair, "UTF-8")
            val v = if (eq >= 0) URLDecoder.decode(pair.substring(eq + 1), "UTF-8") else ""
            map[k] = v
        }
        return map
    }
}
