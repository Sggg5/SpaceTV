package com.pico.mydouyin.spatial.ui

import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.R
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.Text
import com.pico.mydouyin.spatial.player.SmbLocation
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private val slots=Semaphore(2)
private val covers=android.util.LruCache<SmbLocation.Entry,android.graphics.Bitmap>(48)
private val httpCovers=android.util.LruCache<String,android.graphics.Bitmap>(96)
private val folderImages=android.util.LruCache<String,List<SmbLocation.Entry>>(64)
private val coverSlots=Semaphore(4)
private val partSuffix=Regex("(?i)(?:[-_. ](?:cd|disc|disk|part|pt)?[a-d0-9]{1,2})$")

private fun pickSidecarCover(entry:SmbLocation.Entry,images:List<SmbLocation.Entry>):SmbLocation.Entry? {
    if(images.isEmpty()) return null
    val byStem=images.associateBy { it.name.substringBeforeLast('.').lowercase() }
    if(entry.folder) {
        val dir=entry.name.lowercase()
        val candidates=listOf(
            "$dir-thumb","$dir-fanart","$dir-poster",dir,
            "thumb","fanart","poster","cover","folder"
        )
        for(c in candidates) byStem[c]?.let { return it }
        return images.firstOrNull { it.name.contains("thumb",true) }
            ?: images.firstOrNull { it.name.contains("fanart",true) }
            ?: images.firstOrNull { it.name.contains("poster",true) }
            ?: images.firstOrNull { it.name.contains("cover",true) }
    }
    val stem=entry.name.substringBeforeLast('.').lowercase()
    val base=stem.replace(partSuffix,"").takeIf { it.length>=3 }
    val dir=entry.path.substringBeforeLast('/',"").substringAfterLast('/').lowercase()
    val candidates=buildList {
        addAll(listOf("$stem-thumb","$stem-fanart","$stem-poster",stem))
        if(base!=null && base!=stem) addAll(listOf("$base-thumb","$base-fanart","$base-poster",base))
        if(dir.isNotEmpty()) addAll(listOf("$dir-thumb","$dir-fanart","$dir-poster",dir))
        addAll(listOf("thumb","fanart","poster","cover","folder"))
    }
    for(c in candidates) byStem[c]?.let { return it }
    return null
}

private suspend fun smbSidecarCover(host:SmbLocation,entry:SmbLocation.Entry):android.graphics.Bitmap? =
    coverSlots.withPermit {
        withContext(Dispatchers.IO) {
            val dir=if(entry.folder) entry.path else entry.path.substringBeforeLast('/',"")
            if(dir.isEmpty()) return@withContext null
            val cacheKey=host.host+"/"+dir
            val images=folderImages.get(cacheKey) ?: runCatching {
                host.list(dir,imagesOnly=true)
            }.getOrDefault(emptyList()).also { folderImages.put(cacheKey,it) }
            val hit=pickSidecarCover(entry,images) ?: return@withContext null
            val ctx=host.connect()
            try {
                host.file(ctx,hit.path).use { file ->
                    file.openInputStream().use { stream ->
                        val bytes=stream.readBytes()
                        if(bytes.isEmpty()) return@withContext null
                        val opts=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
                        android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
                        var sample=1
                        while(opts.outWidth/sample>960 || opts.outHeight/sample>960) sample*=2
                        val decodeOpts=android.graphics.BitmapFactory.Options().apply { inSampleSize=sample }
                        android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,decodeOpts)
                            ?.also { covers.put(entry,it) }
                    }
                }
            } finally { ctx.close() }
        }
    }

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

