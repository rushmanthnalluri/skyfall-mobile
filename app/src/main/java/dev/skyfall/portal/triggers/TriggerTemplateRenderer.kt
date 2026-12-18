package dev.skyfall.portal.triggers

import dev.skyfall.portal.events.DeviceEvent

object TriggerTemplateRenderer {

    private val PLACEHOLDER_REGEX = Regex("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*\\}\\}")

    fun render(template: String, rule: TriggerRule, event: DeviceEvent?): String {
        val values = mutableMapOf<String, String>(
            "rule_id" to rule.id,
            "rule_name" to rule.name,
            "source" to rule.source.name,
            "timestamp" to (event?.timestamp ?: System.currentTimeMillis()).toString(),
        )
        if (event != null) {
            val payload = event.payload
            val keys = payload.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                values[key] = payload.opt(key)?.toString().orEmpty()
            }
        }
        return PLACEHOLDER_REGEX.replace(template) { match ->
            val key = match.groupValues[1]
            values[key] ?: ""
        }
    }
}
