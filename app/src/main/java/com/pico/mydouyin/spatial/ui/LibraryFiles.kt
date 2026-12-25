package com.pico.mydouyin.spatial.ui

import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract as Docs
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.compose.runtime.mutableStateOf
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.pico.mydouyin.spatial.player.*
import dev.margbug.mydouyin.tv.core.*
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.xml.parsers.DocumentBuilderFactory

class LibraryPicker : Activity() {
    companion object {
        internal val result=mutableStateOf<String?>(null)
        internal val videoResult=mutableStateOf<Uri?>(null)
        internal val permissionResult=mutableStateOf(0)
        const val EXTRA_REQUEST_MEDIA="request_media"
        fun hasMediaPermission(ctx:Context):Boolean {
            val perms=if(Build.VERSION.SDK_INT>=33) listOf(android.Manifest.permission.READ_MEDIA_VIDEO)
                else listOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
            if(perms.all { ContextCompat.checkSelfPermission(ctx,it)==PackageManager.PERMISSION_GRANTED }) return true
            return Build.VERSION.SDK_INT>=34 &&
                ContextCompat.checkSelfPermission(ctx,android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)==PackageManager.PERMISSION_GRANTED
        }
    }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        if(state==null) try {
            if(intent.getBooleanExtra(EXTRA_REQUEST_MEDIA,false)) {
                val req=if(Build.VERSION.SDK_INT>=34) arrayOf(
                    android.Manifest.permission.READ_MEDIA_VIDEO,
                    android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) else if(Build.VERSION.SDK_INT>=33) arrayOf(android.Manifest.permission.READ_MEDIA_VIDEO)
                else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                requestPermissions(req,2)
            } else {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                ),1)
            }
        } catch(_:Exception) { result.value=""; finish() }
    }
    override fun onRequestPermissionsResult(code:Int,permissions:Array<out String>,grantResults:IntArray) {
        super.onRequestPermissionsResult(code,permissions,grantResults)
        permissionResult.value++
        finish()
    }
    override fun onActivityResult(code:Int,status:Int,data:Intent?) {
        super.onActivityResult(code,status,data)
        val uri=data?.data
        if(status==RESULT_OK && uri!=null) {
            // Keep the granted session URI even when a provider refuses persistable permissions.
            runCatching { contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            result.value=uri.toString()
        }
        finish()
    }
}

internal fun String.isDavRoot()=startsWith("https://") || startsWith("http://")

internal fun mountAddress(address:String,quark:Boolean,mount:String):String {
    val u=address.trim().toHttpUrl()
    require(u.username.isEmpty() && u.password.isEmpty() && u.query==null && u.fragment==null)
    if(!u.isHttps) {
        val n=u.host.split('.').map { it.toInt() }
        require(n.size==4 && n.all { it in 0..255 } &&
            (n[0]==10 || n[0]==192 && n[1]==168 || n[0]==172 && n[1] in 16..31))
    }
    val b=u.newBuilder()
    if(quark) {
        if(u.encodedPath=="/") b.addPathSegment("dav")
        for(s in mount.trim().trim('/').split('/').filter { it.isNotBlank() }) {
            require(s!="." && s!=".." && 92.toChar() !in s)
            b.addPathSegment(s)
        }
    }
    return b.build().toString().trimEnd('/')+"/"
}

internal data class Film(val root:String,val path:String,val name:String,val title:String,val tags:String,
    val dlnaId:String?=null,val folder:DlnaFolder?=null,val loadSiblings:Boolean=false,val localFolder:String="") {
    val key get()=if(dlnaId!=null && folder!=null) dlnaKey(folder.server.key,dlnaId) else UUID.nameUUIDFromBytes((root+"\n"+path).toByteArray()).toString()
    val origin get()=when {
        root=="javmaster://library" -> "JavMaster"
        root=="browser://web" -> "浏览器"
        root.startsWith("dlna:") -> "DLNA"
        root.startsWith("smb:") -> "SMB"
        root.isDavRoot() -> "网盘"
        else -> "本地"
    }
    fun json()=JSONArray(listOf(root,path,name,title,tags))
}

