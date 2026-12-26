package com.pico.mydouyin.spatial.player

import android.net.Uri
import androidx.media3.datasource.*
import dev.margbug.mydouyin.tv.core.*
import org.codelibs.jcifs.smb.config.PropertyConfiguration
import org.codelibs.jcifs.smb.context.BaseContext
import org.codelibs.jcifs.smb.impl.*
import java.io.*
import java.util.*

internal class SmbLocation(address:String) {
    private val normalized = address.trim().replace('\\','/').removePrefix("smb://").trim('/')
    private val authority = normalized.substringBefore('/')
    private val embeddedAuth = if ('@' in authority) authority.substringBeforeLast('@') else null
    val host = if ('@' in authority) authority.substringAfterLast('@') else authority
    val root = normalized.substringAfter('/',"").trim('/')
    val hasEmbeddedCredentials get() = embeddedAuth != null
    init {
        require(host.matches(Regex("[a-zA-Z0-9._-]+(:[0-9]{1,5})?")) &&
            host.substringAfter(':',"445").toInt() in 1..65535 &&
            (root.isEmpty() || root.split('/').all(::validName))) { "请输入服务器地址和共享名" }
        if (embeddedAuth != null) {
            val rawUser = embeddedAuth.substringBefore(':')
            val rawPass = if (':' in embeddedAuth) embeddedAuth.substringAfter(':') else ""
            val decodedUser = Uri.decode(rawUser).replace(';', '\\')
            val decodedPass = Uri.decode(rawPass)
            if (decodedUser.isNotBlank()) setAccount(host, decodedUser, decodedPass)
        }
    }
    private fun validName(s:String) = s.isNotEmpty() && s != "." && s != ".." && s.none { it in "/\\?\u0000" }
    fun connect(): BaseContext = BaseContext(PropertyConfiguration(Properties().apply {
        setProperty("jcifs.client.minVersion","SMB202")
        setProperty("jcifs.client.maxVersion","SMB311")
        setProperty("jcifs.client.connTimeout","5000")
        setProperty("jcifs.client.responseTimeout","12000")
        setProperty("jcifs.client.dfs.disabled","true")
        setProperty("jcifs.resolveOrder","DNS")
        setProperty("jcifs.smb.client.rcv_buf_size","1048576")
        setProperty("jcifs.smb.client.transaction_buf_size","1048576")
    }))
    fun file(ctx:BaseContext,path:String):SmbFile {
        val credentials=accounts[host.lowercase()]
        val auth = if(credentials!=null) ctx.withCredentials(NtlmPasswordAuthenticator(credentials.domain,credentials.user,credentials.password))
            else if(path.isEmpty()) ctx.withAnonymousCredentials() else ctx.withGuestCredentials()
        return SmbFile("smb://$host/$path",auth)
    }
    fun list(path:String,metadata:Boolean=false,subtitlesOnly:Boolean=false,imagesOnly:Boolean=false):List<Entry> {
        val ctx=connect()
        try {
            return file(ctx,if(path.isEmpty()) "" else "$path/").use { dir ->
                dir.listFiles().mapNotNull { child -> child.use {
                    val name=it.name.trimEnd('/')
                    if (!validName(name) || (path.isEmpty() && name.endsWith("$"))) return@mapNotNull null
                    val folder=it.name.endsWith('/')
                    val ext=name.substringAfterLast('.',"").lowercase()
                    if (imagesOnly) {
                        if (folder || ext !in imageExtensions) return@mapNotNull null
                    } else if (subtitlesOnly) {
                        if (folder || ext !in SubtitleMatch.extensions) return@mapNotNull null
                    } else if (!folder && !(metadata && name.endsWith(".nfo",true)) && ext !in extensions) return@mapNotNull null
                    val mtime = runCatching { it.lastModified() }.getOrDefault(0L)
                    val length = if (folder) 0L else runCatching { it.length() }.getOrDefault(0L)
                    Entry(name,folder,if(path.isEmpty()) name else "$path/$name",mtime,length)
                }}.sortedWith(compareBy<Entry>({!it.folder},{it.name.lowercase()}))
            }
        } finally { ctx.close() }
    }
    class Entry(val name:String,val folder:Boolean,val path:String,val lastModified:Long=0L,val size:Long=0L)
    companion object {
        private data class Account(val domain:String,val user:String,val password:String)
        private val accounts=java.util.concurrent.ConcurrentHashMap<String,Account>()
        fun setAccount(host:String,username:String,password:String) {
            val name=username.trim()
            if(name.isEmpty()) { accounts.remove(host.lowercase()); return }
            val domain=if('\\' in name) name.substringBefore('\\') else ""
            val user=if('\\' in name) name.substringAfter('\\') else name
            require(user.isNotBlank()) { "请输入用户名" }
            accounts[host.lowercase()]=Account(domain,user,password)
        }
        fun usernameOf(host:String):String = accounts[host.lowercase()]?.let {
            if (it.domain.isNotEmpty()) "${it.domain}\\${it.user}" else it.user
        }.orEmpty()
        fun diagnoseError(e:Throwable,target:String):String {
            val chain=generateSequence(e) { it.cause }.toList()
            val auth=chain.firstOrNull { it is SmbAuthException }
            if (auth != null) return "登录失败：请检查用户名、密码和该共享的访问权限"
            val net=chain.firstOrNull {
                it is java.net.ConnectException || it is java.net.SocketTimeoutException ||
                it is java.net.UnknownHostException || it is java.net.NoRouteToHostException
            }
            if (net != null) return "无法连接到该 IP（请确认与头显同一局域网、已开启 SMB 文件共享且 445 端口未被防火墙拦截）"
            if (target.isEmpty()) return "无法列出共享目录（Windows 默认禁止匿名列举共享，请直接输入 IP/共享名，例如 192.168.1.10/电影）"
            return "无法打开目录，请检查共享名、账号权限及 SMB 2/3 设置（${e.message?.take(60) ?: e.javaClass.simpleName}）"
        }
        val extensions="mp4 m4v mov mkv webm ts m2ts mts mpg mpeg flv 3gp avi".split(' ').toSet()
        val imageExtensions=setOf("jpg","jpeg","png","webp")
    }
}

