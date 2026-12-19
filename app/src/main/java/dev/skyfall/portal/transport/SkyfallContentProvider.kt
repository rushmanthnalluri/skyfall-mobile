package dev.skyfall.portal.transport

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Process
import android.util.Base64
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.JsonPayloadBuilder
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.service.ServerLifecycleManager
import dev.skyfall.portal.sms.SmsBridge
import dev.skyfall.portal.streaming.KeepAwakeManager
import dev.skyfall.portal.triggers.TriggerEngine
import dev.skyfall.portal.triggers.TriggerRule
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/**
 * ADB ContentProvider bridge allowing headless inspection, configuration, trigger management,
 * keyboard input, and SMS calls via `adb shell content query/insert --uri content://dev.skyfall.portal/...`.
 */
class SkyfallContentProvider : ContentProvider() {

    // Export is necessary for adb shell, but other apps must not read the portal token.
    private fun enforceLocalCaller() {
        if (!ConfigStore.developerMode) throw SecurityException("Enable Developer Mode in Skyfall first")
        val uid = Binder.getCallingUid()
        if (uid != Process.myUid() && uid != Process.SHELL_UID && uid != 0) {
            throw SecurityException("Only Skyfall and the device shell can use this provider")
        }
    }

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        ConfigStore.init(ctx)
        TriggerEngine.init(ctx)
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        enforceLocalCaller()
        val ctx = context ?: return jsonErrorCursor("Context unavailable")
        val path = uri.path?.trimStart('/').orEmpty()

