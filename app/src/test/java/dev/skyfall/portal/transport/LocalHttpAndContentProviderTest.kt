package dev.skyfall.portal.transport

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.triggers.TriggerEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowBinder
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

@RunWith(RobolectricTestRunner::class)
class LocalHttpAndContentProviderTest {

    private lateinit var context: Context
    private lateinit var provider: SkyfallContentProvider

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ConfigStore.initForTesting(context.getSharedPreferences("test_prefs", Context.MODE_PRIVATE))
        ConfigStore.resetToDefaults()
        ConfigStore.developerMode = true
        TriggerEngine.initForTesting(context.filesDir, context)
        provider = Robolectric.setupContentProvider(SkyfallContentProvider::class.java, "dev.skyfall.portal")
    }

    @Test
    fun `developer mode off also blocks the adb shell`() {
        ConfigStore.developerMode = false
        val uri = Uri.parse("content://dev.skyfall.portal/auth_token")
        try {
            ShadowBinder.setCallingUid(Process.SHELL_UID)
            assertTrue(runCatching { provider.query(uri, null, null, null, null) }.exceptionOrNull() is SecurityException)
            assertTrue(runCatching { provider.insert(uri, ContentValues()) }.exceptionOrNull() is SecurityException)
        } finally {
            ShadowBinder.setCallingUid(Process.myUid())
        }
    }

    @Test
    fun `provider rejects unrelated apps but accepts adb shell`() {
        val uri = Uri.parse("content://dev.skyfall.portal/auth_token")
        try {
            ShadowBinder.setCallingUid(Process.myUid() + 1)
            val query = runCatching { provider.query(uri, null, null, null, null) }
            assertTrue(query.exceptionOrNull() is SecurityException)
            val insert = runCatching { provider.insert(uri, ContentValues()) }
            assertTrue(insert.exceptionOrNull() is SecurityException)
            ShadowBinder.setCallingUid(Process.SHELL_UID)
            provider.query(uri, null, null, null, null).use {
                assertTrue(it.moveToFirst())
                assertEquals(ConfigStore.authToken, JSONObject(it.getString(0)).getString("result"))
            }
        } finally {
            ShadowBinder.setCallingUid(Process.myUid())
        }
    }

    @Test
    fun `content provider exposes ping, auth token, triggers, and sms policy`() {
        val pingCursor = provider.query(Uri.parse("content://dev.skyfall.portal/ping"), null, null, null, null)
        assertNotNull(pingCursor)
        pingCursor.use {
            assertTrue(it.moveToFirst())
            val json = JSONObject(it.getString(0))
            assertEquals("success", json.getString("status"))
            assertEquals("Skyfall", json.getJSONObject("result").getString("app"))
        }

        val tokenCursor = provider.query(Uri.parse("content://dev.skyfall.portal/auth_token"), null, null, null, null)
        tokenCursor.use {
            assertTrue(it.moveToFirst())
            val json = JSONObject(it.getString(0))
            assertEquals(ConfigStore.authToken, json.getString("result"))
        }

        // Toggle SMS gateway via ContentProvider insert
        val smsVals = ContentValues().apply { put("enabled", true) }
        val inserted = provider.insert(Uri.parse("content://dev.skyfall.portal/sms/gateway"), smsVals)
        assertNotNull(inserted)
        assertTrue(ConfigStore.smsGatewayEnabled)
    }

    @Test
    fun `local http server enforces bearer auth and serves public ping`() {
        val freePort = ServerSocket(0).use { it.localPort }
        val server = LocalHttpServer(context, freePort)
        server.start()
        try {
            // Public /ping requires no token
            val pingConn = (URL("http://127.0.0.1:$freePort/ping").openConnection() as HttpURLConnection)
            assertEquals(200, pingConn.responseCode)

            // /version without token returns 401
            val unauthConn = (URL("http://127.0.0.1:$freePort/version").openConnection() as HttpURLConnection)
            assertEquals(401, unauthConn.responseCode)

            // /version with bearer token returns 200
            val authConn = (URL("http://127.0.0.1:$freePort/version").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer ${ConfigStore.authToken}")
            }
            assertEquals(200, authConn.responseCode)
            val body = authConn.inputStream.bufferedReader().readText()
            assertEquals("success", JSONObject(body).getString("status"))

            for (invalid in listOf("null", "{\"visible\":")) {
                val invalidConn = (URL("http://127.0.0.1:$freePort/overlay_visible").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer ${ConfigStore.authToken}")
                    setRequestProperty("Content-Type", "application/json")
                    outputStream.use { it.write(invalid.toByteArray()) }
                }
                assertEquals(400, invalidConn.responseCode)
                invalidConn.disconnect()
            }
        } finally {
            server.stop()
        }
    }
}
