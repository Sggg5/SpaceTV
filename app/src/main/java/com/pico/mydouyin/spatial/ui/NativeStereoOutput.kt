package com.pico.mydouyin.spatial.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.util.concurrent.Executors

// The player exposes a process-wide singleton. Serialize stop/start across window resizes.
internal class NativeStereoOutput(
    private val context:Context,
    private val strength:PicoStrengthControl,
    private val videoColor:()->com.pico.mydouyin.spatial.player.VideoColor,
    private val playing:()->Boolean,
    private val ready:(Surface)->Unit,
    private val fallback:()->Unit,
    private val onFirstFrame:(()->Unit)?=null,
) {
    private companion object {
        val lifecycle=Executors.newSingleThreadExecutor { Thread(it,"Pico3D-lifecycle") }
        // Only accessed on the single-threaded Pico3D-lifecycle executor.
        var currentActive:PicoConverter?=null
    }
    private val main=Handler(Looper.getMainLooper())
    private val watch=PairWatchdog()
    @Volatile private var disposed=false
    private var failed=false
    private var firstFrameReported=false
    private var converter:PicoConverter?=null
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
                // ALWAYS cleanly stop & drain the previous global singleton BEFORE initAlgorithm()
                // for a new resolution/video so inFlight never leaks or stalls on 1280x720 switches!
                currentActive?.let { prev ->
                    currentActive=null
                    runCatching { prev.stop(releaseSingleton=true) }
                }
                val instance=PicoConverter(context,strength,videoColor)
                converter=instance
                currentActive=instance
                instance.onStall={ main.post { fail("converter stalled") } }
                val input=instance.start(output,width,height,false,rate)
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
            val c=converter
            val ownsSingleton=(c!=null && currentActive===c)
            if(ownsSingleton) currentActive=null
            try { c?.stop(releaseSingleton=ownsSingleton) } finally { main.post { after() } }
        }
    }
}


