package dev.skyfall.portal.core

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Resolves visible interactive application windows, excluding Skyfall's own
 * accessibility overlay while keeping popups, dialogs, and IME windows when relevant.
 */
object AccessibilityWindowResolver {

    data class ResolvedWindows(
        val roots: List<AccessibilityNodeInfo>,
        val activePackage: String,
        val activeActivity: String,
        val keyboardVisible: Boolean,
    )

    fun resolve(service: AccessibilityService, ownPackage: String): ResolvedWindows {
        val windows = runCatching { service.windows }.getOrNull().orEmpty()
        val roots = mutableListOf<AccessibilityNodeInfo>()
        var activePackage = ""
        var keyboardVisible = false

        val sorted = windows.sortedByDescending { windowPriority(it) }
        for (window in sorted) {
            if (window.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) {
                continue
            }
            if (window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                keyboardVisible = true
                continue
            }
            val root = runCatching { window.root }.getOrNull() ?: continue
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg == ownPackage && window.type == AccessibilityWindowInfo.TYPE_SYSTEM) {
                continue
            }
            if (activePackage.isEmpty() && window.isActive && pkg.isNotBlank()) {
                activePackage = pkg
            }
            roots.add(root)
        }

        if (roots.isEmpty()) {
            val activeRoot = runCatching { service.rootInActiveWindow }.getOrNull()
            if (activeRoot != null) {
                roots.add(activeRoot)
                if (activePackage.isEmpty()) {
                    activePackage = activeRoot.packageName?.toString().orEmpty()
                }
            }
        }

        if (activePackage.isEmpty() && roots.isNotEmpty()) {
            activePackage = roots.first().packageName?.toString().orEmpty()
        }

        return ResolvedWindows(
            roots = roots,
            activePackage = activePackage,
            activeActivity = "",
            keyboardVisible = keyboardVisible,
        )
    }

    private fun windowPriority(window: AccessibilityWindowInfo): Int {
        var score = 0
        if (window.isActive) score += 100
        if (window.isFocused) score += 50
        when (window.type) {
            AccessibilityWindowInfo.TYPE_APPLICATION -> score += 20
            AccessibilityWindowInfo.TYPE_SYSTEM -> score += 10
            else -> Unit
        }
        return score
    }
}
