package dev.skyfall.portal.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Dispatches synthetic touch gestures through Android's AccessibilityService API.
 */
object GestureController {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun tap(service: AccessibilityService, x: Float, y: Float, durationMs: Long = 50L): Boolean {
        if (x < 0f || y < 0f) return false
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(10L, 5000L))
        return dispatch(service, GestureDescription.Builder().addStroke(stroke).build(), durationMs + 1500L)
    }

    fun swipe(
        service: AccessibilityService,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 300L,
    ): Boolean {
        if (startX < 0f || startY < 0f || endX < 0f || endY < 0f) return false
        val safeDuration = durationMs.coerceIn(20L, 10000L)
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
        return dispatch(service, GestureDescription.Builder().addStroke(stroke).build(), safeDuration + 2000L)
    }

    fun doubleTap(service: AccessibilityService, x: Float, y: Float): Boolean {
        val point = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(point, 0, 50))
            .addStroke(GestureDescription.StrokeDescription(point, 150, 50))
        return dispatch(service, gesture.build(), 2000)
    }

    fun pinch(service: AccessibilityService, x: Float, y: Float, radius: Float, outward: Boolean): Boolean {
        if (radius < 12f || x < radius) return false
        val gesture = GestureDescription.Builder()
        for (sign in listOf(-1f, 1f)) {
            val near = x + sign * radius * .2f
            val far = x + sign * radius
            val path = Path().apply {
                moveTo(if (outward) near else far, y)
                lineTo(if (outward) far else near, y)
            }
            gesture.addStroke(GestureDescription.StrokeDescription(path, 0, 520))
        }
        return dispatch(service, gesture.build(), 2100)
    }

    fun globalAction(service: AccessibilityService, actionId: Int): Boolean {
        return service.performGlobalAction(actionId)
    }

    private fun dispatch(
        service: AccessibilityService,
        gesture: GestureDescription,
        timeoutMs: Long,
    ): Boolean {
        val latch = CountDownLatch(1)
        var completed = false
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                completed = true
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                completed = false
                latch.countDown()
            }
        }
        val started = service.dispatchGesture(gesture, callback, mainHandler)
        if (!started) return false
        runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }
        return completed
    }
}
