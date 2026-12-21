package com.pico.mydouyin.spatial.ui

import kotlin.math.*

internal const val cinemaDistance = 5f
internal fun cinemaHalfSize(zoom: Int) = cinemaDistance * .9f * zoom / 100f

internal data class CinemaWing(val angle: Float, val radius: Float, val width: Float) {
    val x get() = radius * sin(angle)
    val z get() = -radius * cos(angle)
}

// Angles are measured from the viewer. Equal height / radius gives the same
// apparent height when looking straight at each of the three screen centres.
internal fun cinemaWing(x: Float, y: Float, zoom: Int, yaw: Int, side: Int, ratio: Float, distance:Float=cinemaDistance): CinemaWing {
    val half = cinemaHalfSize(zoom) / distance
    val halfWidth = half * y * ratio
    val gap = PI.toFloat() / 60f
    val offset = atan(half * x) + gap + atan(halfWidth)
    // On narrow portrait movies the inner edge can cross the glow plane.
    val depth = cos(offset) + halfWidth * sin(offset)
    val radius = distance * .98f / max(1f, depth)
    return CinemaWing(yaw * PI.toFloat() / 180f + side * offset, radius, 2f * radius * halfWidth)
}

internal data class CinemaPlacement(val decimeters:Int=75,val zoom:Int=100,val yaw:Int=0,val pitch:Int=0) {
    val distance get()=decimeters/10f
    val halfAngleTangent get()=cinemaHalfSize(zoom)/distance
    fun bounded()=CinemaPlacement(decimeters.coerceIn(40,120),zoom.coerceIn(50,160),
        yaw.coerceIn(-90,90),pitch.coerceIn(-60,75))
    // Yaw about world up, followed by pitch about the rotated right axis.
    fun rotation():FloatArray {
        val y=yaw*PI.toFloat()/360f
        val p=pitch*PI.toFloat()/360f
        return floatArrayOf(cos(y)*sin(p),-sin(y)*cos(p),sin(y)*sin(p),cos(y)*cos(p))
    }
}
