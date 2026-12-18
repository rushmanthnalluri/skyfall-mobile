package dev.skyfall.portal.triggers

object TriggerValidator {

    fun validate(rule: TriggerRule, nowMs: Long = System.currentTimeMillis()): List<String> {
        val errors = mutableListOf<String>()

        if (rule.name.isBlank()) {
            errors.add("name is required")
        }
        if (rule.promptTemplate.isBlank()) {
            errors.add("promptTemplate is required")
        }
        if (!rule.source.isTimeBased && rule.cooldownSeconds < 0) {
            errors.add("cooldownSeconds must be 0 or greater")
        }
        if (rule.maxLaunchCount != null && rule.maxLaunchCount <= 0) {
            errors.add("maxLaunchCount must be positive")
        }

        when (rule.source) {
            TriggerSource.BATTERY_LEVEL_CHANGED -> {
                val threshold = rule.thresholdValue
                if (threshold == null || threshold !in 0..100) {
                    errors.add("BATTERY_LEVEL_CHANGED requires thresholdValue in 0..100")
                }
            }
            TriggerSource.TIME_DELAY -> {
                val delay = rule.delayMinutes
                if (delay == null || delay <= 0) {
                    errors.add("TIME_DELAY requires delayMinutes > 0")
                }
            }
            TriggerSource.TIME_ABSOLUTE -> {
                val abs = rule.absoluteTimeMillis
                if (abs == null || abs <= nowMs) {
                    errors.add("TIME_ABSOLUTE requires absoluteTimeMillis in the future")
                }
            }
            TriggerSource.TIME_DAILY -> {
                validateHourMinute(rule, errors)
            }
            TriggerSource.TIME_WEEKLY -> {
                validateHourMinute(rule, errors)
                if (rule.weekdays.isEmpty() || rule.weekdays.any { it !in 1..7 }) {
                    errors.add("TIME_WEEKLY requires at least one weekday (1..7)")
                }
            }
            else -> Unit
        }

        return errors
    }

    private fun validateHourMinute(rule: TriggerRule, errors: MutableList<String>) {
        val h = rule.dailyHour
        val m = rule.dailyMinute
        if (h == null || h !in 0..23 || m == null || m !in 0..59) {
            errors.add("${rule.source.name} requires valid dailyHour (0..23) and dailyMinute (0..59)")
        }
    }
}
