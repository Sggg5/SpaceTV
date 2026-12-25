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

internal fun cinemaQuaternion(yawDeg:Float,pitchDeg:Float,rollDeg:Float=0f):FloatArray {
    val y=yawDeg*PI.toFloat()/360f
    val p=pitchDeg*PI.toFloat()/360f
    val r=rollDeg*PI.toFloat()/360f
    val ax=cos(y)*sin(p)
    val ay=-sin(y)*cos(p)
    val az=sin(y)*sin(p)
    val aw=cos(y)*cos(p)
    val sr=sin(r)
    val cr=cos(r)
    return floatArrayOf(ax*cr+ay*sr,ay*cr-ax*sr,az*cr+aw*sr,aw*cr-az*sr)
}

internal data class CinemaPlacement(val decimeters:Int=75,val zoom:Int=100,val yaw:Int=0,val pitch:Int=0,val swayCm:Int=0,val roll:Int=0) {
    val distance get()=decimeters/10f
    val sway get()=swayCm/100f
    val halfAngleTangent get()=cinemaHalfSize(zoom)/distance
    fun bounded()=CinemaPlacement(decimeters.coerceIn(25,300),zoom.coerceIn(50,350),
        yaw.coerceIn(-90,90),pitch.coerceIn(-60,75),swayCm.coerceIn(-150,150),roll.coerceIn(-45,45))
    // Yaw about world up, pitch about rotated right axis, then roll about local forward axis.
    fun rotation():FloatArray=cinemaQuaternion(yaw.toFloat(),pitch.toFloat(),roll.toFloat())
}

internal data class ImmersivePose(
    val yaw:Float=0f,
    val pitch:Float=0f,
    val swayX:Float=0f,
    val moveZ:Float=0f,
    val zoom:Float=1f
) {
    fun bounded(full360:Boolean):ImmersivePose {
        val wrappedYaw=if(full360) ((yaw+180f)%360f+360f)%360f-180f else yaw.coerceIn(-120f,120f)
        return copy(
            yaw=wrappedYaw,
            pitch=pitch.coerceIn(-60f,60f),
            swayX=swayX.coerceIn(-4f,4f),
            moveZ=moveZ.coerceIn(-6f,6f),
            zoom=zoom.coerceIn(.55f,2f)
        )
    }
    fun rotation():FloatArray {
        val y=yaw*PI.toFloat()/360f
        val p=pitch*PI.toFloat()/360f
        return floatArrayOf(cos(y)*sin(p),-sin(y)*cos(p),sin(y)*sin(p),cos(y)*cos(p))
    }
}
