package com.pico.mydouyin.spatial.ui

import com.pico.mydouyin.spatial.player.seriesForFile
import dev.margbug.mydouyin.tv.core.MediaCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

internal fun cloudKey(provider:String,account:String,id:String):String {
    val key=account.length.toString()+":"+account+id
    return provider+"/"+UUID.nameUUIDFromBytes(key.toByteArray())
}

internal data class CloudVideo(val key:String,val path:String,
    val nextPage:(suspend ()->List<MediaCard>)?=null) {
    val name get()=path.substringAfterLast('/')
    val series get()=seriesForFile(path.substringBeforeLast('/'),name)
}

internal class QuarkFolder(val id:String,var next:Int?)

internal fun quarkVideo(account:String,id:String,parent:String,name:String)=CloudVideo(
    cloudKey("quark",account,id),cloudKey("quarkDir",account,parent)+"/"+name.replace('/','／'))

internal fun davVideo(account:String,path:String,name:String)=CloudVideo(
    cloudKey("dav",account,path),cloudKey("davDir",account,path.substringBeforeLast('/'))+"/"+name.replace('/','／'))

internal fun MediaCard.cloudVideo():CloudVideo? {
    if(source.id=="quark") return QuarkDrive.current?.video(this)
    if(source.id!="library") return null
    val film=LibraryPlayback.networkFilm(id) ?: return null
    val folder=film.folder
    if(folder!=null) {
        val info=CloudVideo("dlna/"+id,folder.path(film.name))
        val start=folder.next ?: return info
        return info.copy(nextPage={
            val page=withContext(Dispatchers.IO) { Dlna.browse(folder.server,folder.parent,start) }
            val cards=page.items.filter { it.url!=null }.map { LibraryPlayback.card(folder.film(it)) }
            folder.accept(start,page)
            cards
        })
    }
    val info=LibraryPlayback.davVideoFor(film.root,film.path,film.name)
    if(!film.loadSiblings) return info
    return info.copy(nextPage={
        val parent=film.path.substringBeforeLast('/')+"/"
        val files=LibraryFiles.browseDav(film.root,parent)
        LibraryPlayback.card(film.copy(loadSiblings=false))
        files.filterNot { it.dir }.map { LibraryPlayback.card(Film(film.root,it.path,it.name,it.name,"")) }
    })
}
