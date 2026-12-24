package com.pico.mydouyin.spatial.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import com.pico.mydouyin.spatial.player.SmbLocation
import com.pico.mydouyin.spatial.player.SmbProgress
import com.pico.mydouyin.spatial.player.smbIdentity
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import dev.margbug.mydouyin.tv.core.MediaCard
import kotlinx.coroutines.*
import okhttp3.Credentials

import org.json.JSONArray
import java.io.File
import java.util.UUID

private object FilmIndex {
    val folders=mutableStateMapOf<String,List<Film>>()
    var loaded by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var notice by mutableStateOf("")
    val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    var job:Job?=null
    fun file(c:Context,r:String)=AtomicFile(File(c.noBackupFilesDir,"films-"+UUID.nameUUIDFromBytes(r.toByteArray())+".json"))
    fun load(c:Context) {
        if(loaded || busy) return
        busy=true
        scope.launch {
            try {
                val stored=withContext(Dispatchers.IO) {
                    c.noBackupFilesDir.listFiles().orEmpty().filter { it.name.startsWith("films-") && it.extension=="json" }.mapNotNull { f ->
                        runCatching {
                            val data=JSONArray(AtomicFile(f).readFully().decodeToString())
                            data.getString(0) to (1 until data.length()).map {
                                val a=data.getJSONArray(it)
                                Film(a.getString(0),a.getString(1),a.getString(2),a.getString(3),a.getString(4))
                            }
                        }.getOrNull()
                    }
                }
                folders.putAll(stored)
                loaded=true
            } finally { busy=false }
        }
    }
    fun scan(c:Context,root:String) {
        if(busy) return
        busy=true
        notice="正在扫描影片…"
        job=scope.launch {
            try {
                val films=LibraryFiles.scan(c,root)
                withContext(Dispatchers.IO) {
                    val data=JSONArray().put(root)
                    films.forEach { data.put(it.json()) }
                    val target=file(c,root)
                    val stream=target.startWrite()
                    try { stream.write(data.toString().toByteArray()); target.finishWrite(stream) }
                    catch(e:Exception) { target.failWrite(stream); throw e }
                }
                folders[root]=films
                notice="扫描完成 · ${films.size} 部影片"
            } catch(e:CancellationException) { notice="已停止扫描"; throw e }
            catch(e:Exception) {
                notice=e.message?.takeIf { it.startsWith("WebDAV 返回") || it.startsWith("目录过大") }
                    ?: "扫描失败，请检查目录读取权限、网络或网盘授权。已保留上次索引。"
            } finally { busy=false; job=null }
        }
    }
}

