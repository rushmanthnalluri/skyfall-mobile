package dev.skyfall.portal.triggers

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.events.DeviceEvent
import dev.skyfall.portal.events.DeviceEventBus
import dev.skyfall.portal.events.DeviceEventType
import dev.skyfall.portal.events.SkyfallNotificationListener
import dev.skyfall.portal.transport.ReverseUplinkService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Orchestrates trigger rule lifecycle, validation, evaluation against live DeviceEvents,
 * cooldown/max-run enforcement, run history logging, and execution dispatch.
 */
object TriggerEngine {

    private lateinit var store: TriggerStore
    private lateinit var appContext: Context
    private val rules = CopyOnWriteArrayList<TriggerRule>()
    private val runs = CopyOnWriteArrayList<TriggerRunRecord>()
    private val queueExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SkyfallTriggerQueue").apply { isDaemon = true }
    }

    val eventListener = DeviceEventBus.Listener { event ->
        onDeviceEvent(event)
    }

    @Synchronized
    fun init(context: Context) {
        if (::store.isInitialized) return
        appContext = context.applicationContext
        store = TriggerStore(appContext.filesDir)
        rules.clear()
        rules.addAll(store.loadRules())
        runs.clear()
        runs.addAll(store.loadRuns())
        TriggerScheduler.rescheduleAll(appContext, rules)
    }

    /** Isolated initializer for pure JVM / Robolectric unit tests. */
    @Synchronized
    fun initForTesting(dir: File, context: Context? = null) {
        if (context != null) appContext = context
        store = TriggerStore(dir)
        rules.clear()
        rules.addAll(store.loadRules())
        runs.clear()
        runs.addAll(store.loadRuns())
    }

    fun catalog(): JSONObject = JSONObject().apply {
        put("schemaVersion", TriggerJson.CURRENT_SCHEMA_VERSION)
        put("eventTypes", JSONArray(DeviceEventType.entries.map { it.name }))
        put("triggerSources", JSONArray(TriggerSource.entries.map { it.name }))
        put("runDispositions", JSONArray(TriggerDisposition.entries.map { it.name }))
        put("stringMatchModes", JSONArray(StringMatchMode.entries.map { it.name }))
        put("networkTypes", JSONArray(listOf("WIFI", "CELLULAR", "ETHERNET", "VPN", "NONE")))
        put("thresholdComparisons", JSONArray(ThresholdComparison.entries.map { it.name }))
        put("sourceMetadata", JSONArray().apply {
            for (src in TriggerSource.entries) {
                put(JSONObject().apply {
                    put("source", src.name)
                    put("timeBased", src.isTimeBased)
                    put("supportsCooldown", !src.isTimeBased)
                })
            }
        })
    }

    fun status(context: Context): JSONObject {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val exactAlarm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am?.canScheduleExactAlarms() ?: false
        } else {
            true
        }
        return JSONObject().apply {
            put("accessibilityServiceConnected", StateHub.isAccessibilityReady())
            put("notificationAccessEnabled", SkyfallNotificationListener.isConnected)
            put(
                "receiveSmsGranted",
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
                    PackageManager.PERMISSION_GRANTED,
            )
            put(
                "readContactsGranted",
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
                    PackageManager.PERMISSION_GRANTED,
            )
            put("exactAlarmAvailable", exactAlarm)
            put("ruleCount", rules.size)
            put("runCount", runs.size)
            put("schemaVersion", TriggerJson.CURRENT_SCHEMA_VERSION)
        }
    }

    fun listRules(): List<TriggerRule> = rules.toList()

    fun getRule(ruleId: String): TriggerRule? = rules.firstOrNull { it.id == ruleId }

    @Synchronized
    fun saveRule(rule: TriggerRule): TriggerRule {
        val errors = TriggerValidator.validate(rule)
        if (errors.isNotEmpty()) {
            throw IllegalArgumentException(errors.joinToString("; "))
        }
        val now = System.currentTimeMillis()
        val existingIdx = rules.indexOfFirst { it.id == rule.id }
        val persisted = if (existingIdx >= 0) {
            val prev = rules[existingIdx]
            rule.copy(
                createdAt = prev.createdAt,
                updatedAt = now,
                launchCount = rule.launchCount.coerceAtLeast(prev.launchCount),
                lastFiredAt = rule.lastFiredAt ?: prev.lastFiredAt,
            ).also { rules[existingIdx] = it }
        } else {
            rule.copy(createdAt = now, updatedAt = now).also { rules.add(0, it) }
        }
        store.saveRules(rules.toList())
        if (::appContext.isInitialized) {
            TriggerScheduler.scheduleRule(appContext, persisted)
        }
        return persisted
    }

    @Synchronized
    fun deleteRule(ruleId: String): Boolean {
        val removed = rules.removeAll { it.id == ruleId }
        if (removed) {
            store.saveRules(rules.toList())
            if (::appContext.isInitialized) {
                TriggerScheduler.cancelRule(appContext, ruleId)
            }
        }
        return removed
    }

    @Synchronized
    fun setEnabled(ruleId: String, enabled: Boolean): TriggerRule {
        val idx = rules.indexOfFirst { it.id == ruleId }
        if (idx < 0) throw IllegalArgumentException("Trigger rule not found: $ruleId")
        val updated = rules[idx].copy(enabled = enabled, updatedAt = System.currentTimeMillis())
        rules[idx] = updated
        store.saveRules(rules.toList())
        if (::appContext.isInitialized) {
            TriggerScheduler.scheduleRule(appContext, updated)
        }
        return updated
    }

    fun testRule(ruleId: String): TriggerRunRecord {
        val rule = getRule(ruleId) ?: throw IllegalArgumentException("Trigger rule not found: $ruleId")
        return executeRule(rule, event = null, isTest = true)
    }

    fun fireScheduledRule(ruleId: String) {
        val rule = getRule(ruleId) ?: return
        if (!rule.enabled) return
        queueExecutor.execute {
            executeRule(rule, event = null, isTest = false)
            if (rule.source == TriggerSource.TIME_DAILY || rule.source == TriggerSource.TIME_WEEKLY) {
                if (::appContext.isInitialized) {
                    TriggerScheduler.scheduleRule(appContext, rule)
                }
            }
        }
    }

    fun listRuns(limit: Int = 50): List<TriggerRunRecord> {
        return runs.take(limit.coerceIn(1, TriggerStore.MAX_RUNS_STORED))
    }

    @Synchronized
    fun deleteRun(runId: String): Boolean {
        val removed = runs.removeAll { it.runId == runId }
        if (removed) store.saveRuns(runs.toList())
        return removed
    }

    @Synchronized
    fun clearRuns() {
        runs.clear()
        store.saveRuns(emptyList())
    }

    private fun onDeviceEvent(event: DeviceEvent) {
        val snapshot = rules.toList()
        for (rule in snapshot) {
            if (!TriggerMatcher.matches(rule, event)) continue
            queueExecutor.execute {
                executeRule(rule, event, isTest = false)
            }
        }
    }

    @Synchronized
    internal fun executeRule(rule: TriggerRule, event: DeviceEvent?, isTest: Boolean): TriggerRunRecord {
        val now = System.currentTimeMillis()
        val latest = getRule(rule.id) ?: rule
        val rendered = TriggerTemplateRenderer.render(latest.promptTemplate, latest, event)

        if (!isTest) {
            if (latest.maxLaunchCount != null && latest.launchCount >= latest.maxLaunchCount) {
                return recordRun(
                    TriggerRunRecord(
                        ruleId = latest.id,
                        ruleName = latest.name,
                        source = latest.source,
                        disposition = TriggerDisposition.SKIPPED_MAX_RUNS,
                        renderedPrompt = rendered,
                        isTest = false,
                        timestamp = now,
                    ),
                )
            }
            val lastFired = latest.lastFiredAt
            if (!latest.source.isTimeBased && latest.cooldownSeconds > 0 && lastFired != null) {
                val elapsedSec = (now - lastFired) / 1000L
                if (elapsedSec < latest.cooldownSeconds) {
                    return recordRun(
                        TriggerRunRecord(
                            ruleId = latest.id,
                            ruleName = latest.name,
                            source = latest.source,
                            disposition = TriggerDisposition.SKIPPED_COOLDOWN,
                            renderedPrompt = rendered,
                            isTest = false,
                            timestamp = now,
                        ),
                    )
                }
            }
        }

        val dispatchResult = runCatching {
            val payload = JSONObject().apply {
                put("method", "triggers/fired")
                put("params", JSONObject().apply {
                    put("ruleId", latest.id)
                    put("ruleName", latest.name)
                    put("source", latest.source.name)
                    put("prompt", rendered)
                    put("isTest", isTest)
                    put("timestamp", now)
                })
            }
            ReverseUplinkService.sendUnsolicitedJson(payload.toString())
        }

        if (!isTest) {
            val idx = rules.indexOfFirst { it.id == latest.id }
            if (idx >= 0) {
                rules[idx] = rules[idx].copy(
                    launchCount = rules[idx].launchCount + 1,
                    lastFiredAt = now,
                    updatedAt = now,
                )
                store.saveRules(rules.toList())
            }
        }

        return recordRun(
            TriggerRunRecord(
                ruleId = latest.id,
                ruleName = latest.name,
                source = latest.source,
                disposition = if (dispatchResult.isSuccess) TriggerDisposition.DISPATCHED else TriggerDisposition.FAILED,
                renderedPrompt = rendered,
                isTest = isTest,
                timestamp = now,
                error = dispatchResult.exceptionOrNull()?.message,
            ),
        )
    }

    @Synchronized
    private fun recordRun(record: TriggerRunRecord): TriggerRunRecord {
        runs.add(0, record)
        while (runs.size > TriggerStore.MAX_RUNS_STORED) {
            runs.removeAt(runs.size - 1)
        }
        store.saveRuns(runs.toList())
        return record
    }
}
