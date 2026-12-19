package dev.skyfall.portal.transport

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import dev.skyfall.portal.BuildConfig
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.deeplinks.DeepLinkInspector
import dev.skyfall.portal.files.DeviceFileBridge
import dev.skyfall.portal.input.SkyfallImeService
import dev.skyfall.portal.installer.ApkInstallManager
import dev.skyfall.portal.location.DeviceLocationReader
import dev.skyfall.portal.service.GestureController
import dev.skyfall.portal.service.ServerLifecycleManager
import dev.skyfall.portal.sms.SmsBridge
import dev.skyfall.portal.streaming.KeepAwakeManager
import dev.skyfall.portal.streaming.ScreenshotProvider
import dev.skyfall.portal.streaming.WebRtcStreamManager
import dev.skyfall.portal.triggers.TriggerEngine
import dev.skyfall.portal.triggers.TriggerRule
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

enum class TransportKind {
    CONTENT_PROVIDER,
    LOCAL_HTTP,
    LOCAL_WS,
    REVERSE_WS,
}

sealed class ActionOutcome {
    data class JsonResult(val value: Any?) : ActionOutcome()
    data class BinaryResult(val bytes: ByteArray) : ActionOutcome()
}

/**
 * Unified command dispatcher serving local HTTP, local WebSocket, reverse WebSocket,
 * and ADB ContentProvider transports with consistent validation and headless policy gating.
 */
object ActionExecutor {

