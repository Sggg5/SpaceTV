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
                        for(x in 0 until 512 step 4) for(y in LIGHT_SIZE until LIGHT_SIZE+VIDEO_GUARD+1) {
                            check(channel(left+x,y,3)==255) { "transparent seam mode=$mode x=$x y=$y" }
                        }
                        val edgeGreen=channel(left+2,LIGHT_SIZE+VIDEO_GUARD+2,1)
                        val innerGreen=channel(left+28,LIGHT_SIZE+VIDEO_GUARD+2,1)
                        check(if(strong) edgeGreen>innerGreen+4 else edgeGreen+4<innerGreen) { "corner mode=$mode green $edgeGreen inner $innerGreen" }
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
}







