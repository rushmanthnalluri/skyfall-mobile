package dev.skyfall.portal.deeplinks

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * Inspects installed application manifests for deep-link declarations and resolves
 * candidate URIs via Android's PackageManager without launching target apps.
 */
object DeepLinkInspector {

    private const val MAX_APKS = 128
    private const val MAX_MANIFEST_BYTES = 4 * 1024 * 1024
    private const val MAX_TOTAL_MANIFEST_BYTES = 16 * 1024 * 1024

    fun discoverManifestLinks(context: Context, packageName: String): JSONObject {
        val pm = context.packageManager
        val appInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        }.getOrNull() ?: throw IllegalArgumentException("Package is not installed or not visible to Skyfall: $packageName")

        val pkgInfo: PackageInfo? = runCatching {
            val flags = PackageManager.GET_ACTIVITIES
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, flags)
            }
        }.getOrNull()

        val targetRes = runCatching { pm.getResourcesForApplication(appInfo) }.getOrNull()
        val apkPaths = buildList {
            appInfo.sourceDir?.let { add("base" to it) }
            appInfo.splitSourceDirs?.forEachIndexed { idx, path ->
                add("split:$idx" to path)
            }
        }.take(MAX_APKS)

        val allFilters = JSONArray()
        val warnings = mutableSetOf<String>()
        var declarationsComplete = true
        var totalBytesRead = 0

        for ((sourceTag, apkPath) in apkPaths) {
            val apkFile = File(apkPath)
            if (!apkFile.exists()) {
                warnings.add("unreadable_apk_$sourceTag")
                declarationsComplete = false
                continue
            }
            val manifestBytes = readManifestFromApk(apkFile, warnings)
            if (manifestBytes == null) {
                declarationsComplete = false
                continue
            }
            totalBytesRead += manifestBytes.size
            if (totalBytesRead > MAX_TOTAL_MANIFEST_BYTES) {
                warnings.add("manifest_total_budget_exceeded")
                declarationsComplete = false
                break
            }

            val parsed = BinaryManifestReader.parse(manifestBytes, targetRes)
            warnings.addAll(parsed.warnings)
            for (filter in parsed.filters) {
                val json = filter.toJson(sourceTag, packageName)
                val activityName = json.getString("activity")
                val activityMeta = pkgInfo?.activities?.firstOrNull { it.name == activityName }
                val compEnabled = runCatching {
                    val state = pm.getComponentEnabledSetting(ComponentName(packageName, activityName))
                    when (state) {
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                        -> false
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                        else -> activityMeta?.enabled ?: json.optBoolean("enabled", true)
                    }
                }.getOrDefault(json.optBoolean("enabled", true))

                val exported = activityMeta?.exported ?: json.optBoolean("exported", false)
                val hasDefault = filter.categories.contains(Intent.CATEGORY_DEFAULT)
                val sameUid = appInfo.uid == android.os.Process.myUid()
                val callable = compEnabled && hasDefault && (exported || sameUid)

                json.put("enabled", compEnabled)
                json.put("exported", exported)
                json.put("callable", callable)
                allFilters.put(json)
            }
        }

        val versionCode = if (pkgInfo != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()
        } else 0L

        return JSONObject().apply {
            put("package", packageName)
            put("versionCode", versionCode)
            put("lastUpdateTime", pkgInfo?.lastUpdateTime ?: 0L)
            put("scope", "manifest")
            put("declarationsComplete", declarationsComplete)
            put("filters", allFilters)
            put("warnings", JSONArray(warnings.toList()))
            put(
                "limitations",
                JSONArray(listOf("runtime_routes_not_enumerated", "dynamic_app_link_rules_not_evaluated")),
            )
        }
    }

    fun resolveCandidateUri(
        context: Context,
        packageName: String,
        deepLink: String,
        action: String = Intent.ACTION_VIEW,
    ): JSONObject {
        val pm = context.packageManager
        val appInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        }.getOrNull() ?: throw IllegalArgumentException("Package is not installed or not visible to Skyfall: $packageName")

        val parsedUri = Uri.parse(deepLink)
        if (!parsedUri.isAbsolute || parsedUri.scheme.isNullOrBlank()) {
            throw IllegalArgumentException("deepLink must be an absolute URI")
        }

        val warnings = mutableListOf<String>()
        val isExposedFileUri = parsedUri.scheme.equals("file", ignoreCase = true) &&
            !(parsedUri.path ?: "").startsWith("/system/")
        if (isExposedFileUri) {
            warnings.add("file_uri_exposed")
        }

        val intent = Intent(action.ifBlank { Intent.ACTION_VIEW }, parsedUri).apply {
            setPackage(packageName)
            addCategory(Intent.CATEGORY_DEFAULT)
        }

        val flags = PackageManager.GET_RESOLVED_FILTER or PackageManager.MATCH_DEFAULT_ONLY
        val resolvedList = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, flags)
        }

        val matches = JSONArray()
        var anyCallable = false
        val sameUid = appInfo.uid == android.os.Process.myUid()

        for (ri in resolvedList) {
            val ai = ri.activityInfo ?: continue
            val enabled = ai.isEnabled
            val exported = ai.exported
            val callable = !isExposedFileUri && enabled && (exported || sameUid)
            if (callable) anyCallable = true

            val filterObj = JSONObject()
            val rf = ri.filter
            if (rf != null) {
                filterObj.put("actions", JSONArray().apply {
                    for (i in 0 until rf.countActions()) put(rf.getAction(i))
                })
                filterObj.put("categories", JSONArray().apply {
                    for (i in 0 until rf.countCategories()) put(rf.getCategory(i))
                })
                filterObj.put("schemes", JSONArray().apply {
                    for (i in 0 until rf.countDataSchemes()) put(rf.getDataScheme(i))
                })
                filterObj.put("mimeTypes", JSONArray().apply {
                    for (i in 0 until rf.countDataTypes()) put(rf.getDataType(i))
                })
                filterObj.put("authorities", JSONArray().apply {
                    for (i in 0 until rf.countDataAuthorities()) {
                        val auth = rf.getDataAuthority(i)
                        put(JSONObject().put("host", auth.host).put("port", if (auth.port >= 0) auth.port else JSONObject.NULL))
                    }
                })
                filterObj.put("paths", JSONArray().apply {
                    for (i in 0 until rf.countDataPaths()) {
                        val p = rf.getDataPath(i)
                        put(JSONObject().put("type", p.type).put("value", p.path))
                    }
                })
            }

            matches.put(
                JSONObject().apply {
                    put("activity", ai.name)
                    put("enabled", enabled)
                    put("exported", exported)
                    put("permission", ai.permission ?: JSONObject.NULL)
                    put("callable", callable)
                    put("filter", filterObj)
                },
            )
        }

        return JSONObject().apply {
            put("package", packageName)
            put("scope", "android_intent_resolution")
            put("canResolve", anyCallable)
            put("navigationVerified", false)
            put("matches", matches)
            put("warnings", JSONArray(warnings))
        }
    }

    private fun readManifestFromApk(apkFile: File, warnings: MutableSet<String>): ByteArray? {
        return runCatching {
            ZipFile(apkFile).use { zip ->
                val entry = zip.getEntry("AndroidManifest.xml") ?: run {
                    warnings.add("missing_manifest_entry")
                    return null
                }
                if (entry.size > MAX_MANIFEST_BYTES) {
                    warnings.add("manifest_exceeds_4mib_cap")
                    return null
                }
                zip.getInputStream(entry).use { it.readBytes() }
            }
        }.getOrElse {
            warnings.add("failed_to_read_apk_zip")
            null
        }
    }
}
