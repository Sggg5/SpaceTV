package com.pico.mydouyin.spatial

import androidx.test.platform.app.InstrumentationRegistry
import com.pico.mydouyin.spatial.player.*
import com.pico.mydouyin.spatial.ui.*
import com.pico.mydouyin.spatial.state.SpatialAppStore as Store
import com.pico.spatial.ui.platform.containers.*
import kotlinx.coroutines.*
import org.junit.Test

class CaptionTest {
    @Test fun stage() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("fixture")=="yes")
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val host=SmbLocation("127.0.0.1:14455/video")
        val card=SmbQueue.prepare(host,host.list(host.list(host.root).first { it.folder }.path)).first()
        inst.startActivitySync(android.content.Intent(ctx,com.pico.mydouyin.spatial.platform.LaunchActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        runBlocking(Dispatchers.Main) {
            delay(2000)
            try {
                ctx.openWindowContainer(Store.PLAYER_WINDOW_ID,Store.PLAYER_WINDOW_TAG)
                val captions=Store.playbackEngine.captions
                val japanese=InstrumentationRegistry.getArguments().getString("japanese")
                captions.languages(speech=japanese=="source",target=japanese=="target")
                captions.select(CaptionMode.BOTH)
                Store.playCard(card)
                withTimeout(12000) { while(!Store.playbackEngine.hasFirstFrameRendered) {
                    check(Store.playbackEngine.errorMessage==null) { Store.playbackEngine.errorMessage.orEmpty() }
                    delay(100)
                } }
                delay(900)
                check(Store.isPlayerWindowOpen)
                ProjectionStage.active=true
                check(ctx.openStage(ProjectionStage.id,style=StageStyle.Full) is OpenStageResult.Allowed)
                withTimeout(36000) {
                    var last=""
                    while(!captions.line.contains('\n')) {
                        val state=captions.status+" "+captions.line
                        if(state!=last) android.util.Log.i("CaptionTest",state)
                        last=state
                        delay(100)
                    }
                }
                android.util.Log.i("CaptionTest","ahead="+captions.aheadMs+" position="+Store.playbackEngine.positionMs)
                check(captions.aheadMs>10000)
                val lines=captions.line.lines()
                if(japanese=="source") {
                    check(lines.first().any { it in 'ぁ'..'ヿ' })
                    check(lines.last().any { it in '一'..'龥' })
                }
                if(japanese=="target") check(lines.last().any { it in 'ぁ'..'ヿ' })
                android.util.Log.i("CaptionTest",captions.line)
                delay(2300)
                Store.playbackEngine.seekTo(2000)
                check(captions.line.isBlank())
                captions.select(CaptionMode.OFF)
                delay(1200)
                check(ProjectionStage.active && Store.playbackEngine.isPlaying)
            } finally { closeStage() }
            delay(900)
            check(!ProjectionStage.active && Store.playbackEngine.isPlaying)
        }
    }
}
