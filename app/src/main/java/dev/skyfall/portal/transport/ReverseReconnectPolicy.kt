package dev.skyfall.portal.transport

import kotlin.math.min

/**
 * Computes capped exponential reconnect backoff delays for ReverseUplinkService.
 */
object ReverseReconnectPolicy {

    const val INITIAL_DELAY_MS = 1_000L
    const val MAX_DELAY_MS = 30_000L

    fun nextDelayMs(attempt: Int): Long {
        if (attempt <= 0) return INITIAL_DELAY_MS
        val shift = attempt.coerceAtMost(10)
        val delay = INITIAL_DELAY_MS shl shift
        return min(delay, MAX_DELAY_MS)
    }
}
