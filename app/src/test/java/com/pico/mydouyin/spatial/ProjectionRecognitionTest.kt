package com.pico.mydouyin.spatial.ui

import java.nio.ByteBuffer
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class ProjectionRecognitionTest {
    @Test fun titles() {
        val r=ProjectionRecognition
        assertEquals(Projection.HALF,r.name("demo_VR180_LR.mp4")?.projection)
        assertEquals(Projection.FULL,r.name("demo.360.TB.mp4")?.projection)
        assertEquals(Projection.FISH,r.name("VR180_Fisheye_190_SBS.mkv")?.projection)
        assertEquals(190,r.name("VR180_Fisheye_190_SBS.mkv")?.fov)
        assertEquals(Projection.FULL,r.name("城市360°全景")?.projection)
        assertEquals(StereoMatch.MONO,r.name("360VR mono")?.eyes)
        for(name in listOf("360p.mp4","普通 180 分钟","1080p 3D","2160x1080","电影.SBS.mkv","2026-01-01.mp4")) assertNull(r.name(name))
    }

    @Test fun projectionBoxes() {
        fun box(crop:Int)=ByteBuffer.allocate(36).putInt(36).putInt(0x70726f6a)
            .putInt(28).putInt(0x65717569).putInt(0).putInt(0).putInt(0).putInt(crop).putInt(crop).array()
        assertEquals(Projection.FULL,ProjectionRecognition.metadata(box(0))?.projection)
        assertEquals(Projection.HALF,ProjectionRecognition.metadata(box(1 shl 30))?.projection)
        assertNull(ProjectionRecognition.metadata(box(1 shl 29)))
        assertNull(ProjectionRecognition.metadata(box(0).copyOf(31)))
        assertNull(ProjectionRecognition.metadata(ByteArray(50)))
    }

    @Test fun visualEvidence() {
        val w=480; val h=270
        fun frame(pixel:(Int,Int)->Float)=FloatArray(w*h) { pixel(it%w,it/w) }
        fun guess(a:FloatArray,eyes:Int=0)=ProjectionRecognition.pixels(a,w,h,2f,eyes)
        val fish=frame { x,y ->
            if(hypot((x%240-120)/120f,(y-135)/135f)<1) 120f else 0f
        }
        assertEquals(ProjectionGuess(Projection.FISH,1),guess(fish))
        assertNull(guess(FloatArray(w*h)))
        assertNull(guess(frame { x,y -> ((x+y)%200).toFloat() }))
        val sphere=frame { x,y -> (120+80*sin(PI*y/(h-1))*sin(PI*22*x/(w-1))).toFloat() }
        assertEquals(Projection.FULL,guess(sphere)?.projection)
        assertEquals(Projection.HALF,guess(sphere,1)?.projection)
        assertNull(guess(frame { x,y -> if(y<30 || y>240) 0f else (x%85).toFloat() },1))
    }

    @Test fun projectionWithNoReadableFrame() = kotlinx.coroutines.runBlocking {
        val probe=StereoProbe("sample_VR180_LR.mkv")
        probe.detect({null},{null},{null},{2f},{true})
        assertEquals(ProjectionGuess(Projection.HALF,StereoMatch.SBS),probe.projection)
        assertEquals(true,probe.layout(3840,1920).horizontal)
        val changed=StereoProbe("sample.mp4")
        assertNull(changed.projection)
        assertFalse(changed.entryHandled)
    }

    @Test fun projectionHintDefaultsToFlatMonoFor2D() {
        assertEquals(ViewSpec(Projection.FLAT,Packing.MONO),projectionHint("普通电影_1080p.mp4"))
        assertEquals(ViewSpec(Projection.FLAT,Packing.MONO),projectionHint("2026-12-21_vlog.mp4"))
        assertEquals(ViewSpec(Projection.FLAT,Packing.SBS),projectionHint("movie.SBS.mkv"))
        assertEquals(ViewSpec(Projection.FLAT,Packing.TB),projectionHint("movie.TB.mkv"))
        assertEquals(Projection.HALF,projectionHint("demo_VR180_LR.mp4").projection)
        assertEquals(Packing.SBS,projectionHint("demo_VR180_LR.mp4").packing)
        assertEquals(Projection.FULL,projectionHint("city_360.mp4").projection)
        assertEquals(Projection.FISH,projectionHint("VR180_Fisheye_190_SBS.mkv").projection)
        assertEquals(190,projectionHint("VR180_Fisheye_190_SBS.mkv").fov)
    }
}
