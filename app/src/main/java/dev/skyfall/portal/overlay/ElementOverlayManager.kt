package dev.skyfall.portal.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.model.UiNodeElement

/**
 * Attaches and controls Skyfall's non-touchable visual HUD overlay on top of active windows.
 */
class ElementOverlayManager(
    private val context: Context,
    private val useAccessibilityOverlayType: Boolean = true,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var overlayView: OverlayCanvasView? = null
    private var attached = false
    private var temporarilyHidden = false

    fun attach() {
        mainHandler.post {
            if (attached) return@post
            if (!useAccessibilityOverlayType && !Settings.canDrawOverlays(context)) {
                return@post
            }
            val view = OverlayCanvasView(context)
            val windowType = if (useAccessibilityOverlayType) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                windowType,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            runCatching {
                windowManager.addView(view, params)
                overlayView = view
                attached = true
                applyVisibility()
            }
        }
    }

    fun detach() {
        mainHandler.post {
            val view = overlayView ?: return@post
            runCatching { windowManager.removeView(view) }
            overlayView = null
            attached = false
        }
    }

    fun updateElements(elements: List<UiNodeElement>) {
        if (!attached) {
            if (ConfigStore.overlayEnabled) attach()
        }
        mainHandler.post {
            applyVisibility()
            val hidden = ConfigStore.hiddenHudRoles
            // Filtering only changes rendering. Voice commands and the API retain their indices.
            overlayView?.update(
                newElements = when {
                    !ConfigStore.overlayEnabled -> emptyList()
                    hidden.isEmpty() -> elements
                    else -> elements.filterNot { it.category in hidden }
                },
                showIndexBadges = ConfigStore.overlayShowBadges,
                offsetPx = ConfigStore.overlayOffsetPx,
            )
        }
    }

    fun setTemporarilyHidden(hidden: Boolean) {
        temporarilyHidden = hidden
        mainHandler.post { applyVisibility() }
    }

    private fun applyVisibility() {
        val visible = ConfigStore.overlayEnabled && !temporarilyHidden
        overlayView?.visibility = if (visible) View.VISIBLE else View.GONE
    }
}
