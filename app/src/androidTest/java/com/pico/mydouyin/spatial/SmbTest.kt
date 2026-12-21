package com.pico.mydouyin.spatial

import androidx.media3.datasource.DataSpec
import androidx.test.platform.app.InstrumentationRegistry
import com.pico.mydouyin.spatial.player.*
import com.pico.mydouyin.spatial.ui.smbDevices
import android.net.nsd.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.Assume.assumeTrue

class SmbTest {
    @Test fun discovery() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("fixture")=="yes")
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val nsd=context.getSystemService(NsdManager::class.java)!!
        val listener=object:NsdManager.RegistrationListener {
            override fun onRegistrationFailed(s:NsdServiceInfo,c:Int) {}
            override fun onUnregistrationFailed(s:NsdServiceInfo,c:Int) {}
            override fun onServiceRegistered(s:NsdServiceInfo) {}
            override fun onServiceUnregistered(s:NsdServiceInfo) {}
        }
        nsd.registerService(NsdServiceInfo().apply {
            serviceName="PicoFixture"
            serviceType="_smb._tcp"
            port=14455
        },NsdManager.PROTOCOL_DNS_SD,listener)
        try {
            runBlocking(Dispatchers.Main) {
                withTimeout(12000) { smbDevices(context).first { it["PicoFixture"]?.endsWith(":14455")==true } }
            }
        } finally { nsd.unregisterService(listener) }
    }
    @Test fun shares() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("fixture")=="yes")
        check(SmbLocation("127.0.0.1:14455").list("").any { it.name.equals("video",true) && it.folder })
    }
    @Test fun browseAndSeek() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("fixture")=="yes")
        val host=SmbLocation("127.0.0.1:14455/video")
        val dir=host.list(host.root).first { it.folder }
        val files=host.list(dir.path)
        val cover=runBlocking { com.pico.mydouyin.spatial.ui.smbCover(host,files.single()) }
        check(cover!=null && cover.width in 1..384)
        val card=SmbQueue.prepare(host,files).single()
        check(card.title=="测试 clip.mp4")
        val source=SmbQueue.factory(card.id).createDataSource()
        val url=SmbQueue.session(card).streamUrl
        fun read(start:Long,size:Int):ByteArray {
            try {
                check(source.open(DataSpec.Builder().setUri(url).setPosition(start).setLength(size.toLong()).build())==size.toLong())
                val data=ByteArray(size)
                var n=0
                while(n<size) {
                    val count=source.read(data,n,minOf(4096,size-n))
                    check(count>0)
                    n+=count
                }
                check(source.read(data,0,1)==-1)
                return data
            } finally { source.close() }
        }
        val bytes=read(0,350000)
        check(String(bytes,4,4)=="ftyp")
        check(read(289001,5000).contentEquals(bytes.copyOfRange(289001,294001)))
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val latch=java.util.concurrent.CountDownLatch(1)
        var failure:Throwable?=null
        lateinit var player:androidx.media3.exoplayer.ExoPlayer
        lateinit var texture:android.graphics.SurfaceTexture
        lateinit var surface:android.view.Surface
        instrumentation.runOnMainSync {
            texture=android.graphics.SurfaceTexture(false)
            surface=android.view.Surface(texture)
            player=androidx.media3.exoplayer.ExoPlayer.Builder(instrumentation.targetContext).build()
            player.setVideoSurface(surface)
            player.addListener(object:androidx.media3.common.Player.Listener {
                override fun onRenderedFirstFrame() { latch.countDown() }
                override fun onPlayerError(error:androidx.media3.common.PlaybackException) {
                    failure=error
                    latch.countDown()
                }
            })
            player.setMediaSource(androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(SmbQueue.factory(card.id))
                .createMediaSource(androidx.media3.common.MediaItem.fromUri(url)))
            player.prepare()
            player.seekTo(3000)
            player.play()
        }
        try {
            check(latch.await(20,java.util.concurrent.TimeUnit.SECONDS))
            failure?.let { throw it }
        } finally { instrumentation.runOnMainSync {
            player.release()
            surface.release()
            texture.release()
        } }
    }
}
