package dev.skyfall.portal.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.voice.Sessions
import dev.skyfall.portal.events.SystemStateMonitor
import dev.skyfall.portal.installer.AutoAcceptCoordinator
import dev.skyfall.portal.overlay.ElementOverlayManager

/**
 * Primary Skyfall Accessibility Service bridging live UI window inspection,
 * real-time bounding-box overlay rendering, synthetic gestures, and local API hosting.
 */
class SkyfallAccessibilityService : AccessibilityService() {

    private var stateMonitor: SystemStateMonitor? = null
    private var overlay: ElementOverlayManager? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        ConfigStore.init(this)
        StateHub.accessibilityService = this

        val mgr = ElementOverlayManager(this, useAccessibilityOverlayType = true)
        overlay = mgr
        StateHub.overlayManager = mgr
        if (ConfigStore.overlayEnabled) {
            mgr.attach()
        }

        val monitor = SystemStateMonitor(this).also { it.start() }
        stateMonitor = monitor

        ServerLifecycleManager.syncLocalServers(this)
        StateHub.refreshOverlay(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg.isNotBlank()) {
            if (pkg != packageName) {
                stateMonitor?.onForegroundPackageObserved(pkg)
            }
            val cls = event.className?.toString().orEmpty()
            if (cls.isNotBlank()) {
                StateHub.currentForegroundActivity = cls
            }
            AutoAcceptCoordinator.inspectAndAutoConfirm(rootInActiveWindow, packageName)
        }
        if (ConfigStore.overlayEnabled) {
            StateHub.refreshOverlay(this)
        }
    }

    override fun onInterrupt() = Sessions.stop()

    override fun onDestroy() {
        Sessions.stop()
        stateMonitor?.stop()
        stateMonitor = null
        overlay?.detach()
        overlay = null
        if (StateHub.accessibilityService === this) {
            StateHub.accessibilityService = null
            StateHub.overlayManager = null
        }
        ServerLifecycleManager.syncLocalServers(this)
        super.onDestroy()
    }
}
