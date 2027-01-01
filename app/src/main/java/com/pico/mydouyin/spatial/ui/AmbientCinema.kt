package com.pico.mydouyin.spatial.ui

import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.*

// One decoded frame, one display surface. A small square above the full-resolution
// movie contains the radiating surround glow. A seamless 360° dome wraps behind the movie.
internal const val LIGHT_SIZE=384
internal const val VIDEO_GUARD=4
internal data class CinemaFrame(val width:Int,val height:Int,val aspect:Float) {
    val totalHeight get()=height+VIDEO_GUARD+LIGHT_SIZE
    val x get()=min(1f,aspect)
    val y get()=min(1f,1f/aspect)
    companion object {
        fun fit(w:Int,h:Int,aspect:Float):CinemaFrame {
            val scale=minOf(1.0,4096.0/w,(4096.0-LIGHT_SIZE-VIDEO_GUARD)/h)
            return CinemaFrame(max(LIGHT_SIZE,(scale*w).roundToInt()),max(64,(scale*h).roundToInt()),aspect)
        }
    }
}

internal fun cinemaModel(v:ViewSpec,f:CinemaFrame):MeshModel {
    val points=mutableListOf<Vector3>()
    val normals=mutableListOf<Vector3>()
    val textures=mutableListOf<Vector2>()
    val indices=mutableListOf<Int>()
    val angle=v.yaw*PI.toFloat()/180f
    val c=cos(angle)
    val s=sin(angle)
    val distance=cinemaDistance
    val half=cinemaHalfSize(v.zoom)
    // Equal-arc-length cylinder screen (adapted from Desktop2Stereo curve formula).
    // Center stays at z = -distance while left/right edges wrap smoothly toward the viewer.
    // The 360° ambient glow dome was removed so zooming the screen never reveals or clips against a sphere.
    val halfWidth = f.x * half
    val halfAngle = (v.curveDeg.coerceIn(0, 160) * 0.5f) * PI.toFloat() / 180f
    val segments = if (halfAngle > 0.001f) 64 else 1
    val base = points.size
    for (j in 0..1) {
        val localY = (if (j == 0) -f.y else f.y) * half
        val t = (.5f + j * (f.height - 1)) / f.totalHeight
        for (i in 0..segments) {
            val fracU = i.toFloat() / segments
            val localX: Float
            val localZ: Float
            val nx: Float
            val nz: Float
            if (halfAngle > 0.001f) {
                val radius = halfWidth / halfAngle
                val a = (fracU * 2f - 1f) * halfAngle
                localX = radius * sin(a)
                localZ = radius * (1f - cos(a))
                nx = -sin(a)
                nz = cos(a)
            } else {
                localX = (fracU * 2f - 1f) * halfWidth
                localZ = 0f
                nx = 0f
                nz = 1f
            }
            val wz = localZ - distance
            points.add(Vector3(localX * c - wz * s, localY, localX * s + wz * c))
            normals.add(Vector3(nx * c - nz * s, 0f, nx * s + nz * c))
            val u = (.5f + fracU * (f.width - 1)) / f.width
            textures.add(Vector2(u, t))
        }
    }
    val stride = segments + 1
    for (i in 0 until segments) {
        val a = base + i
        val b = a + stride
        indices.addAll(listOf(a, a + 1, b, b, a + 1, b + 1))
    }
    return MeshModel(positions=points,triangleIndices=indices,normals=normals,uv0=textures)
}
