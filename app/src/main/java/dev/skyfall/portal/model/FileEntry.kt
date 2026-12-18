package dev.skyfall.portal.model

import org.json.JSONObject

data class FileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("path", path)
        put("isDirectory", isDirectory)
        put("size", sizeBytes)
        put("lastModified", lastModifiedMs)
    }
}
