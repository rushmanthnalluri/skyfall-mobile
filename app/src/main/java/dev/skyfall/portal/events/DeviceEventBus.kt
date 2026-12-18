package dev.skyfall.portal.events

import dev.skyfall.portal.config.ConfigStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Thread-safe event bus distributing live device events to WebSocket clients,
 * reverse uplink sessions, and the trigger evaluation engine.
 */
object DeviceEventBus {

    fun interface Listener {
        fun onEvent(event: DeviceEvent)
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val dispatchExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SkyfallEventBus").apply { isDaemon = true }
    }

    @Volatile
    var bypassConfigFilterForTesting: Boolean = false

    fun registerListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun unregisterListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun publish(event: DeviceEvent) {
        if (!bypassConfigFilterForTesting && !isEventAllowed(event)) {
            return
        }
        // Recheck the preference on delivery in case it changed while queued.
        dispatchExecutor.execute { publishSync(event) }
    }

    /** Synchronous variant primarily for deterministic tests. */
    fun publishSync(event: DeviceEvent) {
        if (!bypassConfigFilterForTesting && !isEventAllowed(event)) {
            return
        }
        for (listener in listeners) {
            runCatching { listener.onEvent(event) }
        }
    }

    private fun isEventAllowed(event: DeviceEvent): Boolean = runCatching {
        // A disabled lifecycle event must not reach clients via the legacy alias.
        val source = when {
            event.type != DeviceEventType.NOTIFICATION -> event.type
            event.payload.optBoolean("removed") -> DeviceEventType.NOTIFICATION_REMOVED
            else -> DeviceEventType.NOTIFICATION_POSTED
        }
        ConfigStore.isEventEnabled(source) &&
            (source == event.type || ConfigStore.isEventEnabled(event.type))
    }.getOrDefault(false)
}
