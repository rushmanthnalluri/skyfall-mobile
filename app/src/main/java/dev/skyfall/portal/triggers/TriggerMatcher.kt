package dev.skyfall.portal.triggers

import dev.skyfall.portal.events.DeviceEvent
import dev.skyfall.portal.events.DeviceEventType

object TriggerMatcher {

    fun matches(rule: TriggerRule, event: DeviceEvent): Boolean {
        if (!rule.enabled) return false
        if (!sourceMatchesEvent(rule.source, event.type)) return false

        val payload = event.payload

        rule.packageFilter?.let { filter ->
            val pkg = payload.optString("package", "")
            if (!matchString(pkg, filter, rule.packageMatchMode)) return false
        }

        rule.textFilter?.let { filter ->
            val combined = buildString {
                append(payload.optString("title", ""))
                append(' ')
                append(payload.optString("text", ""))
                append(' ')
                append(payload.optString("message", ""))
            }.trim()
            if (!matchString(combined, filter, rule.textMatchMode)) return false
        }

        rule.phoneFilter?.let { filter ->
            val phone = payload.optString("phone_number", "")
            if (!matchString(phone, filter, StringMatchMode.CONTAINS)) return false
        }

        rule.networkTypeFilter?.let { filter ->
            val net = payload.optString("network_type", "")
            if (!net.equals(filter, ignoreCase = true)) return false
        }

        if (rule.source == TriggerSource.BATTERY_LEVEL_CHANGED && rule.thresholdValue != null) {
            val level = payload.optInt("battery_level", -1)
            if (level < 0) return false
            val target = rule.thresholdValue
            val cmp = rule.thresholdComparison ?: ThresholdComparison.BELOW_OR_EQUAL
            val ok = when (cmp) {
                ThresholdComparison.BELOW -> level < target
                ThresholdComparison.ABOVE -> level > target
                ThresholdComparison.EQUALS -> level == target
                ThresholdComparison.BELOW_OR_EQUAL -> level <= target
                ThresholdComparison.ABOVE_OR_EQUAL -> level >= target
            }
            if (!ok) return false
        }

        return true
    }

    fun sourceMatchesEvent(source: TriggerSource, eventType: DeviceEventType): Boolean {
        return when (source) {
            TriggerSource.NOTIFICATION_POSTED -> eventType == DeviceEventType.NOTIFICATION_POSTED
            TriggerSource.NOTIFICATION_REMOVED -> eventType == DeviceEventType.NOTIFICATION_REMOVED
            TriggerSource.APP_ENTERED -> eventType == DeviceEventType.APP_ENTERED
            TriggerSource.APP_EXITED -> eventType == DeviceEventType.APP_EXITED
            TriggerSource.BATTERY_LOW -> eventType == DeviceEventType.BATTERY_LOW
            TriggerSource.BATTERY_OKAY -> eventType == DeviceEventType.BATTERY_OKAY
            TriggerSource.BATTERY_LEVEL_CHANGED -> eventType == DeviceEventType.BATTERY_LEVEL_CHANGED
            TriggerSource.POWER_CONNECTED -> eventType == DeviceEventType.POWER_CONNECTED
            TriggerSource.POWER_DISCONNECTED -> eventType == DeviceEventType.POWER_DISCONNECTED
            TriggerSource.USER_PRESENT -> eventType == DeviceEventType.USER_PRESENT
            TriggerSource.NETWORK_CONNECTED -> eventType == DeviceEventType.NETWORK_CONNECTED
            TriggerSource.NETWORK_TYPE_CHANGED -> eventType == DeviceEventType.NETWORK_TYPE_CHANGED
            TriggerSource.SMS_RECEIVED -> eventType == DeviceEventType.SMS_RECEIVED
            else -> false
        }
    }

    fun matchString(candidate: String, pattern: String, mode: StringMatchMode): Boolean {
        return when (mode) {
            StringMatchMode.EXACT -> candidate.equals(pattern, ignoreCase = true)
            StringMatchMode.CONTAINS -> candidate.contains(pattern, ignoreCase = true)
            StringMatchMode.REGEX -> runCatching {
                Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(candidate)
            }.getOrDefault(false)
        }
    }
}
