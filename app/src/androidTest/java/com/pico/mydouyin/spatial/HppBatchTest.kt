package com.pico.mydouyin.spatial

import android.view.Surface
import androidx.media3.common.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.pico.mydouyin.spatial.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.util.concurrent.atomic.AtomicInteger

@androidx.media3.common.util.UnstableApi
class HppBatchTest {
    val inst=InstrumentationRegistry.getInstrumentation()
    val ctx=inst.targetContext
    private val repo=HppSources(ctx)
    val decoder=Semaphore(1)
    fun log(id:String, status:String) {
        val line=id+"|"+status.replace(Regex("https?://[^ ]+"),"[url]").replace('\n',' ').take(160)
        android.util.Log.i("HppAudit",line)
        inst.sendStatus(0,android.os.Bundle().apply { putString("stream",line+"\n") })
    }
    suspend fun verify(s:dev.margbug.mydouyin.tv.core.PlaySession):String=decoder.withPermit {
        val frames=AtomicInteger()
        val done=CompletableDeferred<String>()
        lateinit var player:ExoPlayer
        lateinit var surface:Surface
        lateinit var tex:android.media.ImageReader
        try {
            withContext(Dispatchers.Main) {
                tex=android.media.ImageReader.newInstance(1280,720,android.graphics.ImageFormat.PRIVATE,4,android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
                surface=tex.surface
                val ds=OkHttpDataSource.Factory(HppJs.http).setDefaultRequestProperties(s.headers)
                player=ExoPlayer.Builder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(ds)).build()
                player.trackSelectionParameters=player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true).build()
                player.volume=0f
                player.setVideoSurface(surface)
                player.addListener(object:Player.Listener{
                    override fun onPlayerError(error:PlaybackException) {done.complete(error.errorCodeName+" "+error.cause?.message)}
                })
                tex.setOnImageAvailableListener({r->r.acquireLatestImage()?.use { frames.incrementAndGet() }},android.os.Handler(android.os.Looper.getMainLooper()))
                val media=MediaItem.Builder().setUri(s.streamUrl)
                when(s.streamType.lowercase()){
                    "hls","m3u8"->media.setMimeType(MimeTypes.APPLICATION_M3U8)
                    "dash","mpd"->media.setMimeType(MimeTypes.APPLICATION_MPD)
                }
                player.setMediaItem(media.build()); player.prepare(); player.play()
            }
            withTimeoutOrNull(10500L){
                while(!done.isCompleted){
                    delay(200)
                    val pos=withContext(Dispatchers.Main){player.currentPosition}
                    if(frames.get()>=15 && pos>=3100) done.complete("PASS frames="+frames.get()+" ms="+pos)
                }
                done.await()
            } ?: "TIMEOUT frames="+frames.get()
        } finally {
            withContext(NonCancellable+Dispatchers.Main){
                runCatching { player.release() };runCatching { surface.release() };runCatching { tex.close() }
            }
        }
    }
    @Test fun audit() {
        val args=InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("audit")=="yes")
        val selected=args.getString("ids","all").split(",")
        val sources=repo.list().filter { "all" in selected || it.id in selected }
        check(sources.isNotEmpty())
        log("TOTAL","selected="+sources.size)
        runBlocking {
            val tasks=Semaphore(4)
            sources.map { src -> async(Dispatchers.IO) { tasks.withPermit {
                var stage="HOME"
                try {
                    val home=runCatching {repo.browse(src,"",null).first}
                    val cards=home.getOrNull()?.takeIf{it.isNotEmpty()} ?: run {
                        log(src.id,"HOME "+(home.exceptionOrNull()?.message?:"empty"))
                        stage="SEARCH"
                        repo.browse(src,"爱",null).first
                    }
                    log(src.id,"ITEMS "+cards.size)
                    if(cards.isEmpty()) return@withPermit
                    for(card in listOf(cards[cards.size/2],cards.last()).distinctBy { it.id }){
                        stage="RESOLVE"
                        try {
                            val session=repo.resolve(card,0)
                            log(src.id,"STREAM "+session.streamType)
                            stage="DECODE"
                            val res=verify(session)
                            log(src.id,res)
                            if(res.startsWith("PASS"))break
                        } catch(e:Throwable){log(src.id,stage+" "+e.message)}
                    }
                }catch(e:Throwable){log(src.id,stage+" "+e.message)}
            } } }.awaitAll()
        }
    }
}