@Composable
internal fun LibraryWorkbench(refresh:Int,onPlay:(MediaCard,List<MediaCard>)->Unit) {
    val c=LocalContext.current.applicationContext
    val index=FilmIndex
    val prefs=remember { c.getSharedPreferences("film-flags",Context.MODE_PRIVATE) }
    var tab by remember { mutableStateOf(prefs.getString("tab","影片") ?: "影片") } 
    LaunchedEffect(tab) { prefs.edit().putString("tab",tab).apply() }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(prefs.getString("filter","全部") ?: "全部") }
    LaunchedEffect(filter) { prefs.edit().putString("filter",filter).apply() }
    var fav by remember { mutableStateOf(prefs.getStringSet("fav",emptySet()).orEmpty().toSet()) }
    var seen by remember { mutableStateOf(prefs.getStringSet("seen",emptySet()).orEmpty().toSet()) }
    var detail by remember { mutableStateOf<Film?>(null) }
    var address by remember { mutableStateOf("") }

    fun add(root:String) {
        if(index.busy) return
        tab="影片"; query=""; filter="全部"; detail=null
        index.scan(c,root)
    }
    LaunchedEffect(Unit) { index.load(c) }
    val picked=LibraryPicker.result.value
    LaunchedEffect(picked,index.loaded,index.busy) {
        if(picked!=null && index.loaded && !index.busy) {
            LibraryPicker.result.value=null
            if(picked.isEmpty()) index.notice="系统文件夹选择器不可用，或未获得目录授权"
            else add(picked)
        }
    }
    val films=remember(index.folders.toMap(),query,filter,fav,seen) {
        index.folders.values.flatten().filter { f ->
            val matches=when(filter) {
                "收藏" -> f.key in fav
                "已看" -> f.key in seen
                "未看" -> f.key !in seen
                "VR" -> f.name.contains("vr",true) || f.tags.contains("VR",true)
                "全部" -> true
                else -> filter==f.origin
            }
            matches && (f.title+" "+f.name+" "+f.tags).contains(query.trim(),true)
        }.sortedBy { it.title.lowercase() }
    }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            items(listOf("影片","SMB","DLNA","网盘","本地","目录管理","JavMaster")) { name ->
                SourceChoice(name,tab==name) { tab=name; detail=null; if(!index.busy) index.notice="" }
            }
        }
        if(index.notice.isNotEmpty() || index.busy) Row {
            Text(index.notice.ifEmpty { "读取资源库…" },Modifier.weight(1f),color=GlassInk)
            if(index.job!=null) SourceChoice("停止扫描") { index.job?.cancel() }
        }
        when(tab) {
            "DLNA" -> DlnaBrowser(refresh,onPlay)
            "SMB" -> SmbWorkbench(refresh,::add,onPlay)
            "本地" -> {
                val permTick=LibraryPicker.permissionResult.value
                var hasPerm by remember(permTick) { mutableStateOf(LibraryPicker.hasMediaPermission(c)) }
                var localVideos by remember { mutableStateOf<List<Film>>(emptyList()) }
                var localLoading by remember { mutableStateOf(false) }
                var localScanTick by remember { mutableIntStateOf(0) }
                LaunchedEffect(hasPerm,permTick,localScanTick,refresh) {
                    if(hasPerm) {
                        localLoading=true
                        localVideos=LibraryFiles.scanMediaStore(c)
                        localLoading=false
                    }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(!hasPerm) {
                        SourceChoice("授权读取头显视频",true) {
                            runCatching {
                                c.startActivity(Intent(c,LibraryPicker::class.java)
                                    .putExtra(LibraryPicker.EXTRA_REQUEST_MEDIA,true)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }.onFailure { index.notice="无法请求存储权限" }
                        }
                    } else {
                        SourceChoice("刷新本地视频",true) { localScanTick++ }
                    }
                    SourceChoice("选择文件夹") {
                        runCatching { c.startActivity(Intent(c,LibraryPicker::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { index.notice="无法打开系统文件夹选择器" }
                    }
                }
                when {
                    !hasPerm -> Text("授权后可直接浏览并播放头显里的所有视频（Movies / Download / DCIM 等），也可点「选择文件夹」导入含 NFO 的目录。",color=GlassSecondary)
                    localLoading -> Text("正在读取头显本地视频…",color=GlassSecondary)
                    localVideos.isEmpty() -> Text("未在头显媒体库中找到视频文件，请确认文件已放入 Movies / Download 等目录。",color=GlassSecondary)
                    else -> {
                        val cards=remember(localVideos) { localVideos.map(LibraryPlayback::card) }
                        LazyColumn(modifier=Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(localVideos,key={_,f->f.key}) { i,film ->
                                Row(Modifier.fillMaxWidth().background(GlassButton,RoundedCornerShape(14.dp))
                                    .clickable { onPlay(cards[i],cards) }.padding(12.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text(film.title,color=GlassInk,maxLines=1)
                                        if(film.tags.isNotBlank()) Text(film.tags,color=GlassSecondary,maxLines=1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            "网盘" -> DriveBrowser(address,{ address=it },refresh,::add,onPlay)
            "JavMaster" -> JavLibrary(refresh,onPlay)
            "目录管理" -> {
                Text("移除只清理资源库索引，原文件保留。",color=GlassSecondary)
                LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    items(index.folders.keys.toList(),key={it}) { root ->
                        Text(Uri.decode(root)+" · "+index.folders[root]?.size+" 部",color=GlassInk)
                        Row {
                            SourceChoice("重新扫描") { add(root) }
                            if(root.isDavRoot()) SourceChoice("重新授权") { address=root; tab="网盘" }
                            SourceChoice("移除") {
                                if(!index.busy) {
                                    index.file(c,root).delete()
                                    index.folders.remove(root)
                                    LibraryPlayback.credentials.remove(root)
                                    LibraryPlayback.davAccounts.remove(root)
                                    if(root.startsWith("content:")) runCatching {
                                        c.contentResolver.releasePersistableUriPermission(Uri.parse(root),Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            else -> {
                val film=detail
                if(film!=null) {
                    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text(film.title,color=GlassInk)
                        Text(film.origin+" · "+film.name,color=GlassSecondary)
                        if(film.tags.isNotBlank()) Text(film.tags,color=GlassInk)
                        LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            item { SourceChoice("返回") { detail=null } }
                            val resume=if(film.origin=="SMB") SmbProgress.label(c,smbIdentity(SmbLocation(film.root).host,film.path)) else if(film.root.isDavRoot()) SmbProgress.label(c,LibraryPlayback.davVideoFor(film.root,film.path,film.name).key) else null
                            item { SourceChoice(resume ?: "播放",true) {
                                val queue=(if(film.origin=="SMB" || film.root.isDavRoot()) {
                                    index.folders[film.root].orEmpty().filter { it.path.substringBeforeLast('/')==film.path.substringBeforeLast('/') }.ifEmpty { listOf(film) }
                                } else if(film in films) films else listOf(film)).map(LibraryPlayback::card)
                                onPlay(queue.first { it.id==film.key },queue)
                            } }
                            item { SourceChoice(if(film.key in fav) "取消收藏" else "收藏",film.key in fav) {
                                fav=if(film.key in fav) fav-film.key else fav+film.key
                                prefs.edit().putStringSet("fav",fav).apply()
                            } }
                            item { SourceChoice(if(film.key in seen) "标为未看" else "标为已看",film.key in seen) {
                                seen=if(film.key in seen) seen-film.key else seen+film.key
                                prefs.edit().putStringSet("seen",seen).apply()
                            } }
                        }
                    }
                } else {
                    TextField(query,{query=it},singleLine=true,placeholder={Text("搜索片名、文件名、演员、编号或标签",color=GlassSecondary)})
                    LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        items(listOf("全部","收藏","未看","已看","VR","SMB","网盘","本地")) { name ->
                            SourceChoice(name,filter==name) { filter=name }
                        }
                    }
                    if(films.isEmpty() && !index.busy) Text(if(index.folders.isEmpty()) "从 SMB、网盘或本地添加影片目录，扫描后在这里查看。" else "没有匹配的影片",color=GlassInk)
                    LazyVerticalGrid(GridCells.Adaptive(205.dp),Modifier.weight(1f),state=savedGrid(prefs,"films/"+filter+"/"+query),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        items(films,key={it.key}) { f ->
                            val host=remember(f.root) { if(f.origin=="SMB") SmbLocation(f.root) else null }
                            val entry=remember(f.path) { SmbLocation.Entry(f.name,false,f.path) }
                            SmbTile(f.title,f.origin+(if(f.key in fav) " · 收藏" else "")+(if(f.key in seen) " · 已看" else ""),host,entry) { detail=f }
                        }
                    }
                }
            }
        }
    }
}






