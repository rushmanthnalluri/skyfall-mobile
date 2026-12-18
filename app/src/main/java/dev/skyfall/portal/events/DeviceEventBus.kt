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
        if (!bypassConfigFilterForTesting && !isEventAllowed(event.type)) {
            return
        }
        dispatchExecutor.execute {
            for (listener in listeners) {
                runCatching { listener.onEvent(event) }
            }
        }
    }

    /** Synchronous variant primarily for deterministic tests. */
    fun publishSync(event: DeviceEvent) {
        if (!bypassConfigFilterForTesting && !isEventAllowed(event.type)) {
            return
        }
        for (listener in listeners) {
            runCatching { listener.onEvent(event) }
        }
    }

    private fun isEventAllowed(type: DeviceEventType): Boolean {
        return runCatching { ConfigStore.isEventEnabled(type) }.getOrDefault(true)
    }
}
