package com.pico.mydouyin.spatial.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// The player exposes a process-wide singleton. Serialize stop/start across window resizes.
internal class NativeStereoOutput(
    private val context:Context,
    private val strength:PicoStrengthControl,
    private val videoColor:()->com.pico.mydouyin.spatial.player.VideoColor,
    private val playing:()->Boolean,
    private val ready:(Surface)->Unit,
    private val fallback:()->Unit,
    private val onFirstFrame:(()->Unit)?=null,
    private val onBeforeStop:((Surface)->Unit)?=null,
) {
    private companion object {
        val lifecycle=Executors.newSingleThreadExecutor { Thread(it,"Pico3D-lifecycle") }
        // Only accessed on the single-threaded Pico3D-lifecycle executor.
        var currentActive:NativeStereoOutput?=null
    }
    private val main=Handler(Looper.getMainLooper())
    private val watch=PairWatchdog()
    @Volatile private var disposed=false
    private var failed=false
    private var firstFrameReported=false
    private var converter:PicoConverter?=null
    private var inputSurface:Surface?=null
    private fun detachOnMain() {
        val s=inputSurface ?: return
        val cb=onBeforeStop ?: return
        inputSurface=null
        if(Looper.myLooper()==Looper.getMainLooper()) {
            runCatching { cb(s) }
        } else {
            val latch=CountDownLatch(1)
            main.post {
                try { runCatching { cb(s) } } finally { latch.countDown() }
            }
            runCatching { latch.await(300,TimeUnit.MILLISECONDS) }
        }
    }
    private val timeout=Runnable { fail("initialization timed out") }
    private val check=object:Runnable {
        override fun run() {
            if(disposed || failed) return
            val id=converter?.completedFrame ?: return
            if(!firstFrameReported && id>0) {
                firstFrameReported=true
                onFirstFrame?.invoke()
            }
            if(watch.stalled(SystemClock.elapsedRealtime(),playing(),id)) fail("no completed stereo pairs")
            else main.postDelayed(this,if(firstFrameReported) 500 else 16)
        }
    }
    private fun fail(reason:String) {
        if(disposed || failed) return
        failed=true
        Log.w("PicoNative3D","Switching to AI: $reason")
        fallback()
    }
    fun start(output:Surface,width:Int,height:Int,rate:Float) {
        main.postDelayed(timeout,8000)
        lifecycle.execute {
            if(disposed) return@execute
            try {
                // ALWAYS detach ExoPlayer/MediaCodec from the previous converter's ImageReader on
                // the main thread BEFORE stopping/closing the global singleton, so MediaCodec never
                // hits BufferQueue abandoned / CodecException 0x80000000 and replays from 0!
                currentActive?.let { prev ->
                    currentActive=null
                    prev.detachOnMain()
                    runCatching { prev.converter?.stop(releaseSingleton=true) }
                }
                if(disposed) return@execute
                val instance=PicoConverter(context,strength,videoColor)
                converter=instance
                currentActive=this
                instance.onStall={ main.post { fail("converter stalled") } }
                val input=instance.start(output,width,height,false,rate)
                inputSurface=input
                main.post {
                    main.removeCallbacks(timeout)
                    if(!disposed && !failed) {
                        ready(input)
                        main.postDelayed(check,16)
                    }
                }
            } catch(e:Throwable) {
                main.post { fail(e.message ?: e.javaClass.simpleName) }
            }
        }
    }
    fun close(after:()->Unit) {
        disposed=true
        main.removeCallbacks(timeout)
        main.removeCallbacks(check)
        lifecycle.execute {
            val ownsSingleton=(currentActive===this)
            if(ownsSingleton) currentActive=null
            detachOnMain()
            try { converter?.stop(releaseSingleton=ownsSingleton) } finally { main.post { after() } }
        }
    }
}


