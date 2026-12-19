package dev.skyfall.portal.config

import android.content.Context
import android.content.SharedPreferences
import dev.skyfall.portal.BuildConfig
import dev.skyfall.portal.events.DeviceEventType
import dev.skyfall.portal.model.NodeCategory
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Centralized, thread-safe configuration store backed by SharedPreferences.
 */
object ConfigStore {

    private const val PREFS_NAME = "skyfall_prefs"

    private const val KEY_AUTH_TOKEN = "auth_token"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_OVERLAY_ENABLED = "overlay_enabled"
    private const val KEY_OVERLAY_BADGES = "overlay_badges"
    private const val KEY_OVERLAY_OFFSET = "overlay_offset"
    private const val KEY_OVERLAY_FILTER_SMALL = "overlay_filter_small"
    private const val KEY_HTTP_ENABLED = "http_server_enabled"
    private const val KEY_HTTP_PORT = "http_server_port"
    private const val KEY_WS_ENABLED = "ws_server_enabled"
    private const val KEY_WS_PORT = "ws_server_port"
    private const val KEY_NO_A11Y_MODE = "no_a11y_mode"
    private const val KEY_REVERSE_ENABLED = "reverse_enabled"
    private const val KEY_REVERSE_URL = "reverse_url"
    private const val KEY_REVERSE_TOKEN = "reverse_token"
    private const val KEY_REVERSE_KEY = "reverse_service_key"
    private const val KEY_RECONNECT_AFTER_RESTART = "reconnect_after_restart"
    private const val KEY_KEEP_AWAKE = "keep_screen_awake"
    private const val KEY_SMS_GATEWAY = "sms_gateway_enabled"
    private const val KEY_LOCATION_SHARING = "location_sharing_enabled"
    private const val KEY_AUTO_ACCEPT_SCREEN_SHARE = "auto_accept_screen_share"
    private const val KEY_AUTO_ACCEPT_INSTALL = "auto_accept_install"
    private const val KEY_DEVICE_AUDIO = "device_audio_enabled"
    private const val KEY_STREAM_SESSION_LIMIT = "stream_session_limit"
    private const val KEY_PRODUCTION_MODE = "production_mode"
    private const val KEY_UPDATE_FEED_URL = "update_feed_url"
    private const val KEY_EVENT_TOGGLE_PREFIX = "event_enabled_"

    const val DEFAULT_HTTP_PORT = 8080
    const val DEFAULT_WS_PORT = 8081
    const val DEFAULT_REVERSE_URL = "ws://10.0.2.2:8765/ws/{deviceId}"
    const val MIN_STREAM_LIMIT = 1
    const val MAX_STREAM_LIMIT = 5
    const val DEFAULT_STREAM_LIMIT = 3