internal object LibraryPlayback {
    val credentials=ConcurrentHashMap<String,String>()
    val browserHeaders=ConcurrentHashMap<String,Map<String,String>>()
    private val tracks=ConcurrentHashMap<String,Film>()
    val client=OkHttpClient.Builder().followSslRedirects(false).build()
    fun card(f:Film):MediaCard {
        tracks[f.key]=f
        return MediaCard(Mode.of("library"),f.key,f.title,author=f.origin)
    }
    fun subtitleSource(id:String)=tracks[id]?.takeIf { it.origin=="SMB" }?.let {
        SmbVideo(SmbLocation(it.root),it.path)
    }
    val davAccounts=ConcurrentHashMap<String,String>()
    fun davVideoFor(root:String,path:String,name:String)=davVideo(davAccounts[root].orEmpty(),path,name)
    fun networkFilm(id:String)=tracks[id]?.takeIf { it.folder!=null || it.root.isDavRoot() }
    fun series(id:String)=tracks[id]?.let {
        if(it.folder!=null) return@let it.folder.series(it.name)
        seriesForFile(it.root+"/"+it.path.substringBeforeLast('/',""),it.name)
    }
    fun filename(id:String)=tracks[id]?.name.orEmpty()
    fun session(card:MediaCard):PlaySession {
        val f=tracks[card.id] ?: error("请从资源库重新打开")
        return PlaySession("library:"+UUID.randomUUID(),card.source,card.id,card.title,author=f.origin,
            streamUrl=if(f.origin=="SMB") "smbmedia://local/"+card.id else f.path,streamType="progressive")
    }
    fun factory(context:Context,id:String):DataSource.Factory {
        val f=tracks.getValue(id)
        return when(f.origin) {
            "SMB" -> {
                val host=SmbLocation(f.root)
                DataSource.Factory { SmbSource(host,f.path) }
            }
            "DLNA" -> OkHttpDataSource.Factory(client)
            "浏览器" -> OkHttpDataSource.Factory(client.newBuilder().followRedirects(true).build()).apply {
                browserHeaders[f.key]?.takeIf { it.isNotEmpty() }?.let { setDefaultRequestProperties(it) }
            }
            "JavMaster" -> OkHttpDataSource.Factory(client.newBuilder().followRedirects(false).proxy(java.net.Proxy.NO_PROXY).build())
                .setDefaultRequestProperties(mapOf("Authorization" to credentials.getValue(f.root)))
            "网盘" -> OkHttpDataSource.Factory(client).apply {
                credentials[f.root]?.let { setDefaultRequestProperties(mapOf("Authorization" to it)) }
            }
            else -> DefaultDataSource.Factory(context)
        }
    }
}

