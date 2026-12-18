package dev.skyfall.portal.core

import org.json.JSONObject

/**
 * Standard Skyfall JSON envelope builders for HTTP, WebSocket RPC, and ContentProvider responses.
 */
object JsonPayloadBuilder {

    fun success(result: Any?): JSONObject = JSONObject().apply {
        put("status", "success")
        put("result", result ?: JSONObject.NULL)
    }

    fun error(message: String): JSONObject = JSONObject().apply {
        put("status", "error")
        put("error", message)
    }

    fun rpcSuccess(id: Any?, result: Any?): JSONObject = JSONObject().apply {
        if (id != null) put("id", id)
        put("status", "success")
        put("result", result ?: JSONObject.NULL)
    }

    fun rpcError(id: Any?, message: String): JSONObject = JSONObject().apply {
        if (id != null) put("id", id)
        put("status", "error")
        put("error", message)
    }
}
