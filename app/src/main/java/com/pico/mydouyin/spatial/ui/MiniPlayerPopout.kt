package com.pico.mydouyin.spatial.ui

import android.graphics.Matrix
import android.os.SystemClock
import android.view.TextureView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.pico.mydouyin.spatial.R
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import dev.margbug.mydouyin.tv.core.MediaCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

internal data class MiniPlayerPayload(
    val title: String,
    val streamUrl: String,
    val audioUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val isLive: Boolean = false,
    val startPositionMs: Long = 0L,
    val aspectRatio: Float = 16f / 9f,
    val streamType: String = "",
    val card: MediaCard? = null,
)

/**
 * Lightweight multi-window manager for independent floating mini-player windows.
 */
internal object MiniPlayerManager {
    val SLOTS = (1..5).map { "mini-player-$it" }

    private val payloads = mutableStateMapOf<String, MiniPlayerPayload>()
    private val players = mutableMapOf<String, ExoPlayer>()
    private val pausedForImmersive = mutableSetOf<String>()

    fun activeCount(): Int = payloads.size

    fun activeSlotIds(): List<String> = payloads.keys.toList()

    fun payloadFor(slotId: String): MiniPlayerPayload? = payloads[slotId]

    fun updatePayload(slotId: String, payload: MiniPlayerPayload) {
        if (slotId in payloads) payloads[slotId] = payload
    }

    fun registerPlayer(slotId: String, player: ExoPlayer) {
        players[slotId] = player
    }

    fun unregisterPlayer(slotId: String, player: ExoPlayer) {
        if (players[slotId] === player) players.remove(slotId)
        pausedForImmersive.remove(slotId)
    }

    fun pauseAllForImmersive() {
        pausedForImmersive.clear()
        players.forEach { (id, p) ->
            if (p.playWhenReady) {
                pausedForImmersive.add(id)
                runCatching { p.pause() }
            }
        }
    }

    fun resumeAfterImmersive() {
        val ids = pausedForImmersive.toList()
        pausedForImmersive.clear()
        ids.forEach { id ->
            players[id]?.let { runCatching { it.play() } }
        }
    }

    fun syncPosition(streamUrl: String, positionMs: Long, excludeSlotId: String? = null) {
        if (streamUrl.isBlank()) return
        val target = positionMs.coerceAtLeast(0L)
        players.forEach { (id, p) ->
            if (id != excludeSlotId && payloads[id]?.streamUrl == streamUrl && payloads[id]?.isLive != true) {
                if (kotlin.math.abs(p.currentPosition - target) > 250L) {
                    runCatching { p.seekTo(target) }
                }
            }
        }
        if (excludeSlotId != null && SpatialAppStore.currentSession?.streamUrl == streamUrl && SpatialAppStore.currentSession?.isLive != true) {
            if (kotlin.math.abs(SpatialAppStore.playbackEngine.positionMs - target) > 250L) {
                SpatialAppStore.playbackEngine.seekTo(target)
            }
        }
    }

    fun clearSlot(slotId: String) {
        payloads.remove(slotId)
        pausedForImmersive.remove(slotId)
    }

    fun popOutCurrent(navigator: com.pico.spatial.ui.platform.containers.SpatialNavigator) {
        HoverPreviewManager.stop()
        val session = SpatialAppStore.currentSession
        if (session == null || session.streamUrl.isBlank()) {
            SpatialAppStore.showToast("当前没有可多开的视频")
            return
        }
        val slot = SLOTS.firstOrNull { it !in payloads }
        if (slot == null) {
            SpatialAppStore.showToast("已达上限（最多同时多开 ${SLOTS.size} 个小窗）")
            return
        }
        val engine = SpatialAppStore.playbackEngine
        payloads[slot] = MiniPlayerPayload(
            title = session.title.ifBlank { SpatialAppStore.currentCard?.title.orEmpty() },
            streamUrl = session.streamUrl,
            audioUrl = session.audioUrl,
            headers = session.headers,
            isLive = session.isLive,
            startPositionMs = if (session.isLive) 0L else engine.positionMs.coerceAtLeast(0L),
            aspectRatio = session.aspectRatio.takeIf { it > 0.2f } ?: (16f / 9f),
            streamType = session.streamType,
            card = SpatialAppStore.currentCard,
        )
        runCatching {
            navigator.openWindowContainer(slot, slot)
            SpatialAppStore.showToast("已弹出独立小窗（${payloads.size}/${SLOTS.size}），可继续在主窗选片")
        }.onFailure {
            payloads.remove(slot)
            SpatialAppStore.showToast("打开小窗失败：${it.message ?: it}")
        }
    }
}

