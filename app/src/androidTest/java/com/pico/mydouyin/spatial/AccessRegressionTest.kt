package com.pico.mydouyin.spatial

import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import com.pico.mydouyin.spatial.platform.LaunchActivity
import com.pico.mydouyin.spatial.player.SmbLocation
import com.pico.mydouyin.spatial.ui.LibraryPicker
import com.pico.mydouyin.spatial.ui.LibraryFiles
import com.pico.mydouyin.spatial.ui.LibraryPlayback
import com.pico.mydouyin.spatial.ui.LocalFolders
import org.junit.Assume.assumeTrue
import org.junit.Test

class AccessRegressionTest {
    @Test fun unindexedLocalFile() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("allFilesFixture")=="yes")
        check(android.os.Environment.isExternalStorageManager())
        val inst=InstrumentationRegistry.getInstrumentation()
        val root=android.os.Environment.getExternalStorageDirectory()
        val dir=java.io.File(root,"Movies/SpaceTvDirectTest")
        check(dir.mkdirs() || dir.isDirectory)
        val marker=java.io.File(dir,".nomedia")
        val video=java.io.File(dir,"direct-access-test.mp4")
        try {
            marker.writeText("")
            inst.context.assets.open("access-test.mp4").use { input -> video.outputStream().use { input.copyTo(it) } }
            check(LocalFolders.list(root,dir).videos.any { it.name==video.name })
            val uri=android.net.Uri.fromFile(video).toString()
            val card=LibraryPlayback.card(com.pico.mydouyin.spatial.ui.Film("local-file://storage",uri,video.name,video.nameWithoutExtension,""))
            val session=LibraryPlayback.session(card)
            val latch=java.util.concurrent.CountDownLatch(1)
            var failure:Throwable?=null
            lateinit var player:androidx.media3.exoplayer.ExoPlayer
            lateinit var texture:android.graphics.SurfaceTexture
            lateinit var surface:android.view.Surface
            inst.runOnMainSync {
                texture=android.graphics.SurfaceTexture(false); surface=android.view.Surface(texture)
                player=androidx.media3.exoplayer.ExoPlayer.Builder(inst.targetContext).build()
                player.setVideoSurface(surface)
                player.addListener(object:androidx.media3.common.Player.Listener {
                    override fun onRenderedFirstFrame() { latch.countDown() }
                    override fun onPlayerError(error:androidx.media3.common.PlaybackException) { failure=error; latch.countDown() }
                })
                player.setMediaSource(androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(LibraryPlayback.factory(inst.targetContext,card.id))
                    .createMediaSource(androidx.media3.common.MediaItem.fromUri(session.streamUrl)))
                player.prepare(); player.play()
            }
            try { check(latch.await(20,java.util.concurrent.TimeUnit.SECONDS)); failure?.let { throw it } }
            finally { inst.runOnMainSync { player.release(); surface.release(); texture.release() } }
        } finally { video.delete(); marker.delete(); dir.delete() }
    }
    @Test fun localVideoPlayback() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("permissionFixture")=="yes")
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        check(LibraryPicker.hasMediaPermission(ctx))
        val values=android.content.ContentValues().apply {
            put(android.provider.MediaStore.Video.Media.DISPLAY_NAME,"spacetv-access-test.mp4")
            put(android.provider.MediaStore.Video.Media.MIME_TYPE,"video/mp4")
            put(android.provider.MediaStore.Video.Media.RELATIVE_PATH,"Movies/SpaceTvTest")
        }
        val uri=checkNotNull(ctx.contentResolver.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,values))
        try {
            inst.context.assets.open("access-test.mp4").use { input ->
                checkNotNull(ctx.contentResolver.openOutputStream(uri)).use { input.copyTo(it) }
            }
            val film=kotlinx.coroutines.runBlocking { LibraryFiles.scanMediaStore(ctx) }.first { it.path==uri.toString() }
            check(film.localFolder=="Movies/SpaceTvTest") { "本地视频目录未正确识别：${film.localFolder}" }
            val card=LibraryPlayback.card(film)
            val session=LibraryPlayback.session(card)
            val latch=java.util.concurrent.CountDownLatch(1)
            var failure:Throwable?=null
            lateinit var player:androidx.media3.exoplayer.ExoPlayer
            lateinit var texture:android.graphics.SurfaceTexture
            lateinit var surface:android.view.Surface
            inst.runOnMainSync {
                texture=android.graphics.SurfaceTexture(false)
                surface=android.view.Surface(texture)
                player=androidx.media3.exoplayer.ExoPlayer.Builder(ctx).build()
                player.setVideoSurface(surface)
                player.addListener(object:androidx.media3.common.Player.Listener {
                    override fun onRenderedFirstFrame() { latch.countDown() }
                    override fun onPlayerError(error:androidx.media3.common.PlaybackException) { failure=error; latch.countDown() }
                })
                player.setMediaSource(androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(LibraryPlayback.factory(ctx,card.id))
                    .createMediaSource(androidx.media3.common.MediaItem.fromUri(session.streamUrl)))
                player.prepare(); player.play()
            }
            try { check(latch.await(20,java.util.concurrent.TimeUnit.SECONDS)); failure?.let { throw it } }
            finally { inst.runOnMainSync { player.release(); surface.release(); texture.release() } }
        } finally { ctx.contentResolver.delete(uri,null,null) }
    }
    @Test fun authenticatedSmb() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("authFixture")=="yes")
        val host=SmbLocation("127.0.0.1:14455/video")
        try {
            SmbLocation.setAccount(host.host,"pico_test","wrong")
            check(runCatching { host.list(host.root) }.isFailure)
            SmbLocation.setAccount(host.host,"pico_test","PicoFixture123!")
            check(host.list(host.root).any { it.name=="sample.mp4" })
            val reopened=SmbLocation("smb://127.0.0.1:14455/video")
            check(reopened.list(reopened.root).any { it.name=="sample.mp4" })
        } finally { SmbLocation.setAccount(host.host,"","") }
    }
    @Test fun requestVideoPermission() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("permissionFixture")=="yes")
        val inst=InstrumentationRegistry.getInstrumentation()
        val intent=Intent(inst.targetContext,LaunchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity=inst.startActivitySync(intent)
        try {
            inst.runOnMainSync { check(LaunchActivity.requestLocalMedia()) }
            val deadline=System.currentTimeMillis()+45000
            while(System.currentTimeMillis()<deadline && !LibraryPicker.hasMediaPermission(inst.targetContext)) Thread.sleep(300)
            check(LibraryPicker.hasMediaPermission(inst.targetContext)) { "视频权限未授予" }
        } finally { activity.finish() }
    }
}
