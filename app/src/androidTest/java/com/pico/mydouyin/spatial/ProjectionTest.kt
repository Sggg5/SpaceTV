package com.pico.mydouyin.spatial

import androidx.test.platform.app.InstrumentationRegistry
import com.pico.mydouyin.spatial.player.*
import com.pico.mydouyin.spatial.ui.*
import com.pico.mydouyin.spatial.state.SpatialAppStore as Store
import com.pico.spatial.ui.platform.containers.*
import kotlinx.coroutines.*
import org.junit.Test

class ProjectionTest {
    @Test fun javLibraryRead() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("jm")=="yes")
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val films=com.pico.mydouyin.spatial.ui.readJavLibrary(ctx).values.flatten()
        check(films.isNotEmpty())
        for(f in listOf(films.first(),films.last())) {
            val card=LibraryPlayback.card(f)
            val session=LibraryPlayback.session(card)
            val source=LibraryPlayback.factory(ctx,card.id).createDataSource()
            try {
                check(source.open(androidx.media3.datasource.DataSpec(android.net.Uri.parse(session.streamUrl)))>4096)
                check(source.read(ByteArray(4096),0,4096)>0)
            } finally { source.close() }
        }
    }

    @Test fun meshes() {
        for(mode in Projection.entries) {
            val mesh=projectionModel(ViewSpec(projection=mode),1f)
            val n=mesh.positions.size
            check(mesh.triangleIndices.all { it in 0 until n })
            check(mesh.uv0!!.size==n)
            if(mode==Projection.CINEMA) {
                check(n==36 && mesh.triangleIndices.size==54)
                check(mesh.uv0!!.all { it.x in 0f..1f && it.y in 0f..1f })
                continue
            }
            val center=mesh.positions[n/2]
            check(center.z < -19f)
            val uv=mesh.uv0!![n/2]
            check(kotlin.math.abs(uv.x-.5f)<.001f && kotlin.math.abs(uv.y-.5f)<.001f)
        }
    }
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
                Store.playCard(card)
                withTimeout(12000) { while(!Store.playbackEngine.hasFirstFrameRendered) {
                    check(Store.playbackEngine.errorMessage==null) { Store.playbackEngine.errorMessage.orEmpty() }
                    delay(100)
                } }
                delay(900)
                check(Store.isPlayerWindowOpen)
                ProjectionStage.active=true
                check(ctx.openStage(ProjectionStage.id,style=StageStyle.Full) is OpenStageResult.Allowed)
                delay(6400)
                check(ProjectionStage.active && Store.playbackEngine.isPlaying)
            } finally { closeStage() }
            delay(900)
            check(!ProjectionStage.active && Store.playbackEngine.isPlaying)
        }
    }

    @Test fun cinemaControls() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("bars")=="yes")
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val clip=java.io.File(ctx.cacheDir,"hud-bars.mp4")
        check(clip.isFile)
        val card=LibraryPlayback.card(Film("test",android.net.Uri.fromFile(clip).toString(),"bars.mp4","色条测试",""))
        inst.startActivitySync(android.content.Intent(ctx,com.pico.mydouyin.spatial.platform.LaunchActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        runBlocking(Dispatchers.Main) {
            delay(1800)
            try {
                ctx.openWindowContainer(Store.PLAYER_WINDOW_ID,Store.PLAYER_WINDOW_TAG)
                Store.playCard(card)
                withTimeout(12000) { while(!Store.playbackEngine.hasFirstFrameRendered) {
                    check(Store.playbackEngine.errorMessage==null) { Store.playbackEngine.errorMessage.orEmpty() }
                    delay(100)
                } }
                ProjectionStage.cinemaEntry=true
                check(ctx.openStage(ProjectionStage.id,style=StageStyle.Mixed) is OpenStageResult.Allowed)
                delay(1600)
                val args=InstrumentationRegistry.getArguments()
                if(args.getString("glass")=="yes") {
                    Store.playbackEngine.pause()
                    val panels=checkNotNull(ProjectionStage.currentPanels)
                    panels.home=true
                    panels.details=true
                    delay(12000)
                } else if(args.getString("convert")=="yes") {
                    val panels=checkNotNull(ProjectionStage.currentPanels)
                    check(panels.presented==StereoRoute.FLAT)
                    panels.details=true
                    panels.conversion=true
                    withTimeout(8500) { while(panels.presented==StereoRoute.FLAT) delay(40) }
                    check(panels.presented==StereoRoute.PICO || panels.presented==StereoRoute.AI)
                    delay(9400)
                    panels.conversion=false
                    withTimeout(4000) { while(panels.presented!=StereoRoute.FLAT) delay(40) }
                } else {
                    if(args.getString("hide")!="yes") Store.playbackEngine.pause()
                    delay(12000)
                }
                check(ProjectionStage.active)
            } finally { closeStage();clip.delete() }
            delay(500)
        }
    }
}