@Composable
internal fun MiniPlayerWindowScreen(slotId: String) {
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val payload = MiniPlayerManager.payloadFor(slotId)

    if (payload == null) {
        CinemaGlassTheme {
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(Color(0xE610141E)),
                contentAlignment = Alignment.Center,
            ) {
                Text("暂无视频", color = GlassInk)
            }
        }
        return
    }

    val player = remember(slotId, payload.streamUrl, payload.audioUrl) {
        val client = OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
        val okHttpFactory = OkHttpDataSource.Factory(client).apply {
            if (payload.headers.isNotEmpty()) setDefaultRequestProperties(payload.headers)
        }
        val dsFactory = DefaultDataSource.Factory(context, okHttpFactory)
        val msFactory = DefaultMediaSourceFactory(dsFactory)
        val renderers = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        ExoPlayer.Builder(context, renderers)
            .setMediaSourceFactory(msFactory)
            .build()
            .apply {
                val mimeType = when (payload.streamType.lowercase()) {
                    "hls" -> MimeTypes.APPLICATION_M3U8
                    "dash" -> MimeTypes.APPLICATION_MPD
                    else -> if (payload.streamUrl.contains(".m3u8", true)) MimeTypes.APPLICATION_M3U8 else null
                }
                val itemBuilder = MediaItem.Builder().setUri(payload.streamUrl)
                if (mimeType != null) itemBuilder.setMimeType(mimeType)
                val videoSource = msFactory.createMediaSource(itemBuilder.build())
                if (payload.audioUrl.isNotBlank()) {
                    val audioSource = ProgressiveMediaSource.Factory(dsFactory)
                        .createMediaSource(MediaItem.fromUri(payload.audioUrl))
                    setMediaSource(MergingMediaSource(videoSource, audioSource))
                } else {
                    setMediaSource(videoSource)
                }
                // Default muted so popped-out mini windows never clash with the main player's audio.
                volume = 0f
                if (payload.startPositionMs > 0L && !payload.isLive) seekTo(payload.startPositionMs)
                prepare()
                playWhenReady = true
            }
    }

    var videoW by remember(player) { mutableStateOf(0) }
    var videoH by remember(player) { mutableStateOf(0) }
    var errorText by remember(player) { mutableStateOf<String?>(null) }
    var autoRetried by remember(slotId, payload.card?.id) { mutableStateOf(false) }
    var resolvingRetry by remember(player) { mutableStateOf(false) }
    val latestVideoW by rememberUpdatedState(videoW)
    val latestVideoH by rememberUpdatedState(videoH)
    val popScale = remember(slotId, payload.card?.id ?: payload.streamUrl) { Animatable(0.88f) }
    val popAlpha = remember(slotId, payload.card?.id ?: payload.streamUrl) { Animatable(0f) }
    LaunchedEffect(slotId, payload.card?.id ?: payload.streamUrl) {
        popScale.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(slotId, payload.card?.id ?: payload.streamUrl) {
        popAlpha.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
    }

    fun retryWithFreshSession(fallbackPrepare: Boolean) {
        val card = payload.card
        if (card == null || resolvingRetry) {
            if (fallbackPrepare) {
                errorText = null
                player.prepare()
                player.play()
            }
            return
        }
        resolvingRetry = true
        val resumePos = player.currentPosition.coerceAtLeast(payload.startPositionMs)
        scope.launch {
            val fresh = resolvePlaybackSession(context.applicationContext, card)
            resolvingRetry = false
            if (fresh != null && fresh.streamUrl.isNotBlank()) {
                errorText = null
                MiniPlayerManager.updatePayload(
                    slotId,
                    payload.copy(
                        streamUrl = fresh.streamUrl,
                        audioUrl = fresh.audioUrl,
                        headers = fresh.headers,
                        streamType = fresh.streamType,
                        isLive = fresh.isLive,
                        startPositionMs = if (fresh.isLive) 0L else resumePos,
                    ),
                )
            } else if (fallbackPrepare) {
                errorText = null
                player.prepare()
                player.play()
            }
        }
    }

    DisposableEffect(player) {
        MiniPlayerManager.registerPlayer(slotId, player)
        var initialSynced = false
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoW = videoSize.width
                    videoH = videoSize.height
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (!autoRetried && payload.card != null) {
                    autoRetried = true
                    errorText = "正在重试连接…"
                    retryWithFreshSession(fallbackPrepare = false)
                } else {
                    errorText = error.errorCodeName
                }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    errorText = null
                }
                if (!initialSynced && playbackState == Player.STATE_READY && !payload.isLive) {
                    initialSynced = true
                    val target = if (SpatialAppStore.currentSession?.streamUrl == payload.streamUrl) {
                        SpatialAppStore.playbackEngine.positionMs.coerceAtLeast(0L)
                    } else {
                        payload.startPositionMs.coerceAtLeast(0L)
                    }
                    if (target > 0L && kotlin.math.abs(player.currentPosition - target) > 250L) {
                        player.seekTo(target)
                    }
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            MiniPlayerManager.unregisterPlayer(slotId, player)
            runCatching {
                player.stop()
                player.release()
            }
            MiniPlayerManager.clearSlot(slotId)
        }
    }

    var isPlaying by remember(player) { mutableStateOf(true) }
    var isMuted by remember(player) { mutableStateOf(true) }
    var posMs by remember(player) { mutableStateOf(payload.startPositionMs) }
    var durMs by remember(player) { mutableStateOf(0L) }
    var showHud by remember { mutableStateOf(true) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var lastTapMs by remember { mutableStateOf(0L) }

    LaunchedEffect(player) {
        while (true) {
            val sameAsMain = !payload.isLive && SpatialAppStore.currentSession?.streamUrl == payload.streamUrl
            if (sameAsMain && dragging == null && player.playbackState == Player.STATE_READY) {
                val engine = SpatialAppStore.playbackEngine
                if (!engine.isBuffering) {
                    if (engine.isPlaying && !player.playWhenReady) player.play()
                    else if (!engine.isPlaying && player.playWhenReady) player.pause()
                }
                val diff = engine.positionMs - player.currentPosition
                if (kotlin.math.abs(diff) > 350L) {
                    if (player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f)
                    player.seekTo(engine.positionMs.coerceAtLeast(0L))
                } else if (engine.isPlaying && kotlin.math.abs(diff) > 80L) {
                    player.setPlaybackSpeed(if (diff > 0L) 1.05f else 0.95f)
                } else if (player.playbackParameters.speed != 1f) {
                    player.setPlaybackSpeed(1f)
                }
            } else if (!sameAsMain && player.playbackParameters.speed != 1f) {
                player.setPlaybackSpeed(1f)
            }
            isPlaying = player.isPlaying
            posMs = player.currentPosition.coerceAtLeast(0L)
            durMs = player.duration.coerceAtLeast(0L)
            delay(250L)
        }
    }

    LaunchedEffect(showHud, isPlaying, dragging != null) {
        if (showHud && isPlaying && dragging == null) {
            delay(3500L)
            showHud = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = popScale.value
                scaleY = popScale.value
                alpha = popAlpha.value
            }
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                TextureView(ctx).also { tv ->
                    tv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                        applyCenterFit(tv, latestVideoW, latestVideoH)
                    }
                    player.setVideoTextureView(tv)
                    applyCenterFit(tv, latestVideoW, latestVideoH)
                }
            },
            update = { tv ->
                player.setVideoTextureView(tv)
                applyCenterFit(tv, videoW, videoH)
            },
        )

        // Tap toggles floating controls; double-tap toggles play/pause.
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x01000000))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastTapMs <= 320L) {
                        lastTapMs = 0L
                        if (SpatialAppStore.currentSession?.streamUrl == payload.streamUrl) {
                            SpatialAppStore.playbackEngine.togglePlayPause()
                        } else {
                            if (player.isPlaying) player.pause() else player.play()
                        }
                    } else {
                        lastTapMs = now
                        showHud = !showHud
                    }
                },
        )

        if (errorText != null) {
            Box(Modifier.align(Alignment.Center).padding(16.dp)) {
                CinemaGlassTheme {
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .cinemaSurface()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (resolvingRetry) "正在重试连接…" else "播放失败：$errorText",
                            style = PicoTheme.typography.bodySmall,
                            color = GlassInk,
                        )
                        SourceChoice("重试", true) {
                            retryWithFreshSession(fallbackPrepare = true)
                        }
                    }
                }
            }
        }

        if (showHud) {
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(12.dp)) {
                CinemaGlassTheme {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .cinemaSurface()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = payload.title.ifBlank { "独立小窗" },
                            style = PicoTheme.typography.bodyMedium,
                            color = GlassInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        SourceIconChoice(R.drawable.ic_ctrl_exit, "关闭") {
                            runCatching { navigator.closeWindowContainer(slotId, slotId) }
                            MiniPlayerManager.clearSlot(slotId)
                        }
                    }
                }
            }

            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp)) {
                CinemaGlassTheme {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .cinemaSurface()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!payload.isLive && durMs > 0L) {
                            val shown = dragging?.toLong() ?: posMs.coerceIn(0L, durMs)
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(formatDurationMs(shown), style = PicoTheme.typography.bodyTiny, color = GlassInk)
                                Box(Modifier.weight(1f)) {
                                    FullWidthSeekBar(
                                        value = shown.toFloat(),
                                        valueRange = 0f..durMs.toFloat(),
                                        onValueChange = { dragging = it },
                                        onValueChangeFinished = {
                                            dragging?.let {
                                                val target = it.toLong()
                                                player.seekTo(target)
                                                MiniPlayerManager.syncPosition(payload.streamUrl, target, excludeSlotId = slotId)
                                            }
                                            dragging = null
                                        },
                                    )
                                }
                                Text(formatDurationMs(durMs), style = PicoTheme.typography.bodyTiny, color = GlassSecondary)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (!payload.isLive) {
                                    SourceIconChoice(R.drawable.ic_ctrl_replay10, "快退10秒") {
                                        val target = (player.currentPosition - 10_000L).coerceAtLeast(0L)
                                        player.seekTo(target)
                                        MiniPlayerManager.syncPosition(payload.streamUrl, target, excludeSlotId = slotId)
                                    }
                                }
                                SourceIconChoice(
                                    if (isPlaying) R.drawable.ic_ctrl_pause else R.drawable.ic_ctrl_play,
                                    if (isPlaying) "暂停" else "播放",
                                    true,
                                ) {
                                    if (SpatialAppStore.currentSession?.streamUrl == payload.streamUrl) {
                                        SpatialAppStore.playbackEngine.togglePlayPause()
                                    } else {
                                        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                                        if (player.isPlaying) player.pause() else player.play()
                                    }
                                }
                                if (!payload.isLive) {
                                    SourceIconChoice(R.drawable.ic_ctrl_forward10, "快进10秒") {
                                        val target = (player.currentPosition + 10_000L).coerceAtMost(durMs.coerceAtLeast(0L))
                                        player.seekTo(target)
                                        MiniPlayerManager.syncPosition(payload.streamUrl, target, excludeSlotId = slotId)
                                    }
                                }
                            }
                            SourceIconChoice(
                                if (isMuted) R.drawable.ic_mute else R.drawable.ic_volume,
                                if (isMuted) "取消静音" else "静音",
                                !isMuted,
                            ) {
                                isMuted = !isMuted
                                player.volume = if (isMuted) 0f else 1f
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun applyCenterFit(tv: TextureView, videoW: Int, videoH: Int) {
    if (tv.width <= 0 || tv.height <= 0 || videoW <= 0 || videoH <= 0) return
    val viewAspect = tv.width.toFloat() / tv.height
    val videoAspect = videoW.toFloat() / videoH
    val scaleX = if (videoAspect < viewAspect) videoAspect / viewAspect else 1f
    val scaleY = if (videoAspect > viewAspect) viewAspect / videoAspect else 1f
    val matrix = Matrix().apply { setScale(scaleX, scaleY, tv.width / 2f, tv.height / 2f) }
    tv.setTransform(matrix)
}
