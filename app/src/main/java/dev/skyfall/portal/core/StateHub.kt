package dev.skyfall.portal.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.WindowManager
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.input.SkyfallImeService
import dev.skyfall.portal.model.DeviceStateSnapshot
import dev.skyfall.portal.model.UiNodeElement
import dev.skyfall.portal.overlay.ElementOverlayManager
import dev.skyfall.portal.service.SkyfallAccessibilityService
import org.json.JSONArray
import org.json.JSONObject

/**
 * Central coordinator exposing live Accessibility tree extraction, device telemetry,
 * overlay state, and headless fallbacks.
 */
object StateHub {

    @Volatile
    var accessibilityService: SkyfallAccessibilityService? = null

    @Volatile
    var overlayManager: ElementOverlayManager? = null

    @Volatile
    var currentForegroundPackage: String = ""

    @Volatile
    var currentForegroundActivity: String = ""

    @Volatile
    private var lastInteractiveElements: List<UiNodeElement> = emptyList()

    private val extractor = NodeTreeExtractor()

    fun isAccessibilityReady(): Boolean = accessibilityService != null

    fun getLastInteractiveElements(): List<UiNodeElement> = lastInteractiveElements

    fun extractTree(context: Context, filterSmall: Boolean = ConfigStore.overlayFilterSmall): ExtractedTreeResult? {
        val service = accessibilityService ?: return null
        val (w, h, _) = readDisplayMetrics(context)
        val resolved = AccessibilityWindowResolver.resolve(service, context.packageName)
        if (resolved.activePackage.isNotBlank()) {
            currentForegroundPackage = resolved.activePackage
        }
        val adapters = resolved.roots.map { AccessibilityNodeAdapter(it) }
        val extracted = extractor.extract(
            roots = adapters,
            screenWidth = w,
            screenHeight = h,
            filterSmall = filterSmall,
        )
        lastInteractiveElements = extracted.interactiveElements
        return extracted
    }

    fun buildPhoneState(context: Context): DeviceStateSnapshot {
        val service = accessibilityService
        val (w, h, density) = readDisplayMetrics(context)
        val windowMgr = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        @Suppress("DEPRECATION")
        val rotation = runCatching { windowMgr?.defaultDisplay?.rotation ?: 0 }.getOrDefault(0)

        var activePkg = currentForegroundPackage
        var activeAct = currentForegroundActivity
        var keyboardVisible = SkyfallImeService.isImeWindowVisible
        var focused: UiNodeElement? = null

        if (service != null) {
            val resolved = AccessibilityWindowResolver.resolve(service, context.packageName)
            if (resolved.activePackage.isNotBlank()) {
                activePkg = resolved.activePackage
                currentForegroundPackage = activePkg
            }
            keyboardVisible = keyboardVisible || resolved.keyboardVisible
            val extracted = extractTree(context)
            focused = extracted?.focusedElement
        }

        val battery = readBattery(context)
        val netType = readNetworkType(context)

        return DeviceStateSnapshot(
            activePackage = activePkg,
            activeActivity = activeAct,
            focusedElement = focused,
            keyboardVisible = keyboardVisible,
            skyfallImeActive = isSkyfallImeSelected(context),
            screenWidth = w,
            screenHeight = h,
            density = density,
            rotation = rotation,
            batteryLevel = battery.first,
            isCharging = battery.second,
            networkType = netType,
            accessibilityConnected = service != null,
        )
    }

    fun buildTreeJson(context: Context, full: Boolean, filterSmall: Boolean): JSONObject {
        val extracted = extractTree(context, filterSmall)
            ?: throw IllegalStateException("Accessibility service is not connected")
        return JSONObject().apply {
            put("elements", JSONArray().apply {
                for (el in extracted.interactiveElements) {
                    put(if (full) el.toFullJson(includeChildren = false) else el.toCompactJson())
                }
            })
            if (full) {
                put("tree", JSONArray().apply {
                    for (root in extracted.roots) {
                        put(root.toFullJson(includeChildren = true))
                    }
                })
            }
            put("visitedNodes", extracted.visitedNodes)
            put("truncated", extracted.truncated)
            if (extracted.truncationReason != null) {
                put("truncationReason", extracted.truncationReason)
            }
        }
    }

    fun buildCombinedStateJson(context: Context, full: Boolean, filterSmall: Boolean): JSONObject {
        val phone = buildPhoneState(context)
        val result = JSONObject().apply {
            put("phoneState", phone.toJson())
        }
        if (isAccessibilityReady()) {
            val treeJson = buildTreeJson(context, full, filterSmall)
            result.put("elements", treeJson.getJSONArray("elements"))
            if (full && treeJson.has("tree")) {
                result.put("tree", treeJson.getJSONArray("tree"))
            }
            result.put("truncated", treeJson.optBoolean("truncated", false))
        } else {
            result.put("elements", JSONArray())
            result.put("headless", true)
        }
        return result
    }

    fun refreshOverlay(context: Context) {
        val manager = overlayManager ?: return
        if (!ConfigStore.overlayEnabled || !isAccessibilityReady()) {
            manager.updateElements(emptyList())
            return
        }
        val extracted = runCatching { extractTree(context) }.getOrNull() ?: return
        manager.updateElements(extracted.interactiveElements)
    }

    fun readDisplayMetrics(context: Context): Triple<Int, Int, Float> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm?.defaultDisplay?.getRealMetrics(metrics)
        val w = if (metrics.widthPixels > 0) metrics.widthPixels else context.resources.displayMetrics.widthPixels
        val h = if (metrics.heightPixels > 0) metrics.heightPixels else context.resources.displayMetrics.heightPixels
        val d = if (metrics.density > 0f) metrics.density else context.resources.displayMetrics.density
        return Triple(w, h, d)
    }

    fun isSkyfallImeSelected(context: Context): Boolean {
        val current = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull().orEmpty()
        return current.startsWith(context.packageName) && current.contains("SkyfallImeService")
    }

    private fun readBattery(context: Context): Pair<Int, Boolean> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return -1 to false
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val pct = if (level >= 0) (level * 100) / scale else -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }

    fun readNetworkType(context: Context): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "NONE"
        val active = cm.activeNetwork ?: return "NONE"
        val caps = cm.getNetworkCapabilities(active) ?: return "NONE"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "OTHER"
        }
    }
}
