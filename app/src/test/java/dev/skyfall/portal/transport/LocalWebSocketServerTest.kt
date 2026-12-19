package dev.skyfall.portal.transport

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.events.DeviceEvent
import dev.skyfall.portal.events.DeviceEventBus
import dev.skyfall.portal.events.DeviceEventType
import dev.skyfall.portal.triggers.TriggerEngine
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class LocalWebSocketServerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ConfigStore.initForTesting(context.getSharedPreferences("ws_test_prefs", Context.MODE_PRIVATE))
        TriggerEngine.initForTesting(context.filesDir, context)
        ConfigStore.resetToDefaults()
        ConfigStore.developerMode = true
        DeviceEventBus.bypassConfigFilterForTesting = false
    }

    @Test
    fun `websocket server handles PING-PONG, JSON-RPC, and rpc event streaming`() {
        val port = ServerSocket(0).use { it.localPort }
        val server = LocalWebSocketServer(context, port)
        server.start()
        Thread.sleep(250)

        val messages = LinkedBlockingQueue<String>()
        val client = object : WebSocketClient(
            URI("ws://127.0.0.1:$port/?token=${ConfigStore.authToken}&eventFormat=rpc"),
        ) {
            override fun onOpen(handshakedata: ServerHandshake?) = Unit
            override fun onMessage(message: String) {
                messages.offer(message)
            }
            override fun onClose(code: Int, reason: String?, remote: Boolean) = Unit
            override fun onError(ex: Exception?) = Unit
        }

        try {
            assertTrue(client.connectBlocking(5, TimeUnit.SECONDS))

            // 1. Raw PING -> PONG
            client.send("""{"type":"PING","timestamp":123}""")
            val pong = JSONObject(messages.poll(3, TimeUnit.SECONDS)!!)
            assertEquals("PONG", pong.getString("type"))
            assertEquals("pong", pong.getString("payload"))

            // 2. JSON-RPC version request
            client.send("""{"id":"rpc-1","method":"version","params":{}}""")
            val rpcResp = JSONObject(messages.poll(3, TimeUnit.SECONDS)!!)
            assertEquals("rpc-1", rpcResp.getString("id"))
            assertEquals("success", rpcResp.getString("status"))

            // 3. Unsolicited device event in ?eventFormat=rpc mode
            DeviceEventBus.publishSync(
                DeviceEvent(
                    DeviceEventType.APP_ENTERED,
                    123456L,
                    JSONObject().put("package", "dev.example.target"),
                ),
            )
            val evtFrame = JSONObject(messages.poll(3, TimeUnit.SECONDS)!!)
            assertEquals("events/device", evtFrame.getString("method"))
            assertEquals("APP_ENTERED", evtFrame.getJSONObject("params").getString("type"))

            // No posted content via either wire name, but removals still arrive.
            ConfigStore.setEventEnabled(DeviceEventType.NOTIFICATION_POSTED, false)
            DeviceEventBus.publishSync(DeviceEvent(DeviceEventType.NOTIFICATION_POSTED))
            DeviceEventBus.publishSync(DeviceEvent(DeviceEventType.NOTIFICATION))
            DeviceEventBus.publishSync(DeviceEvent(DeviceEventType.NOTIFICATION_REMOVED))
            val removal = JSONObject(messages.poll(3, TimeUnit.SECONDS)!!)
            assertEquals("NOTIFICATION_REMOVED", removal.getJSONObject("params").getString("type"))

            ConfigStore.setEventEnabled(DeviceEventType.NOTIFICATION_POSTED, true)
            ConfigStore.setEventEnabled(DeviceEventType.NOTIFICATION_REMOVED, false)
            DeviceEventBus.publishSync(DeviceEvent(DeviceEventType.NOTIFICATION_REMOVED))
            DeviceEventBus.publishSync(DeviceEvent(DeviceEventType.NOTIFICATION, payload = JSONObject().put("removed",true)))
            DeviceEventBus.publishSync(DeviceEvent(DeviceEventType.NOTIFICATION_POSTED))
            val posted = JSONObject(messages.poll(3, TimeUnit.SECONDS)!!)
            assertEquals("NOTIFICATION_POSTED", posted.getJSONObject("params").getString("type"))
        } finally {
            client.close()
            server.stop(500)
            DeviceEventBus.bypassConfigFilterForTesting = false
        }
    }
}
