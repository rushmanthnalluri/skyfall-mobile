package dev.skyfall.portal.files

import android.content.Context
import android.os.Build
import android.os.Environment
import android.util.Base64
import dev.skyfall.portal.model.FileEntry
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Provides sandboxed/external storage file browsing, binary upload/download, and HTTP fetch/push.
 */
object DeviceFileBridge {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    fun isSupportedOnApi(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    fun resolveTarget(context: Context, rawPath: String): File {
        val cleaned = rawPath.trim()
        if (cleaned.isEmpty()) {
            return defaultRoot(context)
        }
        val candidate = File(cleaned)
        val resolved = if (candidate.isAbsolute) {
            candidate.canonicalFile
        } else {
            File(defaultRoot(context), cleaned).canonicalFile
        }
        if (resolved.path.contains("..")) {
            throw SecurityException("Invalid path traversal")
        }
        return resolved
    }

    fun list(context: Context, path: String): JSONObject {
        val dir = resolveTarget(context, path)
        if (!dir.exists()) throw IllegalArgumentException("Path does not exist: ${dir.absolutePath}")
        if (!dir.isDirectory) throw IllegalArgumentException("Path is not a directory: ${dir.absolutePath}")

        val items = dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            .orEmpty()
            .map {
                FileEntry(
                    name = it.name,
                    path = it.absolutePath,
                    isDirectory = it.isDirectory,
                    sizeBytes = if (it.isDirectory) 0L else it.length(),
                    lastModifiedMs = it.lastModified(),
                )
            }

        return JSONObject().apply {
            put("path", dir.absolutePath)
            put("hasAllFilesAccess", hasAllFilesAccess())
            put("entries", JSONArray().apply { items.forEach { put(it.toJson()) } })
        }
    }

    fun readBytes(context: Context, path: String): ByteArray {
        val file = resolveTarget(context, path)
        if (!file.exists() || !file.isFile) {
            throw IllegalArgumentException("File does not exist: ${file.absolutePath}")
        }
        return file.readBytes()
    }

    fun uploadBase64(context: Context, path: String, base64Data: String): JSONObject {
        val bytes = Base64.decode(base64Data, Base64.DEFAULT)
        return writeBytes(context, path, bytes)
    }

    fun writeBytes(context: Context, path: String, bytes: ByteArray): JSONObject {
        val file = resolveTarget(context, path)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        return JSONObject().apply {
            put("path", file.absolutePath)
            put("bytesWritten", bytes.size)
        }
    }

    fun delete(context: Context, path: String): JSONObject {
        val target = resolveTarget(context, path)
        if (!target.exists()) throw IllegalArgumentException("Path does not exist: ${target.absolutePath}")
        val deleted = if (target.isDirectory) target.deleteRecursively() else target.delete()
        return JSONObject().apply {
            put("path", target.absolutePath)
            put("deleted", deleted)
        }
    }

    fun fetchFromUrl(context: Context, url: String, path: String): JSONObject {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Download failed with HTTP ${resp.code}")
            }
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            return writeBytes(context, path, bytes).put("sourceUrl", url)
        }
    }

    fun pushToUrl(context: Context, url: String, path: String): JSONObject {
        val file = resolveTarget(context, path)
        if (!file.exists() || !file.isFile) {
            throw IllegalArgumentException("File does not exist: ${file.absolutePath}")
        }
        val body = file.asRequestBody("application/octet-stream".toMediaTypeOrNull())
        val req = Request.Builder().url(url).put(body).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Upload failed with HTTP ${resp.code}")
            }
            return JSONObject().apply {
                put("path", file.absolutePath)
                put("url", url)
                put("httpStatus", resp.code)
                put("bytesSent", file.length())
            }
        }
    }

    private fun defaultRoot(context: Context): File {
        return if (hasAllFilesAccess()) {
            Environment.getExternalStorageDirectory()
        } else {
            context.getExternalFilesDir(null) ?: context.filesDir
        }
    }
}
