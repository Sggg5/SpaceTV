package com.pico.mydouyin.spatial.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import com.pico.spatial.ui.foundation.layout.DepthAlignment
import com.pico.spatial.ui.foundation.layout.alignDepth
import com.pico.spatial.ui.foundation.layout.depth
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pico.mydouyin.spatial.R
import com.pico.mydouyin.spatial.player.WindowAspectSizing
import com.pico.mydouyin.spatial.state.DrawerTab
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.VideoComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.SurfaceRenderTexture
import com.pico.spatial.core.ecs.resource.VideoMaterial
import com.pico.spatial.core.ecs.video.VideoDimensionMode
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Slider
import com.pico.spatial.ui.design.SliderDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import com.pico.spatial.ui.platform.resize.WindowContainerConstraintsScope
import dev.margbug.mydouyin.tv.core.InteractAction
import kotlin.math.abs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun PlayerWindowScreen(constraintsScope: WindowContainerConstraintsScope) {

    val context = androidx.compose.ui.platform.LocalContext.current
    val engine = SpatialAppStore.playbackEngine
    val session = SpatialAppStore.currentSession
    val card = SpatialAppStore.currentCard
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val fallbackVertical = session?.isVertical ?: card?.isVertical ?: (card?.source?.vertical == true)
    val probe=engine.sourceProbe
    val layout=probe.layout(engine.videoWidth,engine.videoHeight)
    var convert by remember(probe) { mutableStateOf(false) }
    val disallowConvert3d = maxOf(engine.videoWidth, engine.videoHeight) >= 5120 ||
        probe.projection?.projection in setOf(Projection.HALF, Projection.FULL, Projection.FISH)
    val stereo = convert && !layout.paired && !disallowConvert3d
    var editingFormat by remember(probe) { mutableStateOf(false) }
    var nativeFailed by remember(stereo) { mutableStateOf(false) }
    val route=stereoRoute(stereo,nativeFailed,engine.videoWidth,engine.videoHeight)
    var colorUnavailable by remember(probe) { mutableStateOf(false) }
    val mapColor=route==StereoRoute.FLAT && engine.videoColor.shader!=0 && !colorUnavailable
    // Preserve the decoded dimensions when the flat player needs a GL colour pass.
    val colorSize=if(mapColor && engine.videoWidth>0 && engine.videoHeight>0) {
        val scale=minOf(1f,4096f/maxOf(engine.videoWidth,engine.videoHeight),
            kotlin.math.sqrt(8847360f/engine.videoWidth/engine.videoHeight))
        androidx.compose.ui.unit.IntSize((engine.videoWidth*scale).toInt().coerceAtLeast(2),
            (engine.videoHeight*scale).toInt().coerceAtLeast(2))
    } else null
    val nativeSize=if(route==StereoRoute.PICO) androidx.compose.ui.unit.IntSize(engine.videoWidth,engine.videoHeight) else null
    val hintW = if (engine.videoWidth > 0) engine.videoWidth else if (fallbackVertical) 1080 else 1920
    val hintH = if (engine.videoHeight > 0) engine.videoHeight else if (fallbackVertical) 1920 else 1080
    val windowSize = WindowAspectSizing.resolveWindowDpSize(layout.eyeWidth(hintW), layout.eyeHeight(hintH), fallbackVertical)

    val prefs=remember { context.getSharedPreferences("projection",android.content.Context.MODE_PRIVATE) }
    val strength=remember(prefs) {
        PicoStrengthControl(prefs.getInt("picoDepth",PicoStrength.MODERATE.level)) { level ->
            prefs.edit().putInt("picoDepth",level).apply()
        }
    }
    var autoImmersive by remember { mutableStateOf(prefs.getBoolean("autoImmersive",true)) }
    var enhance by remember { mutableStateOf(prefs.getInt("enhance",0).let { if(it==4) 0 else it.coerceIn(0,3) }) }
    var interpMode by remember { mutableStateOf(0) }
    val interp = false
    var editingQuality by remember { mutableStateOf(false) }
    var scanTrigger by remember { mutableStateOf(0) }
    var scanExpandTo3D by remember { mutableStateOf(true) }
    var scanProgress by remember { mutableFloatStateOf(-1f) }
    var windowRenderer by remember { mutableStateOf<StereoRenderer?>(null) }
    var freezeBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(scanTrigger) {
        if (scanTrigger <= 0) return@LaunchedEffect
        val startMs = android.os.SystemClock.elapsedRealtime()
        val durationMs = 1650f
        try {
            while (true) {
                val p = ((android.os.SystemClock.elapsedRealtime() - startMs) / durationMs).coerceIn(0f, 1f)
                scanProgress = p * p * (3f - 2f * p)
                if (p >= 1f) break
                delay(16L)
            }
        } finally {
            scanProgress = -1f
            freezeBitmap = null
        }
    }
    val useShader = mapColor || enhance != 0 || interp
    val recognized=probe.projection
    LaunchedEffect(probe,recognized,autoImmersive,engine.isPlaying,editingFormat) {
        if(ProjectionStage.active || probe.entryHandled || recognized==null ||
            !autoImmersive || !engine.isPlaying || editingFormat) return@LaunchedEffect
        if(!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@LaunchedEffect
        probe.entryHandled=true
        convert=false
        scope.launch {
            if(engine.sourceProbe!==probe || ProjectionStage.active) return@launch
            val opened=runCatching { ProjectionStage.enter(navigator,automatic=true) }.getOrDefault(false)
            if(!opened) android.widget.Toast.makeText(context,"未能自动进入沉浸模式，可手动重试",android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    var isDraggingSeek by remember { mutableStateOf(false) }
    var dragSeekMs by remember { mutableFloatStateOf(0f) }

    DisposableEffect(Unit) {
        SpatialAppStore.isPlayerWindowOpen = true
        onDispose {
            SpatialAppStore.isPlayerWindowOpen = false
            SpatialAppStore.drawerAttached = false
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> if (!ProjectionStage.active) engine.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (SpatialAppStore.drawerAttached && !ProjectionStage.active) {
        com.pico.spatial.ui.design.windows.Subwindow(
            placement = com.pico.spatial.ui.design.windows.SubwindowPlacement.Right,
        ) {
            GlassTheme {
                DrawerContent(
                    modifier = Modifier,
                    attached = true,
                    close = { SpatialAppStore.drawerAttached = false },
                    switchMode = {
                        navigator.openWindowContainer(SpatialAppStore.DRAWER_WINDOW_ID, SpatialAppStore.DRAWER_WINDOW_TAG)
                        SpatialAppStore.drawerAttached = false
                    },
                )
            }
        }
    }

    with(constraintsScope) {
        var editingDanmaku by remember(session) { mutableStateOf(false) }
        var visible by remember { mutableStateOf(true) }
        LaunchedEffect(visible) { if (!visible) { editingDanmaku = false; editingFormat=false } }
        var interacting by remember { mutableStateOf(false) }
        LaunchedEffect(visible, engine.isPlaying, isDraggingSeek, interacting, stereo, editingDanmaku, editingFormat) {
            if (!editingFormat && !editingDanmaku && visible && engine.isPlaying && !isDraggingSeek && !interacting) {
                delay(3000)
                visible = false
            }
        }
        // Set the new aspect once, then leave resizing to the native window handles.
        var initialized by remember(windowSize) { mutableStateOf(false) }
        LaunchedEffect(windowSize) {
            delay(500)
            initialized = true
        }
        val w = windowSize.width
        val h = windowSize.height
        val range = WindowAspectSizing.scaleRange(w.value, h.value)
        val bounds = if (!initialized) Modifier.windowConstraints(width = w, height = h)
        else Modifier.windowConstraints(
            minWidth = w * range.start, minHeight = h * range.start,
            maxWidth = w * range.endInclusive, maxHeight = h * range.endInclusive,
        )
        // Key by card.id (not sessionId) so the pop-in plays once when opening,
        // without resetting/shrinking when the resolved PlaySession arrives.
        val popKey = card?.id ?: "player"
        val popScale = remember(popKey) { Animatable(0.88f) }
        val popAlpha = remember(popKey) { Animatable(0f) }
        LaunchedEffect(popKey) {
            popScale.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
        }
        LaunchedEffect(popKey) {
            popAlpha.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
        }
        Box(
            bounds
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = popScale.value
                    scaleY = popScale.value
                    alpha = popAlpha.value
                }
                .clip(RoundedCornerShape(20.dp))
        ) {
            if (ProjectionStage.active) {
                // While immersive Stage is open, unmount the minimized window's SpatialVideoSurface
                // so only ONE SurfaceRenderTexture / StereoRenderer / EGLContext ever exists.
                Box(Modifier.fillMaxSize().background(Color.Black))
            } else SpatialVideoSurface(
                    modifier = Modifier.fillMaxSize(),
                    route = route,
                    nativeSize = nativeSize,
                    mapColor = useShader,
                    colorSize = colorSize,
                    enhance = enhance,
                    interp = interp,
                    interpMode = interpMode,
                    strength = strength,
                    sourceLayout = layout,
                    panelSize = windowSize,
                    onRendererChanged = { windowRenderer = it },
                    onFailure = {
                        val message=if(mapColor) {
                            colorUnavailable=true
                            "色彩映射不可用，已切回系统输出"
                        } else if(route==StereoRoute.PICO) {
                            nativeFailed=true
                            "PICO 转换不可用，已切换至 AI 3D"
                        } else {
                            convert=false
                            "3D 转换失败，已切回 2D"
                        }
                        android.widget.Toast.makeText(context,message,android.widget.Toast.LENGTH_SHORT).show()
                    },
                    onSurfaceReady = { engine.attachSurface(it,route!=StereoRoute.FLAT) },
                ) {
                    Box(Modifier.fillMaxSize().pointerInput(Unit) {
                        try {
                            awaitPointerEventScope {
                                while (true) interacting = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.any { it.pressed }
                            }
                        } finally { interacting = false }
                    }) {
                        var lastTapMs by remember { mutableStateOf(0L) }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(Color(0x01000000))
                                .clickable(
                                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (now - lastTapMs <= 320L) {
                                        lastTapMs = 0L
                                        engine.togglePlayPause()
                                    } else {
                                        lastTapMs = now
                                        visible = !visible
                                    }
                                }
                        )
                        // 2. Danmaku Overlay
                        if (engine.danmakuEnabled) {
                            DanmakuOverlay(Modifier.fillMaxSize())
                        }
                        // 2b. Delicate translucent white water-wave line directly over the uninterrupted
                        // double-buffered real video plane (2D->3D left->right, 3D->2D right->left, ZERO black!).
                        if (scanProgress >= 0f) {
                            val p = scanProgress.coerceIn(0f, 1f)
                            val expand = scanExpandTo3D
                            val lp = if (expand) p else (1f - p)
                            val env = kotlin.math.sin(p * kotlin.math.PI.toFloat()).coerceIn(0f, 1f).let { kotlin.math.sqrt(it) }
                            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                                val w = size.width
                                val h = size.height
                                val nc = drawContext.canvas.nativeCanvas
                                val waves = listOf(
                                    Triple(lp, 1.0f, w * 0.022f),
                                    Triple((lp - if (expand) 0.09f else -0.09f).coerceIn(-0.2f, 1.2f), 0.45f, w * 0.015f),
                                )
                                val segs = 96
                                for ((wp, strength, band) in waves) {
                                    if (wp <= -0.10f || wp >= 1.10f) continue
                                    val baseX = wp * w
                                    val path = android.graphics.Path()
                                    for (i in 0..segs) {
                                        val fy = i.toFloat() / segs
                                        val py = fy * h
                                        val wave = (
                                            kotlin.math.sin(fy * kotlin.math.PI.toFloat() * 3.5f + p * 4.5f) * 0.55f +
                                                kotlin.math.sin(fy * kotlin.math.PI.toFloat() * 7.0f - p * 3.2f) * 0.30f +
                                                kotlin.math.cos(fy * kotlin.math.PI.toFloat() * 11.0f + p * 5.0f) * 0.15f
                                            ) * (band * 0.85f)
                                        val px = baseX + wave
                                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                                    }
                                    val pnt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                                        style = android.graphics.Paint.Style.STROKE
                                    }
                                    pnt.strokeWidth = band * 1.15f
                                    pnt.maskFilter = android.graphics.BlurMaskFilter((band * 0.65f).coerceAtLeast(1f), android.graphics.BlurMaskFilter.Blur.NORMAL)
                                    pnt.color = ((env * strength * 42f).toInt().coerceIn(0, 255) shl 24) or 0xF5F8FF
                                    nc.drawPath(path, pnt)
                                    pnt.strokeWidth = band * 0.46f
                                    pnt.maskFilter = android.graphics.BlurMaskFilter((band * 0.28f).coerceAtLeast(1f), android.graphics.BlurMaskFilter.Blur.NORMAL)
                                    pnt.color = ((env * strength * 62f).toInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
                                    nc.drawPath(path, pnt)
                                    pnt.maskFilter = null
                                    pnt.strokeWidth = band * 0.14f
                                    pnt.color = ((env * strength * 92f).toInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
                                    nc.drawPath(path, pnt)
                                }
                            }
                        }
                
                        // 3. Buffering / Error / Empty state overlay
                        val errorMsg = SpatialAppStore.playError ?: engine.errorMessage
                        if (errorMsg != null) {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color(0xCC121622))
                                    .padding(horizontal = 24.dp, vertical = 18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = errorMsg,
                                    style = PicoTheme.typography.bodyMedium,
                                    color = Color(0xFFFF9090),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(onClick = { SpatialAppStore.retryCurrentPlay() }, size = ButtonDefaults.Small) {
                                        Text("重试播放")
                                    }
                                    Button(onClick = { SpatialAppStore.playNextInQueue() }, size = ButtonDefaults.Small) {
                                        Text("下一条")
                                    }
                                }
                            }
                        } else if (SpatialAppStore.playLoading || (engine.isBuffering && !engine.hasFirstFrameRendered)) {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xAA0D111A))
                                    .padding(horizontal = 22.dp, vertical = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = "正在解析并缓冲视频流...",
                                    style = PicoTheme.typography.bodySmall,
                                    color = Color.White,
                                )
                            }
                        } else if (session == null && card == null) {
                            Text(
                                text = "在主发现窗选择视频即可在此巨幕播放",
                                style = PicoTheme.typography.titleMedium,
                                color = Color(0xFFAAB2C4),
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                        val captionPosition=engine.captions.positionIndex
                        val captionAlign=when(captionPosition) {
                            0 -> Alignment.TopCenter
                            1 -> Alignment.Center
                            else -> Alignment.BottomCenter
                        }
                        CaptionLine(Modifier.align(captionAlign).fillMaxWidth(.92f)
                            .padding(top=if(captionPosition==0) 36.dp else 0.dp,
                                bottom=if(captionPosition!=2) 0.dp else if(visible) 180.dp else 32.dp))
                        // Sleek frosted glass capsule floating inside the bottom of the video frame.
                        if (visible) {
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .widthIn(max = 1420.dp)
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 16.dp),
                            ) {
                                CinemaGlassTheme {
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(24.dp))
                                            .cinemaSurface()
                                    ) {
                                var options by remember { mutableStateOf(false) }
                                if (editingFormat) {
                                    SourceFormatOptions(probe,layout,autoImmersive,{
                                        autoImmersive=!autoImmersive
                                        prefs.edit().putBoolean("autoImmersive",autoImmersive).apply()
                                    }) {
                                        convert=false
                                        editingFormat=false
                                    }
                                } else if (editingDanmaku) {
                                    DanmakuOptions { editingDanmaku = false }
                                } else if (editingQuality) {
                                    Column(Modifier.padding(horizontal = 22.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text("超分", color = GlassInk)
                                            listOf("关闭" to 0, "CAS 锐化" to 1, "SGSR 超分" to 2, "Anime4K" to 3).forEach { (label, mode) ->
                                                SourceChoice(label, enhance == mode) {
                                                    enhance = mode
                                                    prefs.edit().putInt("enhance", mode).apply()
                                                }
                                            }
                                            SourceChoice("完成", true) { editingQuality = false }
                                        }
                                    }
                                } else PlayerTopBar(onCaptions={options=!options})
                                if(options && !editingDanmaku && !editingQuality) Box(Modifier.padding(horizontal=22.dp)) { CaptionOptions() }

                                if (!editingFormat && !editingDanmaku && !editingQuality) PlaybackControls(
                                    onDanmakuOptions = { options = false; editingDanmaku = true },
                                    qualityActive = enhance != 0 || interp,
                                    onQualityOptions = { options = false; editingQuality = true },
                                    isDraggingSeek = isDraggingSeek,
                                    dragSeekMs = dragSeekMs,
                                    onSeekDrag = { v ->
                                        isDraggingSeek = true
                                        dragSeekMs = v
                                    },
                                    onSeekCommit = {
                                        isDraggingSeek = false
                                        val target = dragSeekMs.toLong()
                                        engine.seekTo(target)
                                        SpatialAppStore.currentSession?.streamUrl?.let { MiniPlayerManager.syncPosition(it, target) }
                                    },
                                    stereo = stereo,
                                    strength = strength,
                                    route = route,
                                    sourceLayout = layout,
                                    canConvert3d = !layout.paired && !disallowConvert3d,
                                    onFormat = { options=false; editingFormat=true },
                                    onStereo = {
                                        if (disallowConvert3d) {
                                            convert = false
                                            SpatialAppStore.showToast("8K / VR180 视频不支持转 3D")
                                        } else {
                                            val next = !convert
                                            scanExpandTo3D = next
                                            scanProgress = 0f
                                            scanTrigger++
                                            convert = next
                                        }
                                    },
                                    onProjection = { cinema ->
                                        probe.entryHandled=true
                                        convert = false
                                        // Manual click on "氛围影院" must always enter Ambient Cinema with glow;
                                        // auto-VR entry is already handled separately on playback start.
                                        scope.launch {
                                            val opened = runCatching { ProjectionStage.enter(navigator,cinema) }
                                                .onFailure { android.util.Log.e("Projection","Open failed",it) }
                                            if (opened.getOrDefault(false).not()) {
                                                android.widget.Toast.makeText(context,"无法进入沉浸模式",android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    onToggleDrawer = {
                                        if (SpatialAppStore.drawerAttached) {
                                            SpatialAppStore.drawerAttached = false
                                        } else if (SpatialAppStore.isDrawerWindowOpen) {
                                            navigator.closeWindowContainer(
                                                SpatialAppStore.DRAWER_WINDOW_ID,
                                                SpatialAppStore.DRAWER_WINDOW_TAG,
                                            )
                                            SpatialAppStore.isDrawerWindowOpen = false
                                        } else {
                                            SpatialAppStore.selectedDrawerTab = if ((session?.episodes?.size ?: 0) > 1) {
                                                DrawerTab.EPISODES
                                            } else {
                                                DrawerTab.COMMENTS
                                            }
                                            SpatialAppStore.drawerAttached = true
                                        }
                                    },
                                )
                                    }
                                }
                            }
                        }
                    }
                }
        }
    }
}

@Composable
private fun SpatialVideoSurface(
    modifier: Modifier = Modifier,
    route: StereoRoute,
    strength: PicoStrengthControl,
    nativeSize: androidx.compose.ui.unit.IntSize?,
    mapColor: Boolean,
    colorSize: androidx.compose.ui.unit.IntSize?,
    enhance: Int,
    interp: Boolean,
    interpMode: Int,
    sourceLayout: StereoLayout,
    panelSize: androidx.compose.ui.unit.DpSize,
    onRendererChanged: (StereoRenderer?) -> Unit = {},
    onFailure: () -> Unit,
    onSurfaceReady: (android.view.Surface?) -> Unit,
    overlay: @Composable () -> Unit,
) {
    // The first layout pass can still reflect the previous video size.
    val hudSize = with(LocalDensity.current) {
        androidx.compose.ui.unit.IntSize(panelSize.width.roundToPx(), panelSize.height.roundToPx())
    }
    val currentOverlay by androidx.compose.runtime.rememberUpdatedState(overlay)
    val app = LocalContext.current.applicationContext
    com.pico.mydouyin.spatial.player.RifeNative.modelRootDir = app.noBackupFilesDir
    val engine = SpatialAppStore.playbackEngine
    val stereo = route != StereoRoute.FLAT
    val converter = LocalPhysicalLengthConverter.current

    // Match the native window plane so the OS resize handles track the mesh.
    BoxWithConstraints(modifier = modifier.alignDepth(DepthAlignment.DepthBack)) {
        val widthMeter = converter.dpToLength(maxWidth, LengthUnit.Meters)
        val heightMeter = converter.dpToLength(maxHeight, LengthUnit.Meters)

        val videoEntity = remember { Entity() }
        // Hold the previously-displayed VideoMaterial + SurfaceRenderTexture alive UNTIL the new
        // material's VERY FIRST decoded frame is ready -> atomic 1-VSync flip, ZERO black flash!
        val displayedHolder = remember {
            object {
                var material: VideoMaterial? = null
                var release: (() -> Unit)? = null
                fun clear() {
                    release?.invoke()
                    release = null
                    material = null
                }
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                displayedHolder.clear()
                videoEntity.destroy()
            }
        }
        var lastW by remember { mutableFloatStateOf(0f) }
        var lastH by remember { mutableFloatStateOf(0f) }
        var activeRenderer by remember { mutableStateOf<StereoRenderer?>(null) }
        LaunchedEffect(activeRenderer, enhance, interp, interpMode) {
            activeRenderer?.adjust(EyeCorrection(enhance = enhance, interp = interp, interpMode = interpMode))
        }

        DisposableEffect(route, nativeSize, sourceLayout, mapColor, colorSize) {
            val portrait = stereo && panelSize.height > panelSize.width
            val srt = runCatching {
                val w=colorSize?.width ?: nativeSize?.let { it.width*2 } ?: if (portrait) 2160 else if (stereo) 3840 else 1920
                val h=colorSize?.height ?: nativeSize?.height ?: if (portrait) 1920 else 1080
                SurfaceRenderTexture(w,h)
            }.onFailure { android.util.Log.w("Stereo","Texture allocation failed",it) }.getOrNull()
            if (srt == null) {
                if (stereo || mapColor) onFailure()
                return@DisposableEffect onDispose {}
            }
            val mesh = MeshResource.createVideoPanel(
                widthMeter.coerceAtLeast(0.1f),
                heightMeter.coerceAtLeast(0.1f),
                cornerRadius = 0.02f,
            )
            val videoMaterial = VideoMaterial(
                BlendingMode.OPAQUE,
                when {
                    stereo || sourceLayout.horizontal -> VideoDimensionMode.SIDE_BY_SIDE
                    sourceLayout.vertical -> VideoDimensionMode.TOP_AND_DOWN
                    else -> VideoDimensionMode.MONO
                },
                MaterialCullingMode.BACK,
            )
            // Let the transparent HUD pass the depth test over the video.
            videoMaterial.setDepthWrite(false)
            videoMaterial.toGlobal()

            var obsolete = false
            var released = false
            var native: NativeStereoOutput? = null
            var renderer: StereoRenderer? = null
            fun releaseThis() {
                if (released) return
                released = true
                runCatching { videoMaterial.unbindSurfaceRenderTexture() }
                when {
                    native != null -> native?.close { srt.close() }
                    renderer != null -> renderer?.close { srt.close() }
                    else -> srt.close()
                }
            }
            fun presentThis() {
                if (obsolete || released || displayedHolder.material === videoMaterial) return
                val comp = videoEntity.components[VideoComponent::class.java]
                if (comp == null) {
                    videoEntity.components.set(VideoComponent(mesh, videoMaterial))
                } else {
                    comp.setMesh(mesh)
                    comp.setMaterial(videoMaterial)
                }
                val oldRelease = displayedHolder.release
                displayedHolder.material = videoMaterial
                displayedHolder.release = ::releaseThis
                oldRelease?.invoke()
                android.util.Log.i("Stereo", "Atomic flip presented route=$route")
            }

            // If nothing is on screen yet, attach immediately so the video plane exists right away.
            if (displayedHolder.material == null) {
                videoEntity.components.set(VideoComponent(mesh, videoMaterial))
                displayedHolder.material = videoMaterial
                displayedHolder.release = ::releaseThis
            }

            val output = runCatching {
                srt.toGlobal()
                videoMaterial.bindSurfaceRenderTexture(srt)
                srt.acquireSurface()
            }.onFailure { android.util.Log.w("Stereo","Output unavailable",it) }.getOrNull()

            when {
                output == null || !output.isValid -> if (stereo || mapColor) onFailure() else onSurfaceReady(null)
                nativeSize != null -> {
                    native=NativeStereoOutput(
                        app,strength,{engine.videoColor},{engine.isPlaying},
                        ready={ if (!obsolete) onSurfaceReady(it) },
                        fallback={ if (!obsolete) onFailure() },
                        onFirstFrame={ presentThis() },
                    )
                    native!!.start(output,nativeSize.width,nativeSize.height,engine.stereoFrameRate())
                }
                stereo || mapColor -> renderer=StereoRenderer(
                    app.assets,output,
                    ready={ if (!obsolete) onSurfaceReady(it) },
                    fallback={ if (!obsolete) onFailure() },
                    packedMode=if(stereo) 0 else 5,
                    videoColor={engine.videoColor},
                    onPresented={ presentThis() },
                ).also {
                    it.adjust(EyeCorrection(enhance = enhance, interp = interp, interpMode = interpMode))
                    activeRenderer = it
                    onRendererChanged(it)
                    it.start()
                }
                else -> {
                    onSurfaceReady(output)
                    presentThis()
                }
            }

            lastW = widthMeter
            lastH = heightMeter

            onDispose {
                obsolete = true
                activeRenderer = null
                onRendererChanged(null)
                // Only release immediately if this material was NEVER presented; otherwise keep it
                // live on screen until the replacement's VERY FIRST frame flips in atomically!
                if (displayedHolder.material !== videoMaterial) {
                    releaseThis()
                }
            }
        }

        SpatialView(
            modifier = Modifier.fillMaxSize().depth(0.dp),
            initial = { content, panels ->
                content.addEntity(videoEntity)
                // Keep the hit plane slightly nearer than the video to resolve coincident hits.
                panels.entity("hud")?.let { panel ->
                    videoEntity.addChild(panel)
                    val pose = panel.components[com.pico.spatial.core.ecs.TransformComponent::class.java]
                        ?: com.pico.spatial.core.ecs.TransformComponent().also { panel.components.set(it) }
                    pose.position = com.pico.spatial.core.math.Vector3(0f, 0f, 0.003f)
                }
            },
            attachments = {
                AttachmentPanel("hud", hudSize,
                    com.pico.spatial.core.ecs.AttachmentPanelComponent.Alignment.CENTER) {
                    GlassTheme { currentOverlay() }
                }
            },
            update = { _, panels ->
                val changed = abs(widthMeter - lastW) > 1e-4f || abs(heightMeter - lastH) > 1e-4f
                if (changed && widthMeter > 0.05f && heightMeter > 0.05f) {
                    val hud = panels.entity("hud")?.components?.get(com.pico.spatial.core.ecs.TransformComponent::class.java)
                    hud?.scaleVector = com.pico.spatial.core.math.Vector3(
                        maxWidth.value / panelSize.width.value, maxHeight.value / panelSize.height.value, 1f
                    )
                    val newMesh = MeshResource.createVideoPanel(widthMeter, heightMeter, 0.02f)
                    videoEntity.components[VideoComponent::class.java]?.setMesh(newMesh)
                    lastW = widthMeter
                    lastH = heightMeter
                }
            },
        )
    }
}

@Composable
internal fun DanmakuOverlay(modifier: Modifier = Modifier) {
    val engine = SpatialAppStore.playbackEngine
    val danmaku = SpatialAppStore.danmakuEngine
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val settings = engine.danmakuSettings
        val font = with(density) {
            minOf((maxHeight * .04f).coerceIn(30.dp, 40.dp).toPx() * settings.fontPercent / 100f,
                maxHeight.toPx() * settings.area / 1.45f)
        }
        val width = with(density) { maxWidth.toPx() }
        val height = with(density) { maxHeight.toPx() }
        val rows = settings.rows(height, font)
        androidx.compose.runtime.SideEffect { danmaku.configure(rows, settings.seconds) }
        val items = danmaku.visibleItems
        if (items.isEmpty()) return@BoxWithConstraints
        val paint = remember(font) {
            android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                textSize = font
                isFakeBoldText = true
                strokeWidth = font * .095f
                strokeJoin = android.graphics.Paint.Join.ROUND
            }
        }
        val lines = remember(items, width, font) {
            items.map { item ->
                val text = android.text.TextUtils.ellipsize(item.text, paint, width * 1.4f,
                    android.text.TextUtils.TruncateAt.END).toString()
                Triple(item, text, paint.measureText(text))
            }
        }
        val clock = remember { androidx.compose.runtime.mutableLongStateOf(engine.danmakuClockMs()) }
        LaunchedEffect(engine) {
            while (true) androidx.compose.runtime.withFrameNanos { clock.longValue = engine.danmakuClockMs() }
        }
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val now = clock.longValue / 1000.0
            val canvas = drawContext.canvas.nativeCanvas
            canvas.save()
            canvas.clipRect(0f,0f,size.width,size.height * settings.area)
            for ((item,text,length) in lines) {
                val p = ((now - item.startSec) / settings.seconds).toFloat()
                if (p !in 0f..1f || item.lane >= rows) continue
                val x = size.width - (size.width + length) * p
                val y = size.height * (settings.area * (item.lane + .5f) / rows) - (paint.ascent()+paint.descent())/2
                paint.style = android.graphics.Paint.Style.STROKE
                paint.color = 0xD9000000.toInt()
                paint.alpha = settings.alpha(217)
                canvas.drawText(text,x,y,paint)
                paint.style = android.graphics.Paint.Style.FILL
                paint.color = item.colorArgb
                paint.alpha = settings.alpha(255)
                canvas.drawText(text,x,y,paint)
            }
            canvas.restore()
        }
    }
}

