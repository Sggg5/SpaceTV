package com.pico.mydouyin.spatial.ui


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.grid.*

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.*
import com.pico.mydouyin.spatial.player.*
import dev.margbug.mydouyin.tv.core.MediaCard
import kotlinx.coroutines.*

@Composable
internal fun SmbWorkbench(refresh:Int,addFolder:(String)->Unit,onPlay:(MediaCard,List<MediaCard>)->Unit) {
    var address by remember { mutableStateOf("") }
    var server by remember { mutableStateOf<SmbLocation?>(null) }
    var path by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(emptyList<SmbLocation.Entry>()) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val context=androidx.compose.ui.platform.LocalContext.current.applicationContext
    val places=rememberPlaces("smb")
    var scanning by remember { mutableStateOf(places.last()==null) }
    var devices by remember { mutableStateOf(emptyMap<String,String>()) }
    var scanned by remember { mutableStateOf(false) }
    LaunchedEffect(scanning,server) {
        if(scanning && server==null) {
            devices=emptyMap()
            error=""
            try {
                withTimeoutOrNull(12000) { smbDevices(context).collect { devices=it } }
                scanned=true
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { error="扫描不可用，请手动输入地址" }
            finally { scanning=false }
        }
    }
    fun browse(host:SmbLocation,target:String,file:String="") {
        if(busy) return
        busy=true
        error=""
        scope.launch {
            try {
                entries=withContext(Dispatchers.IO) { host.list(target) }
                server=host
                path=target
                places.save(FilePlace(host.host,listOf(host.root,target),target.substringAfterLast('/').ifBlank { host.host }))
                if(file.isNotEmpty()) {
                    if(entries.any { !it.folder && it.path==file }) {
                        val cards=SmbQueue.prepare(host,entries)
                        onPlay(cards.first { it.title==file.substringAfterLast('/') },cards)
                    } else error="收藏的文件已移动或不可用"
                }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                error=when {
                    e is org.codelibs.jcifs.smb.impl.SmbAuthException -> "共享拒绝访客读取，请确认允许免密访问"
                    target.isEmpty() -> "无法列出共享，请直接输入 IP/共享名"
                    else -> "无法打开目录，请检查网络、共享路径、权限及 SMB2/3 设置"
                }
            } finally { busy=false }
        }
    }
    fun open(place:FilePlace) {
        if(busy) return
        scanning=false
        val host=SmbLocation(place.server+"/"+place.path.first())
        address=place.server
        browse(host,place.path.last(),place.file)
    }
    LaunchedEffect(Unit) { places.last()?.let { open(it) } }
    LaunchedEffect(refresh) {
        server?.let { browse(it,path) } ?: run { if(refresh > 0) scanning=true }
    }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        FavoriteBar(places,::open)
        val host=server
        if(host==null) {
            Text("局域网共享  ·  SMB 2 / 3",color=GlassInk)
            TextField(value=address,onValueChange={address=it},singleLine=true,
                placeholder={Text("地址，例如 192.168.1.10/电影",color=GlassSecondary)})
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                SourceChoice(if(scanning) "停止扫描" else "扫描局域网",true) { scanning=!scanning }
                SourceChoice("访客连接") {
                    if(!busy) try {
                        val location=SmbLocation(address)
                        browse(location,location.root)
                    } catch(e:IllegalArgumentException) { error="请输入 IP 或主机名，可附加端口和共享路径" }
                }
            }
            if(scanning) Text("正在查找局域网共享…",color=GlassSecondary)
            else if(scanned && devices.isEmpty()) Text("未发现设备，可手动输入 IP/共享名",color=GlassSecondary)
            if(error.isNotEmpty() || busy) Text(if(busy) "正在读取…" else error,color=GlassInk)
            LazyVerticalGrid(columns=GridCells.Adaptive(205.dp), modifier=Modifier.weight(1f).fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(12.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                items(devices.entries.toList()) { device ->
                    SmbTile(device.key,device.value) {
                        if(!busy) {
                            address=device.value
                            scanning=false
                            browse(SmbLocation(address),"")
                        }
                    }
                }
            }
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                if(path.isNotEmpty() && !busy) SourceChoice("加入资源库",true) { addFolder("smb://"+host.host+"/"+path) }
                SourceChoice("更换服务器") { if(!busy) { places.save(null);server=null; entries=emptyList(); error=""; scanning=true } }
                if(path!=host.root) SourceChoice("上一级") { browse(host,path.substringBeforeLast('/',"")) }
                SourceChoice("刷新") { browse(host,path) }
                Text(path.ifEmpty { "共享目录" },color=GlassInk,maxLines=1)
            }
        }
        if(host!=null && (busy || error.isNotEmpty())) Text(if(busy) "正在读取…" else error,color=GlassInk)
        if(host!=null && !busy) {
            val grid=savedGrid(places.prefs,host.host+"/"+path)
            if(entries.isEmpty()) Text(if(path.isEmpty()) "未列出共享，请点更换服务器并补充共享名" else "没有可浏览的文件夹或视频",color=GlassSecondary)
            LazyVerticalGrid(state=grid, columns=GridCells.Adaptive(205.dp), modifier=Modifier.weight(1f).fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(12.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                items(entries,key={it.path}) { entry ->
                    val mark=FilePlace(host.host,listOf(host.root,if(entry.folder) entry.path else path),entry.name,if(entry.folder) "" else entry.path)
                    Column {
                    SmbTile(entry.name,if(entry.folder) "文件夹" else SmbProgress.label(context,smbIdentity(host.host,entry.path)) ?: entry.name.substringAfterLast('.').uppercase(),host,entry) {
                        if(entry.folder) browse(host,entry.path)
                        else {
                            val cards=SmbQueue.prepare(host,entries)
                            onPlay(cards.first { it.title==entry.name },cards)
                        }
                    }
                    SourceChoice(if(mark in places.favorites) "★ 已收藏" else "☆ 收藏") { places.toggle(mark) }
                    }
                }
            }
        }
    }
}








