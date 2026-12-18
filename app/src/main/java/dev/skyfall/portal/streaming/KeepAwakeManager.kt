package dev.skyfall.portal.streaming

import android.content.Context
import android.os.PowerManager
import dev.skyfall.portal.config.ConfigStore
import org.json.JSONObject

/**
 * Operator-controlled watchdog keeping the device awake during long remote sessions.
 */
object KeepAwakeManager {

    private var wakeLock: PowerManager.WakeLock? = null

    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean): JSONObject {
        ConfigStore.keepScreenAwake = enabled
        if (enabled) {
            acquire(context)
        } else {
            release()
        }
        return status()
    }

    @Synchronized
    fun status(): JSONObject {
        val held = wakeLock?.isHeld == true
        return JSONObject().apply {
            put("enabled", ConfigStore.keepScreenAwake)
            put("active", held)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquire(context: Context) {
        if (wakeLock?.isHeld == true) return
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val flags = PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP
        val lock = pm.newWakeLock(flags, "Skyfall:KeepAwakeWatchdog")
        lock.setReferenceCounted(false)
        lock.acquire()
        wakeLock = lock
    }

    @Synchronized
    fun release() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }
}
