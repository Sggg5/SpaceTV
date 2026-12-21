package com.pico.mydouyin.spatial

import android.graphics.PixelFormat
import android.media.ImageReader
import android.view.Surface
import androidx.test.platform.app.InstrumentationRegistry
import com.pico.mydouyin.spatial.player.VideoColor
import com.pico.mydouyin.spatial.ui.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Test

class CinemaGlowTest {
    @Test fun monoAndStereoAlpha() {
        val assets=InstrumentationRegistry.getInstrumentation().targetContext.assets
        val frame=CinemaFrame.fit(512,384,4f/3)
        for(level in listOf(.52f,.85f,1.45f)) for(mode in listOf(8,9,10)) {
            val strong=level==1.45f
            val width=if(mode==8) 512 else 1024
            val reader=ImageReader.newInstance(width,frame.totalHeight,PixelFormat.RGBA_8888,3)
            val started=CountDownLatch(1)
            val ended=CountDownLatch(1)
            var input:Surface?=null
            val renderer=StereoRenderer(assets,reader.surface,{ input=it; started.countDown() },
                { started.countDown() },mode,frame,{VideoColor.SDR})
            try {
                renderer.adjust(EyeCorrection(glow=level))
                renderer.start()
                check(started.await(8,TimeUnit.SECONDS))
                val surface=checkNotNull(input)
                val canvas=surface.lockCanvas(null)
                canvas.drawColor(android.graphics.Color.rgb(230,90,40))
                surface.unlockCanvasAndPost(canvas)
                var image=reader.acquireLatestImage()
                for(i in 1..100) {
                    if(image!=null) break
                    Thread.sleep(30)
                    image=reader.acquireLatestImage()
                }
                checkNotNull(image).use { img ->
                    val plane=img.planes.first()
                    fun channel(x:Int,y:Int,c:Int)=plane.buffer.get(y*plane.rowStride+x*plane.pixelStride+c).toInt() and 255
                    for(left in 0 until width step 512) {
                        for(x in 0 until 512 step 4) for(y in LIGHT_SIZE until LIGHT_SIZE+VIDEO_GUARD) {
                            check(channel(left+x,y,3)==255) { "transparent guard seam mode=$mode x=$x y=$y" }
                        }
                        // Outer rounded corner of the movie quad is now truly transparent so the 360° dome shows cleanly.
                        val cornerAlpha=channel(left+1,LIGHT_SIZE+VIDEO_GUARD+1,3)
                        check(cornerAlpha<128) { "expected transparent rounded corner mode=$mode alpha=$cornerAlpha" }
                        val outside=channel(left+1,192,3)
                        for(i in listOf(0,191,383)) for(j in listOf(0,191,383)) {
                            if(i==191 && j==191) continue
                            val a=channel(left+i,j,3)
                            check(if(strong) a>=246 else a<10)
                            check(kotlin.math.abs(channel(left+i,j,0)-channel(left,0,0))<=2)
                        }
                        val glow=channel(left+283,192,3)
                        val center=channel(left+256,576,3)
                        check((if(strong) outside>=246 else outside<10) && glow in (if(strong) 246..255 else 15..240) && center>245) { "mode=$mode alpha $outside $glow $center" }
                        check(channel(left+283,192,0)>channel(left+283,192,2))
                    }
                }
            } finally {
                renderer.close { ended.countDown() }
                ended.await(4,TimeUnit.SECONDS)
                reader.close()
            }
        }
    }

