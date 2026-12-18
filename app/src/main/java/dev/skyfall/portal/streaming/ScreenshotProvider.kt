package dev.skyfall.portal.streaming

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import android.view.Display
import androidx.annotation.RequiresApi
import dev.skyfall.portal.core.StateHub
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Captures device screenshots as PNG bytes or base64 strings using Android 11+
 * AccessibilityService.takeScreenshot when available, falling back to MediaProjection.
 */
object ScreenshotProvider {

    private val captureExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SkyfallScreenshot").apply { isDaemon = true }
    }

    fun captureBase64Png(context: Context, hideOverlay: Boolean = true): String {
        val overlay = StateHub.overlayManager
        if (hideOverlay) {
            overlay?.setTemporarilyHidden(true)
            Thread.sleep(60)
        }
        try {
            val bytes = capturePngBytes(context)
            return Base64.encodeToString(bytes, Base64.NO_WRAP)
        } finally {
            if (hideOverlay) {
                overlay?.setTemporarilyHidden(false)
            }
        }
    }

    fun capturePngBytes(context: Context): ByteArray {
        val a11y = StateHub.accessibilityService
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && a11y != null) {
            return captureViaAccessibility(a11y)
        }
        if (!ScreenCaptureService.hasProjectionConsent()) {
            val granted = ScreenCaptureService.requestConsentIfNeeded(context)
            if (!granted) {
                throw IllegalStateException("Screenshot requires Accessibility Service (API 30+) or MediaProjection permission")
            }
        }
        return ScreenCaptureService.captureSingleFramePng(context)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun captureViaAccessibility(service: AccessibilityService): ByteArray {
        val latch = CountDownLatch(1)
        var outBytes: ByteArray? = null
        var errorMsg: String? = null

        service.takeScreenshot(
            Display.DEFAULT_DISPLAY,
            captureExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    try {
                        val hardwareBuffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        val hwBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                        hardwareBuffer.close()
                        if (hwBitmap == null) {
                            errorMsg = "Screenshot returned null bitmap"
                        } else {
                            val swBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                            hwBitmap.recycle()
                            val baos = ByteArrayOutputStream()
                            swBitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
                            swBitmap.recycle()
                            outBytes = baos.toByteArray()
                        }
                    } catch (t: Throwable) {
                        errorMsg = t.message ?: "Bitmap encoding failed"
                    } finally {
                        latch.countDown()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    errorMsg = when (errorCode) {
                        AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ->
                            "Screenshot failed: Secure window cannot be captured"
                        AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ->
                            "Screenshot throttled; retry briefly"
                        else -> "Screenshot failed with error code $errorCode"
                    }
                    latch.countDown()
                }
            },
        )

        latch.await(6, TimeUnit.SECONDS)
        if (errorMsg != null) {
            throw IllegalStateException(errorMsg)
        }
        return outBytes ?: throw IllegalStateException("Screenshot timed out")
    }
}
