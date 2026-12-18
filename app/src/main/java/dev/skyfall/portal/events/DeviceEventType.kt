package dev.skyfall.portal.events

enum class DeviceEventType {
    NOTIFICATION,
    NOTIFICATION_POSTED,
    NOTIFICATION_REMOVED,
    APP_ENTERED,
    APP_EXITED,
    BATTERY_LOW,
    BATTERY_OKAY,
    BATTERY_LEVEL_CHANGED,
    POWER_CONNECTED,
    POWER_DISCONNECTED,
    USER_PRESENT,
    NETWORK_CONNECTED,
    NETWORK_TYPE_CHANGED,
    SMS_RECEIVED,
    SMS_SEND_STATE_CHANGED,
    PING,
    PONG,
    UNKNOWN;

    companion object {
        fun fromWireName(name: String?): DeviceEventType {
            if (name.isNullOrBlank()) return UNKNOWN
            return entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) } ?: UNKNOWN
        }
    }
}