@Composable
private fun PlayerTopBar(
    onCaptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = SpatialAppStore.currentSession
    val card = SpatialAppStore.currentCard
    val actions = SpatialAppStore.currentActions

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = session?.title?.ifBlank { card?.title.orEmpty() } ?: card?.title.orEmpty(),
                style = PicoTheme.typography.titleLarge,
                color = GlassInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = buildList {
                (session?.source ?: card?.source)?.fallbackLabel?.let { add(it) }
                session?.author?.takeIf { it.isNotBlank() }?.let { add("@$it") }
                if (session?.isLive == true) add("LIVE")
                if ((session?.episodes?.size ?: 0) > 1) {
                    add("第 ${(session?.currentEpisodeIndex ?: 0) + 1}/${session?.episodes?.size} 集")
                }
            }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    style = PicoTheme.typography.bodySmall,
                    color = GlassSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SourceIconChoice(
                R.drawable.ic_ctrl_subtitles,
                "字幕 / 音轨",
                SpatialAppStore.playbackEngine.mediaTracks.embedded ||
                    SpatialAppStore.playbackEngine.smbCaptions.selected != null ||
                    SpatialAppStore.playbackEngine.captions.mode != com.pico.mydouyin.spatial.player.CaptionMode.OFF,
                onCaptions,
            )
            if (actions.canLike) {
                IconButton(
                    onClick = {
                        SpatialAppStore.toggleInteract(InteractAction.LIKE)
                    },
                    size = IconButtonDefaults.Small,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = if (actions.liked) Color(0xFFFFB8C5) else GlassButton,
                        contentColor = GlassInk,
                    ),
                ) {
                    Icon(tint = GlassInk, painter = painterResource(R.drawable.ic_heart), contentDescription = "点赞")
                }
            }
            if (actions.canCollect) {
                IconButton(
                    onClick = {
                        SpatialAppStore.toggleInteract(InteractAction.COLLECT)
                    },
                    size = IconButtonDefaults.Small,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = if (actions.collected) Color(0xFFFFD789) else GlassButton,
                        contentColor = GlassInk,
                    ),
                ) {
                    Icon(tint = GlassInk, painter = painterResource(R.drawable.ic_star), contentDescription = "收藏")
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PlaybackControls(
    modifier: Modifier = Modifier,
    isDraggingSeek: Boolean,
    dragSeekMs: Float,
    onSeekDrag: (Float) -> Unit,
    onSeekCommit: () -> Unit,
    stereo: Boolean,
    route: StereoRoute,
    strength: PicoStrengthControl,
    sourceLayout: StereoLayout,
    canConvert3d: Boolean = !sourceLayout.paired,
    onFormat: () -> Unit,
    onStereo: () -> Unit,
    onProjection: (Boolean) -> Unit,
    onDanmakuOptions: () -> Unit,
    qualityActive: Boolean,
    onQualityOptions: () -> Unit,
    onToggleDrawer: () -> Unit,
) {
    val engine = SpatialAppStore.playbackEngine
    val session = SpatialAppStore.currentSession
    val duration = engine.durationMs.coerceAtLeast(1L)
    val displayPos = if (isDraggingSeek) dragSeekMs.toLong() else engine.positionMs.coerceIn(0L, duration)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (route == StereoRoute.PICO) {
            androidx.compose.foundation.layout.FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("立体强度", modifier = Modifier.align(Alignment.CenterVertically), color = GlassInk)
                PicoStrength.entries.forEach { option ->
                    SourceChoice(option.label, strength.selected == option) { strength.select(option) }
                }
            }
        }
        if (session?.isLive != true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatDurationMs(displayPos),
                    style = PicoTheme.typography.labelSmall,
                    color = GlassInk,
                )
                Box(modifier = Modifier.weight(1f)) {
                    FullWidthSeekBar(
                        value = displayPos.toFloat(),
                        valueRange = 0f..duration.toFloat(),
                        onValueChange = onSeekDrag,
                        onValueChangeFinished = onSeekCommit,
                    )
                }
                Text(
                    text = formatDurationMs(duration),
                    style = PicoTheme.typography.labelSmall,
                    color = GlassSecondary,
                )
            }
        }

        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        SpatialAppStore.playPrevInQueue()
                    },
                    size = IconButtonDefaults.Small,
                ) {
                    Icon(tint = GlassInk, painter = painterResource(R.drawable.ic_prev), contentDescription = "上一条")
                }
                IconButton(
                    onClick = {
                        android.util.Log.i("PlayerHUD", "Play/pause clicked")
                        engine.togglePlayPause()
                    },
                    size = IconButtonDefaults.Regular,
                ) {
                    Icon(
                        tint = GlassInk,
                        painter = painterResource(if (engine.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = if (engine.isPlaying) "暂停" else "播放",
                    )
                }
                IconButton(
                    onClick = {
                        SpatialAppStore.playNextInQueue()
                    },
                    size = IconButtonDefaults.Small,
                ) {
                    Icon(tint = GlassInk, painter = painterResource(R.drawable.ic_next), contentDescription = "下一条")
                }
                Spacer(modifier = Modifier.width(4.dp))
                IconButton(
                    onClick = {
                        engine.toggleMute()
                    },
                    size = IconButtonDefaults.Small,
                ) {
                    Icon(
                        tint = GlassInk,
                        painter = painterResource(if (engine.isMuted) R.drawable.ic_mute else R.drawable.ic_volume),
                        contentDescription = "静音",
                    )
                }
            }

            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SourceChoice("${engine.playbackSpeed}x") { engine.cycleSpeed() }

                if (session?.danmaku?.supported == true) {
                    Spacer(Modifier.width(1.dp).height(24.dp).align(Alignment.CenterVertically).background(GlassInk.copy(alpha = 0.18f)))
                    SourceIconChoice(R.drawable.ic_ctrl_danmaku, if (engine.danmakuEnabled) "关闭弹幕" else "开启弹幕", engine.danmakuEnabled) {
                        engine.toggleDanmaku()
                    }
                    SourceIconChoice(R.drawable.ic_ctrl_settings, "弹幕设置") {
                        onDanmakuOptions()
                    }
                }

                Spacer(Modifier.width(1.dp).height(24.dp).align(Alignment.CenterVertically).background(GlassInk.copy(alpha = 0.18f)))
                SourceIconChoice(R.drawable.ic_ctrl_quality, "画质", qualityActive, onQualityOptions)

                val popNav = LocalSpatialNavigator.current
                val popCount = MiniPlayerManager.activeCount()
                SourceIconChoice(R.drawable.ic_ctrl_pip, if (popCount > 0) "多开小窗($popCount)" else "多开小窗", popCount > 0) {
                    MiniPlayerManager.popOutCurrent(popNav)
                }

                SourceIconChoice(R.drawable.ic_ctrl_format, if (sourceLayout.paired) sourceLayout.label else "片源格式", sourceLayout.paired, onFormat)
                if (canConvert3d) {
                    SourceChoice(
                        when (route) {
                            StereoRoute.PICO -> "PICO 3D"
                            StereoRoute.AI -> "AI 3D"
                            StereoRoute.FLAT -> "3D"
                        },
                        stereo,
                        onStereo,
                    )
                }

                Spacer(Modifier.width(1.dp).height(24.dp).align(Alignment.CenterVertically).background(GlassInk.copy(alpha = 0.18f)))
                SourceIconChoice(
                    R.drawable.ic_comments,
                    if (SpatialAppStore.drawerAttached || SpatialAppStore.isDrawerWindowOpen) "收起副窗" else "评论/选集",
                    SpatialAppStore.drawerAttached || SpatialAppStore.isDrawerWindowOpen,
                    onToggleDrawer,
                )

                SourceIconChoice(
                    R.drawable.ic_ctrl_fullscreen,
                    "沉浸全屏",
                    false,
                ) {
                    onProjection(true)
                }
            }
        }
    }
}

internal fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}












@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SourceFormatOptions(probe:StereoProbe,layout:StereoLayout,auto:Boolean,toggleAuto:()->Unit,close:()->Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("片源格式 · "+layout.label+" · "+SpatialAppStore.playbackEngine.videoColor.label+(probe.projection?.let { " · "+it.projection.label } ?: ""),color=GlassInk)
        SourceChoice(if(auto) "识别 VR 后自动沉浸 · 开" else "识别 VR 后自动沉浸 · 关",auto,toggleAuto)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),
            verticalArrangement=Arrangement.spacedBy(6.dp)) {
            StereoLayout.entries.forEach { format ->
                SourceChoice(format.label,probe.override==format) {
                    probe.override=format
                    if(format==StereoLayout.MONO) probe.entryHandled=true
                    close()
                }
            }
            SourceChoice("完成") { close() }
        }
    }
}