internal object LibraryFiles {
    data class Entry(val name:String,val path:String,val dir:Boolean)
    internal fun xml(bytes:ByteArray):org.w3c.dom.Document {
        require(bytes.size<=4194304 && bytes.none { it==0.toByte() })
        val text=bytes.decodeToString()
        require(!text.contains("<!DOCTYPE",true) && !text.contains("<!ENTITY",true))
        return DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware=true
            isExpandEntityReferences=false
        }.newDocumentBuilder().parse(org.xml.sax.InputSource(text.reader()))
    }
    fun metadata(bytes:ByteArray):Pair<String,String> {
        val doc=xml(bytes)
        fun fields(tag:String):List<String> {
            val nodes=doc.getElementsByTagName(tag)
            return (0 until minOf(20,nodes.length)).map { nodes.item(it).textContent.trim().take(160) }
        }
        val actors=doc.getElementsByTagName("actor")
        val names=(0 until minOf(20,actors.length)).mapNotNull {
            (actors.item(it) as org.w3c.dom.Element).getElementsByTagName("name").item(0)?.textContent?.trim()
        }
        return fields("title").firstOrNull().orEmpty() to
            (fields("num")+fields("year")+names+fields("studio")+fields("genre")+fields("tag")).distinct().joinToString(" · ").take(1024)
    }
    fun filmFromUri(ctx:Context,uri:Uri):Film {
        val name=runCatching {
            ctx.contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use { c ->
                if(c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { "本地视频" }
        return Film("local-file://picked",uri.toString(),name,name.substringBeforeLast('.'),"")
    }
    suspend fun scanMediaStore(ctx:Context):List<Film> = withContext(Dispatchers.IO) {
        val collection=MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val cols=arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.RELATIVE_PATH,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT
        )
        checkNotNull(ctx.contentResolver.query(collection,cols,null,null,"${MediaStore.Video.Media.DATE_MODIFIED} DESC")) { "视频媒体库不可用" }.use { c ->
                val idIdx=c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameIdx=c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val pathIdx=c.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                val wIdx=c.getColumnIndex(MediaStore.Video.Media.WIDTH)
                val hIdx=c.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                buildList {
                    while(c.moveToNext()) {
                        val id=c.getLong(idIdx)
                        val name=c.getString(nameIdx) ?: continue
                        val rel=if(pathIdx>=0) c.getString(pathIdx).orEmpty().trim('/') else ""
                        val w=if(wIdx>=0) c.getInt(wIdx) else 0
                        val h=if(hIdx>=0) c.getInt(hIdx) else 0
                        val res=if(w>0 && h>0) "${w}×${h}" else ""
                        val tag=listOf(rel,res).filter { it.isNotBlank() }.joinToString(" · ")
                        val uri=ContentUris.withAppendedId(collection,id).toString()
                        add(Film("mediastore://local",uri,name,name.substringBeforeLast('.'),tag,localFolder=rel))
                    }
                }
        }
    }
    private fun local(ctx:Context,root:String,path:String):List<Entry> {
        val tree=Uri.parse(root)
        val dir=if(path==root) Docs.getTreeDocumentId(tree) else Docs.getDocumentId(Uri.parse(path))
        val cols=arrayOf(Docs.Document.COLUMN_DOCUMENT_ID,Docs.Document.COLUMN_DISPLAY_NAME,Docs.Document.COLUMN_MIME_TYPE)
        return checkNotNull(ctx.contentResolver.query(Docs.buildChildDocumentsUriUsingTree(tree,dir),cols,null,null,null)).use { c ->
            buildList {
                while(c.moveToNext()) add(Entry(c.getString(1) ?: continue,Docs.buildDocumentUriUsingTree(tree,c.getString(0)).toString(),c.getString(2)==Docs.Document.MIME_TYPE_DIR))
            }
        }
    }
    fun davEntries(path:String,bytes:ByteArray):List<Entry> {
        val base=path.toHttpUrl()
        val doc=xml(bytes)
        require(doc.documentElement.localName=="multistatus" && doc.documentElement.namespaceURI=="DAV:")
        val nodes=doc.getElementsByTagNameNS("DAV:","response")
        return buildList {
            for(i in 0 until nodes.length) {
                val node=nodes.item(i) as org.w3c.dom.Element
                val href=node.getElementsByTagNameNS("DAV:","href").item(0)?.textContent ?: continue
                val url=base.resolve(href.trim()) ?: continue
                if(url.scheme!=base.scheme || url.host!=base.host || url.port!=base.port ||
                    url.username.isNotEmpty() || url.password.isNotEmpty() || url.query!=null || url.fragment!=null) continue
                if(url.pathSegments.dropLastWhile { it.isEmpty() }.dropLast(1)!=base.pathSegments.dropLastWhile { it.isEmpty() }) continue
                val name=url.pathSegments.lastOrNull { it.isNotEmpty() } ?: continue
                if('/' in name || '\\' in name) continue
                val dir=node.getElementsByTagNameNS("DAV:","collection").length>0
                add(Entry(name,if(dir) url.toString().trimEnd('/')+"/" else url.toString(),dir))
            }
        }
    }
    suspend fun browseDav(root:String,path:String)=withContext(Dispatchers.IO) {
        require(path.startsWith(root))
        davEntries(path,dav(root,path,true)).filter {
            it.dir || it.name.substringAfterLast('.',"").lowercase() in SmbLocation.extensions
        }.distinctBy { it.path }.sortedWith(compareBy({!it.dir},{it.name.lowercase()}))
    }
    private fun dav(root:String,path:String,list:Boolean):ByteArray {
        val req=Request.Builder().url(path)
        LibraryPlayback.credentials[root]?.let { req.header("Authorization",it) }
        if(list) req.header("Depth","1").header("Content-Type","application/xml")
            .method("PROPFIND","<d:propfind xmlns:d='DAV:'><d:prop><d:resourcetype/></d:prop></d:propfind>".toRequestBody())
        return LibraryPlayback.client.newCall(req.build()).execute().use {
            check(it.isSuccessful) { "WebDAV 返回 ${it.code}" }
            checkNotNull(it.body).byteStream().readNBytes(if(list) 4194305 else 524289)
        }
    }
    suspend fun scan(ctx:Context,root:String):List<Film> = withContext(Dispatchers.IO) {
        val smb=if(root.startsWith("smb://")) SmbLocation(root) else null
        val pending=ArrayDeque<String>()
        pending.add(smb?.root ?: root)
        val seen=mutableSetOf<String>()
        val results=mutableListOf<Film>()
        while(pending.isNotEmpty()) {
            ensureActive()
            val dir=pending.removeFirst()
            if(!seen.add(dir)) continue
            check(seen.size<=1500 && results.size<=20000) { "目录过大，请选择子目录" }
            val entries=when {
                smb!=null -> smb.list(dir,true).map { Entry(it.name,it.path,it.folder) }
                root.isDavRoot() -> davEntries(dir,dav(root,dir,true))
                else -> local(ctx,root,dir)
            }
            entries.filter { it.dir && !it.name.startsWith('.') }.forEach { pending.add(it.path) }
            val videos=entries.filter { !it.dir && it.name.substringAfterLast('.',"").lowercase() in SmbLocation.extensions }
            val files=entries.associateBy { it.name.lowercase() }
            for(v in videos) {
                ensureActive()
                val base=v.name.substringBeforeLast('.')
                val nfo=files[base.lowercase()+".nfo"] ?: files["movie.nfo"]?.takeIf { videos.size==1 }
                val info=nfo?.let { runCatching {
                    val bytes=when {
                        smb!=null -> {
                            val conn=smb.connect()
                            try { smb.file(conn,it.path).use { f -> f.inputStream.use { input -> input.readNBytes(524289) } } }
                            finally { conn.close() }
                        }
                        root.isDavRoot() -> dav(root,it.path,false)
                        else -> ctx.contentResolver.openInputStream(Uri.parse(it.path))!!.use { input -> input.readNBytes(524289) }
                    }
                    require(bytes.size<=524288)
                    metadata(bytes)
                }.getOrNull() }
                check(results.size<20000) { "目录过大，请选择子目录" }
                results.add(Film(root,v.path,v.name,info?.first?.ifBlank { base } ?: base,info?.second.orEmpty()))
            }
        }
        results.distinctBy { it.key }
    }
}









