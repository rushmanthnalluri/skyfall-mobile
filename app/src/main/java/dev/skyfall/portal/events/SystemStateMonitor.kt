package dev.skyfall.portal.events

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import dev.skyfall.portal.core.StateHub
import org.json.JSONObject

/**
 * Tracks foreground app switches, battery/charging transitions, screen unlocks,
 * and connectivity changes, emitting typed DeviceEvents onto DeviceEventBus.
 */
class SystemStateMonitor(private val context: Context) {

    private var registered = false
    private var lastForegroundPkg: String = ""
    private var lastBatteryLevel: Int = -1
    private var lastNetworkType: String = StateHub.readNetworkType(context)

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val ts = System.currentTimeMillis()
            when (action) {
                Intent.ACTION_USER_PRESENT -> {
                    DeviceEventBus.publish(DeviceEvent(DeviceEventType.USER_PRESENT, ts))
                }
                Intent.ACTION_POWER_CONNECTED -> {
                    val lvl = readBatteryPct(intent)
                    DeviceEventBus.publish(
                        DeviceEvent(
                            DeviceEventType.POWER_CONNECTED,
                            ts,
                            JSONObject().put("battery_level", lvl),
                        ),
                    )
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    val lvl = readBatteryPct(intent)
                    DeviceEventBus.publish(
                        DeviceEvent(
                            DeviceEventType.POWER_DISCONNECTED,
                            ts,
                            JSONObject().put("battery_level", lvl),
                        ),
                    )
                }
                Intent.ACTION_BATTERY_LOW -> {
                    DeviceEventBus.publish(
                        DeviceEvent(
                            DeviceEventType.BATTERY_LOW,
                            ts,
                            JSONObject().put("battery_level", lastBatteryLevel.coerceAtLeast(0)),
                        ),
                    )
                }
                Intent.ACTION_BATTERY_OKAY -> {
                    DeviceEventBus.publish(
                        DeviceEvent(
                            DeviceEventType.BATTERY_OKAY,
                            ts,
                            JSONObject().put("battery_level", lastBatteryLevel.coerceAtLeast(0)),
                        ),
                    )
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val pct = readBatteryPct(intent)
                    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
                    if (pct >= 0 && pct != lastBatteryLevel) {
                        lastBatteryLevel = pct
                        DeviceEventBus.publish(
                            DeviceEvent(
                                DeviceEventType.BATTERY_LEVEL_CHANGED,
                                ts,
                                JSONObject()
                                    .put("battery_level", pct)
                                    .put("is_charging", charging),
                            ),
                        )
                    }
                }
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            emitNetworkTransition()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            emitNetworkTransition()
        }

        override fun onLost(network: Network) {
            emitNetworkTransition()
        }
    }

    fun start() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_OKAY)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        runCatching { context.registerReceiver(systemReceiver, filter) }
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching { cm?.registerDefaultNetworkCallback(networkCallback) }
        registered = true
    }

    fun stop() {
        if (!registered) return
        runCatching { context.unregisterReceiver(systemReceiver) }
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching { cm?.unregisterNetworkCallback(networkCallback) }
        registered = false
    }

    fun onForegroundPackageObserved(packageName: String) {
        val next = packageName.trim()
        if (next.isEmpty() || next == lastForegroundPkg) return
        val prev = lastForegroundPkg
        lastForegroundPkg = next
        StateHub.currentForegroundPackage = next
        val ts = System.currentTimeMillis()
        if (prev.isNotEmpty()) {
            DeviceEventBus.publish(
                DeviceEvent(
                    DeviceEventType.APP_EXITED,
                    ts,
                    JSONObject().put("package", prev).put("next_package", next),
                ),
            )
        }
        DeviceEventBus.publish(
            DeviceEvent(
                DeviceEventType.APP_ENTERED,
                ts,
                JSONObject().apply {
                    put("package", next)
                    if (prev.isNotEmpty()) put("previous_package", prev)
                },
            ),
        )
    }

    private fun emitNetworkTransition() {
        val current = StateHub.readNetworkType(context)
        val prev = lastNetworkType
        val ts = System.currentTimeMillis()
        if (current != "NONE" && prev == "NONE") {
            DeviceEventBus.publish(
                DeviceEvent(
                    DeviceEventType.NETWORK_CONNECTED,
                    ts,
                    JSONObject().put("network_type", current),
                ),
            )
        }
        if (current != prev) {
            lastNetworkType = current
            DeviceEventBus.publish(
                DeviceEvent(
                    DeviceEventType.NETWORK_TYPE_CHANGED,
                    ts,
                    JSONObject()
                        .put("network_type", current)
                        .put("previous_network_type", prev),
                ),
            )
        }
    }

    private fun readBatteryPct(intent: Intent): Int {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return if (level >= 0) (level * 100) / scale else lastBatteryLevel.coerceAtLeast(0)
    }
}
