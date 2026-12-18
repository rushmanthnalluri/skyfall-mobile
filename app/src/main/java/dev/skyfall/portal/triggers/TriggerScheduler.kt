package dev.skyfall.portal.triggers

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

/**
 * Schedules time-based trigger rules using Android's AlarmManager and restores them on boot.
 */
object TriggerScheduler {

    fun rescheduleAll(context: Context, rules: List<TriggerRule>) {
        for (rule in rules) {
            if (rule.source.isTimeBased) {
                if (rule.enabled) {
                    scheduleRule(context, rule)
                } else {
                    cancelRule(context, rule.id)
                }
            }
        }
    }

    fun scheduleRule(context: Context, rule: TriggerRule) {
        if (!rule.source.isTimeBased || !rule.enabled) {
            cancelRule(context, rule.id)
            return
        }
        val triggerAt = computeNextTriggerMs(rule) ?: return
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = buildPendingIntent(context, rule.id)

        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else {
            true
        }

        if (canExact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    fun cancelRule(context: Context, ruleId: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(buildPendingIntent(context, ruleId))
    }

    fun computeNextTriggerMs(rule: TriggerRule, nowMs: Long = System.currentTimeMillis()): Long? {
        return when (rule.source) {
            TriggerSource.TIME_DELAY -> {
                val mins = rule.delayMinutes ?: return null
                if (mins <= 0) return null
                nowMs + mins * 60_000L
            }
            TriggerSource.TIME_ABSOLUTE -> {
                val abs = rule.absoluteTimeMillis ?: return null
                if (abs <= nowMs) null else abs
            }
            TriggerSource.TIME_DAILY -> {
                val h = rule.dailyHour ?: return null
                val m = rule.dailyMinute ?: return null
                val cal = Calendar.getInstance().apply {
                    timeInMillis = nowMs
                    set(Calendar.HOUR_OF_DAY, h)
                    set(Calendar.MINUTE, m)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                    if (timeInMillis <= nowMs) add(Calendar.DAY_OF_YEAR, 1)
                }
                cal.timeInMillis
            }
            TriggerSource.TIME_WEEKLY -> {
                val h = rule.dailyHour ?: return null
                val m = rule.dailyMinute ?: return null
                val days = rule.weekdays.toSet()
                if (days.isEmpty()) return null
                for (offsetDays in 0..7) {
                    val cal = Calendar.getInstance().apply {
                        timeInMillis = nowMs
                        add(Calendar.DAY_OF_YEAR, offsetDays)
                        set(Calendar.HOUR_OF_DAY, h)
                        set(Calendar.MINUTE, m)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    val isoDay = calendarDayToIso(cal.get(Calendar.DAY_OF_WEEK))
                    if (days.contains(isoDay) && cal.timeInMillis > nowMs) {
                        return cal.timeInMillis
                    }
                }
                null
            }
            else -> null
        }
    }

    private fun calendarDayToIso(dayOfWeek: Int): Int = when (dayOfWeek) {
        Calendar.MONDAY -> 1
        Calendar.TUESDAY -> 2
        Calendar.WEDNESDAY -> 3
        Calendar.THURSDAY -> 4
        Calendar.FRIDAY -> 5
        Calendar.SATURDAY -> 6
        Calendar.SUNDAY -> 7
        else -> 1
    }

    private fun buildPendingIntent(context: Context, ruleId: String): PendingIntent {
        val intent = Intent(context, TriggerAlarmReceiver::class.java).apply {
            action = ACTION_FIRE_TRIGGER
            putExtra(EXTRA_RULE_ID, ruleId)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, ruleId.hashCode(), intent, flags)
    }

    const val ACTION_FIRE_TRIGGER = "dev.skyfall.portal.FIRE_TRIGGER"
    const val EXTRA_RULE_ID = "rule_id"
}
