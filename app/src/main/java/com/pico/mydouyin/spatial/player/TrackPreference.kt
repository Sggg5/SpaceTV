package com.pico.mydouyin.spatial.player

import android.content.Context
import androidx.media3.common.C
import java.util.UUID

internal fun subtitleRank(language:String?,title:String?,forced:Boolean=false):Int {
    val tag=language.orEmpty().lowercase().replace('_','-')
    val label=title.orEmpty().lowercase()
    val tokens=(tag+" "+label).split(Regex("[^a-z0-9]+"))
    val rank=when {
        listOf("简","簡","simplified").any { it in label } || tokens.any { it in setOf("hans","chs","zhcn","zhhans","cn","gb","gbk") } -> 0
        listOf("繁","traditional").any { it in label } || tokens.any { it in setOf("hant","cht","zhtw","zhhk","zhhant","tw","hk") } -> 2
        tag in setOf("zh-cn","zh-sg","cmn-cn") -> 0
        tag in setOf("zh-tw","zh-hk","zh-mo","yue") -> 2
        "中文" in label || "中字" in label || "中英" in label ||
            tokens.any { it in setOf("zh","chi","zho","cmn","chinese") } -> 1
        else -> 4
    }
    return rank+if(forced || "forced" in tokens || "强制" in label) 10 else 0
}

internal fun preferredTrack(saved:String?,embedded:List<Pair<String,Int>>,files:List<Pair<String,Int>>):String? {
    val choices=embedded+files
    return choices.firstOrNull { it.first==saved }?.first ?: choices.minByOrNull { it.second }?.first
}

private fun TrackOption.signature():String {
    val f=group.getFormat(index)
    return listOf(f.language,f.label,f.sampleMimeType,f.channelCount,f.roleFlags).joinToString("|")
}

private fun List<TrackOption>.keyFor(item:TrackOption):String {
    val sig=item.signature()
    return sig+"#"+takeWhile { it!=item }.count { it.signature()==sig }
}

internal class TrackPreference(context:Context,private val tracks:MediaTracks,
    private val smb:SmbCaptions,private val ai:LiveCaptions) {
    private val prefs=context.getSharedPreferences("media_tracks_v1",Context.MODE_PRIVATE)
    private var key=""
    private var ready=false
    private var scanned=false
    private var pending=false
    private var saved:String?=null

    private var seriesKey:String?=null

    private fun remember(type:String,value:String?,seriesValue:String?=value) {
        val edit=prefs.edit().putString(type+key,value)
        seriesKey?.let { edit.putString(type+it,seriesValue) }
        edit.apply()
    }

    private fun recalled(type:String):String? {
        val single=prefs.getString(type+key,null)
        val group=seriesKey ?: return single
        val shared=prefs.getString(type+group,null)
        // Upgrade preferences saved before series support without replacing newer choices.
        if(shared==null && single!=null && !single.startsWith("file:")) {
            prefs.edit().putString(type+group,single).apply()
        }
        return single ?: shared
    }

    fun bind(id:String,video:SmbVideo?,series:String?) {
        seriesKey=series?.let { "series:"+UUID.nameUUIDFromBytes(it.toByteArray()) }
        key=UUID.nameUUIDFromBytes(id.toByteArray()).toString()
        ready=false
        saved=recalled("sub").takeUnless { it=="auto" }
        val mode=CaptionMode.entries.firstOrNull { saved=="ai:"+it.name } ?: CaptionMode.OFF
        ai.restoreMode(mode)
        pending=saved!="off" && mode==CaptionMode.OFF
        scan(video)
        tracks.onReady={
            ready=true
            tracks.onReady=null
            val audio=compatibleTrack(recalled("audio"),tracks.audio.filter { it.supported }.map { tracks.audio.keyFor(it) })
            tracks.audio.firstOrNull { it.supported && tracks.audio.keyFor(it)==audio }?.let {
                if(!it.selected) {
                    tracks.select(C.TRACK_TYPE_AUDIO,it)
                    ai.refreshAudio()
                }
            }
            resolve()
        }
    }

    private fun scan(video:SmbVideo?) {
        scanned=video==null
        smb.bind(video) {
            val group=seriesKey
            val previous=saved
            if(group!=null && previous!=null && previous.startsWith("file:") && !prefs.contains("sub"+group)) {
                smb.files.firstOrNull { it.name==previous.removePrefix("file:") }?.let {
                    prefs.edit().putString("sub"+group,"label:"+it.label).apply()
                }
            }
            scanned=true
            resolve()
        }
    }

    private fun resolve(failed:Set<String> = emptySet()) {
        if(!ready || !pending) return
        val candidates=tracks.text.filter { it.supported }.associateBy { "in:"+tracks.text.keyFor(it) }
        val embedded=candidates.map { (id,t) ->
            val f=t.group.getFormat(t.index)
            id to subtitleRank(f.language,f.label,f.selectionFlags and C.SELECTION_FLAG_FORCED!=0)
        }
        if(!scanned && embedded.none { it.first==saved || (saved==null && it.second==0) }) return
        pending=false
        val files=smb.files.associateBy { "file:"+it.name }.filterKeys { it !in failed }
        val external=files.map { (id,file) ->
            val rank=when(file.priority%10) {
                0 -> subtitleRank(null,file.label).coerceAtMost(1)
                1 -> 2
                2 -> 3
                else -> 4
            }
            id to rank+file.priority/10*10
        }
        val wanted=saved
        val restored=when {
            wanted==null -> null
            wanted.startsWith("label:") -> matchingFile(wanted.removePrefix("label:"),files.values.toList())?.let { "file:"+it }
            wanted.startsWith("in:") -> compatibleTrack(wanted.removePrefix("in:"),candidates.keys.map { it.removePrefix("in:") })?.let { "in:"+it }
            else -> wanted
        }
        val choice=preferredTrack(restored,embedded,external) ?: return
        val file=files[choice]
        if(file!=null) {
            smb.choose(file) {
                pending=true
                resolve(failed+choice)
            }
        } else tracks.select(C.TRACK_TYPE_TEXT,candidates.getValue(choice))
    }

    fun audio(option:TrackOption) {
        remember("audio",tracks.audio.keyFor(option))
        if(!option.selected) {
            tracks.select(C.TRACK_TYPE_AUDIO,option)
            ai.refreshAudio()
        }
    }

    fun subtitle(track:TrackOption?=null,file:SubtitleFile?=null,mode:CaptionMode=CaptionMode.OFF,auto:Boolean=false) {
        pending=auto
        saved=when {
            auto -> null
            track!=null -> "in:"+tracks.text.keyFor(track)
            file!=null -> "file:"+file.name
            mode!=CaptionMode.OFF -> "ai:"+mode.name
            else -> "off"
        }
        remember("sub",saved ?: "auto",file?.let { "label:"+it.label } ?: saved ?: "auto")
        smb.disable()
        tracks.select(C.TRACK_TYPE_TEXT,track)
        if(ai.mode!=mode) ai.select(mode)
        if(file!=null) smb.choose(file)
        if(auto) {
            scan(smb.video)
            resolve()
        }
    }
}



