package com.pico.mydouyin.spatial.ui

import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.*

// One decoded frame, one display surface. A small square above the full-resolution
// movie contains the blurred surround. The eight outer quads only sample that square.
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
    val xx=floatArrayOf(-4f,-f.x,f.x,4f)
    val yy=floatArrayOf(-4f,-f.y,f.y,4f)
    for(row in 0..2) for(col in 0..2) {
        val center=row==1 && col==1
        val base=points.size
        for(j in 0..1) for(i in 0..1) {
            val x=xx[col+i]
            val y=yy[row+j]
            points.add(Vector3(x*half*c+distance*s,y*half,x*half*s-distance*c))
            normals.add(Vector3(-s,0f,c))
            val u=if(center) (.5f+i*(f.width-1))/f.width else (.5f+(x/8f+.5f)*(LIGHT_SIZE-1))/f.width
            val t=if(center) (.5f+j*(f.height-1))/f.totalHeight
                else (f.height+VIDEO_GUARD+.5f+(y/8f+.5f)*(LIGHT_SIZE-1))/f.totalHeight
            textures.add(Vector2(u,t))
        }
        indices.addAll(listOf(base,base+1,base+2,base+2,base+1,base+3))
    }
    // Close the volume behind the screen. The atlas perimeter converges to
    // one colour, so every added face samples the same texel without seams.
    val extent=4f*half
    val back=24f
    val border=Vector2(.5f/f.width,(f.height+VIDEO_GUARD+.5f)/f.totalHeight)
    fun wall(a:Int,b:Int,normal:Vector3) {
        val base=points.size
        for(z in listOf(-distance,back)) for(i in listOf(a,b)) {
            val x=if(i==0 || i==3) -extent else extent
            val y=if(i<2) -extent else extent
            points.add(Vector3(x*c-z*s,y,x*s+z*c))
            normals.add(normal)
            textures.add(border)
        }
        indices.addAll(listOf(base,base+2,base+1,base+2,base+3,base+1))
    }
    wall(0,1,Vector3(0f,1f,0f))
    wall(1,2,Vector3(-c,0f,-s))
    wall(2,3,Vector3(0f,-1f,0f))
    wall(3,0,Vector3(c,0f,s))
    val start=points.size
    for(y in listOf(-extent,extent)) for(x in listOf(-extent,extent)) {
        points.add(Vector3(x*c-back*s,y,x*s+back*c))
        normals.add(Vector3(s,0f,-c))
        textures.add(border)
    }
    indices.addAll(listOf(start,start+2,start+1,start+2,start+3,start+1))
    return MeshModel(positions=points,triangleIndices=indices,normals=normals,uv0=textures)
}



