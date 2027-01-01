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
    // 1) Seamless 360° spherical ambient glow dome behind the movie screen.
    //    Outer blackout/starry spheres sit at 115–130m so zooming the screen never clips a circle.
    val domeR=max(distance+14f,22f)
    val cols=64
    val rows=32
    val domeStart=points.size
    for(j in 0..rows) {
        val phi=j*PI.toFloat()/rows // 0 (bottom) .. PI (top)
        val sy=-cos(phi)
        val ring=sin(phi)
        for(i in 0..cols) {
            val theta=i*2f*PI.toFloat()/cols // 0..2PI around viewer
            val dx=ring*sin(theta)
            val dy=sy
            val dz=-ring*cos(theta)
            // Rotate with screen yaw so the glow stays locked to the screen direction.
            val rx=dx*c-dz*s
            val rz=dx*s+dz*c
            points.add(Vector3(rx*domeR,dy*domeR,rz*domeR))
            normals.add(Vector3(-rx,-dy,-rz))
            val lenXY=hypot(dx,dy)
            val viewAngle=acos((-dz).coerceIn(-1f,1f))
            val frac=(viewAngle/PI.toFloat()).coerceIn(0f,1f)
            val rad=frac*0.5f
            val ax=if(lenXY>1e-5f) (0.5f+dx/lenXY*rad).coerceIn(0f,1f) else 0.5f
            val ay=if(lenXY>1e-5f) (0.5f+dy/lenXY*rad).coerceIn(0f,1f) else 0.5f
            val u=(.5f+ax*(LIGHT_SIZE-1))/f.width
            val t=(f.height+VIDEO_GUARD+.5f+ay*(LIGHT_SIZE-1))/f.totalHeight
            textures.add(Vector2(u,t))
        }
    }
    for(j in 0 until rows) for(i in 0 until cols) {
        val a=domeStart+j*(cols+1)+i
        val b=a+cols+1
        indices.addAll(listOf(a,b,a+1,a+1,b,b+1))
    }
    // 2) Equal-arc-length cylinder screen (adapted from Desktop2Stereo curve formula).
    //    Center stays at z = -distance while left/right edges wrap smoothly toward the viewer.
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
