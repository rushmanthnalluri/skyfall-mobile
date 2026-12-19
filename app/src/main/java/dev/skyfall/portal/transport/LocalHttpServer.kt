package dev.skyfall.portal.transport

import android.content.Context
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.JsonPayloadBuilder
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Embedded HTTP/1.1 control server exposing GET inspection routes and POST action routes
 * guarded by Bearer authentication and strict payload size bounds.
 */
class LocalHttpServer(
    private val context: Context,
    val port: Int,
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val workers: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "SkyfallHttpWorker").apply { isDaemon = true }
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val ss = ServerSocket(port, 50, InetAddress.getByName("127.0.0.1")).apply {
            reuseAddress = true
        }
        serverSocket = ss
        acceptThread = Thread({
            while (running.get()) {
                val client = runCatching { ss.accept() }.getOrNull() ?: break
                workers.execute { handleClient(client) }
            }
        }, "SkyfallHttpAccept-$port").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        workers.shutdownNow()
    }

    fun isRunning(): Boolean = running.get()

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 15_000
            val input = BufferedInputStream(sock.getInputStream())
            val out = sock.getOutputStream()

            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                writeJsonResponse(out, 400, JsonPayloadBuilder.error("Malformed HTTP request line"))
                return
            }

            val httpMethod = parts[0].uppercase()
            val rawTarget = parts[1]
            val qIdx = rawTarget.indexOf('?')
            val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
            val queryStr = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""

            val headers = linkedMapOf<String, String>()
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    headers[key] = value
                }
            }

            val normalizedPath = path.trimStart('/')
            val isPublicPing = httpMethod == "GET" && normalizedPath == "ping"
            if (!isPublicPing) {
                val auth = headers["authorization"].orEmpty()
                val expected = "Bearer ${ConfigStore.authToken}"
                if (auth != expected) {
                    writeJsonResponse(out, 401, JsonPayloadBuilder.error("Unauthorized"))
                    return
                }
            }

            val maxBodyBytes = if (normalizedPath == "files/upload") MAX_UPLOAD_BODY_BYTES else MAX_DEFAULT_BODY_BYTES
            val contentLenHeader = headers["content-length"]
            val bodyBytes = if (contentLenHeader != null) {
                val len = contentLenHeader.toLongOrNull()
                if (len == null || len < 0L) {
                    writeJsonResponse(out, 400, JsonPayloadBuilder.error("Invalid Content-Length"))
                    return
                }
                if (len > maxBodyBytes) {
                    writeJsonResponse(out, 413, JsonPayloadBuilder.error("Request body exceeds limit"))
                    return
                }
                readFixedBytes(input, len.toInt())
            } else {
                ByteArray(0)
            }

            try {
                val params = parseParams(queryStr, bodyBytes, headers["content-type"].orEmpty())
                val outcome = ActionExecutor.execute(context, normalizedPath, params, TransportKind.LOCAL_HTTP)
                when (outcome) {
                    is ActionOutcome.JsonResult -> writeJsonResponse(out, 200, JsonPayloadBuilder.success(outcome.value))
                    is ActionOutcome.BinaryResult -> {
                        val b64 = android.util.Base64.encodeToString(outcome.bytes, android.util.Base64.NO_WRAP)
                        writeJsonResponse(out, 200, JsonPayloadBuilder.success(b64))
                    }
                }
            } catch (e: SecurityException) {
                writeJsonResponse(out, 403, JsonPayloadBuilder.error(e.message ?: "Forbidden"))
            } catch (e: IllegalArgumentException) {
                writeJsonResponse(out, 400, JsonPayloadBuilder.error(e.message ?: "Bad Request"))
            } catch (e: Exception) {
                writeJsonResponse(out, 500, JsonPayloadBuilder.error(e.message ?: "Internal error"))
            }
        }
    }

    private fun parseParams(queryStr: String, bodyBytes: ByteArray, contentType: String): JSONObject {
        val params = JSONObject()
        if (queryStr.isNotBlank()) {
            decodeFormPairs(queryStr, params)
        }
        if (bodyBytes.isNotEmpty()) {
            val bodyText = String(bodyBytes, StandardCharsets.UTF_8).trim()
            if (bodyText == "null") {
                throw IllegalArgumentException("JSON null request body is not allowed")
            }
            if (contentType.contains("application/x-www-form-urlencoded", ignoreCase = true)) {
                decodeFormPairs(bodyText, params)
            } else if (bodyText.startsWith("{")) {
                val json = try { JSONObject(bodyText) }
                catch (_: JSONException) { throw IllegalArgumentException("Malformed JSON request body") }
                val keys = json.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    params.put(k, json.get(k))
                }
            } else if (bodyText.isNotBlank()) {
                throw IllegalArgumentException("Malformed request body")
            }
        }
        return params
    }

    private fun decodeFormPairs(encoded: String, target: JSONObject) {
        for (pair in encoded.split('&')) {
            if (pair.isBlank()) continue
            val eq = pair.indexOf('=')
            val key = URLDecoder.decode(if (eq >= 0) pair.substring(0, eq) else pair, "UTF-8")
            val rawVal = if (eq >= 0) URLDecoder.decode(pair.substring(eq + 1), "UTF-8") else "true"
            val typedVal: Any = when {
                rawVal.equals("true", true) -> true
                rawVal.equals("false", true) -> false
                rawVal.toIntOrNull() != null -> rawVal.toInt()
                rawVal.toDoubleOrNull() != null && rawVal.contains('.') -> rawVal.toDouble()
                else -> rawVal
            }
            target.put(key, typedVal)
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString("UTF-8")
            }
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return out.toString("UTF-8")
    }

    private fun readFixedBytes(input: BufferedInputStream, length: Int): ByteArray {
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buf, offset, length - offset)
            if (read == -1) throw EOFException("Unexpected EOF reading request body")
            offset += read
        }
        return buf
    }

    private fun writeJsonResponse(out: java.io.OutputStream, status: Int, json: JSONObject) {
        val payload = json.toString().toByteArray(StandardCharsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            413 -> "Payload Too Large"
            else -> "Internal Server Error"
        }
        val headers = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${payload.size}\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        out.write(headers)
        out.write(payload)
        out.flush()
    }

    companion object {
        const val MAX_DEFAULT_BODY_BYTES = 1 * 1024 * 1024
        const val MAX_UPLOAD_BODY_BYTES = 24 * 1024 * 1024
    }
}