    fun execute(
        context: Context,
        methodRaw: String,
        params: JSONObject,
        transport: TransportKind,
    ): ActionOutcome {
        check(ConfigStore.developerMode) { "Developer Mode is off" }
        val method = normalizeMethod(methodRaw)
        return when (method) {
            "ping" -> ActionOutcome.JsonResult(
                JSONObject().apply {
                    put("status", "ok")
                    put("app", "Skyfall")
                    put("version", BuildConfig.VERSION_NAME)
                    put("deviceId", ConfigStore.deviceId)
                    put("accessibilityReady", StateHub.isAccessibilityReady())
                },
            )

            "version" -> ActionOutcome.JsonResult(BuildConfig.VERSION_NAME)
            "time" -> ActionOutcome.JsonResult(System.currentTimeMillis())
            "timezone/get" -> ActionOutcome.JsonResult(JSONObject().put("timezone", TimeZone.getDefault().id))

            "packages" -> ActionOutcome.JsonResult(listLaunchablePackages(context))
            "phone_state" -> ActionOutcome.JsonResult(StateHub.buildPhoneState(context).toJson())

            "a11y_tree" -> {
                val filter = params.optBoolean("filter", true)
                ActionOutcome.JsonResult(StateHub.buildTreeJson(context, full = false, filterSmall = filter))
            }
            "a11y_tree_full" -> {
                val filter = params.optBoolean("filter", true)
                ActionOutcome.JsonResult(StateHub.buildTreeJson(context, full = true, filterSmall = filter))
            }
            "state" -> {
                val filter = params.optBoolean("filter", true)
                ActionOutcome.JsonResult(StateHub.buildCombinedStateJson(context, full = false, filterSmall = filter))
            }
            "state_full" -> {
                val filter = params.optBoolean("filter", true)
                ActionOutcome.JsonResult(StateHub.buildCombinedStateJson(context, full = true, filterSmall = filter))
            }

            "screenshot" -> {
                val hideOverlay = params.optBoolean("hideOverlay", true)
                val b64 = ScreenshotProvider.captureBase64Png(context, hideOverlay)
                ActionOutcome.JsonResult(b64)
            }

            "tap", "action/tap" -> {
                val a11y = requireA11y()
                val index = if (params.has("index")) params.optInt("index", -1) else -1
                val (x, y) = if (index >= 0) {
                    val el = StateHub.getLastInteractiveElements().firstOrNull { it.index == index }
                        ?: throw IllegalArgumentException("Element index $index not found in last extracted tree")
                    el.bounds.centerX.toFloat() to el.bounds.centerY.toFloat()
                } else {
                    val px = params.optDouble("x", -1.0).toFloat()
                    val py = params.optDouble("y", -1.0).toFloat()
                    if (px < 0f || py < 0f) throw IllegalArgumentException("tap requires x/y coordinates or element index")
                    px to py
                }
                val ok = GestureController.tap(a11y, x, y)
                if (!ok) throw IllegalStateException("Tap gesture failed")
                ActionOutcome.JsonResult(JSONObject().put("tapped", true).put("x", x).put("y", y))
            }

            "swipe", "action/swipe" -> {
                val a11y = requireA11y()
                val sx = params.optDouble("startX", -1.0).toFloat()
                val sy = params.optDouble("startY", -1.0).toFloat()
                val ex = params.optDouble("endX", -1.0).toFloat()
                val ey = params.optDouble("endY", -1.0).toFloat()
                val dur = params.optLong("duration", 300L)
                if (sx < 0f || sy < 0f || ex < 0f || ey < 0f) {
                    throw IllegalArgumentException("swipe requires startX, startY, endX, endY")
                }
                val ok = GestureController.swipe(a11y, sx, sy, ex, ey, dur)
                if (!ok) throw IllegalStateException("Swipe gesture failed")
                ActionOutcome.JsonResult(JSONObject().put("swiped", true))
            }

            "global" -> {
                val a11y = requireA11y()
                val actionId = params.optInt("action", -1)
                if (actionId <= 0) throw IllegalArgumentException("global requires valid action ID")
                val ok = GestureController.globalAction(a11y, actionId)
                if (!ok) throw IllegalStateException("Global action $actionId rejected")
                ActionOutcome.JsonResult(JSONObject().put("performed", true).put("action", actionId))
            }

            "app" -> {
                val pkg = params.optString("package").ifBlank { params.optString("packageName") }
                if (pkg.isBlank()) throw IllegalArgumentException("package is required")
                val activity = params.optString("activity").takeIf { it.isNotBlank() }
                val stopFirst = params.optBoolean("stopBeforeLaunch", false)
                if (stopFirst) stopPackageBestEffort(context, pkg)
                val intent = if (activity != null) {
                    Intent().setClassName(pkg, activity)
                } else {
                    context.packageManager.getLaunchIntentForPackage(pkg)
                        ?: throw IllegalArgumentException("No launch intent found for package: $pkg")
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                ActionOutcome.JsonResult(JSONObject().put("launched", pkg))
            }

            "app/stop" -> {
                val pkg = params.optString("package").ifBlank { params.optString("packageName") }
                if (pkg.isBlank()) throw IllegalArgumentException("package is required")
                stopPackageBestEffort(context, pkg)
                ActionOutcome.JsonResult(JSONObject().put("stopped", pkg))
            }

            "app/deep-link" -> {
                requireA11y()
                val deepLink = params.optString("deepLink")
                if (deepLink.isBlank()) throw IllegalArgumentException("deepLink is required")
                val uri = Uri.parse(deepLink)
                if (!uri.isAbsolute || uri.scheme.isNullOrBlank()) {
                    throw IllegalArgumentException("deepLink must be an absolute URI")
                }
                if (uri.scheme.equals("file", true) && !(uri.path ?: "").startsWith("/system/")) {
                    throw SecurityException("Refusing exposed file:// URI outside /system/")
                }
                val action = params.optString("action").ifBlank { Intent.ACTION_VIEW }
                val pkg = params.optString("package").ifBlank { params.optString("packageName") }
                val intent = Intent(action, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    addCategory(Intent.CATEGORY_DEFAULT)
                    if (pkg.isNotBlank()) setPackage(pkg)
                }
                context.startActivity(intent)
                ActionOutcome.JsonResult(JSONObject().put("opened", true))
            }

            "app/deep-links" -> {
                val pkg = params.optString("package").ifBlank { params.optString("packageName") }
                if (pkg.isBlank()) throw IllegalArgumentException("package is required")
                ActionOutcome.JsonResult(DeepLinkInspector.discoverManifestLinks(context, pkg))
            }

            "app/deep-link/resolve" -> {
                val pkg = params.optString("package").ifBlank { params.optString("packageName") }
                val deepLink = params.optString("deepLink")
                val action = params.optString("action").ifBlank { Intent.ACTION_VIEW }
                if (pkg.isBlank() || deepLink.isBlank()) {
                    throw IllegalArgumentException("package and deepLink are required")
                }
                ActionOutcome.JsonResult(DeepLinkInspector.resolveCandidateUri(context, pkg, deepLink, action))
            }

            "keyboard/input" -> {
                val ime = SkyfallImeService.activeInstance
                    ?: throw IllegalStateException("Skyfall Keyboard IME is not selected or active")
                val clear = params.optBoolean("clear", true)
                val b64 = params.optString("base64_text")
                val plain = params.optString("text")
                val ok = when {
                    b64.isNotEmpty() -> ime.inputBase64Text(b64, clear)
                    plain.isNotEmpty() -> ime.inputPlainText(plain, clear)
                    else -> throw IllegalArgumentException("keyboard/input requires base64_text or text")
                }
                if (!ok) throw IllegalStateException("No editable input connection available")
                ActionOutcome.JsonResult(JSONObject().put("typed", true))
            }

            "keyboard/clear" -> {
                val ime = SkyfallImeService.activeInstance
                    ?: throw IllegalStateException("Skyfall Keyboard IME is not selected or active")
                val ok = ime.clearFocusedInput()
                if (!ok) throw IllegalStateException("Failed to clear input connection")
                ActionOutcome.JsonResult(JSONObject().put("cleared", true))
            }

            "keyboard/key" -> {
                val ime = SkyfallImeService.activeInstance
                    ?: throw IllegalStateException("Skyfall Keyboard IME is not selected or active")
                val keyCode = params.optInt("key_code", -1)
                if (keyCode <= 0) throw IllegalArgumentException("keyboard/key requires valid key_code")
                val ok = ime.sendKey(keyCode)
                if (!ok) throw IllegalStateException("Failed to dispatch key_code $keyCode")
                ActionOutcome.JsonResult(JSONObject().put("sentKey", keyCode))
            }

            "clipboard/get" -> {
                val ime = SkyfallImeService.activeInstance
                val text = if (ime != null) {
                    ime.readClipboardText() ?: ""
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                        ?: throw IllegalStateException("Skyfall Keyboard must be active to read clipboard reliably")
                }
                ActionOutcome.JsonResult(text)
            }

            "clipboard/set" -> {
                val text = when {
                    params.has("text_base64") -> String(
                        android.util.Base64.decode(params.getString("text_base64"), android.util.Base64.DEFAULT),
                    )
                    params.has("text") -> params.getString("text")
                    else -> throw IllegalArgumentException("clipboard/set requires text or text_base64")
                }
                val ime = SkyfallImeService.activeInstance
                if (ime != null) {
                    ime.writeClipboardText(text)
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        ?: throw IllegalStateException("ClipboardManager unavailable")
                    cm.setPrimaryClip(ClipData.newPlainText("Skyfall", text))
                }
                ActionOutcome.JsonResult(JSONObject().put("copied", true))
            }

            "overlay_offset" -> {
                val offset = params.optInt("offset", 0)
                ConfigStore.overlayOffsetPx = offset
                StateHub.refreshOverlay(context)
                ActionOutcome.JsonResult(JSONObject().put("offset", ConfigStore.overlayOffsetPx))
            }

            "overlay_visible" -> {
                val visible = params.optBoolean("visible", true)
                ConfigStore.overlayEnabled = visible
                StateHub.refreshOverlay(context)
                ActionOutcome.JsonResult(JSONObject().put("visible", ConfigStore.overlayEnabled))
            }

            "socket_port" -> {
                val port = params.optInt("port", ConfigStore.DEFAULT_HTTP_PORT)
                ConfigStore.httpPort = port
                ServerLifecycleManager.syncLocalServers(context)
                ActionOutcome.JsonResult(JSONObject().put("port", ConfigStore.httpPort))
            }

            "screen/keepAwake/set" -> {
                if (transport != TransportKind.LOCAL_WS && transport != TransportKind.REVERSE_WS) {
                    throw IllegalStateException("screen/keepAwake/set is only available over WebSocket")
                }
                val enabled = params.optBoolean("enabled", false)
                ActionOutcome.JsonResult(KeepAwakeManager.setEnabled(context, enabled))
            }

            "screen/keepAwake/status" -> {
                if (transport != TransportKind.LOCAL_WS && transport != TransportKind.REVERSE_WS) {
                    throw IllegalStateException("screen/keepAwake/status is only available over WebSocket")
                }
                ActionOutcome.JsonResult(KeepAwakeManager.status())
            }

            "cloud/reconnectAfterRestart/set" -> {
                val enabled = params.optBoolean("enabled", false)
                if (enabled && !ConfigStore.hasReverseCredentials()) {
                    throw IllegalStateException("Enabling reconnectAfterRestart requires saved reverse credentials")
                }
                ConfigStore.reconnectAfterRestart = enabled
                ActionOutcome.JsonResult(
                    JSONObject()
                        .put("enabled", ConfigStore.reconnectAfterRestart)
                        .put("credentialsPresent", ConfigStore.hasReverseCredentials()),
                )
            }

            "cloud/reconnectAfterRestart/status" -> {
                ActionOutcome.JsonResult(
                    JSONObject()
                        .put("enabled", ConfigStore.reconnectAfterRestart)
                        .put("credentialsPresent", ConfigStore.hasReverseCredentials()),
                )
            }

            "location/get" -> {
                if (transport != TransportKind.REVERSE_WS) {
                    throw IllegalStateException("location/get is restricted to reverse connection")
                }
                ActionOutcome.JsonResult(DeviceLocationReader.readLocation(context))
            }

            "install" -> {
                if (transport != TransportKind.LOCAL_WS && transport != TransportKind.REVERSE_WS) {
                    throw IllegalStateException("install is only available over WebSocket")
                }
                val urlsArr = params.optJSONArray("urls")
                    ?: throw IllegalArgumentException("install requires urls array")
                val urls = buildList {
                    for (i in 0 until urlsArr.length()) {
                        add(urlsArr.getString(i))
                    }
                }
                ActionOutcome.JsonResult(ApkInstallManager.installFromUrls(context, urls))
            }

            "files/list" -> {
                if (!DeviceFileBridge.isSupportedOnApi()) {
                    throw IllegalStateException("files/* requires Android 11+")
                }
                ActionOutcome.JsonResult(DeviceFileBridge.list(context, params.optString("path", "")))
            }
            "files/download" -> {
                if (!DeviceFileBridge.isSupportedOnApi()) {
                    throw IllegalStateException("files/* requires Android 11+")
                }
                val bytes = DeviceFileBridge.readBytes(context, params.optString("path"))
                if (transport == TransportKind.LOCAL_WS) {
                    ActionOutcome.BinaryResult(bytes)
                } else {
                    ActionOutcome.JsonResult(
                        JSONObject()
                            .put("path", params.optString("path"))
                            .put("data", android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)),
                    )
                }
            }
            "files/upload" -> {
                if (!DeviceFileBridge.isSupportedOnApi()) {
                    throw IllegalStateException("files/* requires Android 11+")
                }
                ActionOutcome.JsonResult(
                    DeviceFileBridge.uploadBase64(context, params.getString("path"), params.getString("data")),
                )
            }
            "files/delete" -> {
                if (!DeviceFileBridge.isSupportedOnApi()) {
                    throw IllegalStateException("files/* requires Android 11+")
                }
                ActionOutcome.JsonResult(DeviceFileBridge.delete(context, params.getString("path")))
            }
            "files/fetch" -> {
                if (!DeviceFileBridge.isSupportedOnApi()) {
                    throw IllegalStateException("files/* requires Android 11+")
                }
                ActionOutcome.JsonResult(
                    DeviceFileBridge.fetchFromUrl(context, params.getString("url"), params.getString("path")),
                )
            }
            "files/push" -> {
                if (!DeviceFileBridge.isSupportedOnApi()) {
                    throw IllegalStateException("files/* requires Android 11+")
                }
                ActionOutcome.JsonResult(
                    DeviceFileBridge.pushToUrl(context, params.getString("url"), params.getString("path")),
                )
            }

            "sms/capabilities" -> ActionOutcome.JsonResult(SmsBridge.capabilities(context))
            "sms/send" -> ActionOutcome.JsonResult(
                SmsBridge.send(
                    context = context,
                    phoneNumber = params.getString("phone_number"),
                    message = params.getString("message"),
                    messageId = params.optString("message_id").takeIf { it.isNotBlank() },
                    subscriptionId = if (params.has("subscription_id")) params.optInt("subscription_id") else null,
                    simSlot = if (params.has("sim_slot")) params.optInt("sim_slot") else null,
                    deliveryReport = params.optBoolean("delivery_report", false),
                ),
            )
            "sms/status" -> ActionOutcome.JsonResult(SmsBridge.status(params.getString("message_id")))
            "sms/messages/list" -> ActionOutcome.JsonResult(
                SmsBridge.listMessages(
                    context = context,
                    box = params.optString("box", "inbox"),
                    limit = params.optInt("limit", 25),
                    sinceMs = if (params.has("since")) params.optLong("since") else null,
                    phoneNumber = params.optString("phone_number").takeIf { it.isNotBlank() },
                ),
            )
            "sms/messages/get" -> ActionOutcome.JsonResult(
                SmsBridge.getMessage(context, params.getString("sms_id")),
            )

            "triggers/catalog" -> ActionOutcome.JsonResult(TriggerEngine.catalog())
            "triggers/status" -> ActionOutcome.JsonResult(TriggerEngine.status(context))
            "triggers/rules/list" -> ActionOutcome.JsonResult(
                JSONObject().put("rules", JSONArray().apply {
                    TriggerEngine.listRules().forEach { put(it.toJson()) }
                }),
            )
            "triggers/rules/get" -> {
                val id = params.getString("ruleId")
                val rule = TriggerEngine.getRule(id)
                    ?: throw IllegalArgumentException("Trigger rule not found: $id")
                ActionOutcome.JsonResult(rule.toJson())
            }
            "triggers/rules/save" -> {
                val ruleObj = params.getJSONObject("rule")
                val saved = TriggerEngine.saveRule(TriggerRule.fromJson(ruleObj))
                ActionOutcome.JsonResult(saved.toJson())
            }
            "triggers/rules/delete" -> {
                val deleted = TriggerEngine.deleteRule(params.getString("ruleId"))
                ActionOutcome.JsonResult(JSONObject().put("deleted", deleted))
            }
            "triggers/rules/setEnabled" -> {
                val updated = TriggerEngine.setEnabled(
                    params.getString("ruleId"),
                    params.getBoolean("enabled"),
                )
                ActionOutcome.JsonResult(updated.toJson())
            }
            "triggers/rules/test" -> {
                val run = TriggerEngine.testRule(params.getString("ruleId"))
                ActionOutcome.JsonResult(run.toJson())
            }
            "triggers/runs/list" -> {
                val limit = params.optInt("limit", 50)
                ActionOutcome.JsonResult(
                    JSONObject().put("runs", JSONArray().apply {
                        TriggerEngine.listRuns(limit).forEach { put(it.toJson()) }
                    }),
                )
            }
            "triggers/runs/delete" -> {
                val deleted = TriggerEngine.deleteRun(params.getString("runId"))
                ActionOutcome.JsonResult(JSONObject().put("deleted", deleted))
            }
            "triggers/runs/clear" -> {
                TriggerEngine.clearRuns()
                ActionOutcome.JsonResult(JSONObject().put("cleared", true))
            }

            "stream/start" -> {
                if (transport != TransportKind.REVERSE_WS) {
                    throw IllegalStateException("WebRTC streaming is only available over reverse connection")
                }
                ActionOutcome.JsonResult(WebRtcStreamManager.startStream(context, params))
            }
            "stream/stop" -> {
                if (transport != TransportKind.REVERSE_WS) {
                    throw IllegalStateException("WebRTC streaming is only available over reverse connection")
                }
                val sid = params.optString("sessionId").takeIf { it.isNotBlank() }
                ActionOutcome.JsonResult(WebRtcStreamManager.stopStream(sid))
            }
            "webrtc/offer" -> {
                if (transport != TransportKind.REVERSE_WS) {
                    throw IllegalStateException("WebRTC signaling is only available over reverse connection")
                }
                ActionOutcome.JsonResult(
                    WebRtcStreamManager.handleRemoteOffer(params.getString("sessionId"), params.getString("sdp")),
                )
            }
            "webrtc/answer" -> {
                if (transport != TransportKind.REVERSE_WS) {
                    throw IllegalStateException("WebRTC signaling is only available over reverse connection")
                }
                ActionOutcome.JsonResult(
                    WebRtcStreamManager.handleRemoteAnswer(
                        params.optString("sessionId").takeIf { it.isNotBlank() },
                        params.getString("sdp"),
                    ),
                )
            }
            "webrtc/ice" -> {
                if (transport != TransportKind.REVERSE_WS) {
                    throw IllegalStateException("WebRTC signaling is only available over reverse connection")
                }
                ActionOutcome.JsonResult(
                    WebRtcStreamManager.addIceCandidate(
                        sessionId = params.optString("sessionId").takeIf { it.isNotBlank() },
                        candidate = params.getString("candidate"),
                        sdpMid = params.optString("sdpMid").takeIf { it.isNotBlank() },
                        sdpMLineIndex = params.optInt("sdpMLineIndex", 0),
                    ),
                )
            }

            else -> throw IllegalArgumentException("Unsupported Skyfall method: $method")
        }
    }

    private fun normalizeMethod(raw: String): String {
        return raw.trim().trimStart('/')
    }

    private fun requireA11y() = StateHub.accessibilityService
        ?: throw IllegalStateException("Accessibility service is not active")

    @Suppress("DEPRECATION")
    private fun stopPackageBestEffort(context: Context, packageName: String) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        am?.killBackgroundProcesses(packageName)
    }

    private fun listLaunchablePackages(context: Context): JSONArray {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        val seen = linkedSetOf<String>()
        val result = JSONArray()
        for (ri in activities) {
            val ai = ri.activityInfo ?: continue
            if (seen.add(ai.packageName)) {
                result.put(
                    JSONObject().apply {
                        put("packageName", ai.packageName)
                        put("label", ri.loadLabel(pm).toString())
                        put("activity", ai.name)
                    },
                )
            }
        }
        return result
    }
}
