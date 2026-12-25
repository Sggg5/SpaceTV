package com.pico.mydouyin.spatial.ui

import android.content.Context
import android.graphics.Matrix
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.pico.mydouyin.spatial.state.SpatialAppStore
import dev.margbug.mydouyin.tv.core.MediaCard
import dev.margbug.mydouyin.tv.core.PlayRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Lightweight single-player muted hover-to-preview controller for discovery cards.
 * Reuses one ExoPlayer instance to avoid hardware decoder leaks while hovering across cards.
 */
internal object HoverPreviewManager {
    var activeKey by mutableStateOf<String?>(null)
        private set
    var hasFirstFrame by mutableStateOf(false)
        private set
    var videoWidth by mutableStateOf(0)
        private set
    var videoHeight by mutableStateOf(0)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var player: ExoPlayer? = null
    private var lastSessionId: String = ""

    fun keyOf(card: MediaCard): String = "${card.source.id}:${card.id}"

    fun canPreview(card: MediaCard): Boolean =
        card.source.id in setOf("douyin", "hongguo", "bili", "live")

    fun start(context: Context, card: MediaCard) {
        if (!canPreview(card)) return
        val key = keyOf(card)
        if (key == activeKey && job?.isActive == true) return
        stop()
        activeKey = key
        hasFirstFrame = false
        videoWidth = 0
        videoHeight = 0
        val appCtx = context.applicationContext
        job = scope.launch {
            // Dwell briefly so sweeping the ray across cards never triggers accidental previews.
            delay(650L)
            val client = SpatialAppStore.client ?: return@launch
            val session = withContext(Dispatchers.IO) {
                runCatching {
                    client.play(PlayRequest(source = card.source, id = card.id, extra = card.extra))
                }.getOrNull()
            } ?: return@launch

            if (!isActive || activeKey != key) {
                scope.launch(Dispatchers.IO) { runCatching { client.closePlay(session.sessionId) } }
                return@launch
            }

            if (session.streamUrl.isBlank()) {
                scope.launch(Dispatchers.IO) { runCatching { client.closePlay(session.sessionId) } }
                return@launch
            }

            lastSessionId = session.sessionId
            val exo = ensurePlayer(appCtx, key)
            val okHttp = OkHttpClient.Builder()
                .followRedirects(true)
                .followSslRedirects(true)
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
            val dsFactory = OkHttpDataSource.Factory(okHttp).apply {
                if (session.headers.isNotEmpty()) setDefaultRequestProperties(session.headers)
            }
            val msFactory = DefaultMediaSourceFactory(dsFactory)
            val mimeType = when (session.streamType.lowercase()) {
                "hls" -> MimeTypes.APPLICATION_M3U8
                "dash" -> MimeTypes.APPLICATION_MPD
                else -> if (session.streamUrl.contains(".m3u8", true)) MimeTypes.APPLICATION_M3U8 else null
            }
            val itemBuilder = MediaItem.Builder().setUri(session.streamUrl)
            if (mimeType != null) itemBuilder.setMimeType(mimeType)
            val videoSource = msFactory.createMediaSource(itemBuilder.build())
            if (session.audioUrl.isNotBlank()) {
                val audioSource = ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.fromUri(session.audioUrl))
                exo.setMediaSource(MergingMediaSource(videoSource, audioSource))
            } else {
                exo.setMediaSource(videoSource)
            }
            exo.volume = 0f
            exo.repeatMode = Player.REPEAT_MODE_ONE
            exo.prepare()
            exo.playWhenReady = true
        }
    }

    private fun ensurePlayer(appCtx: Context, expectedKey: String): ExoPlayer {
        val existing = player
        if (existing != null) {
            return existing
        }
        val renderers = DefaultRenderersFactory(appCtx)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        return ExoPlayer.Builder(appCtx, renderers).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            addListener(object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (activeKey != null && videoSize.width > 0 && videoSize.height > 0) {
                        videoWidth = videoSize.width
                        videoHeight = videoSize.height
                    }
                }
                override fun onRenderedFirstFrame() {
                    if (activeKey != null) {
                        hasFirstFrame = true
                    }
                }
            })
        }.also { player = it }
    }

    fun attachTextureView(tv: TextureView?) {
        player?.setVideoTextureView(tv)
    }

    fun stopIfKey(key: String) {
        if (activeKey == key) stop()
    }

    fun stop() {
        job?.cancel()
        job = null
        activeKey = null
        hasFirstFrame = false
        videoWidth = 0
        videoHeight = 0
        player?.let {
            runCatching {
                it.stop()
                it.clearMediaItems()
            }
        }
        val sid = lastSessionId
        lastSessionId = ""
        if (sid.isNotBlank()) {
            val client = SpatialAppStore.client
            scope.launch(Dispatchers.IO) {
                runCatching { client?.closePlay(sid) }
            }
        }
    }
}

private fun applyCenterCrop(tv: TextureView, videoW: Int, videoH: Int) {
    if (tv.width <= 0 || tv.height <= 0 || videoW <= 0 || videoH <= 0) return
    val viewAspect = tv.width.toFloat() / tv.height
    val videoAspect = videoW.toFloat() / videoH
    val scaleX = if (videoAspect > viewAspect) videoAspect / viewAspect else 1f
    val scaleY = if (videoAspect < viewAspect) viewAspect / videoAspect else 1f
    val matrix = Matrix().apply { setScale(scaleX, scaleY, tv.width / 2f, tv.height / 2f) }
    tv.setTransform(matrix)
}

@Composable
internal fun HoverPreviewSurface(
    card: MediaCard,
    modifier: Modifier = Modifier,
) {
    val key = HoverPreviewManager.keyOf(card)
    if (HoverPreviewManager.activeKey != key) return
    val visibleAlpha = if (HoverPreviewManager.hasFirstFrame) 1f else 0f
    val vw = HoverPreviewManager.videoWidth
    val vh = HoverPreviewManager.videoHeight
    AndroidView(
        modifier = modifier.alpha(visibleAlpha),
        factory = { ctx ->
            TextureView(ctx).also { tv ->
                tv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    applyCenterCrop(tv, HoverPreviewManager.videoWidth, HoverPreviewManager.videoHeight)
                }
                HoverPreviewManager.attachTextureView(tv)
                applyCenterCrop(tv, vw, vh)
            }
        },
        update = { tv ->
            HoverPreviewManager.attachTextureView(tv)
            applyCenterCrop(tv, vw, vh)
        },
    )
}
