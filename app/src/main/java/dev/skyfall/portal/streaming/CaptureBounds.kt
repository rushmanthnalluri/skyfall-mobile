package dev.skyfall.portal.streaming

import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Computes aspect-preserving capture dimensions for WebRTC screen streaming without upscaling.
 */
object CaptureBounds {

    private const val MIN_DIM = 64
    private const val MAX_DIM = 4096
    private const val DEFAULT_MAX_EDGE = 1280

    data class Dimensions(val width: Int, val height: Int)

    fun resolveTargetSize(
        screenWidth: Int,
        screenHeight: Int,
        width: Int? = null,
        height: Int? = null,
        maxWidth: Int? = null,
        maxHeight: Int? = null,
    ): Dimensions {
        val safeW = screenWidth.coerceAtLeast(MIN_DIM)
        val safeH = screenHeight.coerceAtLeast(MIN_DIM)

        // maxWidth + maxHeight form an atomic pair and take precedence over absolute width/height.
        if (maxWidth != null && maxHeight != null && maxWidth > 0 && maxHeight > 0) {
            return fitIntoBox(safeW, safeH, maxWidth, maxHeight)
        }

        if (width != null && height != null && width in MIN_DIM..MAX_DIM && height in MIN_DIM..MAX_DIM) {
            return Dimensions(makeEven(width), makeEven(height))
        }

        return fitIntoBox(safeW, safeH, DEFAULT_MAX_EDGE, DEFAULT_MAX_EDGE)
    }

    fun fitIntoBox(srcWidth: Int, srcHeight: Int, boxWidth: Int, boxHeight: Int): Dimensions {
        val sW = srcWidth.coerceAtLeast(MIN_DIM)
        val sH = srcHeight.coerceAtLeast(MIN_DIM)
        val bW = boxWidth.coerceIn(MIN_DIM, MAX_DIM)
        val bH = boxHeight.coerceIn(MIN_DIM, MAX_DIM)

        val scale = min(1.0, min(bW.toDouble() / sW.toDouble(), bH.toDouble() / sH.toDouble()))
        val outW = makeEven((sW * scale).roundToInt().coerceIn(MIN_DIM, MAX_DIM))
        val outH = makeEven((sH * scale).roundToInt().coerceIn(MIN_DIM, MAX_DIM))
        return Dimensions(outW, outH)
    }

    private fun makeEven(value: Int): Int {
        val clamped = value.coerceIn(MIN_DIM, MAX_DIM)
        return if (clamped % 2 == 0) clamped else (clamped - 1).coerceAtLeast(MIN_DIM)
    }
}
