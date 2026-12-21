package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text
import com.pico.mydouyin.spatial.player.SmbLocation
import com.pico.mydouyin.spatial.player.SmbProgress
import dev.margbug.mydouyin.tv.core.MediaCard
import kotlinx.coroutines.*

@Composable
internal fun DlnaBrowser(refresh:Int,onPlay:(MediaCard,List<MediaCard>)->Unit) {
    val context=LocalContext.current.applicationContext
    val places=rememberPlaces("dlna")
    var place by remember { mutableStateOf(places.last()) }
    var devices by remember { mutableStateOf(emptyList<MediaServer>()) }
    var retry by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf(emptyList<DlnaItem>()) }
    var offset by remember { mutableIntStateOf(0) }
    var nextOffset by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    fun go(target:FilePlace?) {
        entries=emptyList()
        more=false
        offset=0
        nextOffset=0
        place=target
        if(target==null) places.save(null)
        retry++
    }
    fun play(server:MediaServer,items:List<DlnaItem>,id:String) {
        val videos=items.filter { it.url!=null }
        val source=DlnaFolder(server,place?.path?.lastOrNull() ?: "0",nextOffset.takeIf { more })
        val queue=videos.map { LibraryPlayback.card(source.film(it)) }
        val index=videos.indexOfFirst { it.id==id }
        if(index>=0) onPlay(queue[index],queue) else message="收藏的文件已移动或不可用"
    }
    LaunchedEffect(retry,refresh,offset) {
        busy=true
        try {
            val target=place
            if(target==null || devices.none { it.key==target.server }) {
                message="正在发现局域网 DLNA 媒体服务器…"
                devices=Dlna.discover(context)
            }
            if(target==null) {
                message=if(devices.isEmpty()) "未发现服务器，请确认已开启 DLNA 共享并连接同一局域网" else "选择媒体服务器"
                return@LaunchedEffect
            }
            val server=devices.firstOrNull { it.key==target.server }
            if(server==null) { message="上次使用的服务器不在线，请返回设备列表"; return@LaunchedEffect }
            message="正在读取目录…"
            val folderKey=target.server+target.path
            val restoreCount=places.prefs.getInt("loaded/"+folderKey,0).coerceAtMost(5000)
            var start=offset
            var rows=if(start==0) emptyList() else entries
            do {
                val page=withContext(Dispatchers.IO) { Dlna.browse(server,target.path.lastOrNull() ?: "0",start) }
                rows=(rows+page.items).distinctBy { it.id }
                start+=page.consumed
                more=page.consumed>0 && start<page.total
            } while(more && start<5000 && (start<restoreCount || rows.isEmpty() || (target.file.isNotEmpty() && rows.none { it.id==target.file })))
            entries=rows
            nextOffset=start
            places.prefs.edit().putInt("loaded/"+folderKey,start).apply()
            message=if(rows.isEmpty()) "此目录暂无视频" else ""
            val folder=target.copy(file="",name=if(target.file.isEmpty()) target.name else server.name)
            places.save(folder)
            if(target.file.isNotEmpty()) {
                place=folder
                play(server,rows,target.file)
            }
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { message="无法读取 DLNA，请检查网络或服务器共享设置" }
        finally { busy=false }
    }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        val current=place
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            SourceChoice("重新发现") { devices=emptyList();go(null) }
            if(current!=null) {
                SourceChoice("上一级") {
                    go(if(current.path.isEmpty()) null else current.copy(path=current.path.dropLast(1),file="",name="上级目录"))
                }
                SourceChoice("刷新") { go(current) }
                SourceChoice(if(current in places.favorites) "取消收藏目录" else "收藏目录") { places.toggle(current) }
                Text(current.name,color=GlassInk)
            }
        }
        FavoriteBar(places) { go(it) }
        if(message.isNotEmpty()) Text(message,color=GlassInk)
        if(current==null) {
            LazyVerticalGrid(GridCells.Adaptive(205.dp)) {
                items(devices) { server ->
                    SmbTile(server.name,server.control.host) { go(FilePlace(server.key,emptyList(),server.name)) }
                }
            }
        } else {
            val server=devices.firstOrNull { it.key==current.server }
            val state=savedGrid(places.prefs,current.server+current.path)
            LazyVerticalGrid(GridCells.Adaptive(205.dp),Modifier.weight(1f),state=state,
                horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                items(entries,key={it.id}) { entry ->
                    val folder=entry.url==null
                    val mark=if(folder) current.copy(path=current.path+entry.id,name=entry.name)
                        else current.copy(file=entry.id,name=entry.name)
                    Column {
                        val detail=if(folder) "文件夹" else SmbProgress.label(context,dlnaProgressKey(current.server,entry.id)) ?: "视频"
                        SmbTile(entry.name,detail,entry=SmbLocation.Entry(entry.name,folder,entry.id)) {
                            if(folder) go(mark) else if(server!=null) play(server,entries,entry.id)
                        }
                        SourceChoice(if(mark in places.favorites) "★ 已收藏" else "☆ 收藏") { places.toggle(mark) }
                    }
                }
                if(more && !busy) item { SourceChoice("加载更多") { offset=nextOffset } }
            }
        }
    }
}


