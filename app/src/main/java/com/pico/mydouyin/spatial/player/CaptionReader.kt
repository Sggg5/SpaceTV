package com.pico.mydouyin.spatial.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

internal class SpeechChunk(val start:Long,val end:Long,val audio:FloatArray?,val last:Boolean=false)

// A separate renderer drains PCM as fast as decoding permits, stopping at the lookahead boundary.
// Its clock uses renderer timestamps, while subtitle cues use media time (minus stream offset).
internal class CaptionReader(context:Context,private val from:Long,
    private val boundary:()->Long,private val deliver:(SpeechChunk)->Unit):DefaultRenderersFactory(context) {
    override fun buildAudioSink(context:Context,enableFloatOutput:Boolean,enableAudioTrackPlaybackParams:Boolean):AudioSink =
        object:ForwardingAudioSink(DefaultAudioSink.Builder(context).build()) {
            private var offset=0L
            private var clock=AudioSink.CURRENT_POSITION_NOT_SET
            private var ended=false
            private val pcm=SpeechBuffer(deliver)
            override fun setOutputStreamOffsetUs(outputStreamOffsetUs:Long) { offset=outputStreamOffsetUs }
            override fun supportsFormat(format:Format)=format.sampleMimeType==MimeTypes.AUDIO_RAW && format.pcmEncoding==C.ENCODING_PCM_16BIT
            override fun getFormatSupport(format:Format)=if(supportsFormat(format)) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY else AudioSink.SINK_FORMAT_UNSUPPORTED
            override fun configure(format:Format,specifiedBufferSize:Int,outputChannels:IntArray?) {
                pcm.rate=format.sampleRate
                pcm.channels=format.channelCount
            }
            override fun getCurrentPositionUs(sourceEnded:Boolean)=clock
            override fun handleBuffer(buffer:ByteBuffer,presentationTimeUs:Long,encodedAccessUnitCount:Int):Boolean {
                val at=(presentationTimeUs-offset)/1000
                if(at>boundary()) return false
                if(at>=from-30) pcm.push(buffer,at.coerceAtLeast(0))
                buffer.position(buffer.limit())
                clock=presentationTimeUs
                return true
            }
            override fun flush() { clock=AudioSink.CURRENT_POSITION_NOT_SET;ended=false;pcm.clear() }
            override fun playToEndOfStream() {
                if(!ended) pcm.finish()
                ended=true
            }
            override fun isEnded()=ended
            override fun hasPendingData()=false
        }
}

internal class SpeechBuffer(private val deliver:(SpeechChunk)->Unit) {
    var rate=0
    var channels=0
    private var phase=0
    private var sum=0f
    private var count=0
    private val pcm=FloatArray(16000*4)
    private var size=0
    private var energy=0f
    private var silence=0
    private var speech=0
    private var start=0L
    private var lastTime=0L
    fun clear() {
        phase=0;sum=0f;count=0;size=0;energy=0f;silence=0;speech=0;lastTime=0
    }
    private fun emit() {
        if(size>0) {
            val end=start+size/16
            deliver(SpeechChunk(start,end,if(speech>=6) pcm.copyOf(size) else null))
            lastTime=end
        }
        size=0;energy=0f;silence=0;speech=0
    }
    fun finish() { emit();deliver(SpeechChunk(lastTime,lastTime,null,true)) }
    fun push(buffer:ByteBuffer,at:Long) {
        if(rate<=0 || channels<=0) return
        if(size>0 && abs(at-start-size/16)>120) emit()
        val b=buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        var frames=0
        while(b.remaining()>=channels*2) {
            var value=0f
            repeat(channels) { value+=b.short.toFloat() }
            sum+=value/(32768f*channels)
            count++
            phase+=16000
            while(phase>=rate) {
                if(size==0) start=at+frames*1000L/rate
                val sample=sum/count
                pcm[size++]=sample
                energy+=abs(sample)
                phase-=rate
                if(size%320==0) {
                    if(energy>1.6f) { speech++;silence=0 } else silence++
                    energy=0f
                    if(size==pcm.size || (speech==0 && size>=3200) || (silence>=14 && size>=8000)) emit()
                }
            }
            if(phase<16000) { sum=0f;count=0 }
            frames++
        }
    }
}