internal object SmbQueue {
    private class Track(val server:SmbLocation,val path:String)
    @Volatile private var tracks=emptyMap<String,Track>()
    fun prepare(server:SmbLocation,entries:List<SmbLocation.Entry>):List<MediaCard> {
        val next=mutableMapOf<String,Track>()
        val cards=entries.filterNot { it.folder }.map {
            val id=UUID.randomUUID().toString()
            next[id]=Track(server,it.path)
            MediaCard(Mode.of("smb"),id,it.name,author="SMB")
        }
        tracks=next
        return cards
    }
    fun subtitleSource(id:String)=tracks[id]?.let { SmbVideo(it.server,it.path) }
    fun session(card:MediaCard):PlaySession {
        check(card.id in tracks) { "请重新打开 SMB 视频" }
        return PlaySession("smb:"+UUID.randomUUID(),card.source,card.id,card.title,author="SMB",
            streamUrl="smbmedia://local/"+card.id,streamType="progressive")
    }
    fun factory(id:String):DataSource.Factory {
        val track=tracks[id]
        return DataSource.Factory { SmbSource(track?.server,track?.path.orEmpty()) }
    }
}

internal class SmbSource(private val server:SmbLocation?,private val path:String):BaseDataSource(true) {
    private var context:BaseContext?=null
    private var file:SmbFile?=null
    private var reader:SmbRandomAccessFile?=null
    private var uri:Uri?=null
    private var offset=0L
    private var remaining=0L
    private val buffer=ByteArray(1024*1024)
    private var index=0
    private var limit=0

    private fun connect():SmbRandomAccessFile {
        val host=server ?: throw IOException("SMB 会话已结束")
        val ctx=host.connect().also { context=it }
        val f=host.file(ctx,path).also { file=it }
        return f.openRandomAccess("r").also { reader=it; it.seek(offset) }
    }
    override fun open(spec:DataSpec):Long {
        transferInitializing(spec)
        offset=spec.position
        index=0
        limit=0
        try {
            remaining=connect().length()-offset
            if(remaining<0) throw EOFException()
            if(spec.length>=0) remaining=minOf(remaining,spec.length)
        } catch(e:Exception) {
            disconnect()
            throw IOException("SMB 文件打开失败",e)
        }
        uri=spec.uri
        transferStarted(spec)
        return remaining
    }
    override fun getUri()=uri
    override fun read(dst:ByteArray,start:Int,len:Int):Int {
        if(len==0) return 0
        if(remaining==0L) return -1
        if(index==limit) {
            val count=minOf(buffer.size.toLong(),remaining).toInt()
            fun fill(r:SmbRandomAccessFile):Int = r.read(buffer,0,count).also { if(it<=0) throw EOFException() }
            limit=try { fill(checkNotNull(reader)) } catch(e:IOException) {
                if(Thread.currentThread().isInterrupted) throw e
                disconnect()
                fill(connect())
            }
            index=0
            bytesTransferred(limit)
        }
        val n=minOf(len,limit-index)
        buffer.copyInto(dst,start,index,index+n)
        index+=n
        offset+=n
        remaining-=n
        return n
    }
    private fun disconnect() {
        runCatching { reader?.close() }
        runCatching { file?.close() }
        runCatching { context?.close() }
        reader=null
        file=null
        context=null
    }
    override fun close() {
        disconnect()
        if(uri!=null) { uri=null; transferEnded() }
    }
}





