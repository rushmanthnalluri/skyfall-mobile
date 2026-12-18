package dev.skyfall.portal.events

import org.json.JSONObject

data class DeviceEvent(
    val type: DeviceEventType,
    val timestamp: Long = System.currentTimeMillis(),
    val payload: JSONObject = JSONObject(),
) {
    fun toRawJson(): JSONObject = JSONObject().apply {
        put("type", type.name)
        put("timestamp", timestamp)
        if (payload.length() > 0) {
            put("payload", payload)
        }
    }

    fun toRpcEnvelope(): JSONObject = JSONObject().apply {
        put("method", "events/device")
        put("params", toRawJson())
    }
}
