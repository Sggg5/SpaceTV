package com.pico.mydouyin.spatial.ui

internal enum class StereoRoute { FLAT, PICO, AI }

internal fun stereoRoute(enabled:Boolean, nativeFailed:Boolean, width:Int, height:Int):StereoRoute = when {
    !enabled -> StereoRoute.FLAT
    // 8K / ultra-high-res streams must never enter 2D-to-3D conversion.
    maxOf(width,height)>=5120 -> StereoRoute.FLAT
    nativeFailed -> StereoRoute.AI
    // Keep a decoder surface while waiting for the format of a new clip.
    width<=0 || height<=0 -> StereoRoute.FLAT
    // PICO's native 2D->3D converter outputs 2x width (e.g. 7680x2160 for 4K) and drops 97% of
    // frames above 2K on headset, freezing video while audio keeps playing. Route 4K to fast AI 3D.
    width>2560 || height>1440 || width.toLong()*height>2560L*1440L -> StereoRoute.AI
    else -> StereoRoute.PICO
}

internal class PairWatchdog {
    private var lastId = -1
    private var since:Long? = null
    fun stalled(now:Long, playing:Boolean, completed:Int):Boolean {
        if (!playing || completed!=lastId) since=null
        lastId=completed
        if (!playing) return false
        val start=since ?: now.also { since=it }
        return now-start>=5000L
    }
}
