package dev.skyfall.portal.deeplinks

import android.content.res.Resources
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin reader for compiled Android binary XML (AXML) manifests.
 * Extracts declared <activity> / <activity-alias> intent-filters for deep-link inspection
 * without launching target apps.
 */
object BinaryManifestReader {

    private const val CHUNK_XML = 0x0003
    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_RESOURCE_MAP = 0x0180
    private const val CHUNK_START_ELEMENT = 0x0102
    private const val CHUNK_END_ELEMENT = 0x0103

    private const val UTF8_FLAG = 0x0100

    private const val TYPE_REFERENCE = 0x01
    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11
    private const val TYPE_INT_BOOLEAN = 0x12

    data class ParsedManifestFilter(
        val activity: String,
        val targetActivity: String?,
        val exported: Boolean?,
        val enabled: Boolean?,
        val permission: String?,
        val actions: List<String>,
        val categories: List<String>,
        val autoVerify: Boolean,
        val dataElements: List<Map<String, String>>,
    ) {
        fun toJson(sourceTag: String, packageName: String): JSONObject = JSONObject().apply {
            put("activity", qualifyComponent(packageName, activity))
            put("targetActivity", targetActivity?.let { qualifyComponent(packageName, it) } ?: JSONObject.NULL)
            put("enabled", enabled ?: true)
            put("exported", exported ?: false)
            put("permission", permission ?: JSONObject.NULL)
            put("actions", JSONArray(actions))
            put("categories", JSONArray(categories))
            put("autoVerify", autoVerify)
            put(
                "data",
                JSONArray().apply {
                    for (entry in dataElements) {
                        put(JSONObject(entry))
                    }
                },
            )
            put("source", sourceTag)
        }

        private fun qualifyComponent(pkg: String, name: String): String {
            return when {
                name.startsWith(".") -> "$pkg$name"
                !name.contains(".") && pkg.isNotBlank() -> "$pkg.$name"
                else -> name
            }
        }
    }

    data class ParseOutcome(
        val filters: List<ParsedManifestFilter>,
        val warnings: List<String>,
    )

