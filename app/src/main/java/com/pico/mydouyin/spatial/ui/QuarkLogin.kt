package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.mydouyin.spatial.util.QrCodeGenerator
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import dev.margbug.mydouyin.tv.core.MediaCard
import kotlinx.coroutines.*

@Composable
internal fun QuarkBrowser(refresh:Int,play:(MediaCard,List<MediaCard>)->Unit) {
    val drive=QuarkDrive.current
    if(drive==null) {
        var attempt by remember { mutableIntStateOf(0) }
        var qr by remember(attempt) { mutableStateOf<ImageBitmap?>(null) }
        var status by remember(attempt) { mutableStateOf("正在获取夸克二维码…") }
        LaunchedEffect(attempt) {
            val pending=QuarkDrive()
            try {
                pending.login { url ->
                    qr=QrCodeGenerator.generate(url,600) ?: error("二维码生成失败")
                    status="请用手机夸克扫码并确认登录"
                }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { qr=null; status=e.message ?: "请刷新二维码" }
            finally { if(QuarkDrive.current!==pending) pending.close() }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(status,color=GlassInk)
            qr?.let {
                Image(
                    it,
                    "夸克登录二维码",
                    Modifier.size(280.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(12.dp),
                )
            }
            SourceChoice("刷新二维码",true) { attempt++ }
            Text("登录后自动保存登录态，支持原画直连与转码 HLS 自动回退。",color=GlassSecondary)
        }
        return
    }
    val context=androidx.compose.ui.platform.LocalContext.current.applicationContext
    val places=rememberPlaces("quark_"+drive.placeId)
    fun folders(place:FilePlace?)=place?.path?.chunked(2)?.mapNotNull { pair ->
        if(pair.size==2) QuarkEntry(pair[0],pair[1],true) else null
    }.orEmpty().ifEmpty { listOf(QuarkEntry("0","夸克网盘",true)) }
    var stack by remember(drive) { mutableStateOf(folders(places.last())) }
    fun mark(f:QuarkEntry):FilePlace {
        val path=if(f.folder) stack+f else stack
        return FilePlace("quark",path.flatMap { listOf(it.id,it.name) },f.name,if(f.folder) "" else f.id)
    }
    val folder=stack.last()
    var reload by remember { mutableIntStateOf(0) }
    var page by remember(folder,refresh,reload) { mutableIntStateOf(1) }
    var entries by remember(folder,refresh,reload) { mutableStateOf(emptyList<QuarkEntry>()) }
    var more by remember(folder,refresh,reload) { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(drive,folder,page,refresh,reload) {
        busy=true
        status="正在读取…"
        try {
            val result=drive.list(folder.id,page)
            entries=(entries+result.entries).distinctBy { it.id }
            places.save(FilePlace("quark",stack.flatMap { listOf(it.id,it.name) },folder.name))
            more=result.more
            status=if(entries.isEmpty()) "本页没有可播放视频或文件夹" else ""
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { status=e.message ?: "读取失败，请刷新"; more=false }
        finally { busy=false }
    }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            if(stack.size>1) SourceChoice("上一级") { stack=stack.dropLast(1) }
            SourceChoice("刷新") { reload++ }
            SourceChoice("退出账号") { drive.close() }
        }
        FavoriteBar(places) { place ->
            stack=folders(place)
            if(place.file.isNotEmpty()) {
                val card=drive.card(QuarkEntry(place.file,place.name,false),QuarkFolder(stack.last().id,1))
                play(card,listOf(card))
            }
        }
        Text(stack.joinToString("  /  ") { it.name },color=GlassInk,maxLines=2)
        if(status.isNotBlank()) Text(status,color=GlassSecondary)
        val dark=SpatialAppStore.nightMode
        val cardBg=if(dark) Color(0xCC1E2432) else Color(0xEBF4F6FA)
        val cardBorder=if(dark) Color(0x2EFFFFFF) else Color(0x1F14171F)
        val badgeBg=if(dark) Color(0x2EFFFFFF) else Color(0x1A14171F)
        val titleInk=if(dark) Color(0xFFF5F7FB) else Color(0xFF11151E)
        val subInk=if(dark) Color(0xFFB9C4D6) else Color(0xFF475162)
        LazyVerticalGrid(GridCells.Adaptive(230.dp),Modifier.weight(1f),state=savedGrid(places.prefs,folder.id),
            horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            items(entries,key={it.id}) { file ->
                val shape=RoundedCornerShape(18.dp)
                val place=mark(file)
                val isFav=place in places.favorites
                val resume=if(file.folder) null else com.pico.mydouyin.spatial.player.SmbProgress.label(context,quarkVideo(drive.placeId,file.id,folder.id,file.name).key)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(142.dp)
                        .clip(shape)
                        .background(cardBg)
                        .border(1.dp,cardBorder,shape)
                        .spatialHoverEffect()
                        .clickable {
                            if(file.folder) stack=stack+file
                            else {
                                val videos=entries.filterNot { it.folder }
                                val dir=QuarkFolder(folder.id,if(busy) page else if(more) page+1 else null)
                                val queue=videos.map { drive.card(it,dir) }
                                play(queue[videos.indexOf(file)],queue)
                            }
                        }
                        .padding(14.dp),
                    verticalArrangement=Arrangement.SpaceBetween,
                ) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if(file.folder) Color(0x333B82F6) else badgeBg)
                                .padding(horizontal=8.dp,vertical=4.dp),
                        ) {
                            Text(
                                if(file.folder) "文件夹" else file.name.substringAfterLast('.',"视频").uppercase().take(6),
                                style=PicoTheme.typography.labelSmall,
                                color=if(file.folder) Color(0xFF7CB4FF) else subInk,
                            )
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if(isFav) Color(0x33FACC15) else badgeBg)
                                .clickable { places.toggle(place) }
                                .padding(horizontal=9.dp,vertical=4.dp),
                        ) {
                            Text(
                                if(isFav) "★" else "☆",
                                style=PicoTheme.typography.labelMedium,
                                color=if(isFav) Color(0xFFFACC15) else subInk,
                            )
                        }
                    }
                    Text(
                        file.name,
                        style=PicoTheme.typography.bodyMedium,
                        color=titleInk,
                        maxLines=2,
                        overflow=TextOverflow.Ellipsis,
                    )
                    Text(
                        if(file.folder) "打开目录 ›" else resume ?: "▶ 点击播放",
                        style=PicoTheme.typography.labelSmall,
                        color=subInk,
                        maxLines=1,
                    )
                }
            }
            if(more && !busy) item { SourceChoice("加载更多") { page++ } }
        }
    }
}


