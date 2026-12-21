package com.pico.mydouyin.spatial.player

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import com.pico.mydouyin.spatial.state.SpatialAppStore

internal class SystemMedia(context:Context,private val engine:SpatialPlaybackEngine) {
    private val session=MediaSession(context,"SpatialPlayer")
    private var title=""
    private var duration=-1L
    private var previous=-1
    private var previousSpeed=0f
    private var previousPosition=-1L
    private var updated=0L
    init {
        session.setCallback(object:MediaSession.Callback() {
            override fun onPlay() { engine.resumeFromSystem() }
            override fun onPause() { engine.pause() }
            override fun onStop() { engine.pause() }
            override fun onSeekTo(pos:Long) { if(engine.durationMs>0) engine.seekTo(pos.coerceIn(0,engine.durationMs)) }
            override fun onFastForward() { if(engine.durationMs>0) engine.seekTo((engine.positionMs+15000).coerceAtMost(engine.durationMs)) }
            override fun onRewind() { engine.seekBy(-15000) }
            override fun onSkipToNext() { SpatialAppStore.playNextInQueue() }
            override fun onSkipToPrevious() { SpatialAppStore.playPrevInQueue() }
            override fun onSetPlaybackSpeed(speed:Float) {
                if(speed.isFinite()) engine.setSpeed(speed.coerceIn(.5f,2f))
            }
        })
    }
    fun update(name:String,ended:Boolean) {
        val pos=engine.positionMs
        val speed=if(engine.isPlaying) engine.playbackSpeed else 0f
        val state=when {
            ended -> PlaybackState.STATE_STOPPED
            engine.isBuffering -> PlaybackState.STATE_BUFFERING
            engine.isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        val now=android.os.SystemClock.elapsedRealtime()
        val changed=title!=name || duration!=engine.durationMs
        if(changed) {
            title=name
            duration=engine.durationMs
            session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,name)
                .putLong(MediaMetadata.METADATA_KEY_DURATION,duration).build())
        }
        if(!changed && state==previous && speed==previousSpeed && now-updated<5000 &&
            kotlin.math.abs(previousPosition+(now-updated)*speed-pos)<800) return
        val actions=PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SET_PLAYBACK_SPEED or (if(duration>0) PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND else 0L)
        session.setPlaybackState(PlaybackState.Builder().setActions(actions).setState(state,pos,speed,now).build())
        session.isActive=true
        previous=state
        updated=now
        previousSpeed=speed
        previousPosition=pos
    }
    fun release() { session.release() }
}

