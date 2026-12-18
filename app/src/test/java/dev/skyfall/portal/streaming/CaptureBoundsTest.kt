package dev.skyfall.portal.streaming

import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureBoundsTest {

    @Test
    fun `maxWidth and maxHeight scale aspect-preserving without upscaling`() {
        val fitted = CaptureBounds.resolveTargetSize(
            screenWidth = 1080,
            screenHeight = 2400,
            maxWidth = 720,
            maxHeight = 1280,
        )
        assertEquals(576, fitted.width)
        assertEquals(1280, fitted.height)

        val noUpscale = CaptureBounds.resolveTargetSize(
            screenWidth = 480,
            screenHeight = 800,
            maxWidth = 1080,
            maxHeight = 1920,
        )
        assertEquals(480, noUpscale.width)
        assertEquals(800, noUpscale.height)
    }

    @Test
    fun `atomic bounding pair falls back when only one dimension is given`() {
        val fallback = CaptureBounds.resolveTargetSize(
            screenWidth = 1080,
            screenHeight = 2400,
            width = 720,
            height = 1600,
            maxWidth = 500,
            maxHeight = null,
        )
        assertEquals(720, fallback.width)
        assertEquals(1600, fallback.height)
    }
}
