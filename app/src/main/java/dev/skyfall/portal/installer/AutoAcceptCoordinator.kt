package dev.skyfall.portal.installer

import android.view.accessibility.AccessibilityNodeInfo
import dev.skyfall.portal.config.ConfigStore

/**
 * Optional accessibility-assisted auto-confirmation helper for explicit user-approved
 * system consent dialogs (MediaProjection screen capture, package installation, audio prompt).
 */
object AutoAcceptCoordinator {

    private var lastAutoClickMs: Long = 0L

    fun inspectAndAutoConfirm(
        root: AccessibilityNodeInfo?,
        ownPackage: String,
    ) {
        if (root == null) return
        val pkg = root.packageName?.toString().orEmpty()
        val now = System.currentTimeMillis()
        if (now - lastAutoClickMs < 750L) return

        val shouldHandleScreenShare = ConfigStore.autoAcceptScreenShare &&
            (pkg == "com.android.systemui" || pkg == ownPackage || pkg.contains("permissioncontroller"))
        val shouldHandleInstall = ConfigStore.autoAcceptInstall &&
            (pkg == "com.android.packageinstaller" || pkg == "com.google.android.packageinstaller")

        if (!shouldHandleScreenShare && !shouldHandleInstall) return

        val targets = mutableListOf<String>()
        if (shouldHandleScreenShare) {
            targets.addAll(listOf("Start now", "Allow", "While using the app", "Share screen"))
        }
        if (shouldHandleInstall) {
            targets.addAll(listOf("Install", "Update"))
        }

        for (label in targets) {
            val matches = runCatching { root.findAccessibilityNodeInfosByText(label) }.getOrNull().orEmpty()
            val clickable = matches.firstOrNull {
                it.isClickable && it.isEnabled &&
                    it.text?.toString()?.equals(label, ignoreCase = true) == true
            }
            if (clickable != null) {
                lastAutoClickMs = now
                clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
        }
    }
}
