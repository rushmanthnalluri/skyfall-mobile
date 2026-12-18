package dev.skyfall.portal.config

import java.net.URI

/**
 * Normalizes and sanitizes WebSocket endpoints, tokens, and diagnostic strings.
 */
object EndpointNormalizer {

    fun normalizeWsUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("https://", ignoreCase = true) ->
                "wss://" + trimmed.substring("https://".length)
            trimmed.startsWith("http://", ignoreCase = true) ->
                "ws://" + trimmed.substring("http://".length)
            !trimmed.contains("://") -> "wss://$trimmed"
            else -> trimmed
        }
    }

    fun expandDeviceTemplate(url: String, deviceId: String): String {
        return normalizeWsUrl(url).replace("{deviceId}", deviceId)
    }

    fun isValidWsUrl(url: String): Boolean {
        if (url.isBlank()) return false
        return try {
            val uri = URI(url)
            val scheme = uri.scheme?.lowercase()
            (scheme == "ws" || scheme == "wss") && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun normalizeToken(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("Bearer ", ignoreCase = true)) {
            trimmed.substring("Bearer ".length).trim()
        } else {
            trimmed
        }
    }

    fun redactSecrets(input: String): String {
        return input
            .replace(Regex("(token=)[^&\\s]+", RegexOption.IGNORE_CASE), "$1***")
            .replace(Regex("(Bearer\\s+)\\S+", RegexOption.IGNORE_CASE), "$1***")
    }
}
