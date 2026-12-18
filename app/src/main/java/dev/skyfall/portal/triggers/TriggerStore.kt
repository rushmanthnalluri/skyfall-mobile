package dev.skyfall.portal.triggers

import org.json.JSONArray
import java.io.File

/**
 * Atomic JSON storage for trigger rules and bounded execution history.
 */
class TriggerStore(private val baseDir: File) {

    private val rulesFile = File(baseDir, "skyfall_trigger_rules.json")
    private val runsFile = File(baseDir, "skyfall_trigger_runs.json")

    @Synchronized
    fun loadRules(): List<TriggerRule> {
        if (!rulesFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(rulesFile.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    add(TriggerRule.fromJson(arr.getJSONObject(i)))
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveRules(rules: List<TriggerRule>) {
        baseDir.mkdirs()
        val arr = JSONArray().apply {
            for (r in rules) put(r.toJson())
        }
        atomicWrite(rulesFile, arr.toString(2))
    }

    @Synchronized
    fun loadRuns(): List<TriggerRunRecord> {
        if (!runsFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(runsFile.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    add(TriggerRunRecord.fromJson(arr.getJSONObject(i)))
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveRuns(runs: List<TriggerRunRecord>) {
        baseDir.mkdirs()
        val trimmed = runs.take(MAX_RUNS_STORED)
        val arr = JSONArray().apply {
            for (r in trimmed) put(r.toJson())
        }
        atomicWrite(runsFile, arr.toString(2))
    }

    private fun atomicWrite(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }

    companion object {
        const val MAX_RUNS_STORED = 200
    }
}
