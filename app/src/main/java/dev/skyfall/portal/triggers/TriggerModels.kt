package dev.skyfall.portal.triggers

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class TriggerSource {
    TIME_DELAY,
    TIME_ABSOLUTE,
    TIME_DAILY,
    TIME_WEEKLY,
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
    SMS_RECEIVED;

    val isTimeBased: Boolean
        get() = this == TIME_DELAY || this == TIME_ABSOLUTE || this == TIME_DAILY || this == TIME_WEEKLY
}

enum class StringMatchMode {
    EXACT,
    CONTAINS,
    REGEX,
}

enum class ThresholdComparison {
    BELOW,
    ABOVE,
    EQUALS,
    BELOW_OR_EQUAL,
    ABOVE_OR_EQUAL,
}

enum class TriggerDisposition {
    DISPATCHED,
    SKIPPED_COOLDOWN,
    SKIPPED_MAX_RUNS,
    FAILED,
}

data class TriggerRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val source: TriggerSource,
    val promptTemplate: String,
    val enabled: Boolean = true,
    val packageFilter: String? = null,
    val packageMatchMode: StringMatchMode = StringMatchMode.CONTAINS,
    val textFilter: String? = null,
    val textMatchMode: StringMatchMode = StringMatchMode.CONTAINS,
    val phoneFilter: String? = null,
    val networkTypeFilter: String? = null,
    val thresholdComparison: ThresholdComparison? = null,
    val thresholdValue: Int? = null,
    val delayMinutes: Int? = null,
    val absoluteTimeMillis: Long? = null,
    val dailyHour: Int? = null,
    val dailyMinute: Int? = null,
    val weekdays: List<Int> = emptyList(),
    val cooldownSeconds: Int = 0,
    val maxLaunchCount: Int? = null,
    val launchCount: Int = 0,
    val lastFiredAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", TriggerJson.CURRENT_SCHEMA_VERSION)
        put("id", id)
        put("name", name)
        put("source", source.name)
        put("promptTemplate", promptTemplate)
        put("enabled", enabled)
        put("packageMatchMode", packageMatchMode.name)
        put("textMatchMode", textMatchMode.name)
        put("cooldownSeconds", cooldownSeconds)
        put("launchCount", launchCount)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        packageFilter?.let { put("packageFilter", it) }
        textFilter?.let { put("textFilter", it) }
        phoneFilter?.let { put("phoneFilter", it) }
        networkTypeFilter?.let { put("networkTypeFilter", it) }
        thresholdComparison?.let { put("thresholdComparison", it.name) }
        thresholdValue?.let { put("thresholdValue", it) }
        delayMinutes?.let { put("delayMinutes", it) }
        absoluteTimeMillis?.let { put("absoluteTimeMillis", it) }
        dailyHour?.let { put("dailyHour", it) }
        dailyMinute?.let { put("dailyMinute", it) }
        if (weekdays.isNotEmpty()) put("weekdays", JSONArray(weekdays))
        maxLaunchCount?.let { put("maxLaunchCount", it) }
        lastFiredAt?.let { put("lastFiredAt", it) }
    }

    companion object {
        fun fromJson(obj: JSONObject): TriggerRule {
            val sourceName = obj.optString("source", "")
            val source = TriggerSource.entries.firstOrNull { it.name.equals(sourceName, true) }
                ?: throw IllegalArgumentException("Unknown trigger source: $sourceName")

            val weekdaysArr = obj.optJSONArray("weekdays")
            val weekdaysList = buildList {
                if (weekdaysArr != null) {
                    for (i in 0 until weekdaysArr.length()) {
                        add(weekdaysArr.getInt(i))
                    }
                }
            }

            return TriggerRule(
                id = obj.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                name = obj.optString("name", ""),
                source = source,
                promptTemplate = obj.optString("promptTemplate", ""),
                enabled = obj.optBoolean("enabled", true),
                packageFilter = obj.optNullableString("packageFilter"),
                packageMatchMode = parseEnum(obj.optString("packageMatchMode"), StringMatchMode.CONTAINS),
                textFilter = obj.optNullableString("textFilter"),
                textMatchMode = parseEnum(obj.optString("textMatchMode"), StringMatchMode.CONTAINS),
                phoneFilter = obj.optNullableString("phoneFilter"),
                networkTypeFilter = obj.optNullableString("networkTypeFilter"),
                thresholdComparison = obj.optNullableString("thresholdComparison")
                    ?.let { parseEnum(it, ThresholdComparison.BELOW) },
                thresholdValue = if (obj.has("thresholdValue") && !obj.isNull("thresholdValue")) obj.getInt("thresholdValue") else null,
                delayMinutes = if (obj.has("delayMinutes") && !obj.isNull("delayMinutes")) obj.getInt("delayMinutes") else null,
                absoluteTimeMillis = if (obj.has("absoluteTimeMillis") && !obj.isNull("absoluteTimeMillis")) obj.getLong("absoluteTimeMillis") else null,
                dailyHour = if (obj.has("dailyHour") && !obj.isNull("dailyHour")) obj.getInt("dailyHour") else null,
                dailyMinute = if (obj.has("dailyMinute") && !obj.isNull("dailyMinute")) obj.getInt("dailyMinute") else null,
                weekdays = weekdaysList,
                cooldownSeconds = obj.optInt("cooldownSeconds", 0),
                maxLaunchCount = if (obj.has("maxLaunchCount") && !obj.isNull("maxLaunchCount")) obj.getInt("maxLaunchCount") else null,
                launchCount = obj.optInt("launchCount", 0),
                lastFiredAt = if (obj.has("lastFiredAt") && !obj.isNull("lastFiredAt")) obj.getLong("lastFiredAt") else null,
                createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
            )
        }

        private fun JSONObject.optNullableString(key: String): String? {
            if (!has(key) || isNull(key)) return null
            val v = optString(key, "")
            return v.takeIf { it.isNotBlank() }
        }

        private inline fun <reified T : Enum<T>> parseEnum(raw: String, fallback: T): T {
            return enumValues<T>().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: fallback
        }
    }
}

data class TriggerRunRecord(
    val runId: String = UUID.randomUUID().toString(),
    val ruleId: String,
    val ruleName: String,
    val source: TriggerSource,
    val disposition: TriggerDisposition,
    val renderedPrompt: String,
    val isTest: Boolean,
    val timestamp: Long = System.currentTimeMillis(),
    val error: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("runId", runId)
        put("ruleId", ruleId)
        put("ruleName", ruleName)
        put("source", source.name)
        put("disposition", disposition.name)
        put("renderedPrompt", renderedPrompt)
        put("isTest", isTest)
        put("timestamp", timestamp)
        error?.let { put("error", it) }
    }

    companion object {
        fun fromJson(obj: JSONObject): TriggerRunRecord {
            return TriggerRunRecord(
                runId = obj.optString("runId", UUID.randomUUID().toString()),
                ruleId = obj.optString("ruleId", ""),
                ruleName = obj.optString("ruleName", ""),
                source = TriggerSource.entries.firstOrNull {
                    it.name == obj.optString("source")
                } ?: TriggerSource.USER_PRESENT,
                disposition = TriggerDisposition.entries.firstOrNull {
                    it.name == obj.optString("disposition")
                } ?: TriggerDisposition.DISPATCHED,
                renderedPrompt = obj.optString("renderedPrompt", ""),
                isTest = obj.optBoolean("isTest", false),
                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                error = obj.optString("error").takeIf { it.isNotBlank() },
            )
        }
    }
}

object TriggerJson {
    const val CURRENT_SCHEMA_VERSION = 1
}
