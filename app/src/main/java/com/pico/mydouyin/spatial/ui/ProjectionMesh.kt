package com.pico.mydouyin.spatial.ui

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.ecs.video.VideoDimensionMode
import kotlin.math.*

internal enum class Projection(val label:String) {
    CINEMA("氛围影院"), HALF("VR180"), FULL("360°"), FISH("鱼眼"), CURVED("曲面"), FLAT("平面")
}
internal enum class Packing(val label:String,val mode:VideoDimensionMode) {
    SBS("左右",VideoDimensionMode.SIDE_BY_SIDE),
    TB("上下",VideoDimensionMode.TOP_AND_DOWN),
    MONO("单眼",VideoDimensionMode.MONO)
}
internal data class EyeCorrection(
    val glow:Float=.85f,
    val horizontal:Int=0,
    val vertical:Int=0,
    val sharp:Boolean=false,
    val flat:Boolean=false,
    val swap:Boolean=false,
    val enhance:Int=1,
    val interp:Boolean=false,
    val interpMode:Int=0,
    val glowStyle:Int=0,
    val aiDepth:Float=1.0f,
    val fitOutlines:Boolean=true,
    val autoCrop:Boolean=false,
    val alphaMode:Int=0,
    val alphaEdge:Float=.08f,
    val edgeFeather:Float=.095f
)

internal data class ViewSpec(
    val projection:Projection=Projection.HALF,
    val packing:Packing=Packing.SBS,
    val eyes:EyeCorrection=EyeCorrection(),
    val fov:Int=180,
    val zoom:Int=100,
    val yaw:Int=0,
    val radius:Int=20,
    val curveDeg:Int=80,
)

internal fun projectionHint(name:String):ViewSpec {
    val s=name.lowercase()
    val recognized=ProjectionRecognition.name(name)
    val geometry=recognized?.projection ?: Projection.FLAT
    val packing=when {
        recognized!=null && recognized.eyes==StereoMatch.TB -> Packing.TB
        recognized!=null && recognized.eyes==StereoMatch.SBS -> Packing.SBS
        recognized!=null && recognized.eyes==StereoMatch.MONO -> Packing.MONO
        Regex("(^|[^a-z])(tb|ou|top.bottom|over.under)([^a-z]|$)|上下").containsMatchIn(s) -> Packing.TB
        Regex("(^|[^a-z])(h?sbs|lr|left.right)([^a-z]|$)|左右").containsMatchIn(s) -> Packing.SBS
        "mono" in s || "单眼" in s || "单目" in s -> Packing.MONO
        else -> Packing.MONO
    }
    val fov=recognized?.fov ?: 180
    return ViewSpec(geometry,packing,fov=fov)
}

// The video material splits the packed texture per eye. Each mesh uses a full eye's UVs.
internal fun projectionModel(v:ViewSpec,aspect:Float,frame:CinemaFrame?=null):MeshModel {
    if(v.projection==Projection.CINEMA) return cinemaModel(v,frame ?: CinemaFrame.fit(1920,1080,aspect))
    val cols=if(v.projection==Projection.FULL) 96 else 72
    val rows=48
    val points=ArrayList<Vector3>()
    val normals=ArrayList<Vector3>()
    val uv=ArrayList<Vector2>()
    val faces=ArrayList<Int>()
    val r=v.radius.toFloat()
    val zoom=v.zoom/100f
    val yaw=v.yaw*PI.toFloat()/180f
    val pi=PI.toFloat()
    for(j in 0..rows) for(i in 0..cols) {
        val u=i.toFloat()/cols
        val t=j.toFloat()/rows
        val x=u-.5f
        val y=t-.5f
        val angle=x*(if(v.projection==Projection.FULL) 2f else 1f)*pi
        val elevation=y*pi
        var px=sin(angle)*cos(elevation)
        var py=sin(elevation)
        var pz=-cos(angle)*cos(elevation)
        val texture=when(v.projection) {
            Projection.FLAT,Projection.CURVED -> {
                val width=1.8f*zoom*min(1f,aspect)
                px=if(v.projection==Projection.FLAT) x*width else sin(x*width)
                pz=if(v.projection==Projection.FLAT) -1f else -cos(x*width)
                py=y*width/aspect
                Vector2(u,t)
            }
            Projection.FISH -> {
                val radial=acos((-pz).coerceIn(-1f,1f))*180f/(pi*v.fov*max(1f,zoom))
                val scale=radial/max(.00001f,hypot(px,py))
                Vector2(.5f+px*scale*min(1f,1f/aspect),.5f+py*scale*min(1f,aspect))
            }
            else -> {
                // Rectilinear zoom in direction space keeps the 360 seam closed.
                val a=if(v.projection==Projection.FULL) atan2(sin(angle),cos(angle)+zoom-1f)
                    else atan2(sin(angle),cos(angle)*zoom)
                val b=atan2(sin(elevation),cos(elevation)*zoom)
                Vector2(if(zoom==1f || i==0 || i==cols) u else .5f+a/(if(v.projection==Projection.FULL) 2f*pi else pi),
                    if(zoom==1f) t else .5f+b/pi)
            }
        }
        val dx=px*cos(yaw)-pz*sin(yaw)
        val dz=px*sin(yaw)+pz*cos(yaw)
        points.add(Vector3(dx*r,py*r,dz*r))
        normals.add(Vector3(-dx,-py,-dz))
        uv.add(texture)
        if(i<cols && j<rows) {
            val a=j*(cols+1)+i
            val b=a+cols+1
            faces.addAll(listOf(a,a+1,b,b,a+1,b+1))
        }
    }
    return MeshModel(positions=points,triangleIndices=faces,normals=normals,uv0=uv)
}

internal fun projectionMesh(spec:ViewSpec,aspect:Float,frame:CinemaFrame?=null):MeshResource =
    MeshResource.createWithMeshModel(projectionModel(spec,aspect,frame),
        BoundingBox(center=Vector3(0f,0f,0f),halfExtent=Vector3(spec.radius*2f)), "Projection-${spec.hashCode()}-$aspect-$frame")



