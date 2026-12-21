package com.pico.mydouyin.spatial.player

import android.content.Context
import dev.margbug.mydouyin.tv.core.MediaCard
import com.pico.mydouyin.spatial.ui.LibraryPlayback
import java.util.UUID

internal fun smbIdentity(host:String,path:String)="smb/"+host.lowercase()+"/"+path
internal val SmbVideo.identity get()=smbIdentity(host.host,path)

internal fun MediaCard.smbVideo()=when(source.id) {
    "smb" -> SmbQueue.subtitleSource(id)
    "library" -> LibraryPlayback.subtitleSource(id)
    else -> null
}

private val seasonEpisode=Regex("""(?i)^(?:s(\d+)[ ._-]*e|(\d+)x)(\d+)""")
private fun episodeNumber(value:String):Int? {
    val raw=value.filter { it.isDigit() || it in "零〇一二三四五六七八九十百两" }
    raw.toIntOrNull()?.let { return it }
    if(raw.isEmpty()) return null
    var result=0
    var n=0
    for(c in raw.replace('两','二').replace('〇','零')) {
        val unit=when(c) { '十' -> 10; '百' -> 100; else -> 0 }
        if(unit>0) {
            result+=maxOf(1,n)*unit
            n=0
        } else n=n*10+"零一二三四五六七八九".indexOf(c)
    }
    return result+n
}

internal fun episodeOrder(name:String):Int? {
    val marker=episodeToken(name)?.value ?: return null
    val match=seasonEpisode.find(marker)
    if(match!=null) {
        val (s,x,e)=match.destructured
        return (s+x).toInt()*10000+e.toInt()
    }
    return episodeNumber(marker)
}

internal fun nextSmbIndex(current:String,paths:List<String?>,previous:Boolean=false):Int? {
    val dir=current.substringBeforeLast('/')
    val name=current.substringAfterLast('/')
    val series=seriesForFile(dir,name) ?: return null
    val order=episodeOrder(name) ?: return null
    var best=Int.MAX_VALUE
    var result:Int?=null
    paths.forEachIndexed { i,path ->
        if(path==null || path.substringBeforeLast('/')!=dir) return@forEachIndexed
        val file=path.substringAfterLast('/')
        if(seriesForFile(dir,file)!=series) return@forEachIndexed
        val number=episodeOrder(file) ?: return@forEachIndexed
        val distance=if(previous) order-number else number-order
        if(distance>0 && distance<best) {
            result=i
            best=distance
        }
    }
    return result
}

internal fun savedPosition(position:Long,duration:Long,ended:Boolean):Long =
    if(ended || position<1000 || (duration>0 && position>=duration)) 0 else position

internal object SmbProgress {
    private fun prefs(context:Context)=context.getSharedPreferences("smb_positions_v1",Context.MODE_PRIVATE)
    private fun key(path:String)=UUID.nameUUIDFromBytes(path.toByteArray()).toString()
    fun read(context:Context,path:String)=prefs(context).getLong(key(path),0L)
    fun save(context:Context,path:String,position:Long) {
        val edit=prefs(context).edit()
        if(position==0L) edit.remove(key(path)) else edit.putLong(key(path),position)
        edit.apply()
    }
    fun label(context:Context,path:String):String? {
        val seconds=read(context,path)/1000
        return if(seconds<=0) null else "续播 %02d:%02d:%02d".format(seconds/3600,seconds/60%60,seconds%60)
    }
}

