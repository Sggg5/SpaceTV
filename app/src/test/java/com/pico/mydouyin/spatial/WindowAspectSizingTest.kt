package com.pico.mydouyin.spatial

import com.pico.mydouyin.spatial.player.WindowAspectSizing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowAspectSizingTest {
    @Test
    fun landscape16by9PreservesRatioWithinBounds() {
        val (w, h) = WindowAspectSizing.resolveAdaptiveWindowSize(1920, 1080)
        assertEquals(1600f, w, 0.5f)
        assertEquals(900f, h, 0.5f)
        assertTrue(w in WindowAspectSizing.MIN_WIDTH_DP..WindowAspectSizing.MAX_WIDTH_DP)
        assertTrue(h in WindowAspectSizing.MIN_HEIGHT_DP..WindowAspectSizing.MAX_HEIGHT_DP)
    }

    @Test
    fun portrait9by16AnchorsHeightAndPreservesRatio() {
        val (w, h) = WindowAspectSizing.resolveAdaptiveWindowSize(1080, 1920)
        assertEquals(WindowAspectSizing.PREFERRED_PORTRAIT_HEIGHT_DP, h, 0.5f)
        assertEquals(1080f / 1920f, w / h, 0.01f)
        assertTrue(w >= WindowAspectSizing.MIN_WIDTH_DP)
    }

    @Test
    fun ultraWideClampsMaxWidthAndPreservesRatio() {
        val (w, h) = WindowAspectSizing.resolveAdaptiveWindowSize(3840, 1080)
        assertTrue(w <= WindowAspectSizing.MAX_WIDTH_DP)
        assertTrue(h >= WindowAspectSizing.MIN_HEIGHT_DP)
        assertEquals(3840f / 1080f, w / h, 0.05f)
    }

    @Test
    fun zeroResolutionUsesVerticalOrLandscapeFallback() {
        val (lw, lh) = WindowAspectSizing.resolveAdaptiveWindowSize(0, 0, fallbackVertical = false)
        assertEquals(16f / 9f, lw / lh, 0.01f)

        val (vw, vh) = WindowAspectSizing.resolveAdaptiveWindowSize(0, 0, fallbackVertical = true)
        assertEquals(9f / 16f, vw / vh, 0.01f)
    }
    @Test
    fun commonVideosAllowNativeEnlargement() {
        for ((x, y) in listOf(1920 to 1080, 1080 to 1920, 1000 to 1000, 1440 to 1080, 2560 to 1080)) {
            val (w, h) = WindowAspectSizing.resolveAdaptiveWindowSize(x, y)
            val range = WindowAspectSizing.scaleRange(w, h)
            assertTrue(range.start < 1f)
            assertTrue(range.endInclusive > 1.3f)
            assertTrue(w * range.endInclusive <= 2200.01f)
            assertTrue(h * range.endInclusive <= 1400.01f)
            assertEquals(x.toFloat()/y, w/h, 0.001f)
        }
    }
}