internal suspend fun smbCover(host:SmbLocation,entry:SmbLocation.Entry):android.graphics.Bitmap? {
    covers.get(entry)?.let { return it }
    runCatching { smbSidecarCover(host,entry) }.getOrNull()?.let { return it }
    if(entry.folder) return null
    return slots.withPermit {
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
}

@Composable
internal fun SmbTile(
    title:String,
    detail:String,
    host:SmbLocation?=null,
    entry:SmbLocation.Entry?=null,
    coverUrl:String?=null,
    coverAuth:String?=null,
    isFavorite:Boolean?=null,
    onToggleFavorite:(()->Unit)?=null,
    isFolder:Boolean?=null,
    click:()->Unit
) {
    val ctx=LocalContext.current
    val video=isFolder?.not() ?: (entry?.folder==false)
    val previewKey=remember(host?.host,entry?.path,video) {
        if(video && host!=null && entry!=null) HoverPreviewManager.smbKey(host,entry) else null
    }
    val hoverSource=remember { MutableInteractionSource() }
    val isHovered by hoverSource.collectIsHoveredAsState()
    LaunchedEffect(isHovered,previewKey) {
        if(previewKey!=null && host!=null && entry!=null) {
            if(isHovered) HoverPreviewManager.startSmb(ctx,host,entry)
            else HoverPreviewManager.stopIfKey(previewKey)
        }
    }
    DisposableEffect(previewKey) {
        onDispose { if(previewKey!=null) HoverPreviewManager.stopIfKey(previewKey) }
    }
    val cover by produceState<android.graphics.Bitmap?>(null,entry,coverUrl,coverAuth) {
        if(!coverUrl.isNullOrBlank()) {
            try { value=httpCover(coverUrl,coverAuth) }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) { value=null }
        } else if(host!=null && entry!=null) {
            delay(if(entry.folder) 80 else 150)
            try { value=smbCover(host,entry) }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                android.util.Log.w("SmbTile","smbCover failed for ${entry.path}: ${e.javaClass.simpleName}: ${e.message}")
                value=null
            }
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(GlassButton)
        .hoverable(hoverSource)
        .clickable(onClick={
            if(previewKey!=null) HoverPreviewManager.stopIfKey(previewKey)
            click()
        }).padding(10.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f/9f).clip(RoundedCornerShape(12.dp))
            .background(if(video) Color(0xFF243650) else Color(0x42FFFFFF)),contentAlignment=Alignment.Center) {
            val bitmap=cover
            when {
                bitmap!=null -> Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                video -> Text("▶",color=Color.White)
                isFolder==true || entry!=null -> ModernFolderIcon()
                else -> Column(horizontalAlignment=Alignment.CenterHorizontally) {
                    Box(Modifier.size(82.dp,52.dp).background(Color(0xFF354D69),RoundedCornerShape(7.dp))
                        .padding(4.dp).background(Color(0xFF85CAFF),RoundedCornerShape(4.dp)))
                    Box(Modifier.size(12.dp,7.dp).background(Color(0xFF526579)))
                    Box(Modifier.size(40.dp,4.dp).background(Color(0xFF354D69),RoundedCornerShape(2.dp)))
                }
            }
            if(previewKey!=null && HoverPreviewManager.activeKey==previewKey) {
                HoverPreviewSurfaceByKey(previewKey,Modifier.fillMaxSize())
            }
            if(isFavorite!=null && onToggleFavorite!=null) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color(0x99101624))
                        .clickable(onClick=onToggleFavorite),
                    contentAlignment=Alignment.Center,
                ) {
                    Icon(
                        painter=painterResource(R.drawable.ic_star),
                        contentDescription=if(isFavorite) "取消收藏" else "收藏",
                        tint=if(isFavorite) Color(0xFFFFD789) else Color(0xCCFFFFFF),
                        modifier=Modifier.size(18.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(title,color=GlassInk,maxLines=1,overflow=TextOverflow.Ellipsis)
        Text(detail,color=GlassSecondary,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
private fun ModernFolderIcon() {
    val dark = com.pico.mydouyin.spatial.state.SpatialAppStore.nightMode
    val backTab = if (dark) Color(0xFF6B778D) else Color(0xFF9EA8B8)
    val frontTop = if (dark) Color(0xFFA7B3C7) else Color(0xFFDCE2EC)
    val frontBottom = if (dark) Color(0xFF7B879D) else Color(0xFFB5BFCF)
    val rim = if (dark) Color(0x55FFFFFF) else Color(0x88FFFFFF)
    Box(Modifier.size(74.dp, 54.dp)) {
        Box(
            Modifier
                .size(32.dp, 18.dp)
                .background(backTab, RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp)),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .size(74.dp, 46.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.verticalGradient(listOf(frontTop, frontBottom)))
                .border(1.dp, rim, RoundedCornerShape(10.dp)),
        )
    }
}