    private lateinit var prefs: SharedPreferences
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val random = SecureRandom()

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_AUTH_TOKEN, null).isNullOrBlank()) {
            prefs.edit().putString(KEY_AUTH_TOKEN, generateSecureToken()).apply()
        }
        if (prefs.getString(KEY_DEVICE_ID, null).isNullOrBlank()) {
            prefs.edit().putString(KEY_DEVICE_ID, UUID.randomUUID().toString()).apply()
        }
    }

    /** Allows unit tests to wire an isolated in-memory or Robolectric SharedPreferences instance. */
    @Synchronized
    fun initForTesting(testPrefs: SharedPreferences) {
        prefs = testPrefs
        if (prefs.getString(KEY_AUTH_TOKEN, null).isNullOrBlank()) {
            prefs.edit().putString(KEY_AUTH_TOKEN, generateSecureToken()).apply()
        }
        if (prefs.getString(KEY_DEVICE_ID, null).isNullOrBlank()) {
            prefs.edit().putString(KEY_DEVICE_ID, UUID.randomUUID().toString()).apply()
        }
    }

    fun addChangeListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeChangeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        for (listener in listeners) {
            listener.invoke()
        }
    }

    var authToken: String
        get() {
            val existing = prefs.getString(KEY_AUTH_TOKEN, null)
            if (!existing.isNullOrBlank()) return existing
            val generated = generateSecureToken()
            prefs.edit().putString(KEY_AUTH_TOKEN, generated).apply()
            return generated
        }
        set(value) {
            prefs.edit().putString(KEY_AUTH_TOKEN, value.trim()).apply()
            notifyListeners()
        }

    fun rotateAuthToken(): String {
        val next = generateSecureToken()
        prefs.edit().putString(KEY_AUTH_TOKEN, next).apply()
        notifyListeners()
        return next
    }

    val deviceId: String
        get() {
            val existing = prefs.getString(KEY_DEVICE_ID, null)
            if (!existing.isNullOrBlank()) return existing
            val id = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_DEVICE_ID, id).apply()
            return id
        }

    var hiddenHudRoles: Set<NodeCategory>
        get() = prefs.getStringSet("hidden_hud_roles", emptySet()).orEmpty()
            .mapNotNull { name -> NodeCategory.entries.find { it.name == name } }.toSet()
        set(value) {
            prefs.edit().putStringSet("hidden_hud_roles", value.map { it.name }.toSet()).apply()
            notifyListeners()
        }

    var developerMode: Boolean
        get() = prefs.getBoolean("developer_mode", false)
        set(value) {
            val edit = prefs.edit().putBoolean("developer_mode", value)
            if (!value) {
                edit.putBoolean(KEY_REVERSE_ENABLED, false)
                    .putBoolean(KEY_RECONNECT_AFTER_RESTART, false)
                    .putBoolean(KEY_NO_A11Y_MODE, false)
                    .putBoolean(KEY_SMS_GATEWAY, false)
                    .putBoolean(KEY_LOCATION_SHARING, false)
                    .putBoolean(KEY_AUTO_ACCEPT_SCREEN_SHARE, false)
                    .putBoolean(KEY_AUTO_ACCEPT_INSTALL, false)
                    .putBoolean(KEY_KEEP_AWAKE, false)
                    .putString(KEY_AUTH_TOKEN, generateSecureToken())
            }
            edit.apply()
            notifyListeners()
        }

    var overlayEnabled: Boolean
        get() = prefs.getBoolean(KEY_OVERLAY_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_OVERLAY_ENABLED, value).apply()
            notifyListeners()
        }

    var overlayShowBadges: Boolean
        get() = prefs.getBoolean(KEY_OVERLAY_BADGES, true)
        set(value) {
            prefs.edit().putBoolean(KEY_OVERLAY_BADGES, value).apply()
            notifyListeners()
        }

    var overlayOffsetPx: Int
        get() = prefs.getInt(KEY_OVERLAY_OFFSET, 0)
        set(value) {
            prefs.edit().putInt(KEY_OVERLAY_OFFSET, value.coerceIn(-500, 500)).apply()
            notifyListeners()
        }

    var overlayFilterSmall: Boolean
        get() = prefs.getBoolean(KEY_OVERLAY_FILTER_SMALL, true)
        set(value) {
            prefs.edit().putBoolean(KEY_OVERLAY_FILTER_SMALL, value).apply()
            notifyListeners()
        }

    var httpServerEnabled: Boolean
        get() = developerMode && prefs.getBoolean(KEY_HTTP_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_HTTP_ENABLED, value).apply()
            notifyListeners()
        }

    var httpPort: Int
        get() = prefs.getInt(KEY_HTTP_PORT, DEFAULT_HTTP_PORT)
        set(value) {
            prefs.edit().putInt(KEY_HTTP_PORT, value.coerceIn(1024, 65535)).apply()
            notifyListeners()
        }

    var wsServerEnabled: Boolean
        get() = developerMode && prefs.getBoolean(KEY_WS_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_WS_ENABLED, value).apply()
            notifyListeners()
        }

    var wsPort: Int
        get() = prefs.getInt(KEY_WS_PORT, DEFAULT_WS_PORT)
        set(value) {
            prefs.edit().putInt(KEY_WS_PORT, value.coerceIn(1024, 65535)).apply()
            notifyListeners()
        }

    var noAccessibilityMode: Boolean
        get() = developerMode && prefs.getBoolean(KEY_NO_A11Y_MODE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_NO_A11Y_MODE, value).apply()
            notifyListeners()
        }

    var reverseEnabled: Boolean
        get() = developerMode && prefs.getBoolean(KEY_REVERSE_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_REVERSE_ENABLED, value).apply()
            notifyListeners()
        }

    var reverseUrl: String
        get() = prefs.getString(KEY_REVERSE_URL, DEFAULT_REVERSE_URL) ?: DEFAULT_REVERSE_URL
        set(value) {
            prefs.edit().putString(KEY_REVERSE_URL, EndpointNormalizer.normalizeWsUrl(value)).apply()
            notifyListeners()
        }

    var reverseToken: String
        get() = prefs.getString(KEY_REVERSE_TOKEN, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_REVERSE_TOKEN, EndpointNormalizer.normalizeToken(value)).apply()
            notifyListeners()
        }

    var reverseServiceKey: String
        get() = prefs.getString(KEY_REVERSE_KEY, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_REVERSE_KEY, value.trim()).apply()
            notifyListeners()
        }

    fun hasReverseCredentials(): Boolean {
        return reverseUrl.isNotBlank() && (reverseToken.isNotBlank() || reverseServiceKey.isNotBlank())
    }

    var reconnectAfterRestart: Boolean
        get() = developerMode && prefs.getBoolean(KEY_RECONNECT_AFTER_RESTART, false)
        set(value) {
            prefs.edit().putBoolean(KEY_RECONNECT_AFTER_RESTART, value).apply()
            notifyListeners()
        }

    var keepScreenAwake: Boolean
        get() = developerMode && prefs.getBoolean(KEY_KEEP_AWAKE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_KEEP_AWAKE, value).apply()
            notifyListeners()
        }

    var smsGatewayEnabled: Boolean
        get() = developerMode && prefs.getBoolean(KEY_SMS_GATEWAY, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SMS_GATEWAY, value).apply()
            notifyListeners()
        }

    var locationSharingEnabled: Boolean
        get() = developerMode && prefs.getBoolean(KEY_LOCATION_SHARING, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LOCATION_SHARING, value).apply()
            notifyListeners()
        }

    var autoAcceptScreenShare: Boolean
        get() = developerMode && prefs.getBoolean(KEY_AUTO_ACCEPT_SCREEN_SHARE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_ACCEPT_SCREEN_SHARE, value).apply()
            notifyListeners()
        }

    var autoAcceptInstall: Boolean
        get() = developerMode && prefs.getBoolean(KEY_AUTO_ACCEPT_INSTALL, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_ACCEPT_INSTALL, value).apply()
            notifyListeners()
        }

    var deviceAudioEnabled: Boolean
        get() = prefs.getBoolean(KEY_DEVICE_AUDIO, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DEVICE_AUDIO, value).apply()
            notifyListeners()
        }

    var streamSessionLimit: Int
        get() = prefs.getInt(KEY_STREAM_SESSION_LIMIT, DEFAULT_STREAM_LIMIT)
            .coerceIn(MIN_STREAM_LIMIT, MAX_STREAM_LIMIT)
        set(value) {
            prefs.edit()
                .putInt(KEY_STREAM_SESSION_LIMIT, value.coerceIn(MIN_STREAM_LIMIT, MAX_STREAM_LIMIT))
                .apply()
            notifyListeners()
        }

    var productionMode: Boolean
        get() = prefs.getBoolean(KEY_PRODUCTION_MODE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PRODUCTION_MODE, value).apply()
            notifyListeners()
        }

    var updateFeedUrl: String
        get() = prefs.getString(KEY_UPDATE_FEED_URL, BuildConfig.UPDATE_FEED_URL)
            ?: BuildConfig.UPDATE_FEED_URL
        set(value) {
            prefs.edit().putString(KEY_UPDATE_FEED_URL, value.trim()).apply()
            notifyListeners()
        }

    fun isEventEnabled(eventType: DeviceEventType): Boolean {
        if (eventType == DeviceEventType.PING || eventType == DeviceEventType.PONG) return true
        return prefs.getBoolean(KEY_EVENT_TOGGLE_PREFIX + eventType.name, true)
    }

    fun setEventEnabled(eventType: DeviceEventType, enabled: Boolean) {
        setEventPreferences(mapOf(eventType to enabled))
    }

    fun setEventPreferences(values: Map<DeviceEventType, Boolean>) {
        val edit = prefs.edit()
        values.forEach { (event, enabled) -> edit.putBoolean(KEY_EVENT_TOGGLE_PREFIX + event.name, enabled) }
        edit.apply()
        notifyListeners()
    }

    fun clearReverseCredentials() {
        prefs.edit()
            .putBoolean(KEY_REVERSE_ENABLED, false)
            .putBoolean(KEY_RECONNECT_AFTER_RESTART, false)
            .remove(KEY_REVERSE_TOKEN)
            .remove(KEY_REVERSE_KEY)
            .apply()
        notifyListeners()
    }

    fun resetToDefaults() {
        val currentDeviceId = deviceId
        val currentAuthToken = authToken
        prefs.edit().clear()
            .putString(KEY_DEVICE_ID, currentDeviceId)
            .putString(KEY_AUTH_TOKEN, currentAuthToken)
            .apply()
        notifyListeners()
    }

    private fun generateSecureToken(): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return "skf_" + bytes.joinToString("") { "%02x".format(it) }
    }
}
