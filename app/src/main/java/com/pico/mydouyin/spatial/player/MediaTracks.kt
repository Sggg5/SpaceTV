package com.pico.mydouyin.spatial.player

import androidx.compose.runtime.*
import androidx.media3.common.*
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import java.util.Locale

internal fun trackLabel(number:Int,language:String?,title:String?,channels:Int):String {
    val lang=language?.takeUnless { it=="und" }?.let {
        Locale.forLanguageTag(it.replace('_','-')).getDisplayName(Locale.SIMPLIFIED_CHINESE)
    }
    val sound=when(channels) {
        1 -> "单声道"
        2 -> "立体声"
        6 -> "5.1"
        8 -> "7.1"
        else -> if(channels>0) "${channels} 声道" else null
    }
    val info=listOfNotNull(lang,title?.trim()?.take(32),sound).filter { it.isNotBlank() }.distinct()
    return "$number · "+info.joinToString(" · ").ifBlank { "未标注" }
}

internal data class TrackOption(val group:TrackGroup,val index:Int,val label:String,val supported:Boolean,val selected:Boolean)

internal class MediaTracks(private val player:()->Player?):Player.Listener {
    var audio by mutableStateOf(emptyList<TrackOption>())
        private set
    var text by mutableStateOf(emptyList<TrackOption>())
        private set
    var embedded by mutableStateOf(false)
        private set
    var cues by mutableStateOf(emptyList<Cue>())
        private set

    private fun options(tracks:Tracks,type:Int)=buildList<TrackOption> {
        for(group in tracks.groups) {
            if(group.type!=type) continue
            for(i in 0 until group.length) {
                val f=group.getTrackFormat(i)
                add(TrackOption(group.mediaTrackGroup,i,trackLabel(size+1,f.language,f.label,f.channelCount),
                    group.isTrackSupported(i),group.isTrackSelected(i)))
            }
        }
    }

    var onReady:(()->Unit)?=null

    override fun onTracksChanged(tracks:Tracks) {
        audio=options(tracks,C.TRACK_TYPE_AUDIO)
        text=options(tracks,C.TRACK_TYPE_TEXT)
        if(!tracks.isEmpty) onReady?.invoke()
    }

    override fun onCues(cueGroup:CueGroup) {
        if(embedded) cues=cueGroup.cues
    }

    fun reset() {
        onReady=null
        audio=emptyList()
        text=emptyList()
        embedded=false
        cues=emptyList()
    }

    fun select(type:Int,option:TrackOption?) {
        val p=player() ?: return
        if(option!=null && (!option.supported || option.group.type!=type)) return
        if(type==C.TRACK_TYPE_TEXT) {
            if(option?.selected==true && embedded) return
            embedded=option!=null
            cues=emptyList()
        }
        val params=p.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            .setTrackTypeDisabled(type,type==C.TRACK_TYPE_TEXT && option==null)
        if(option!=null) params.setOverrideForType(TrackSelectionOverride(option.group,option.index))
        p.trackSelectionParameters=params.build()
    }
}

