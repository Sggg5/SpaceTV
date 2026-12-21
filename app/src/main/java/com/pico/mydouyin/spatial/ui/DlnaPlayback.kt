package com.pico.mydouyin.spatial.ui

import com.pico.mydouyin.spatial.player.episodeOrder
import com.pico.mydouyin.spatial.player.seriesForFile
import java.util.UUID

internal fun dlnaKey(server:String,id:String)=UUID.nameUUIDFromBytes(
    ("dlna/"+server.length+":"+server+id).toByteArray()).toString()

internal fun dlnaProgressKey(server:String,id:String)="dlna/"+dlnaKey(server,id)

internal class DlnaFolder(val server:MediaServer,val parent:String,var next:Int?) {
    private val directory="dlna/"+dlnaKey(server.key,parent)
    fun film(item:DlnaItem):Film {
        val name=item.name.replace('/','／')
        val episode=if(episodeOrder(name)==null && item.episode!=null)
            (item.series.ifBlank { "剧集" }+" EP"+item.episode) else name
        return Film("dlna:"+server.key,requireNotNull(item.url),episode,item.name,"",
            dlnaId=item.id,folder=this)
    }
    fun path(name:String)=directory+"/"+name
    fun series(name:String)=seriesForFile(directory,name)
    fun accept(start:Int,page:DlnaPage) {
        val end=start.toLong()+page.consumed
        next=if(page.consumed>0 && end<page.total) end.toInt() else null
    }
}
