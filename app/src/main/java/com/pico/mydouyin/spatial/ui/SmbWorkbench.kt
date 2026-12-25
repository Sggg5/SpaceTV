package com.pico.mydouyin.spatial.ui


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions

import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.pico.mydouyin.spatial.R
import com.pico.spatial.ui.design.*
import com.pico.mydouyin.spatial.player.*
import dev.margbug.mydouyin.tv.core.MediaCard
import kotlinx.coroutines.*

@Composable
internal fun SmbWorkbench(refresh:Int,addFolder:(String)->Unit,onPlay:(MediaCard,List<MediaCard>)->Unit) {
    var address by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var server by remember { mutableStateOf<SmbLocation?>(null) }
    var path by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(emptyList<SmbLocation.Entry>()) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val context=androidx.compose.ui.platform.LocalContext.current.applicationContext
    val places=rememberPlaces("smb")
    var sortBy by remember { mutableStateOf(places.prefs.getString("smb_sort_by", "name") ?: "name") }
    var sortAsc by remember { mutableStateOf(places.prefs.getBoolean("smb_sort_asc", true)) }
    val sortedEntries = remember(entries, sortBy, sortAsc) {
        val comparator = when (sortBy) {
            "time" -> {
                val base = compareBy<SmbLocation.Entry>({ it.lastModified }, { it.name.lowercase() })
                if (sortAsc) base else base.reversed()
            }
            "size" -> {
                val base = compareBy<SmbLocation.Entry>({ it.size }, { it.name.lowercase() })
                if (sortAsc) base else base.reversed()
            }
            else -> {
                val base = compareBy<SmbLocation.Entry> { it.name.lowercase() }
                if (sortAsc) base else base.reversed()
            }
        }
        entries.sortedWith(compareBy<SmbLocation.Entry> { !it.folder }.then(comparator))
    }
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
                error = SmbLocation.diagnoseError(e, target)
            } finally { busy=false }
        }
    }
    fun open(place:FilePlace) {
        if(busy) return
        scanning=false
        val host=SmbLocation(place.server+"/"+place.path.first())
        address=if(place.path.first().isEmpty()) place.server else place.server+"/"+place.path.first()
        if(username.isBlank()) username=SmbLocation.usernameOf(host.host)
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
                placeholder={Text("地址，例如 192.168.1.10/电影（或 smb://账号:密码@IP/共享名）",color=GlassSecondary)})
            TextField(value=username,onValueChange={username=it},singleLine=true,
                placeholder={Text("用户名（访客留空；Windows/NAS 填账号，域账号用 域\\用户名）",color=GlassSecondary)})
            Box(Modifier.fillMaxWidth().background(GlassButton,RoundedCornerShape(16.dp)).padding(16.dp)) {
                if(password.isEmpty()) Text("密码（仅本次运行保留，访客连接可留空）",color=GlassSecondary)
                BasicTextField(password,{password=it},Modifier.fillMaxWidth(),
                    textStyle=TextStyle(color=GlassInk,fontSize=20.sp),singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),visualTransformation=PasswordVisualTransformation())
            }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                SourceChoice(if(scanning) "停止扫描" else "扫描局域网",true) { scanning=!scanning }
                SourceChoice(if(username.isBlank()) "连接" else "账号连接") {
                    if(!busy) try {
                        val location=SmbLocation(address)
                        if(username.isNotBlank() || !location.hasEmbeddedCredentials) {
                            SmbLocation.setAccount(location.host,username,password)
                        }
                        scanning=false
                        browse(location,location.root)
                    } catch(e:IllegalArgumentException) { error="请输入 IP 或主机名，可附加端口和共享路径（如 192.168.1.10/电影）" }
                }
            }
            if(scanning) Text("正在查找局域网 SMB 共享…（Windows 电脑请直接输入 IP/共享名）",color=GlassSecondary)
            else if(scanned && devices.isEmpty()) Text("未扫描到设备：Windows 默认不广播 mDNS，请直接输入 IP/共享名（如 192.168.1.10/电影）并填写账号密码。",color=GlassSecondary)
            else Text("提示：Windows 共享通常需要填写「IP/共享名」和电脑账号密码，仅填 IP 可能被系统拒绝列出共享。",color=GlassSecondary)
            if(error.isNotEmpty() || busy) Text(if(busy) "正在读取…" else error,color=GlassInk)
            LazyVerticalGrid(columns=GridCells.Adaptive(205.dp), modifier=Modifier.weight(1f).fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(12.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                items(devices.entries.toList()) { device ->
                    SmbTile(device.key,device.value) {
                        if(!busy) {
                            address=device.value
                            scanning=false
                            val location=SmbLocation(address)
                            SmbLocation.setAccount(location.host,username,password)
                            browse(location,"")
                        }
                    }
                }
            }
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(GlassButton)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if(path!=host.root) SourceIconChoice(R.drawable.ic_ctrl_up,"上一级") { browse(host,path.substringBeforeLast('/',"")) }
                SourceIconChoice(R.drawable.ic_refresh,"刷新") { browse(host,path) }
                Text(
                    text = path.ifEmpty { "共享目录" },
                    style = PicoTheme.typography.bodyMedium,
                    color = GlassInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                )
                SourceChoice("排序：${when (sortBy) { "time" -> "时间"; "size" -> "大小"; else -> "名称" }}") {
                    val nextBy = when (sortBy) {
                        "name" -> "time"
                        "time" -> "size"
                        else -> "name"
                    }
                    val nextAsc = nextBy == "name"
                    sortBy = nextBy
                    sortAsc = nextAsc
                    places.prefs.edit().putString("smb_sort_by", nextBy).putBoolean("smb_sort_asc", nextAsc).apply()
                }
                SourceChoice(if (sortAsc) "↑" else "↓") {
                    sortAsc = !sortAsc
                    places.prefs.edit().putBoolean("smb_sort_asc", sortAsc).apply()
                }
                if(path.isNotEmpty() && !busy) SourceIconChoice(R.drawable.ic_ctrl_folder_add,"加入资源库",true) { addFolder("smb://"+host.host+"/"+path) }
                SourceIconChoice(R.drawable.ic_ctrl_server,"更换服务器") { if(!busy) { places.save(null);server=null; entries=emptyList(); error=""; scanning=true } }
            }
        }
        if(host!=null && (busy || error.isNotEmpty())) Text(if(busy) "正在读取…" else error,color=GlassInk)
        if(host!=null && !busy) {
            val grid=savedGrid(places.prefs,host.host+"/"+path)
            if(entries.isEmpty()) Text(if(path.isEmpty()) "未列出共享，请点更换服务器并补充共享名" else "没有可浏览的文件夹或视频",color=GlassSecondary)
            LazyVerticalGrid(state=grid, columns=GridCells.Adaptive(205.dp), modifier=Modifier.weight(1f).fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(12.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                items(sortedEntries,key={it.path}) { entry ->
                    val mark=FilePlace(host.host,listOf(host.root,if(entry.folder) entry.path else path),entry.name,if(entry.folder) "" else entry.path)
                    SmbTile(
                        title = entry.name,
                        detail = if(entry.folder) "文件夹" else SmbProgress.label(context,smbIdentity(host.host,entry.path)) ?: entry.name.substringAfterLast('.').uppercase(),
                        host = host,
                        entry = entry,
                        isFavorite = mark in places.favorites,
                        onToggleFavorite = { places.toggle(mark) },
                    ) {
                        if(entry.folder) browse(host,entry.path)
                        else {
                            val cards=SmbQueue.prepare(host,sortedEntries)
                            onPlay(cards.first { it.title==entry.name },cards)
                        }
                    }
                }
            }
        }
    }
}








