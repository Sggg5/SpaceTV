package com.pico.mydouyin.spatial.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.player.SmbLocation
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import dev.margbug.mydouyin.tv.core.MediaCard
import kotlinx.coroutines.*
import org.json.JSONArray
import java.io.File

internal fun readJavLibrary(context:Context):Map<String,List<Film>> {
    val file=File(context.noBackupFilesDir,"jm.json")
    if(!file.exists()) return emptyMap()
    val data=org.json.JSONObject(file.readText())
    val rows=data.getJSONArray("items")
    val auth=data.getString("authorization")
    return (0 until rows.length()).map { i ->
        val r=rows.getJSONArray(i)
        val workId=r.getString(0)
        val path=r.getString(4)
        val name=path.substringAfterLast('/')
        val root="javmaster://library"
        LibraryPlayback.credentials[root]=auth
        require(path.split('/').none { it.isBlank() || it==".." || it=="." })
        val title=listOf(r.getString(1),r.getString(2)).joinToString(" ").trim().ifBlank { name }
        val hasCover=r.length()>5 && r.optInt(5,0)==1
        val coverTag=if(hasCover) "http://127.0.0.1:18766/cover/"+android.net.Uri.encode(workId) else ""
        workId to Film(root,"http://127.0.0.1:18766/media/"+r.getLong(3)+"/"+android.net.Uri.encode(name),name,title,coverTag)
    }.groupBy({it.first},{it.second})
}

@Composable
internal fun JavLibrary(refresh:Int,onPlay:(MediaCard,List<MediaCard>)->Unit) {
    val ctx=LocalContext.current
    var reload by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<String?>(null) }
    var works by remember { mutableStateOf<Map<String,List<Film>>>(emptyMap()) }
    var status by remember { mutableStateOf("正在读取目录…") }
    LaunchedEffect(refresh,reload) {
        try {
            works=withContext(Dispatchers.IO) { readJavLibrary(ctx) }
            status=if(works.isEmpty()) "请先在电脑运行 Sync-JavMaster.ps1 同步共享目录，再点刷新。" else ""
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { status="目录读取失败，请重新同步。" }
    }
    val parts=works[selected]
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        if(parts!=null) SourceChoice("返回影片") { selected=null }
        else TextField(query,{query=it},singleLine=true,modifier=Modifier.weight(1f),placeholder={Text("搜索编号、影片或文件名",color=GlassSecondary)})
        SourceChoice("刷新") { reload++ }
    }
    Text(status.ifEmpty { if(parts==null) "${works.size} 部影片 · 头显直接播放" else "选择文件播放 · ${parts.size} 个文件" },color=GlassSecondary)
    val groups=if(parts!=null) parts.map { listOf(it) } else works.values.filter { files ->
        files.any { (it.title+" "+it.name).contains(query.trim(),true) }
    }
    key(selected,query) {
        LazyVerticalGrid(GridCells.Adaptive(205.dp),Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            items(groups) { files ->
                val f=files.first()
                
                val auth=LibraryPlayback.credentials["javmaster://library"]
                SmbTile(
                    if(parts==null) f.title else f.name,
                    if(files.size>1) "${files.size} 个文件 · 选集" else "头显播放",
                    null,
                    SmbLocation.Entry(f.name,false,f.path),
                    coverUrl=f.tags.ifBlank { null },
                    coverAuth=auth
                ) {
                    if(files.size>1) selected=works.entries.first { it.value===files }.key
                    else {
                        val queue=(parts ?: files).map(LibraryPlayback::card)
                        onPlay(queue.first { it.id==f.key },queue)
                    }
                }
            }
        }
    }
}

