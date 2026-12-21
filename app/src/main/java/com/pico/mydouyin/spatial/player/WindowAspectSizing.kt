package com.pico.mydouyin.spatial.player

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

object WindowAspectSizing {
    const val MIN_WIDTH_DP = 320f
    const val MIN_HEIGHT_DP = 180f
    const val MAX_WIDTH_DP = 2200f
    const val MAX_HEIGHT_DP = 1400f
    const val PREFERRED_LANDSCAPE_WIDTH_DP = 1600f
    const val PREFERRED_PORTRAIT_HEIGHT_DP = 1050f

    /**
     * Computes window dimensions in dp preserving video aspect ratio within PICO Spatial SDK's
     * allowed Planar WindowContainer limits.
     */
    fun resolveAdaptiveWindowSize(
        videoW: Int,
        videoH: Int,
        fallbackVertical: Boolean = false,
    ): Pair<Float, Float> {
        if (videoW <= 0 || videoH <= 0) {
            return if (fallbackVertical) {
                val h = PREFERRED_PORTRAIT_HEIGHT_DP
                (h * 9f / 16f) to h
            } else {
                val w = PREFERRED_LANDSCAPE_WIDTH_DP
                w to (w * 9f / 16f)
            }
        }

        val ratio = videoW.toFloat() / videoH.toFloat()
        var w: Float
        var h: Float

        if (ratio < 0.95f) {
            // Portrait / short video: anchor height for comfortable headset viewing
            h = PREFERRED_PORTRAIT_HEIGHT_DP
            w = h * ratio
        } else {
            // Landscape / square video: anchor width for cinema viewing
            w = PREFERRED_LANDSCAPE_WIDTH_DP
            h = w / ratio
        }

        if (h > MAX_HEIGHT_DP) {
            h = MAX_HEIGHT_DP
            w = h * ratio
        }
        if (h < MIN_HEIGHT_DP) {
            h = MIN_HEIGHT_DP
            w = h * ratio
        }
        if (w > MAX_WIDTH_DP) {
            w = MAX_WIDTH_DP
            h = (w / ratio).coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP)
        }
        if (w < MIN_WIDTH_DP) {
            w = MIN_WIDTH_DP
            h = (w / ratio).coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP)
        }

        // Reserve at least one third of upward travel for ordinary aspect ratios.
        val initial = minOf(1f, MAX_HEIGHT_DP * 0.75f / h, MAX_WIDTH_DP * 0.75f / w)
            .coerceAtLeast(maxOf(MIN_WIDTH_DP / w, MIN_HEIGHT_DP / h))
        return w * initial to h * initial
    }

    fun scaleRange(w: Float, h: Float): ClosedFloatingPointRange<Float> {
        val lower = maxOf(0.5f, 480f / w, 320f / h).coerceAtMost(1f)
        val upper = minOf(MAX_WIDTH_DP / w, MAX_HEIGHT_DP / h).coerceAtLeast(1f)
        return lower..upper
    }

    fun resolveWindowDpSize(
        videoW: Int,
        videoH: Int,
        fallbackVertical: Boolean = false,
    ): DpSize {
        val (w, h) = resolveAdaptiveWindowSize(videoW, videoH, fallbackVertical)
        return DpSize(w.dp, h.dp)
    }
}
