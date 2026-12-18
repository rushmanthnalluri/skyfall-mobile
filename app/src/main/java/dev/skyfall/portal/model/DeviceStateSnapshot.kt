package dev.skyfall.portal.model

import org.json.JSONObject

data class DeviceStateSnapshot(
    val activePackage: String,
    val activeActivity: String,
    val focusedElement: UiNodeElement?,
    val keyboardVisible: Boolean,
    val skyfallImeActive: Boolean,
    val screenWidth: Int,
    val screenHeight: Int,
    val density: Float,
    val rotation: Int,
    val batteryLevel: Int,
    val isCharging: Boolean,
    val networkType: String,
    val accessibilityConnected: Boolean,
    val timestamp: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("packageName", activePackage)
        put("activityName", activeActivity)
        put("keyboardVisible", keyboardVisible)
        put("skyfallImeActive", skyfallImeActive)
        put("focusedElement", focusedElement?.toCompactJson() ?: JSONObject.NULL)
        put("screen", JSONObject().apply {
            put("width", screenWidth)
            put("height", screenHeight)
            put("density", density.toDouble())
            put("rotation", rotation)
        })
        put("battery", JSONObject().apply {
            put("level", batteryLevel)
            put("isCharging", isCharging)
        })
        put("networkType", networkType)
        put("accessibilityConnected", accessibilityConnected)
        put("timestamp", timestamp)
    }
}
