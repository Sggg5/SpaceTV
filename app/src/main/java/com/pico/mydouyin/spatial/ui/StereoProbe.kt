package com.pico.mydouyin.spatial.ui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Surface
import androidx.compose.runtime.*
import androidx.media3.common.C
import kotlinx.coroutines.*
import kotlin.coroutines.resume

internal class StereoProbe(private val title:String) {
    var override by mutableStateOf(StereoLayout.AUTO)
    private var vote by mutableIntStateOf(StereoMatch.UNSURE)
    private val hint=StereoLayout.hint(title)
    fun layout(w:Int,h:Int):StereoLayout {
        if(override!=StereoLayout.AUTO) return override
        return StereoLayout.variant(if(vote==StereoMatch.UNSURE) hint else vote,w,h,title)
    }

    private val named=ProjectionRecognition.name(title)
    var projection by mutableStateOf<ProjectionGuess?>(null)
        private set
    var entryHandled=false
    fun immersiveSpec(w:Int,h:Int):ViewSpec? {
        val guess=projection ?: return null
        val layout=layout(w,h)
        val aspect=w.toFloat()/h.coerceAtLeast(1)
        val packing=when {
            override==StereoLayout.MONO -> Packing.MONO
            override.horizontal -> Packing.SBS
            override.vertical -> Packing.TB
            guess.eyes==StereoMatch.MONO -> Packing.MONO
            guess.eyes==StereoMatch.SBS -> Packing.SBS
            guess.eyes==StereoMatch.TB -> Packing.TB
            layout.horizontal -> Packing.SBS
            layout.vertical -> Packing.TB
            guess.projection==Projection.FULL -> when {
                aspect in .94f..1.06f -> Packing.TB
                aspect in 3.8f..4.2f -> Packing.SBS
                else -> Packing.MONO
            }
            aspect in .46f.. .54f -> Packing.TB
            aspect in .9f..1.1f -> Packing.MONO
            else -> Packing.MONO
        }
        return ViewSpec(guess.projection,packing,fov=guess.fov)
    }

    suspend fun detect(source:()->Surface?, metadata:()->Int?, projectionData:()->ByteArray?,
                       aspect:()->Float, playing:()->Boolean) {
        val votes=StereoVotes()
        val candidates=mutableMapOf<ProjectionGuess,Int>()
        var samples=0
        var declared:ProjectionGuess?=null
        var tracks=StereoMatch.UNSURE
        var attemptedMetadata=false
        while(samples<12) {
            delay(if(samples==0) 200L else 450L)
            if(!playing()) { delay(500L); continue }
            if(!attemptedMetadata) {
                attemptedMetadata=true
                declared=ProjectionRecognition.metadata(projectionData())
                tracks=when(metadata()) {
                    C.STEREO_MODE_LEFT_RIGHT -> StereoMatch.SBS
                    C.STEREO_MODE_TOP_BOTTOM -> StereoMatch.TB
                    else -> StereoMatch.UNSURE
                }
                if(tracks!=StereoMatch.UNSURE) vote=tracks
                // Skip expensive PixelCopy GPU readbacks when container metadata or title already defines format + stereo layout.
                if(declared!=null && tracks!=StereoMatch.UNSURE) {
                    projection=declared.copy(eyes=tracks)
                    return
                }
                if(named!=null && named.eyes!=StereoMatch.UNSURE) {
                    projection=named
                    vote=named.eyes
                    return
                }
            }
            samples++
            val surface=source()?.takeIf { it.isValid }
            val frame=surface?.let { copy(it) }
            if(frame!=null) {
                val ratio=aspect()
                val (value,shape)=withContext(Dispatchers.Default) {
                    try {
                        val pixels=IntArray(frame.width*frame.height)
                        frame.getPixels(pixels,0,frame.width,0,0,frame.width,frame.height)
                        val gray=FloatArray(pixels.size) { i ->
                            val p=pixels[i]
                            .299f*((p shr 16) and 255)+.587f*((p shr 8) and 255)+.114f*(p and 255)
                        }
                        val match=StereoMatch.classify(gray,frame.width,frame.height,null)
                        val eyes=if(tracks!=StereoMatch.UNSURE) tracks else match
                        match to ProjectionRecognition.pixels(gray,frame.width,frame.height,ratio,eyes)
                    } finally { frame.recycle() }
                }
                if(surface===source()) {
                    val result=votes.add(value)
                    if(tracks==StereoMatch.UNSURE && result!=StereoMatch.UNSURE) vote=result
                    if(shape!=null) candidates[shape]=(candidates[shape] ?: 0)+1
                }
            }
            val visual=candidates.entries.firstOrNull { it.value>=2 }?.key
            val guess=declared ?: named?.takeIf { it.projection==Projection.FISH }
                ?: visual?.takeIf { it.projection==Projection.FISH } ?: named ?: visual
            if(guess!=null && samples>=2) {
                val eyes=when {
                    tracks!=StereoMatch.UNSURE -> tracks
                    guess.eyes!=StereoMatch.UNSURE -> guess.eyes
                    named?.eyes!=null && named.eyes!=StereoMatch.UNSURE -> named.eyes
                    vote>0 -> vote
                    else -> StereoMatch.UNSURE
                }
                projection=guess.copy(eyes=eyes)
                if(eyes>0) vote=eyes
                if(eyes!=StereoMatch.UNSURE || samples>=4) return
            }
            if(samples>=6 && candidates.isEmpty() && vote!=StereoMatch.UNSURE) return
        }
    }

    private suspend fun copy(surface:Surface):Bitmap?=suspendCancellableCoroutine { cont ->
        val bitmap=Bitmap.createBitmap(480,270,Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(surface,bitmap,{ code ->
                if(code==PixelCopy.SUCCESS && cont.isActive) cont.resume(bitmap)
                else {
                    bitmap.recycle()
                    if(cont.isActive) cont.resume(null)
                }
            },Handler(Looper.getMainLooper()))
        } catch(_:RuntimeException) {
            bitmap.recycle()
            if(cont.isActive) cont.resume(null)
        }
    }
}


