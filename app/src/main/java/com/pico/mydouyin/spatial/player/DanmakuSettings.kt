package com.pico.mydouyin.spatial.player

internal data class DanmakuSettings(
    val speed: Int = 100,
    val fontPercent: Int = 100,
    val transparency: Int = 0,
    val eighths: Int = 1,
) {
    val seconds get() = DanmakuLanes.duration * 100 / speed
    val area get() = eighths / 8f
    fun alpha(base: Int) = base * (100 - transparency) / 100
    fun rows(height: Float, font: Float) =
        (height * area / (font * 1.45f)).toInt().coerceIn(1, 32)
}