    @Test fun perimeterColorsRadiateOutward() {
        val assets=InstrumentationRegistry.getInstrumentation().targetContext.assets
        val frame=CinemaFrame.fit(512,384,4f/3)
        val reader=ImageReader.newInstance(512,frame.totalHeight,PixelFormat.RGBA_8888,3)
        val started=CountDownLatch(1)
        val ended=CountDownLatch(1)
        var input:Surface?=null
        val renderer=StereoRenderer(assets,reader.surface,{ input=it; started.countDown() },
            { started.countDown() },8,frame,{VideoColor.SDR})
        try {
            renderer.adjust(EyeCorrection(glow=.85f))
            renderer.start()
            check(started.await(8,TimeUnit.SECONDS))
            val surface=checkNotNull(input)
            val canvas=surface.lockCanvas(null)
            // Neutral center with distinct pigments along all 4 edges.
            canvas.drawColor(android.graphics.Color.rgb(60,60,60))
            val paint=android.graphics.Paint()
            paint.color=android.graphics.Color.rgb(240,30,30)
            canvas.drawRect(0f,0f,512f,48f,paint) // top = red
            paint.color=android.graphics.Color.rgb(30,60,240)
            canvas.drawRect(0f,336f,512f,384f,paint) // bottom = blue
            paint.color=android.graphics.Color.rgb(30,220,60)
            canvas.drawRect(0f,48f,64f,336f,paint) // left = green
            paint.color=android.graphics.Color.rgb(240,220,30)
            canvas.drawRect(448f,48f,512f,336f,paint) // right = yellow
            surface.unlockCanvasAndPost(canvas)
            var image=reader.acquireLatestImage()
            for(i in 1..100) {
                if(image!=null) break
                Thread.sleep(30)
                image=reader.acquireLatestImage()
            }
            checkNotNull(image).use { img ->
                val plane=img.planes.first()
                fun ch(x:Int,y:Int,c:Int)=plane.buffer.get(y*plane.rowStride+x*plane.pixelStride+c).toInt() and 255
                // ImageReader row 0 is the top of the light atlas (GL uv.y=1 -> top edge of video).
                val topR=ch(192,119,0); val topB=ch(192,119,2)
                val botR=ch(192,265,0); val botB=ch(192,265,2)
                val leftG=ch(115,192,1); val leftR=ch(115,192,0)
                val rightR=ch(269,192,0); val rightB=ch(269,192,2)
                check(topR>topB+40) { "top glow should be red: r=$topR b=$topB" }
                check(botB>botR+40) { "bottom glow should be blue: r=$botR b=$botB" }
                check(leftG>leftR+40) { "left glow should be green: r=$leftR g=$leftG" }
                check(rightR>rightB+40) { "right glow should be yellow: r=$rightR b=$rightB" }
                // Further out (around 2.6 units), each side must still keep its own pigment
                // rather than collapsing into a single pooled haze, while decaying smoothly.
                val farTopR=ch(192,65,0); val farTopB=ch(192,65,2)
                val farBotR=ch(192,319,0); val farBotB=ch(192,319,2)
                check(farTopR>farTopB && farTopR<topR) { "far top should stay red & fade: near=$topR farR=$farTopR farB=$farTopB" }
                check(farBotB>farBotR && farBotB<botB) { "far bottom should stay blue & fade: near=$botB farR=$farBotR farB=$farBotB" }
            }
        } finally {
            renderer.close { ended.countDown() }
            ended.await(4,TimeUnit.SECONDS)
            reader.close()
        }
    }

    @Test fun superResolutionModesCompileAndRender() {
        val assets=InstrumentationRegistry.getInstrumentation().targetContext.assets
        val frame=CinemaFrame.fit(512,384,4f/3)
        for(enhanceMode in listOf(1,2,3)) {
            val reader=ImageReader.newInstance(512,frame.totalHeight,PixelFormat.RGBA_8888,3)
            val started=CountDownLatch(1)
            val ended=CountDownLatch(1)
            var input:Surface?=null
            val renderer=StereoRenderer(assets,reader.surface,{ input=it; started.countDown() },
                { started.countDown() },8,frame,{VideoColor.SDR})
            try {
                renderer.adjust(EyeCorrection(glow=.85f,enhance=enhanceMode))
                renderer.start()
                check(started.await(8,TimeUnit.SECONDS))
                val surface=checkNotNull(input)
                val canvas=surface.lockCanvas(null)
                canvas.drawColor(android.graphics.Color.rgb(40,40,40))
                val p=android.graphics.Paint().apply { color=android.graphics.Color.rgb(220,220,220) }
                canvas.drawRect(220f,150f,292f,234f,p)
                surface.unlockCanvasAndPost(canvas)
                var image=reader.acquireLatestImage()
                for(i in 1..100) {
                    if(image!=null) break
                    Thread.sleep(30)
                    image=reader.acquireLatestImage()
                }
                checkNotNull(image).use { img ->
                    val plane=img.planes.first()
                    val bright=plane.buffer.get(576*plane.rowStride+256*plane.pixelStride).toInt() and 255
                    check(bright>180) { "enhance=$enhanceMode center should remain bright: $bright" }
                }
            } finally {
                renderer.close { ended.countDown() }
                ended.await(4,TimeUnit.SECONDS)
                reader.close()
            }
        }
    }

