package com.pico.mydouyin.spatial.ui

import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text
import com.pico.mydouyin.spatial.player.SmbLocation
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private val slots=Semaphore(2)
private val covers=android.util.LruCache<SmbLocation.Entry,android.graphics.Bitmap>(48)
private val httpCovers=android.util.LruCache<String,android.graphics.Bitmap>(96)
private val coverSlots=Semaphore(4)

internal suspend fun httpCover(url:String,auth:String?):android.graphics.Bitmap? =
    httpCovers.get(url) ?: coverSlots.withPermit {
        withContext(Dispatchers.IO) {
            val req=okhttp3.Request.Builder().url(url).apply {
                if(!auth.isNullOrBlank()) header("Authorization",auth)
            }.build()
            LibraryPlayback.client.newBuilder().followRedirects(false).proxy(java.net.Proxy.NO_PROXY).build()
                .newCall(req).execute().use { resp ->
                    if(!resp.isSuccessful) return@use null
                    val bytes=resp.body?.bytes() ?: return@use null
                    val opts=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
                    var sample=1
                    while(opts.outWidth/sample>960 || opts.outHeight/sample>960) sample*=2
                    val decodeOpts=android.graphics.BitmapFactory.Options().apply { inSampleSize=sample }
                    android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,decodeOpts)
                        ?.also { httpCovers.put(url,it) }
                }
        }
    }

internal suspend fun smbCover(host:SmbLocation,entry:SmbLocation.Entry):android.graphics.Bitmap? =
    covers.get(entry) ?: slots.withPermit {
        withContext(Dispatchers.IO) {
            val job=currentCoroutineContext().job
            val ctx=host.connect()
            try {
                host.file(ctx,entry.path).use { file ->
                    file.openRandomAccess("r").use { reader ->
                        val length=reader.length()
                        val source=object:MediaDataSource() {
                            var budget=16*1024*1024
                            override fun getSize()=length
                            override fun close() {}
                            @Synchronized override fun readAt(pos:Long,b:ByteArray,start:Int,n:Int):Int {
                                if(!job.isActive || pos<0 || pos>=length || budget<=0) return -1
                                return try {
                                    reader.seek(pos)
                                    val count=reader.read(b,start,minOf(n,budget,262144))
                                    if(count>0) budget-=count
                                    count
                                } catch(e:Exception) { -1 }
                            }
                        }
                        MediaMetadataRetriever().use { retriever ->
                            retriever.setDataSource(source)
                            val frame=runCatching {
                                retriever.getScaledFrameAtTime(1_000_000,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,384,216)
                            }.getOrNull() ?: runCatching {
                                retriever.getScaledFrameAtTime(0,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,384,216)
                            }.getOrNull() ?: runCatching {
                                retriever.getScaledFrameAtTime(-1,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,384,216)
                            }.getOrNull()
                            frame?.also { covers.put(entry,it) }
                        }
                    }
                }
            } finally { ctx.close() }
        }
    }

@Composable
internal fun SmbTile(
    title:String,
    detail:String,
    host:SmbLocation?=null,
    entry:SmbLocation.Entry?=null,
    coverUrl:String?=null,
    coverAuth:String?=null,
    click:()->Unit
) {
    val cover by produceState<android.graphics.Bitmap?>(null,entry,coverUrl,coverAuth) {
        if(!coverUrl.isNullOrBlank()) {
            try { value=httpCover(coverUrl,coverAuth) }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { value=null }
        } else if(host!=null && entry!=null && !entry.folder) {
            delay(150)
            try { value=smbCover(host,entry) }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                android.util.Log.w("SmbTile","smbCover failed for ${entry.path}: ${e.javaClass.simpleName}: ${e.message}")
                value=null
            }
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(GlassButton)
        .clickable(onClick=click).padding(10.dp)) {
        val video=entry?.folder==false
        Box(Modifier.fillMaxWidth().aspectRatio(16f/9f).clip(RoundedCornerShape(12.dp))
            .background(if(video) Color(0xFF243650) else Color(0x42FFFFFF)),contentAlignment=Alignment.Center) {
            val bitmap=cover
            when {
                bitmap!=null -> Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                video -> Text("▶",color=Color.White)
                entry==null -> Column(horizontalAlignment=Alignment.CenterHorizontally) {
                    Box(Modifier.size(82.dp,52.dp).background(Color(0xFF354D69),RoundedCornerShape(7.dp))
                        .padding(4.dp).background(Color(0xFF85CAFF),RoundedCornerShape(4.dp)))
                    Box(Modifier.size(12.dp,7.dp).background(Color(0xFF526579)))
                    Box(Modifier.size(40.dp,4.dp).background(Color(0xFF354D69),RoundedCornerShape(2.dp)))
                }
                else -> Box(Modifier.size(78.dp,57.dp)) {
                    Box(Modifier.size(35.dp,20.dp).background(Color(0xFFEAA039),RoundedCornerShape(6.dp)))
                    Box(Modifier.align(Alignment.BottomCenter).size(78.dp,48.dp)
                        .background(Color(0xFFFFC556),RoundedCornerShape(7.dp)))
                    Box(Modifier.align(Alignment.BottomCenter).size(78.dp,39.dp)
                        .background(Color(0xFFFFDA80),RoundedCornerShape(7.dp)))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(title,color=GlassInk,maxLines=1,overflow=TextOverflow.Ellipsis)
        Text(detail,color=GlassSecondary,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