        return try {
            val result: Any? = when {
                path == "auth_token" -> ConfigStore.authToken
                path == "screen_keep_awake_status" -> KeepAwakeManager.status()
                path == "stream_session_limit" -> JSONObject()
                    .put("limit", ConfigStore.streamSessionLimit)
                    .put("min", ConfigStore.MIN_STREAM_LIMIT)
                    .put("max", ConfigStore.MAX_STREAM_LIMIT)
                path == "cloud/reconnect_after_restart" -> JSONObject()
                    .put("enabled", ConfigStore.reconnectAfterRestart)
                    .put("credentialsPresent", ConfigStore.hasReverseCredentials())
                path == "device_audio" -> JSONObject()
                    .put("enabled", ConfigStore.deviceAudioEnabled)
                    .put("supported", android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q)
                path == "sms/status" -> {
                    val msgId = uri.getQueryParameter("message_id")
                        ?: throw IllegalArgumentException("message_id query parameter is required")
                    SmsBridge.status(msgId)
                }
                path == "sms/messages" -> SmsBridge.listMessages(
                    context = ctx,
                    box = uri.getQueryParameter("box") ?: "inbox",
                    limit = uri.getQueryParameter("limit")?.toIntOrNull() ?: 25,
                    sinceMs = uri.getQueryParameter("since")?.toLongOrNull(),
                    phoneNumber = uri.getQueryParameter("phone_number"),
                )
                path.startsWith("sms/messages/") -> {
                    val smsId = path.removePrefix("sms/messages/")
                    SmsBridge.getMessage(ctx, smsId)
                }
                path == "triggers/rules" -> {
                    val out = ActionExecutor.execute(ctx, "triggers/rules/list", JSONObject(), TransportKind.CONTENT_PROVIDER)
                    (out as ActionOutcome.JsonResult).value
                }
                path.startsWith("triggers/rules/") -> {
                    val ruleId = path.removePrefix("triggers/rules/")
                    val out = ActionExecutor.execute(
                        ctx,
                        "triggers/rules/get",
                        JSONObject().put("ruleId", ruleId),
                        TransportKind.CONTENT_PROVIDER,
                    )
                    (out as ActionOutcome.JsonResult).value
                }
                path == "triggers/runs" -> {
                    val limit = uri.getQueryParameter("limit")?.toIntOrNull() ?: 50
                    val out = ActionExecutor.execute(
                        ctx,
                        "triggers/runs/list",
                        JSONObject().put("limit", limit),
                        TransportKind.CONTENT_PROVIDER,
                    )
                    (out as ActionOutcome.JsonResult).value
                }
                else -> {
                    val params = JSONObject()
                    for (name in uri.queryParameterNames) {
                        val v = uri.getQueryParameter(name) ?: continue
                        params.put(name, parseScalar(v))
                    }
                    when (val out = ActionExecutor.execute(ctx, path, params, TransportKind.CONTENT_PROVIDER)) {
                        is ActionOutcome.JsonResult -> out.value
                        is ActionOutcome.BinaryResult -> Base64.encodeToString(out.bytes, Base64.NO_WRAP)
                    }
                }
            }
            jsonSuccessCursor(result)
        } catch (e: Exception) {
            jsonErrorCursor(e.message ?: "Query error")
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        enforceLocalCaller()
        val ctx = context ?: return null
        val path = uri.path?.trimStart('/').orEmpty()
        val vals = values ?: ContentValues()

        val ok = runCatching {
            when (path) {
                "toggle_socket_server" -> {
                    val enabled = vals.getAsBoolean("enabled") ?: true
                    vals.getAsInteger("port")?.let { ConfigStore.httpPort = it }
                    ConfigStore.httpServerEnabled = enabled
                    ServerLifecycleManager.syncLocalServers(ctx)
                }
                "toggle_websocket_server" -> {
                    val enabled = vals.getAsBoolean("enabled") ?: true
                    vals.getAsInteger("port")?.let { ConfigStore.wsPort = it }
                    ConfigStore.wsServerEnabled = enabled
                    ServerLifecycleManager.syncLocalServers(ctx)
                }
                "set_no_a11y_mode" -> {
                    val enabled = vals.getAsBoolean("enabled") ?: false
                    ConfigStore.noAccessibilityMode = enabled
                    ServerLifecycleManager.syncLocalServers(ctx)
                }
                "toggle_screen_keep_awake" -> {
                    val enabled = vals.getAsBoolean("enabled") ?: false
                    KeepAwakeManager.setEnabled(ctx, enabled)
                }
                "stream_session_limit" -> {
                    val limit = vals.getAsInteger("limit") ?: ConfigStore.DEFAULT_STREAM_LIMIT
                    ConfigStore.streamSessionLimit = limit
                }
                "configure_reverse_connection" -> {
                    vals.getAsString("url_base64")?.let {
                        ConfigStore.reverseUrl = decodeBase64(it)
                    }
                    vals.getAsString("token_base64")?.let {
                        ConfigStore.reverseToken = decodeBase64(it)
                    }
                    vals.getAsString("service_key_base64")?.let {
                        ConfigStore.reverseServiceKey = decodeBase64(it)
                    }
                    if (vals.containsKey("enabled")) {
                        val enabled = vals.getAsBoolean("enabled") ?: false
                        ConfigStore.reverseEnabled = enabled
                        if (enabled) ReverseUplinkService.start(ctx) else ReverseUplinkService.stop(ctx)
                    }
                }
                "toggle_production_mode" -> {
                    ConfigStore.productionMode = vals.getAsBoolean("enabled") ?: false
                }
                "cloud/reconnect_after_restart" -> {
                    val enabled = vals.getAsBoolean("enabled") ?: false
                    if (enabled && !ConfigStore.hasReverseCredentials()) {
                        throw IllegalStateException("Saved reverse credentials required")
                    }
                    ConfigStore.reconnectAfterRestart = enabled
                }
                "sms/gateway" -> {
                    ConfigStore.smsGatewayEnabled = vals.getAsBoolean("enabled") ?: false
                }
                "device_audio" -> {
                    ConfigStore.deviceAudioEnabled = vals.getAsBoolean("enabled") ?: true
                }
                "sms/send" -> {
                    val phone = vals.getAsString("phone_number")
                        ?: throw IllegalArgumentException("phone_number required")
                    val msg = vals.getAsString("message_base64")?.let { decodeBase64(it) }
                        ?: vals.getAsString("message")
                        ?: throw IllegalArgumentException("message or message_base64 required")
                    SmsBridge.send(
                        context = ctx,
                        phoneNumber = phone,
                        message = msg,
                        deliveryReport = vals.getAsBoolean("delivery_report") ?: false,
                    )
                }
                "triggers/rules/save" -> {
                    val rawJson = vals.getAsString("rule_json_base64")?.let { decodeBase64(it) }
                        ?: vals.getAsString("rule_json")
                        ?: throw IllegalArgumentException("rule_json or rule_json_base64 required")
                    TriggerEngine.saveRule(TriggerRule.fromJson(JSONObject(rawJson)))
                }
                "triggers/rules/delete" -> {
                    TriggerEngine.deleteRule(vals.getAsString("rule_id") ?: "")
                }
                "triggers/rules/set_enabled" -> {
                    TriggerEngine.setEnabled(
                        vals.getAsString("rule_id") ?: "",
                        vals.getAsBoolean("enabled") ?: true,
                    )
                }
                "triggers/rules/test" -> {
                    TriggerEngine.testRule(vals.getAsString("rule_id") ?: "")
                }
                "triggers/runs/delete" -> {
                    TriggerEngine.deleteRun(vals.getAsString("run_id") ?: "")
                }
                "triggers/runs/clear" -> {
                    TriggerEngine.clearRuns()
                }
                else -> {
                    val params = JSONObject()
                    for (key in vals.keySet()) {
                        params.put(key, vals.get(key))
                    }
                    ActionExecutor.execute(ctx, path, params, TransportKind.CONTENT_PROVIDER)
                }
            }
            Unit
        }.isSuccess

        return if (ok) uri else null
    }

    override fun getType(uri: Uri): String = "application/json"
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private fun jsonSuccessCursor(result: Any?): Cursor {
        return MatrixCursor(arrayOf("result")).apply {
            addRow(arrayOf(JsonPayloadBuilder.success(result).toString()))
        }
    }

    private fun jsonErrorCursor(message: String): Cursor {
        return MatrixCursor(arrayOf("result")).apply {
            addRow(arrayOf(JsonPayloadBuilder.error(message).toString()))
        }
    }

    private fun decodeBase64(b64: String): String {
        return String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8)
    }

    private fun parseScalar(raw: String): Any {
        return when {
            raw.equals("true", true) -> true
            raw.equals("false", true) -> false
            raw.toIntOrNull() != null -> raw.toInt()
            else -> raw
        }
    }
}