    @Test fun memcInterpolationCompilesAndRenders() {
        val assets=InstrumentationRegistry.getInstrumentation().targetContext.assets
        val frame=CinemaFrame.fit(512,384,4f/3)
        val reader=ImageReader.newInstance(512,frame.totalHeight,PixelFormat.RGBA_8888,4)
        val started=CountDownLatch(1)
        val ended=CountDownLatch(1)
        var input:Surface?=null
        val renderer=StereoRenderer(assets,reader.surface,{ input=it; started.countDown() },
            { started.countDown() },8,frame,{VideoColor.SDR})
        try {
            renderer.adjust(EyeCorrection(glow=.85f,enhance=2,interp=true))
            renderer.start()
            check(started.await(8,TimeUnit.SECONDS))
            val surface=checkNotNull(input)
            // Submit two frames spaced 36ms apart (~28fps) to trigger midpoint MEMC synthesis.
            val p=android.graphics.Paint().apply { color=android.graphics.Color.rgb(240,240,240) }
            val c1=surface.lockCanvas(null)
            c1.drawColor(android.graphics.Color.rgb(20,20,20))
            c1.drawRect(120f,150f,200f,230f,p)
            surface.unlockCanvasAndPost(c1)
            Thread.sleep(36)
            val c2=surface.lockCanvas(null)
            c2.drawColor(android.graphics.Color.rgb(20,20,20))
            c2.drawRect(140f,150f,220f,230f,p)
            surface.unlockCanvasAndPost(c2)
            Thread.sleep(100)
            var got=false
            for(i in 1..40) {
                val img=reader.acquireLatestImage()
                if(img!=null) { img.close(); got=true; break }
                Thread.sleep(20)
            }
            check(got) { "Expected MEMC frames to render without GL error" }
        } finally {
            renderer.close { ended.countDown() }
            ended.await(4,TimeUnit.SECONDS)
            reader.close()
        }
    }

