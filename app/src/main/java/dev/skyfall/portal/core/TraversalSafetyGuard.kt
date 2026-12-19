package dev.skyfall.portal.core

import java.util.Collections
import java.util.IdentityHashMap

/**
 * Guards recursive UI hierarchy traversal against deep view nesting, cyclic node graphs,
 * excessive node counts, and long traversal stalls.
 */
class TraversalSafetyGuard(
    private val maxDepth: Int = DEFAULT_MAX_DEPTH,
    private val maxVisits: Int = DEFAULT_MAX_VISITS,
    private val maxDurationMs: Long = DEFAULT_MAX_DURATION_MS,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val maxChildReads: Int = DEFAULT_MAX_VISITS * 2,
) {
    private val startMs: Long = clockMs()
    private val visited: MutableSet<Any> = Collections.newSetFromMap(IdentityHashMap())
    private var childReads = 0
    var visitCount: Int = 0
        private set
    var truncated: Boolean = false
        private set
    var truncationReason: String? = null
        private set

    fun canVisit(nodeToken: Any, depth: Int): Boolean {
        if (depth > maxDepth) {
            markTruncated("max_depth_exceeded")
            return false
        }
        if (!hasBudget()) return false
        if (!visited.add(nodeToken)) {
            return false
        }
        visitCount++
        return true
    }

    fun canReadChild(): Boolean {
        if (!hasBudget()) return false
        if (childReads >= maxChildReads) {
            markTruncated("max_child_reads_exceeded")
            return false
        }
        childReads++
        return true
    }

    private fun hasBudget(): Boolean {
        if (truncated) return false
        if (visitCount >= maxVisits) {
            markTruncated("max_visits_exceeded")
            return false
        }
        if (clockMs() - startMs > maxDurationMs) {
            markTruncated("timeout_exceeded")
            return false
        }
        return true
    }

    private fun markTruncated(reason: String) {
        if (!truncated) {
            truncated = true
            truncationReason = reason
        }
    }

    companion object {
        const val DEFAULT_MAX_DEPTH = 48
        const val DEFAULT_MAX_VISITS = 2000
        const val DEFAULT_MAX_DURATION_MS = 1200L
    }
}