    fun parse(
        axmlBytes: ByteArray,
        targetResources: Resources? = null,
        maxFilters: Int = 1000,
    ): ParseOutcome {
        if (axmlBytes.size < 8) {
            return ParseOutcome(emptyList(), listOf("manifest_too_small"))
        }
        val buf = ByteBuffer.wrap(axmlBytes).order(ByteOrder.LITTLE_ENDIAN)
        val fileType = buf.short.toInt() and 0xFFFF
        val fileHeaderSize = buf.short.toInt() and 0xFFFF
        val fileSize = buf.int
        if (fileType != CHUNK_XML || fileSize > axmlBytes.size) {
            return ParseOutcome(emptyList(), listOf("invalid_axml_header"))
        }

        var strings: List<String> = emptyList()
        var resourceIds: IntArray = IntArray(0)
        val warnings = mutableListOf<String>()
        val results = mutableListOf<ParsedManifestFilter>()

        var currentActivity: String? = null
        var currentTargetActivity: String? = null
        var currentExported: Boolean? = null
        var currentEnabled: Boolean? = null
        var currentPermission: String? = null

        var inIntentFilter = false
        var filterActions = mutableListOf<String>()
        var filterCategories = mutableListOf<String>()
        var filterAutoVerify = false
        var filterData = mutableListOf<Map<String, String>>()

        var offset = fileHeaderSize
        while (offset + 8 <= fileSize) {
            val chunkStart = offset
            val chunkType = buf.getShort(chunkStart).toInt() and 0xFFFF
            val chunkHeaderSize = buf.getShort(chunkStart + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(chunkStart + 4)
            if (chunkSize <= 0 || chunkStart + chunkSize > fileSize) {
                warnings.add("truncated_axml_chunk")
                break
            }

            when (chunkType) {
                CHUNK_STRING_POOL -> {
                    strings = parseStringPool(axmlBytes, chunkStart, chunkHeaderSize, chunkSize)
                }
                CHUNK_RESOURCE_MAP -> {
                    val count = (chunkSize - chunkHeaderSize) / 4
                    resourceIds = IntArray(count) { idx ->
                        buf.getInt(chunkStart + chunkHeaderSize + idx * 4)
                    }
                }
                CHUNK_START_ELEMENT -> {
                    val nameIdx = buf.getInt(chunkStart + 20)
                    val tagName = strings.getOrNull(nameIdx).orEmpty()
                    val attrStart = buf.getShort(chunkStart + 24).toInt() and 0xFFFF
                    val attrSize = (buf.getShort(chunkStart + 26).toInt() and 0xFFFF).coerceAtLeast(20)
                    val attrCount = buf.getShort(chunkStart + 28).toInt() and 0xFFFF

                    val attrs = mutableMapOf<String, String>()
                    val baseAttrOffset = chunkStart + 16 + attrStart
                    for (i in 0 until attrCount) {
                        val aOff = baseAttrOffset + i * attrSize
                        if (aOff + 20 > chunkStart + chunkSize) break
                        val aNameIdx = buf.getInt(aOff + 4)
                        val aName = strings.getOrNull(aNameIdx).orEmpty()
                        val rawValIdx = buf.getInt(aOff + 8)
                        val valType = buf.get(aOff + 15).toInt() and 0xFF
                        val valData = buf.getInt(aOff + 16)
                        val resolved = resolveAttrValue(
                            valType = valType,
                            valData = valData,
                            rawValIdx = rawValIdx,
                            strings = strings,
                            targetResources = targetResources,
                            warnings = warnings,
                        )
                        if (aName.isNotEmpty() && resolved != null) {
                            attrs[aName] = resolved
                        }
                    }

                    when (tagName) {
                        "activity", "activity-alias" -> {
                            currentActivity = attrs["name"]
                            currentTargetActivity = attrs["targetActivity"]
                            currentExported = attrs["exported"]?.toBooleanStrictOrNull()
                            currentEnabled = attrs["enabled"]?.toBooleanStrictOrNull()
                            currentPermission = attrs["permission"]
                        }
                        "intent-filter" -> if (currentActivity != null) {
                            inIntentFilter = true
                            filterActions = mutableListOf()
                            filterCategories = mutableListOf()
                            filterAutoVerify = attrs["autoVerify"]?.toBooleanStrictOrNull() ?: false
                            filterData = mutableListOf()
                        }
                        "action" -> if (inIntentFilter) {
                            attrs["name"]?.let { filterActions.add(it) }
                        }
                        "category" -> if (inIntentFilter) {
                            attrs["name"]?.let { filterCategories.add(it) }
                        }
                        "data" -> if (inIntentFilter) {
                            val dataMap = linkedMapOf<String, String>()
                            for (key in DATA_ATTR_KEYS) {
                                attrs[key]?.let { dataMap[key] = it }
                            }
                            if (dataMap.isNotEmpty()) {
                                filterData.add(dataMap)
                            }
                        }
                    }
                }
                CHUNK_END_ELEMENT -> {
                    val nameIdx = buf.getInt(chunkStart + 20)
                    val tagName = strings.getOrNull(nameIdx).orEmpty()
                    when (tagName) {
                        "intent-filter" -> {
                            val act = currentActivity
                            if (inIntentFilter && act != null) {
                                if (filterActions.contains("android.intent.action.VIEW") && results.size < maxFilters) {
                                    results.add(
                                        ParsedManifestFilter(
                                            activity = act,
                                            targetActivity = currentTargetActivity,
                                            exported = currentExported,
                                            enabled = currentEnabled,
                                            permission = currentPermission,
                                            actions = filterActions.toList(),
                                            categories = filterCategories.toList(),
                                            autoVerify = filterAutoVerify,
                                            dataElements = filterData.toList(),
                                        ),
                                    )
                                }
                            }
                            inIntentFilter = false
                        }
                        "activity", "activity-alias" -> {
                            currentActivity = null
                            currentTargetActivity = null
                            currentExported = null
                            currentEnabled = null
                            currentPermission = null
                            inIntentFilter = false
                        }
                    }
                }
            }

            offset = chunkStart + chunkSize
        }

        // Keep reference to resourceIds to avoid unused warnings; future expansion can inspect attr IDs.
        @Suppress("UNUSED_VARIABLE")
        val unusedMapSize = resourceIds.size

        return ParseOutcome(results, warnings.distinct())
    }

    private fun resolveAttrValue(
        valType: Int,
        valData: Int,
        rawValIdx: Int,
        strings: List<String>,
        targetResources: Resources?,
        warnings: MutableList<String>,
    ): String? {
        return when (valType) {
            TYPE_STRING -> strings.getOrNull(valData) ?: strings.getOrNull(rawValIdx)
            TYPE_INT_BOOLEAN -> if (valData != 0) "true" else "false"
            TYPE_INT_DEC -> valData.toString()
            TYPE_INT_HEX -> "0x" + valData.toUInt().toString(16)
            TYPE_REFERENCE -> {
                if (valData == 0) return null
                if (targetResources != null) {
                    val resolved = runCatching { targetResources.getString(valData) }.getOrNull()
                    if (resolved != null) return resolved
                    warnings.add("unresolved_resource_reference")
                }
                "@0x" + valData.toUInt().toString(16)
            }
            else -> strings.getOrNull(rawValIdx)
        }
    }

    private fun parseStringPool(
        data: ByteArray,
        chunkStart: Int,
        headerSize: Int,
        chunkSize: Int,
    ): List<String> {
        if (chunkStart + 28 > data.size) return emptyList()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val stringCount = buf.getInt(chunkStart + 8)
        val flags = buf.getInt(chunkStart + 16)
        val stringsStart = buf.getInt(chunkStart + 20)
        val isUtf8 = (flags and UTF8_FLAG) != 0

        val poolStart = chunkStart + stringsStart
        val offsetsStart = chunkStart + headerSize
        val result = ArrayList<String>(stringCount.coerceIn(0, 20000))

        for (i in 0 until stringCount) {
            if (offsetsStart + i * 4 + 4 > chunkStart + chunkSize) break
            val strRelOffset = buf.getInt(offsetsStart + i * 4)
            var pos = poolStart + strRelOffset
            if (pos < poolStart || pos >= chunkStart + chunkSize) {
                result.add("")
                continue
            }
            if (isUtf8) {
                // Skip UTF-16 char length (1-2 bytes)
                val u16 = data[pos].toInt() and 0xFF
                pos += if ((u16 and 0x80) != 0) 2 else 1
                if (pos >= chunkStart + chunkSize) {
                    result.add("")
                    continue
                }
                val b1 = data[pos].toInt() and 0xFF
                val byteLen = if ((b1 and 0x80) != 0 && pos + 1 < chunkStart + chunkSize) {
                    val b2 = data[pos + 1].toInt() and 0xFF
                    pos += 2
                    ((b1 and 0x7F) shl 8) or b2
                } else {
                    pos += 1
                    b1
                }
                val safeLen = byteLen.coerceIn(0, (chunkStart + chunkSize - pos).coerceAtLeast(0))
                result.add(String(data, pos, safeLen, StandardCharsets.UTF_8))
            } else {
                if (pos + 2 > chunkStart + chunkSize) {
                    result.add("")
                    continue
                }
                val u1 = buf.getShort(pos).toInt() and 0xFFFF
                val charLen = if ((u1 and 0x8000) != 0 && pos + 4 <= chunkStart + chunkSize) {
                    val u2 = buf.getShort(pos + 2).toInt() and 0xFFFF
                    pos += 4
                    ((u1 and 0x7FFF) shl 16) or u2
                } else {
                    pos += 2
                    u1
                }
                val byteLen = (charLen * 2).coerceIn(0, (chunkStart + chunkSize - pos).coerceAtLeast(0))
                result.add(String(data, pos, byteLen, StandardCharsets.UTF_16LE))
            }
        }
        return result
    }

    private val DATA_ATTR_KEYS = listOf(
        "scheme",
        "host",
        "port",
        "path",
        "pathPrefix",
        "pathPattern",
        "pathAdvancedPattern",
        "pathSuffix",
        "mimeType",
    )
}
