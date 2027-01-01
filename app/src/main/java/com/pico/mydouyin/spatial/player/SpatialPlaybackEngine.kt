package com.pico.mydouyin.spatial.player

import android.content.Context
import com.pico.mydouyin.spatial.ui.cloudVideo
import android.net.Uri
import android.view.Surface
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import dev.margbug.mydouyin.tv.core.CoreClient
import dev.margbug.mydouyin.tv.core.MediaCard
import dev.margbug.mydouyin.tv.core.PlaySession
import dev.margbug.mydouyin.tv.core.ProgressReport
import dev.margbug.mydouyin.tv.core.StreamType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class SpatialPlaybackEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val clientProvider: () -> CoreClient?,
    val danmakuEngine: DanmakuEngine,
    private val onPlaybackEnded: () -> Unit,
) {
    var isPlaying by mutableStateOf(false)
        private set
    var isBuffering by mutableStateOf(false)
        private set
    var hasFirstFrameRendered by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    internal var videoColor by mutableStateOf(VideoColor.SDR)
        private set

    private var activeVideoDecoderName: String? = null

    private fun updateVideoColor(exo:ExoPlayer) {
        val format = exo.videoFormat ?: return
        val info = format.colorInfo
        videoColor = VideoColor.fromTrack(info?.colorTransfer,info?.colorSpace,activeVideoDecoderName)
    }

    var videoWidth by mutableIntStateOf(0)
        private set
    var videoHeight by mutableIntStateOf(0)
        private set
    var playbackSpeed by mutableFloatStateOf(1.0f)
        private set
    var volume by mutableFloatStateOf(1.0f)
        private set
    var isMuted by mutableStateOf(false)
        private set
    private val danmakuPrefs = context.getSharedPreferences("danmaku", Context.MODE_PRIVATE)
    internal var danmakuSettings by mutableStateOf(DanmakuSettings(
        speed = danmakuPrefs.getInt("speed", 100).coerceIn(50, 200),
        fontPercent = danmakuPrefs.getInt("font", 100).coerceIn(60, 180),
        transparency = danmakuPrefs.getInt("transparency", 0).coerceIn(0, 90),
        eighths = danmakuPrefs.getInt("area", 1).coerceIn(1, 8),
    ))
        private set

    internal fun applyDanmakuSettings(settings: DanmakuSettings) {
        danmakuSettings = settings
        danmakuPrefs.edit().putInt("speed", settings.speed).putInt("font", settings.fontPercent)
            .putInt("transparency", settings.transparency).putInt("area", settings.eighths).apply()
    }

    var danmakuEnabled by mutableStateOf(true)
        private set

    private var captionDucking = false
    private fun applyEffectiveVolume() {
        val gain = currentSession?.volumeGain ?: 1f
        val duck = if (captionDucking) 0.10f else 1f
        player?.volume = if (isMuted) 0f else (volume * gain * duck).coerceIn(0f, 1f)
    }
    internal val captions = LiveCaptions(context, scope) { duck ->
        captionDucking = duck
        applyEffectiveVolume()
    }
    private var player: ExoPlayer? = null
    internal val mediaTracks = MediaTracks { player }
    internal val smbCaptions = SmbCaptions(scope) { player?.currentPosition ?: positionMs }
    private var attachedSurface: Surface? = null
    internal val trackPreference=TrackPreference(context,mediaTracks,smbCaptions,captions)
    private var currentSession: PlaySession? = null
    private var currentCard: MediaCard? = null
    private var pollJob: Job? = null
    private var systemMedia:SystemMedia?=null
    private var progressKey:String?=null
    private var progressEnded=false
    private var lastProgressReportAtMs = 0L

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(4000, 30_000, 1500, 2500)
            .setTargetBufferBytes(96 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val renderersFactory = androidx.media3.exoplayer.DefaultRenderersFactory(context)
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
            .forceEnableMediaCodecAsynchronousQueueing()
        val exo = ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        exo.addListener(mediaTracks)
        exo.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if(playing) progressEnded=false else captions.pauseSpeech()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    val dur = exo.duration
                    if (dur > 0 && dur != C.TIME_UNSET) {
                        durationMs = dur
                    }
                } else if (playbackState == Player.STATE_ENDED) {
                    reportProgress(finished = true, flush = true)
                    onPlaybackEnded()
                }
            }

            override fun onRenderedFirstFrame() {
                hasFirstFrameRendered = true
                isBuffering = false
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    updateVideoColor(exo)
                    videoWidth = videoSize.width
                    videoHeight = videoSize.height
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                val cause=error.cause
                val detail=when (cause) {
                    is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException -> "HTTP ${cause.responseCode}"
                    else -> cause?.message?.take(80).orEmpty()
                }
                val base=error.localizedMessage ?: error.errorCodeName
                val summary = if (detail.isNotBlank() && detail !in base) "$base（$detail）" else base
                // Try session-only automatic quality downgrade on source/IO/decoder errors.
                val code = error.errorCode
                val canFallback = code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                    code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    code == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                    code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    code == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    code == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
                    code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
                if (canFallback && com.pico.mydouyin.spatial.state.SpatialAppStore.tryAutoFallbackQuality(detail.ifBlank { error.errorCodeName })) {
                    return
                }
                val diag = buildString {
                    if (videoWidth > 0 && videoHeight > 0) append("${videoWidth}×${videoHeight} · ")
                    append(error.errorCodeName)
                    if (detail.isNotBlank() && detail !in base) append(" · $detail")
                }
                errorMessage = "$base（$diag）"
            }
        })

        exo.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                activeVideoDecoderName = decoderName
                updateVideoColor(exo)
            }
        })
        (projectionSurface ?: attachedSurface)?.let { exo.setVideoSurface(it) }
        val gain = currentSession?.volumeGain ?: 1f
        exo.volume = if (isMuted) 0f else (volume * gain * if (captionDucking) 0.10f else 1f).coerceIn(0f, 1f)
        exo.playbackParameters = PlaybackParameters(playbackSpeed)
        player = exo
        systemMedia=runCatching { SystemMedia(context,this) }.getOrNull()
        startPolling()
        return exo
    }

    private var probeJob: Job? = null
    internal var sourceProbe by mutableStateOf(com.pico.mydouyin.spatial.ui.StereoProbe(""))
        private set
    private var converting = false
    private var projectionSurface: Surface? = null

    fun attachProjection(surface: Surface?) {
        val valid = surface?.takeIf { it.isValid }
        projectionSurface = valid
        val target = valid ?: if (com.pico.mydouyin.spatial.ui.ProjectionStage.active) null else attachedSurface?.takeIf { it.isValid }
        if (target == null) {
            player?.clearVideoSurface()
        } else {
            player?.setVideoSurface(target)
        }
    }

    /** Safely detaches [surface] ONLY if ExoPlayer is currently targeting it (prevents released-surface crash). */
    fun detachIfCurrent(surface: Surface?) {
        if (surface == null) return
        if (projectionSurface === surface) {
            projectionSurface = null
            player?.clearVideoSurface()
        }
        if (attachedSurface === surface) {
            attachedSurface = null
            if (projectionSurface == null) player?.clearVideoSurface()
        }
    }

    internal fun stereoFrameRate(): Float =
        player?.videoFormat?.frameRate?.takeIf { it.isFinite() && it > 0f } ?: 30f

    fun attachSurface(surface: Surface?, converting: Boolean = false) {
        val valid = surface?.takeIf { it.isValid }
        this.converting = converting
        attachedSurface = valid
        scope.launch(Dispatchers.Main.immediate) {
            if (projectionSurface == null) {
                if (valid == null) player?.clearVideoSurface() else player?.setVideoSurface(valid)
            }
        }
    }

    fun playSession(session: PlaySession, card: MediaCard, preferHighest: Boolean) {
        scope.launch(Dispatchers.Main.immediate) {
            val prevSession = currentSession
            if (prevSession != null && prevSession.sessionId != session.sessionId) {
                reportProgress(finished = false, flush = true)
                val oldId = prevSession.sessionId
                if (!oldId.startsWith("hpp:") && !oldId.startsWith("smb:") && !oldId.startsWith("library:")) scope.launch(Dispatchers.IO) { runCatching { clientProvider()?.closePlay(oldId) } }
            }

            probeJob?.cancel()
            val filename=if(card.source.id=="library") com.pico.mydouyin.spatial.ui.LibraryPlayback.filename(card.id) else ""
            val probe = com.pico.mydouyin.spatial.ui.StereoProbe((filename+" "+session.title+" "+card.title).trim())
            sourceProbe = probe
            probeJob = scope.launch(Dispatchers.Main.immediate) {
                probe.detect(
                    source = { projectionSurface ?: attachedSurface?.takeUnless { converting } },
                    metadata = { player?.videoFormat?.stereoMode },
                    projectionData = { player?.videoFormat?.projectionData },
                    aspect = { videoWidth.toFloat()/videoHeight.coerceAtLeast(1) },
                    playing = { isPlaying && hasFirstFrameRendered },
                )
            }
            currentSession = session
            currentCard = card
            errorMessage = null
            hasFirstFrameRendered = false
            isBuffering = true
            positionMs = (session.resumePositionSec.coerceAtLeast(0)) * 1000L
            durationMs = (session.durationSec.coerceAtLeast(0)) * 1000L
            activeVideoDecoderName = null
        videoColor = VideoColor.SDR
            videoWidth = 0
            videoHeight = 0

            danmakuEngine.bind(session.danmaku)

            val client = clientProvider()
            val hpp = session.source.id == "hghub"
            val smb = session.source.id == "smb"
            val library = session.source.id == "library"
            val quark = session.source.id == "quark"
            val subtitleVideo=when {
                smb -> SmbQueue.subtitleSource(session.id)
                library -> com.pico.mydouyin.spatial.ui.LibraryPlayback.subtitleSource(session.id)
                else -> null
            }
            val cloud=card.cloudVideo()
            progressKey=subtitleVideo?.identity ?: cloud?.key
            progressEnded=false
            val resume=progressKey?.let { SmbProgress.read(context,it) } ?: 0L
            if(progressKey!=null) positionMs=resume
            if (!hpp && !smb && !library && !quark && client == null) {
                errorMessage = "Go 核心未就绪"
                isBuffering = false
                return@launch
            }

            val exo = ensurePlayer()
            mediaTracks.reset()
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true)
                .setForceHighestSupportedBitrate(preferHighest)
                .build()
            val dsFactory: androidx.media3.datasource.DataSource.Factory = if (quark) {
                com.pico.mydouyin.spatial.ui.QuarkDrive.current?.factory() ?: return@launch
            } else if (library) com.pico.mydouyin.spatial.ui.LibraryPlayback.factory(context,session.id) else if (smb) SmbQueue.factory(session.id) else OkHttpDataSource.Factory(if (hpp) com.pico.mydouyin.spatial.ui.HppJs.http else checkNotNull(client).http).apply {
                val merged=if (session.source.id=="bili") {
                    buildMap {
                        put("Referer","https://www.bilibili.com/")
                        put("User-Agent","Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                        putAll(session.headers)
                    }
                } else session.headers
                if (merged.isNotEmpty()) {
                    setDefaultRequestProperties(merged)
                }
            }

            val videoSource = buildMediaSource(session.streamUrl, session.streamKind, dsFactory)
            val finalSource = if (session.audioUrl.isNotBlank()) {
                val audioSource = ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(session.audioUrl)))
                MergingMediaSource(videoSource, audioSource)
            } else {
                videoSource
            }

            if(resume>0) exo.setMediaSource(finalSource,resume) else exo.setMediaSource(finalSource)
            val trackKey=progressKey
                ?: (session.source.id+"/"+session.id)
            val episodic=session.episodes.size>1 || card.totalEpisodes>1
            val series=when {
                session.isLive -> null
                subtitleVideo!=null -> seriesForFile(trackKey.substringBeforeLast('/'),subtitleVideo.path.substringAfterLast('/'))
                cloud!=null -> cloud.series
                library -> com.pico.mydouyin.spatial.ui.LibraryPlayback.series(session.id)
                episodic -> session.source.id+"/"+card.id
                else -> seriesForFile("",card.title)?.let { session.source.id+"/"+it }
            }
            val itemKey=if(episodic) trackKey+"/episode/"+session.currentEpisodeIndex else trackKey
            trackPreference.bind(itemKey,subtitleVideo,series)
            if (progressKey==null && !session.isLive && session.resumePositionSec > 2) {
                exo.seekTo(session.resumePositionSec * 1000L)
            }
            exo.playbackParameters = PlaybackParameters(playbackSpeed)
            exo.volume = if (isMuted) 0f else (volume * session.volumeGain * if (captionDucking) 0.10f else 1f).coerceIn(0f, 1f)
            exo.prepare()
            exo.playWhenReady = true
            captions.bind(exo,session.isLive) {
                if(session.audioUrl.isNotBlank()) ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(session.audioUrl)))
                else buildMediaSource(session.streamUrl,session.streamKind,dsFactory)
            }
        }
    }

    private fun buildMediaSource(
        url: String,
        kind: StreamType,
        dsFactory: androidx.media3.datasource.DataSource.Factory,
    ): MediaSource {
        val item = MediaItem.fromUri(Uri.parse(url))
        return when (kind) {
            StreamType.HLS -> HlsMediaSource.Factory(dsFactory).createMediaSource(item)
            StreamType.DASH -> DashMediaSource.Factory(dsFactory).createMediaSource(item)
            StreamType.PROGRESSIVE -> ProgressiveMediaSource.Factory(dsFactory).createMediaSource(item)
        }
    }

    internal fun resumeFromSystem() {
        val exo=player ?: return
        if(!exo.playWhenReady || exo.playbackState==Player.STATE_ENDED) togglePlayPause()
    }

    fun togglePlayPause() {
        captions.cancelResume()
        scope.launch(Dispatchers.Main.immediate) {
            val exo = player ?: return@launch
            if (exo.isPlaying) {
                exo.pause()
                reportProgress(finished = false, flush = true)
            } else {
                if (exo.playbackState == Player.STATE_ENDED) {
                    exo.seekTo(0L)
                    captions.seek(0L)
                }
                exo.play()
            }
        }
    }

    fun pause() {
        captions.cancelResume()
        captions.pauseSpeech()
        scope.launch(Dispatchers.Main.immediate) {
            player?.let {
                if (it.playWhenReady) {
                    it.pause()
                    reportProgress(finished = false, flush = true)
                }
            }
        }
    }

    fun seekTo(ms: Long) {
        scope.launch(Dispatchers.Main.immediate) {
            val target = ms.coerceAtLeast(0L)
            positionMs = target
            player?.seekTo(target)
            progressKey?.let {
                progressEnded=false
                SmbProgress.save(context,it,savedPosition(target,durationMs,false))
            }
            captions.seek(target)
        }
    }

    fun seekBy(deltaMs: Long) {
        val target = (positionMs + deltaMs).coerceIn(0L, durationMs.coerceAtLeast(positionMs + deltaMs))
        seekTo(target)
    }

    fun setSpeed(speed: Float) {
        playbackSpeed = speed
        scope.launch(Dispatchers.Main.immediate) {
            player?.playbackParameters = PlaybackParameters(speed)
        }
    }

    fun cycleSpeed(): Float {
        val steps = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
        val idx = steps.indexOfFirst { kotlin.math.abs(it - playbackSpeed) < 0.05f }
        val next = steps[(idx + 1) % steps.size]
        setSpeed(next)
        return next
    }

    fun toggleMute() {
        isMuted = !isMuted
        scope.launch(Dispatchers.Main.immediate) {
            applyEffectiveVolume()
        }
    }

    fun updateVolume(newVol: Float) {
        volume = newVol.coerceIn(0f, 1f)
        if (volume > 0f && isMuted) isMuted = false
        scope.launch(Dispatchers.Main.immediate) {
            applyEffectiveVolume()
        }
    }

    internal fun danmakuClockMs() = danmakuEngine.clockMs(player?.currentPosition ?: positionMs)
    fun toggleDanmaku() {
        danmakuEnabled = !danmakuEnabled
        danmakuEngine.updatePlaybackPosition(positionMs, danmakuEnabled)
    }

    internal fun ended(sessionId:String)=currentSession?.sessionId==sessionId && player?.playbackState==Player.STATE_ENDED

    fun stopAndRelease() {
        probeJob?.cancel()
        mediaTracks.reset()
        smbCaptions.bind(null)
        captions.stop()
        pollJob?.cancel()
        pollJob = null
        danmakuEngine.clear()
        val sid = currentSession?.sessionId
        reportProgress(finished = false, flush = true)
        progressKey=null
        currentSession = null
        currentCard = null
        scope.launch(Dispatchers.Main.immediate) {
            systemMedia?.release()
            systemMedia=null
            player?.release()
            player = null
            isPlaying = false
            isBuffering = false
            hasFirstFrameRendered = false
        }
        if (!sid.isNullOrBlank() && !sid.startsWith("hpp:") && !sid.startsWith("smb:") && !sid.startsWith("library:")) {
            scope.launch(Dispatchers.IO) { runCatching { clientProvider()?.closePlay(sid) } }
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch(Dispatchers.Main.immediate) {
            while (isActive) {
                val exo = player
                if (exo != null && currentSession != null) {
                    if (hasFirstFrameRendered) updateVideoColor(exo)
                    val pos = exo.currentPosition.coerceAtLeast(0L)
                    val dur = exo.duration
                    positionMs = pos
                    captions.tick(pos)
                    if (dur > 0 && dur != C.TIME_UNSET) {
                        durationMs = dur
                    }
                    danmakuEngine.updatePlaybackPosition(pos, danmakuEnabled)
                    systemMedia?.update(currentSession?.title.orEmpty(),exo.playbackState==Player.STATE_ENDED)

                    val now = System.currentTimeMillis()
                    if (exo.isPlaying && now - lastProgressReportAtMs >= (if(progressKey!=null) 5000L else 10000L)) {
                        lastProgressReportAtMs = now
                        reportProgress(finished = false, flush = false)
                    }
                }
                delay(200L)
            }
        }
    }

    private fun reportProgress(finished: Boolean, flush: Boolean) {
        val s = currentSession ?: return
        progressKey?.let { path ->
            val exo=player ?: return
            if(finished) progressEnded=true
            if(finished || (!progressEnded && exo.playbackState!=Player.STATE_IDLE)) {
                SmbProgress.save(context,path,savedPosition(exo.currentPosition,exo.duration,finished))
            }
            return
        }
        if (s.source.id in setOf("hghub", "smb", "library", "quark")) return
        val card = currentCard ?: return
        val client = clientProvider() ?: return
        val report = ProgressReport(
            sessionId = s.sessionId,
            source = s.source,
            id = s.id,
            episodeIndex = s.currentEpisodeIndex,
            ref = card.ref,
            positionSec = (positionMs / 1000L).toInt().coerceAtLeast(0),
            durationSec = (durationMs / 1000L).toInt().coerceAtLeast(s.durationSec),
            finished = finished,
            flush = flush,
            card = card,
        )
        scope.launch(Dispatchers.IO) {
            runCatching { client.reportProgress(report) }
        }
    }
}






















