package com.pico.mydouyin.spatial.ui

import android.net.Uri
import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pico.mydouyin.spatial.player.SmbLocation
import com.pico.spatial.ui.design.Text
import dev.margbug.mydouyin.tv.core.MediaCard
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object LocalFolders {
    data class Entries(val folders:List<File>,val videos:List<File>)
    fun list(root:File,folder:File):Entries {
        val base=root.canonicalFile
        val current=folder.canonicalFile
        require(current==base || current.path.startsWith(base.path+File.separator)) { "目录不在头显存储中" }
        val children=current.listFiles() ?: throw java.io.IOException("无法读取此目录")
        val accessible=children.filter { file ->
            val canonical=runCatching { file.canonicalFile }.getOrNull()
            canonical!=null && (canonical==base || canonical.path.startsWith(base.path+File.separator))
        }
        return Entries(accessible.filter { it.isDirectory }.sortedBy { it.name.lowercase() },
            accessible.filter { it.isFile && it.extension.lowercase() in SmbLocation.extensions }.sortedBy { it.name.lowercase() })
    }
}

@Composable
internal fun ColumnScope.LocalFolderBrowser(refresh:Int,onPlay:(MediaCard,List<MediaCard>)->Unit) {
    val root=remember { Environment.getExternalStorageDirectory().canonicalFile }
    var folder by remember { mutableStateOf(root) }
    var entries by remember { mutableStateOf(LocalFolders.Entries(emptyList(),emptyList())) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(folder,refresh) {
        loading=true
        try { entries=withContext(Dispatchers.IO) { LocalFolders.list(root,folder) }; error="" }
        catch(e:CancellationException) { throw e }
        catch(e:Exception) { entries=LocalFolders.Entries(emptyList(),emptyList()); error="无法读取此目录，系统可能限制了访问。" }
        finally { loading=false }
    }
    val films=remember(entries) { entries.videos.map { file ->
        Film("local-file://storage",Uri.fromFile(file).toString(),file.name,file.nameWithoutExtension,"")
    } }
    val cards=remember(films) { films.map(LibraryPlayback::card) }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        if(folder!=root) SourceChoice("上一级") { folder=folder.parentFile ?: root }
        Text(if(folder==root) "头显存储" else "头显存储 / "+folder.relativeTo(root).path,color=GlassInk,maxLines=1)
    }
    when {
        loading -> Text("正在读取文件夹…",color=GlassSecondary)
        error.isNotEmpty() -> Text(error,color=GlassInk)
        entries.folders.isEmpty() && entries.videos.isEmpty() -> Text("此文件夹没有子文件夹或支持的视频",color=GlassSecondary)
    }
    LazyColumn(Modifier.fillMaxWidth().weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        items(entries.folders,key={"folder:"+it.path}) { item ->
            Row(Modifier.fillMaxWidth().background(GlassButton,RoundedCornerShape(14.dp))
                .gazeHoverHighlight(RoundedCornerShape(14.dp))
                .clickable { folder=item.canonicalFile }.padding(12.dp)) {
                Text("📁  "+item.name,color=GlassInk,maxLines=1)
            }
        }
        itemsIndexed(films,key={_,film->"video:"+film.key}) { index,film ->
            Row(Modifier.fillMaxWidth().background(GlassButton,RoundedCornerShape(14.dp))
                .gazeHoverHighlight(RoundedCornerShape(14.dp))
                .clickable { onPlay(cards[index],cards) }.padding(12.dp)) {
                Text(film.name,color=GlassInk,maxLines=1)
            }
        }
    }
}