    @Test fun rifeVulkanInferenceProducesMidpointFrame() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val session=com.pico.mydouyin.spatial.player.RifeSession.create(ctx,useGpu=true)
        checkNotNull(session) { "RifeSession failed to initialize on Vulkan GPU" }
        session.use { rife ->
            val w=320; val h=192
            val in0=java.nio.ByteBuffer.allocateDirect(w*h*4)
            val in1=java.nio.ByteBuffer.allocateDirect(w*h*4)
            val out=java.nio.ByteBuffer.allocateDirect(w*h*4)
            fun fillSquare(buf:java.nio.ByteBuffer, left:Int) {
                for(y in 0 until h) for(x in 0 until w) {
                    val v=if(x in left until left+48 && y in 72 until 120) 240.toByte() else 20.toByte()
                    val p=(y*w+x)*4
                    buf.put(p,v); buf.put(p+1,v); buf.put(p+2,v); buf.put(p+3,255.toByte())
                }
            }
            fillSquare(in0,80)
            fillSquare(in1,140)
            // Warmup + timed inference
            check(rife.interpolate(in0,in1,out,w,h,0.5f)) { "RIFE warmup failed" }
            val t0=android.os.SystemClock.elapsedRealtime()
            check(rife.interpolate(in0,in1,out,w,h,0.5f)) { "RIFE timed inference failed" }
            val ms=android.os.SystemClock.elapsedRealtime()-t0
            android.util.Log.i("RifeTest","RIFE v4.6 Vulkan 320x192 inference: ${ms}ms")
            // Expected midpoint square center around x = 110..158 (check x=134, y=96).
            val midPixel=out.get((96*w+134)*4).toInt() and 255
            val farPixel=out.get((96*w+20)*4).toInt() and 255
            android.util.Log.i("RifeTest","midPixel=$midPixel farPixel=$farPixel")
            check(midPixel>120 && farPixel<60) { "Unexpected RIFE output: mid=$midPixel far=$farPixel" }
        }
    }

    @Test fun realesrganVulkanUpscale2xTest() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val session=com.pico.mydouyin.spatial.player.SrSession.create(ctx,useGpu=true)
        checkNotNull(session) { "SrSession failed to initialize on Vulkan GPU" }
        session.use { sr ->
            val w=320; val h=180
            val inp=java.nio.ByteBuffer.allocateDirect(w*h*4)
            val out=java.nio.ByteBuffer.allocateDirect(w*2*h*2*4)
            for(y in 0 until h) for(x in 0 until w) {
                val bright=if(x in 100 until 220 && y in 50 until 130) 230.toByte() else 25.toByte()
                val p=(y*w+x)*4
                inp.put(p,bright); inp.put(p+1,bright); inp.put(p+2,bright); inp.put(p+3,255.toByte())
            }
            check(sr.upscale2x(inp,out,w,h)) { "SR warmup failed" }
            val t0=android.os.SystemClock.elapsedRealtime()
            check(sr.upscale2x(inp,out,w,h)) { "SR timed inference failed" }
            val ms=android.os.SystemClock.elapsedRealtime()-t0
            android.util.Log.i("SrTest","Real-ESRGAN x2 Vulkan 320x180->640x360 inference: ${ms}ms")
            val center=out.get(((180*w*2)+320)*4).toInt() and 255
            val corner=out.get(20*4).toInt() and 255
            android.util.Log.i("SrTest","center=$center corner=$corner")
            check(center>180 && corner<60) { "Unexpected SR output: center=$center corner=$corner" }
        }
    }

    @Test fun quickSrProduces4xUpscaledFrame() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val sr=com.pico.mydouyin.spatial.player.QuickSr.create(ctx)
        checkNotNull(sr) { "QuickSRNetSmall failed to initialize" }
        sr.use { model ->
            val iw=com.pico.mydouyin.spatial.player.QuickSr.IN_W
            val ih=com.pico.mydouyin.spatial.player.QuickSr.IN_H
            val ow=com.pico.mydouyin.spatial.player.QuickSr.OUT_W
            val oh=com.pico.mydouyin.spatial.player.QuickSr.OUT_H
            val inp=java.nio.ByteBuffer.allocateDirect(iw*ih*4)
            val out=java.nio.ByteBuffer.allocateDirect(ow*oh*4)
            for(y in 0 until ih) for(x in 0 until iw) {
                val v=if(x in 32 until 96 && y in 32 until 96) 230.toByte() else 20.toByte()
                val p=(y*iw+x)*4
                inp.put(p,v); inp.put(p+1,v); inp.put(p+2,v); inp.put(p+3,255.toByte())
            }
            check(model.upscale(inp,out)) { "QuickSR warmup failed" }
            val t0=android.os.SystemClock.elapsedRealtime()
            check(model.upscale(inp,out)) { "QuickSR timed inference failed" }
            val ms=android.os.SystemClock.elapsedRealtime()-t0
            android.util.Log.i("QuickSRTest","QuickSRNetSmall 128x128->512x512 (4x): ${ms}ms")
            val center=out.get(((256*ow)+256)*4).toInt() and 255
            val corner=out.get((10*ow+10)*4).toInt() and 255
            android.util.Log.i("QuickSRTest","center=$center corner=$corner")
            check(center>180 && corner<60) { "Unexpected QuickSR output: center=$center corner=$corner" }
        }
    }

    @Test fun benchmarkQuickSrLiteBackends() {
        val assets=InstrumentationRegistry.getInstrumentation().targetContext.assets
        val iw=128; val ih=128; val ow=512; val oh=512
        val inp=java.nio.ByteBuffer.allocateDirect(iw*ih*4)
        val out=java.nio.ByteBuffer.allocateDirect(ow*oh*4)
        for(y in 0 until ih) for(x in 0 until iw) {
            val v=if(x in 32 until 96 && y in 32 until 96) 230.toByte() else 20.toByte()
            val p=(y*iw+x)*4
            inp.put(p,v); inp.put(p+1,v); inp.put(p+2,v); inp.put(p+3,255.toByte())
        }
        val candidates=listOfNotNull(
            com.pico.mydouyin.spatial.player.QuickSrLite.createGpu(assets),
            com.pico.mydouyin.spatial.player.QuickSrLite.createQuantized(assets,useNnapi=true),
            com.pico.mydouyin.spatial.player.QuickSrLite.createQuantized(assets,useNnapi=false),
        )
        check(candidates.isNotEmpty()) { "No QuickSrLite backend initialized" }
        for(sr in candidates) sr.use { m ->
            m.upscale(inp,out) // warmup
            val t0=android.os.SystemClock.elapsedRealtime()
            repeat(5) { m.upscale(inp,out) }
            val avg=(android.os.SystemClock.elapsedRealtime()-t0)/5.0
            val center=out.get(((256*ow)+256)*4).toInt() and 255
            val corner=out.get((10*ow+10)*4).toInt() and 255
            android.util.Log.i("QuickSRBench","${m.backend}: avg=${avg}ms center=$center corner=$corner")
            check(center>170 && corner<70) { "${m.backend} wrong output: center=$center corner=$corner" }
        }
    }
}







