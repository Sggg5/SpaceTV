package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import com.pico.spatial.ui.foundation.content.AttachmentPanelStyle
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.Alignment
import com.pico.spatial.ui.design.Slider
import com.pico.spatial.ui.design.SliderDefaults
import androidx.compose.foundation.layout.*

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.mydouyin.spatial.state.SpatialAppStore as Store
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.anchor.AnchorTarget
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.*
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.platform.containers.*
import com.pico.spatial.ui.design.Text
import kotlinx.coroutines.*
import kotlin.math.*
import androidx.compose.ui.platform.LocalDensity
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.LengthUnit

internal object ProjectionStage {
    const val id="vr-projection"
    val recent=android.util.LruCache<String,ViewSpec>(24)
    var active by mutableStateOf(false)
    var currentPanels:CinemaPanels?=null
    var requestExit:(()->Unit)?=null
    var cinemaEntry=false
    var automaticEntry=false
    suspend fun enter(nav:SpatialNavigator,cinema:Boolean=false,automatic:Boolean=false):Boolean {
        if(active) return true
        automaticEntry=automatic
        cinemaEntry=cinema
        active=true
        var ok=false
        try {
            val result=nav.openStage(id,style=if(cinema) StageStyle.Mixed else StageStyle.Full)
            android.util.Log.i("Projection","Stage result $result")
            ok=result is OpenStageResult.Allowed
            return ok
        } finally { if(!ok) active=false }
    }
}

private class DisplayedOutput {
    var material:VideoMaterial?=null
    var release:(()->Unit)?=null
    fun clear() {
        release?.invoke()
        release=null
        material=null
    }
}

@Composable
internal fun ProjectionScreen() {
    val engine=Store.playbackEngine
    val nav=LocalSpatialNavigator.current
    val scope=rememberCoroutineScope()
    val assets=LocalContext.current.assets
    val session=Store.currentSession
    var cinemaEntry by remember { mutableStateOf(ProjectionStage.cinemaEntry) }
    val key=session?.let { cinemaEntry.toString()+it.source.id+"|"+it.id+"|"+it.title }
    val source=engine.sourceProbe
    val layout=source.layout(engine.videoWidth,engine.videoHeight)
    val recognized=source.immersiveSpec(engine.videoWidth,engine.videoHeight)
    val detected=when {
        !cinemaEntry && recognized!=null -> recognized.packing
        layout.horizontal -> Packing.SBS
        layout.vertical -> Packing.TB
        source.override==StereoLayout.MONO -> Packing.MONO
        else -> null
    }
    val firstSource=remember { source }
    val initial=when {
        cinemaEntry -> ViewSpec(Projection.CINEMA,Packing.MONO)
        recognized!=null -> recognized
        ProjectionStage.automaticEntry && source!==firstSource -> ViewSpec(Projection.FLAT,detected ?: Packing.MONO)
        else -> projectionHint(session?.title.orEmpty())
    }
    var view by remember(key,source) {
        val cached=key?.let { ProjectionStage.recent.get(it) }
        mutableStateOf(cached?.takeIf { (it.projection==Projection.CINEMA)==cinemaEntry &&
            (!ProjectionStage.automaticEntry || it.projection==initial.projection) } ?: initial)
    }
    var manualProjection by remember(source) { mutableStateOf(false) }
    val autoEnabled=LocalContext.current.getSharedPreferences("projection",android.content.Context.MODE_PRIVATE)
        .getBoolean("autoImmersive",true)
    LaunchedEffect(source,recognized) {
        source.entryHandled=true
        if(!manualProjection && recognized!=null && (source!==firstSource && autoEnabled || !cinemaEntry)) {
            cinemaEntry=false
            view=view.copy(projection=recognized.projection,packing=recognized.packing,fov=recognized.fov)
        }
    }
    var manualPacking by remember(key,source) { mutableStateOf(false) }
    LaunchedEffect(key,source,detected) {
        if(!manualPacking && detected!=null) view=view.copy(packing=detected)
    }
    LaunchedEffect(key,view) { if(key!=null) ProjectionStage.recent.put(key,view.copy(yaw=0)) }
    val root=remember { AnchorEntity(AnchorTarget.createCameraTarget()).apply {
        components[AnchorComponent::class.java]?.trackingMode=AnchorComponent.TrackingMode.ONCE
    } }

    val level=remember { Entity() }
    val rig=remember { Entity() }
    val video=remember { Entity() }
    val prefs=LocalContext.current.getSharedPreferences("projection",android.content.Context.MODE_PRIVATE)
    var backdropMode by remember {
        val saved=if(prefs.contains("cinemaBackdropMode")) prefs.getInt("cinemaBackdropMode",0)
        else if(prefs.getBoolean("cinemaDarkBackdrop",false)) 1 else 0
        mutableIntStateOf(saved.coerceIn(0,2))
    }
    var starryLoaded by remember { mutableStateOf(false) }
    var starryTexture by remember { mutableStateOf<TextureResource?>(null) }
    val blackoutEntity=remember { Entity() }
    val blackoutMaterial=remember {
        UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setCullingMode(MaterialCullingMode.NONE)
            setDepthTest(true)
            setDepthWrite(true)
            setApplyToneMapping(false)
            setBaseColor(Color4(0f,0f,0f,1f))
            toGlobal()
        }
    }
    val starryEntity=remember { Entity() }
    val starryMaterial=remember {
        UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setCullingMode(MaterialCullingMode.NONE)
            setDepthTest(true)
            setDepthWrite(true)
            setApplyToneMapping(false)
            setBaseColor(Color4(0.86f,0.90f,1f,1f))
            toGlobal()
        }
    }
    val starsEntity=remember { Entity() }
    val starsMaterial=remember {
        UnlitMaterial.create(BlendingMode.OPAQUE).apply {
            setCullingMode(MaterialCullingMode.NONE)
            setDepthTest(true)
            setDepthWrite(false)
            setApplyToneMapping(false)
            setBaseColor(Color4(1f,1f,1f,1f))
            toGlobal()
        }
    }
    LaunchedEffect(key,source,view.projection) {
        val savedEnhance=prefs.getInt("enhance",1).let { if(it==4) 0 else it.coerceIn(0,3) }
        val savedInterpMode=0
        val savedGlow=if(view.projection==Projection.CINEMA) prefs.getFloat("glow",.85f) else view.eyes.glow
        val savedGlowStyle=prefs.getInt("glowStyle",0).coerceIn(0,4)
        val savedAiDepth=prefs.getFloat("aiDepth",1.0f).coerceIn(.25f,2.5f)
        val savedFitOutlines=prefs.getBoolean("fitOutlines",true)
        val savedAutoCrop=prefs.getBoolean("autoCrop",false)
        val savedCurveDeg=prefs.getInt("cinemaCurveDeg",80).coerceIn(0,160)
        val savedEdgeFeather=prefs.getFloat("edgeFeather",.095f).coerceIn(0f,.22f)
        val savedPacking=if(view.projection==Projection.CINEMA) runCatching { Packing.valueOf(prefs.getString("cinemaPacking","").orEmpty()) }.getOrNull() else null
        view=view.copy(
            packing=if(!manualPacking && savedPacking!=null) savedPacking else view.packing,
            curveDeg=savedCurveDeg,
            eyes=view.eyes.copy(glow=savedGlow,glowStyle=savedGlowStyle,edgeFeather=savedEdgeFeather,enhance=savedEnhance,interp=savedInterpMode!=0,interpMode=savedInterpMode,aiDepth=savedAiDepth,fitOutlines=savedFitOutlines,autoCrop=savedAutoCrop)
        )
    }
    var placement by remember {
        mutableStateOf(CinemaPlacement(prefs.getInt("cinemaDistanceDm",75),prefs.getInt("cinemaSize",100)).bounded())
    }
    fun place(value:CinemaPlacement) {
        placement=value.bounded()
    }
    DisposableEffect(Unit) {
        onDispose { prefs.edit().putInt("cinemaDistanceDm",placement.decimeters).putInt("cinemaSize",placement.zoom).apply() }
    }
    LaunchedEffect(placement.zoom,placement.decimeters) {
        delay(350)
        prefs.edit().putInt("cinemaDistanceDm",placement.decimeters).putInt("cinemaSize",placement.zoom).apply()
    }
    val displayed=remember { DisplayedOutput() }
    var lastValidW by remember { mutableIntStateOf(engine.videoWidth.takeIf { it>=320 } ?: 1920) }
    var lastValidH by remember { mutableIntStateOf(engine.videoHeight.takeIf { it>=240 } ?: 1080) }
    LaunchedEffect(engine.videoWidth,engine.videoHeight) {
        val nw=engine.videoWidth
        val nh=engine.videoHeight
        if(nw>=320 && nh>=240 && (nw!=lastValidW || nh!=lastValidH)) {
            // Debounce HLS adaptive resolution changes so we don't thrash the PICO 3D converter
            // and MediaCodec surface multiple times per second during video load.
            delay(450L)
            lastValidW=nw
            lastValidH=nh
        }
    }
    // Keep the previous valid resolution while the next video is buffering (videoWidth/Height
    // temporarily reset to 0) so switching videos never churns through a bogus 3840x2308 surface.
    val width=lastValidW
    val height=lastValidH
    val aspect=(width.toFloat()/height*if(layout.half && detected==view.packing && view.projection!=Projection.FISH) 1f else when(view.packing) {
        Packing.SBS -> .5f
        Packing.TB -> 2f
        Packing.MONO -> 1f
    }).coerceIn(.25f,4f)
    val frame=if(view.projection==Projection.CINEMA) CinemaFrame.fit(
        if(view.packing==Packing.SBS) width/2 else width,
        if(view.packing==Packing.TB) height/2 else height,aspect) else null
    val app=LocalContext.current.applicationContext
    com.pico.mydouyin.spatial.player.RifeNative.modelRootDir=app.noBackupFilesDir
    com.pico.mydouyin.spatial.player.RvmMatting.appContext=app
    val strength=remember {
        PicoStrengthControl(prefs.getInt("picoDepth",PicoStrength.MODERATE.level)) { level ->
            prefs.edit().putInt("picoDepth",level).apply()
        }
    }
    val sides=remember { CinemaPanels().apply { conversion=prefs.getBoolean("convert3d",false) } }
    // Keep the user's 2D-to-3D conversion toggle persistent across videos and sessions.
    val convert=sides.conversion
    val disallowConvert3d=maxOf(width,height)>=5120 || view.projection in setOf(Projection.HALF,Projection.FULL,Projection.FISH)
    var nativeFailed by remember(source,convert) { mutableStateOf(false) }
    val route=stereoRoute(frame!=null && convert && !disallowConvert3d && view.packing==Packing.MONO && view.eyes.alphaMode==0,nativeFailed,width,height)
    val cinemaEyes=if(frame!=null && (route!=StereoRoute.FLAT || view.packing!=Packing.MONO)) 2 else 1
    val displayMode=if(cinemaEyes==2) Packing.SBS.mode else view.packing.mode
    var colorUnavailable by remember(source) { mutableStateOf(false) }
    val mapColor=engine.videoColor.shader!=0 && !colorUnavailable
    val isUltraHighRes=frame==null && maxOf(width,height)>=5120
    val applyEnhance=view.eyes.enhance!=0 && !isUltraHighRes
    val applyMapColor=mapColor && !isUltraHighRes
    val needsShader=view.eyes.horizontal!=0 || view.eyes.vertical!=0 || view.eyes.sharp || view.eyes.flat || view.eyes.swap || applyEnhance || view.eyes.interp || view.eyes.interpMode!=0 || view.eyes.alphaMode!=0
    val packedMode=if(route!=StereoRoute.FLAT) 9 else if(frame!=null) when(view.packing) { Packing.MONO->8; Packing.SBS->9; Packing.TB->10 } else if(!needsShader) (if(applyMapColor) 11 else 0) else when(view.packing) {
        Packing.SBS -> 3
        Packing.TB -> 4
        Packing.MONO -> 5
    }
    var adjuster by remember { mutableStateOf<StereoRenderer?>(null) }
    LaunchedEffect(adjuster,view.eyes) { adjuster?.adjust(view.eyes) }
    var centered by remember { mutableIntStateOf(0) }

    val sideSize=IntSize(960,1580)
    val sideWidth=with(LocalDensity.current) { sideSize.width.toDp() }
    val nativeWidth=LocalPhysicalLengthConverter.current.dpToLength(sideWidth,LengthUnit.Meters).coerceAtLeast(.01f)
    val danmakuSupported=Store.currentSession?.danmaku?.supported==true
    val danmakuNativeWidth=LocalPhysicalLengthConverter.current.dpToLength(with(LocalDensity.current) { 1920.toDp() },LengthUnit.Meters).coerceAtLeast(.01f)
    val entities=remember { mutableStateMapOf<Int,Entity>() }
    for(side in listOf(-1,1)) {
        val panel=entities[side] ?: continue
        val enabled=frame!=null && (if(side<0) sides.home else sides.details)
        val wing=frame?.let {
            cinemaWing(it.x,it.y,placement.zoom,0,side,sideSize.width.toFloat()/sideSize.height,placement.distance)
        }
        LaunchedEffect(panel,enabled,wing,nativeWidth) {
            if(enabled && wing!=null) {
                val angle=wing.angle
                val scale=wing.width/nativeWidth
                val pose=panel.components[TransformComponent::class.java] ?: TransformComponent().also { panel.components.set(it) }
                pose.position=Vector3(wing.x,0f,wing.z)
                pose.quaternion=Quat(0f,-sin(angle/2),0f,cos(angle/2))
                pose.scaleVector=Vector3(scale,scale,1f)
            }
            panel.enabled=enabled
        }
    }
    var initialized by remember { mutableStateOf(false) }
    var controlPanel by remember { mutableStateOf<Entity?>(null) }
    var controlPose by remember { mutableStateOf<TransformComponent?>(null) }
    var captionPose by remember { mutableStateOf<TransformComponent?>(null) }
    var captionPanel by remember { mutableStateOf<Entity?>(null) }
    var danmakuPose by remember { mutableStateOf<TransformComponent?>(null) }
    var danmakuPanel by remember { mutableStateOf<Entity?>(null) }
    var hintPanel by remember { mutableStateOf<Entity?>(null) }
    val captionOverlay=remember { CaptionOverlay() }
    val danmakuOverlay=remember { DanmakuStageOverlay() }
    val scanSweep=remember { ScanSweepOverlay() }
    val stageDrawOrder=remember { runCatching { com.pico.spatial.core.ecs.DrawOrderGroup.create() }.getOrNull() }
    var scanTrigger by remember { mutableIntStateOf(0) }
    var scanExpandTo3D by remember { mutableStateOf(true) }
    // Flat-like screens burn subtitles into the picture; VR180/360/fisheye keep the spatial caption panel.
    fun burnsCaptions(p:Projection)=p!=Projection.HALF && p!=Projection.FULL && p!=Projection.FISH
    val burnCaptions=burnsCaptions(view.projection)
    val captionSnap by remember {
        derivedStateOf {
            val eng=Store.playbackEngine
            val tracks=eng.mediaTracks
            val caps=eng.captions
            val bitmaps=if(tracks.embedded) tracks.cues.mapNotNull { it.bitmap } else emptyList()
            val text=when {
                bitmaps.isNotEmpty() -> ""
                tracks.embedded -> tracks.cues.mapNotNull { it.text?.toString() }.distinct().joinToString("\n")
                caps.mode==com.pico.mydouyin.spatial.player.CaptionMode.OFF -> eng.smbCaptions.line
                else -> listOf(caps.line,caps.status).filter { it.isNotEmpty() }.joinToString("\n")
            }
            CaptionSnapshot(text,bitmaps,caps.sizeIndex,caps.backgroundIndex,caps.positionIndex)
        }
    }
    var hudVisible by remember { mutableStateOf(true) }
    var sliderDragging by remember { mutableStateOf(false) }
    var leftSideActive by remember { mutableStateOf(false) }
    var rightSideActive by remember { mutableStateOf(false) }
    val handEyeContext = LocalContext.current
    val handEye = remember(handEyeContext) { HandEyeState(handEyeContext) }
    fun entityPose(entity:Entity)=entity.components[TransformComponent::class.java]
        ?: TransformComponent().also { entity.components.set(it) }
    HandEyeController(
        state = handEye,
        hudVisible = hudVisible,
        cinema = frame != null,
        dragLocked = sliderDragging || leftSideActive || rightSideActive,
        onShowHud = { hudVisible = it },
        placement = placement,
        onLivePlacement = { yawF, pitchF, rollF, zoomF, distF, swayF ->
            if (initialized && frame != null) {
                val q = cinemaQuaternion(yawF, pitchF, rollF)
                entityPose(rig).quaternion = Quat(q[0], q[1], q[2], q[3])
                entityPose(video).apply {
                    scaleVector = Vector3(zoomF / 100f, zoomF / 100f, 1f)
                    position = Vector3(swayF, 0f, cinemaDistance - distF)
                }
            }
        },
        onPlace = ::place,
    )
    ControllerStickSeek(
        handEye = handEye,
        dragLocked = sliderDragging || leftSideActive || rightSideActive,
        isDome = view.projection == Projection.HALF || view.projection == Projection.FULL || view.projection == Projection.FISH,
    )
    LaunchedEffect(frame != null, sides.home, sides.details) {
        if (frame == null || !sides.home) leftSideActive = false
        if (frame == null || !sides.details) rightSideActive = false
    }
    var immersivePose by remember(view.projection) { mutableStateOf(ImmersivePose()) }
    fun applyStageTransform(p:CinemaPlacement,ip:ImmersivePose) {
        if(!initialized) return
        val cinema=frame!=null
        val distance=if(cinema) p.distance else cinemaDistance
        val q=if(cinema) p.rotation() else ip.rotation()
        entityPose(rig).quaternion=Quat(q[0],q[1],q[2],q[3])
        if(cinema) {
            val size=p.zoom/100f
            entityPose(video).apply {
                scaleVector=Vector3(size,size,1f)
                position=Vector3(p.sway,0f,cinemaDistance-distance)
            }
        } else {
            val flatLike=view.projection==Projection.FLAT || view.projection==Projection.CURVED
            val scale=if(flatLike) ip.zoom else 1f
            val zoomPush=if(flatLike) 0f else (ip.zoom-1f)*8f
            entityPose(video).apply {
                scaleVector=Vector3(scale,scale,scale)
                position=Vector3(-ip.swayX,0f,ip.moveZ+zoomPush)
            }
        }
        val halfHeight=if(frame!=null) p.halfAngleTangent*frame.y else .33f
        val depth=if(cinema) distance*.75f else 1.6f
        val barY=if(cinema) (halfHeight+.045f).coerceIn(.22f,.38f) else .25f
        controlPose?.apply {
            position=Vector3(0f,-depth*barY,-depth)
            val scale=2.4f*depth/1.6f
            scaleVector=Vector3(scale,scale,1f)
        }
        val inset=(halfHeight*.80f).coerceAtMost(.44f)
        val y=when(engine.captions.positionIndex) {
            0 -> if(cinema) inset else .36f/1.58f
            1 -> 0f
            else -> if(cinema) -(if(hudVisible) minOf(inset,barY-.075f) else inset)
                else (if(hudVisible) -.13f else -.43f)/1.58f
        }
        captionPose?.apply {
            val d=if(cinema) distance*.985f else 6.5f
            position=Vector3(0f,d*y,-d)
            val scale=if(cinema) 2.3f*d/1.58f else 2.3f*3.6f/1.58f
            scaleVector=Vector3(scale,scale,1f)
        }
        danmakuPose?.apply {
            if(frame!=null) {
                val d=distance*.955f
                val screenHalfW=p.halfAngleTangent*frame.x*distance
                val screenW=screenHalfW*2f*(d/distance)
                val s=screenW/danmakuNativeWidth
                position=Vector3(p.sway,0f,-d)
                scaleVector=Vector3(s,s,1f)
            }
        }
    }
    LaunchedEffect(handEye.gestureHintSeq) {
        if (handEye.gestureHintSeq > 0 && handEye.gestureHint.isNotEmpty()) {
            delay(1150L)
            handEye.gestureHint = ""
            handEye.gestureProgress = null
        }
    }
    LaunchedEffect(hintPanel, handEye.gestureHint) {
        hintPanel?.enabled = handEye.gestureHint.isNotEmpty()
    }
    LaunchedEffect(controlPanel,hudVisible) { controlPanel?.enabled=hudVisible }
    if(frame!=null) CinemaShortcut(placement,::place,{ yawF,pitchF,rollF,zoomF,distF,swayF ->
        if(!initialized) return@CinemaShortcut
        val q=cinemaQuaternion(yawF,pitchF,rollF)
        entityPose(rig).quaternion=Quat(q[0],q[1],q[2],q[3])
        entityPose(video).apply {
            scaleVector=Vector3(zoomF,zoomF,1f)
            position=Vector3(swayF,0f,cinemaDistance-distF)
        }
    },{ centered++ },{ step ->
        val next=(view.eyes.horizontal+step).coerceIn(-40,40)
        if(next!=view.eyes.horizontal) {
            view=view.copy(eyes=view.eyes.copy(horizontal=next))
            Store.showToast("瞳距偏移 $next")
        }
    },dragLocked=sliderDragging || leftSideActive || rightSideActive)
    else ImmersiveShortcut(immersivePose,view.projection==Projection.FULL,{ immersivePose=it },{ applyStageTransform(placement,it) },{ centered++ },{ step ->
        val next=(view.eyes.horizontal+step).coerceIn(-40,40)
        if(next!=view.eyes.horizontal) {
            view=view.copy(eyes=view.eyes.copy(horizontal=next))
            Store.showToast("瞳距偏移 $next")
        }
    },dragLocked=sliderDragging || leftSideActive || rightSideActive)
    if(!hudVisible) DisposableEffect(Unit) {
        val provider=runCatching { ControllerTrackingProvider() }.getOrNull()
        val armed=java.util.concurrent.atomic.AtomicBoolean(false)
        val listener=ControllerTrackingProvider.ControllerActionListener { a ->
            val down=a.left.triggerPressed || a.right.triggerPressed || a.right.aButtonPressed || a.left.xButtonPressed
            if(!down) armed.set(true)
            else if(armed.compareAndSet(true,false)) scope.launch { hudVisible=true }
        }
        runCatching { provider?.addControllerActionListener(listener);provider?.start() }
        onDispose { runCatching { provider?.removeControllerActionListener(listener);provider?.stop() } }
    }
    LaunchedEffect(initialized,frame,placement,immersivePose,engine.captions.positionIndex,hudVisible) {
        applyStageTransform(placement,immersivePose)
    }
    LaunchedEffect(captionPanel,burnCaptions) {
        captionPanel?.enabled=!burnCaptions
        if(!burnCaptions) captionOverlay.hide()
    }
    LaunchedEffect(blackoutEntity,starryEntity,starsEntity,frame!=null,backdropMode,starryLoaded) {
        blackoutEntity.enabled=frame!=null && backdropMode==1
        starryEntity.enabled=frame!=null && backdropMode==2 && starryLoaded
        starsEntity.enabled=frame!=null && backdropMode==2
    }
    LaunchedEffect(danmakuPanel,frame!=null,engine.danmakuEnabled,danmakuSupported) {
        // Keep the flat AttachmentPanel disabled: PICO renders an opaque black backing quad on it,
        // which cuts right through the middle of the curved cinema screen.
        danmakuPanel?.enabled=false
    }
    LaunchedEffect(backdropMode) {
        if(backdropMode!=2 || starryLoaded) return@LaunchedEffect
        val bmp=withContext(Dispatchers.IO) {
            runCatching {
                assets.open("env/starry_night_8k.jpg").use { stream ->
                    android.graphics.BitmapFactory.decodeStream(
                        stream,
                        null,
                        android.graphics.BitmapFactory.Options().apply {
                            inPreferredConfig=android.graphics.Bitmap.Config.ARGB_8888
                        },
                    )
                }
            }.getOrElse { err ->
                android.util.Log.w("Projection","8K starry decode failed, falling back to 4K",err)
                runCatching {
                    assets.open("env/starry_night_8k.jpg").use { stream ->
                        android.graphics.BitmapFactory.decodeStream(
                            stream,
                            null,
                            android.graphics.BitmapFactory.Options().apply {
                                inSampleSize=2
                                inPreferredConfig=android.graphics.Bitmap.Config.ARGB_8888
                            },
                        )
                    }
                }.getOrNull()
            }
        } ?: return@LaunchedEffect
        runCatching {
            val tex=TextureResource.create(bmp)
            tex.toGlobal()
            starryMaterial.setBaseColorTexture(tex)
            starryTexture?.let { old -> runCatching { old.close() } }
            starryTexture=tex
            starryLoaded=true
            android.util.Log.i("Projection","Loaded starry sky ${bmp.width}x${bmp.height}")
        }.onFailure {
            android.util.Log.w("Projection","Starry texture upload failed",it)
        }
        runCatching { bmp.recycle() }
    }
    // Windows minimized while the stage is open. They can only be restored while a stage is still
    // alive (restoreWindowContainer throws "There is no stage open" once the stage is closed), so
    // exit() must put them back BEFORE closeStage() runs - otherwise the player window stays hidden
    // and the video keeps playing in the background with nothing on screen.
    val hidden=remember { mutableListOf<Pair<String,String?>>() }
    val exiting=remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    fun restoreHiddenWindows() {
        if(hidden.isEmpty()) return
        val items=hidden.toList()
        hidden.clear()
        items.forEach { (id,tag) ->
            val ok=runCatching { nav.restoreWindowContainer(id,tag) }.getOrDefault(false)
            android.util.Log.i("Projection","Restore window $id/$tag -> $ok")
        }
    }
    // Exiting the immersive stage returns to the 2D player window (mini/window mode) with playback
    // continuing seamlessly instead of stopping and closing the player.
    // Minimized windows can only be restored while the stage is still alive (the SDK throws
    // "There is no stage open" after closeStage()), so everything happens before closeStage() runs.
    val exit:()->Unit={
        if(exiting.compareAndSet(false,true)) {
            engine.sourceProbe.entryHandled=true
            val items=hidden.toList()
            hidden.clear()
            // Detach the immersive stage surface so PlayerWindowScreen reclaims the video cleanly.
            engine.attachProjection(null)
            Store.launchApp {
                val discoveryOk=runCatching { nav.restoreWindowContainer(Store.DISCOVERY_WINDOW_ID,null) }.getOrDefault(false)
                android.util.Log.i("Projection","Restore window ${Store.DISCOVERY_WINDOW_ID}/null -> $discoveryOk")
                var playerRestored=false
                items.forEach { (id,tag) ->
                    if(id==Store.DISCOVERY_WINDOW_ID) return@forEach
                    val restored=runCatching { nav.restoreWindowContainer(id,tag) }.getOrDefault(false)
                    if(id==Store.PLAYER_WINDOW_ID) playerRestored=restored
                    android.util.Log.i("Projection","Restore window $id/$tag -> $restored")
                }
                if(!playerRestored) {
                    runCatching { nav.openWindowContainer(Store.PLAYER_WINDOW_ID,Store.PLAYER_WINDOW_TAG) }
                }
                MiniPlayerManager.resumeAfterImmersive()
                delay(60L)
                nav.closeStage()
                exiting.set(false)
                android.util.Log.i("Projection","Stage closed -> returned to player window")
            }
        }
    }
    val stageLifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(stageLifecycle) {
        val observer=androidx.lifecycle.LifecycleEventObserver { _, event ->
            // Leaving the app entirely while the stage is up must not keep audio running.
            if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP && !exiting.get()) engine.pause()
        }
        stageLifecycle.lifecycle.addObserver(observer)
        onDispose { stageLifecycle.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(Unit) {
        ProjectionStage.currentPanels=sides
        ProjectionStage.requestExit=exit
        ProjectionStage.active=true
        val bProvider=runCatching { ControllerTrackingProvider() }.getOrNull()
        val bArmed=java.util.concurrent.atomic.AtomicBoolean(false)
        val bListener=ControllerTrackingProvider.ControllerActionListener { a ->
            val bDown=a.right.bButtonPressed
            if(!bDown) bArmed.set(true)
            else if(bArmed.compareAndSet(true,false)) scope.launch { exit() }
        }
        runCatching { bProvider?.addControllerActionListener(bListener);bProvider?.start() }
        fun hide(id:String,tag:String?) {
            if(runCatching { nav.minimizeWindowContainer(id,tag) }.getOrDefault(false)) hidden.add(id to tag)
        }
        hide(Store.DISCOVERY_WINDOW_ID,null)
        if(Store.isDrawerWindowOpen) hide(Store.DRAWER_WINDOW_ID,Store.DRAWER_WINDOW_TAG)
        hide(Store.PLAYER_WINDOW_ID,Store.PLAYER_WINDOW_TAG)
        MiniPlayerManager.pauseAllForImmersive()
        MiniPlayerManager.activeSlotIds().forEach { slotId -> hide(slotId,slotId) }
        onDispose {
            engine.attachProjection(null)
            displayed.clear()
            // Best-effort for a stage torn down without exit() (system close, activity destroy).
            restoreHiddenWindows()
            MiniPlayerManager.resumeAfterImmersive()
            engine.sourceProbe.entryHandled=true
            ProjectionStage.currentPanels=null
            ProjectionStage.requestExit=null
            ProjectionStage.active=false
            runCatching { bProvider?.removeControllerActionListener(bListener);bProvider?.stop() }
            root.destroy()
            captionOverlay.release()
            danmakuOverlay.release()
            scanSweep.release()
            starryTexture?.let { runCatching { it.close() } }
            starryTexture=null
            starryMaterial.close()
            starsMaterial.close()
            blackoutMaterial.close()

        }
    }
    val gestureContext=LocalContext.current
    SpatialView(modifier=Modifier.fillMaxSize().pointerInput(gestureContext) {
        detectSpatialTapGesture(context=gestureContext,targetedToEntity=null) {
            if(!hudVisible) hudVisible=true
        }
    },
        initial={ content,panels ->

            content.addEntity(root)
            runCatching {
                val r=120f
                val cols=32
                val rows=16
                val pts=mutableListOf<Vector3>()
                val norms=mutableListOf<Vector3>()
                val uvs=mutableListOf<Vector2>()
                val idx=mutableListOf<Int>()
                for(j in 0..rows) {
                    val phi=j*PI.toFloat()/rows
                    val sy=-cos(phi)
                    val ring=sin(phi)
                    for(i in 0..cols) {
                        val theta=i*2f*PI.toFloat()/cols
                        val dx=ring*sin(theta)
                        val dz=-ring*cos(theta)
                        pts.add(Vector3(dx*r,sy*r,dz*r))
                        norms.add(Vector3(-dx,-sy,-dz))
                        uvs.add(Vector2(i.toFloat()/cols,j.toFloat()/rows))
                    }
                }
                for(j in 0 until rows) for(i in 0 until cols) {
                    val a=j*(cols+1)+i
                    val b=a+cols+1
                    idx.addAll(listOf(a,b,a+1,a+1,b,b+1))
                }
                val mesh=MeshResource.createWithMeshModel(
                    MeshModel(positions=pts,triangleIndices=idx,normals=norms,uv0=uvs),
                    BoundingBox(center=Vector3(0f,0f,0f),halfExtent=Vector3(r,r,r)),
                    "CinemaBlackout",
                )
                blackoutEntity.components.set(ModelComponent(mesh,blackoutMaterial))
                blackoutEntity.enabled=frame!=null && backdropMode==1
                root.addChild(blackoutEntity)
            }.onFailure { android.util.Log.w("Projection","Blackout sphere failed",it) }
            runCatching {
                val r=130f
                val cols=64
                val rows=32
                val pts=mutableListOf<Vector3>()
                val norms=mutableListOf<Vector3>()
                val uvs=mutableListOf<Vector2>()
                val idx=mutableListOf<Int>()
                for(j in 0..rows) {
                    val phi=j*PI.toFloat()/rows
                    val sy=-cos(phi)
                    val ring=sin(phi)
                    for(i in 0..cols) {
                        val theta=i*2f*PI.toFloat()/cols
                        val dx=ring*sin(theta)
                        val dz=-ring*cos(theta)
                        pts.add(Vector3(dx*r,sy*r,dz*r))
                        norms.add(Vector3(-dx,-sy,-dz))
                        uvs.add(Vector2(1f-i.toFloat()/cols,j.toFloat()/rows))
                    }
                }
                for(j in 0 until rows) for(i in 0 until cols) {
                    val a=j*(cols+1)+i
                    val b=a+cols+1
                    idx.addAll(listOf(a,b,a+1,a+1,b,b+1))
                }
                val mesh=MeshResource.createWithMeshModel(
                    MeshModel(positions=pts,triangleIndices=idx,normals=norms,uv0=uvs),
                    BoundingBox(center=Vector3(0f,0f,0f),halfExtent=Vector3(r,r,r)),
                    "CinemaStarry8K",
                )
                starryEntity.components.set(ModelComponent(mesh,starryMaterial))
                val rotRad=-45f*PI.toFloat()/180f
                starryEntity.components.set(TransformComponent().apply {
                    quaternion=Quat(0f,sin(rotRad/2f),0f,cos(rotRad/2f))
                })
                starryEntity.enabled=frame!=null && backdropMode==2 && starryLoaded
                root.addChild(starryEntity)
            }.onFailure { android.util.Log.w("Projection","Starry sphere failed",it) }
            runCatching {
                val rng=java.util.Random(20270101L)
                val r=115f
                val starScale=r/29f
                val starCount=2600
                val pts=ArrayList<Vector3>(starCount*4)
                val norms=ArrayList<Vector3>(starCount*4)
                val uvs=ArrayList<Vector2>(starCount*4)
                val idx=ArrayList<Int>(starCount*6)
                for(s in 0 until starCount) {
                    val u=rng.nextFloat()
                    // Concentrate crisp stars in the upper hemisphere & slightly above horizon
                    val v=rng.nextFloat()
                    val elev=if(v<0.15f) (rng.nextFloat()*0.18f-0.02f)*PI.toFloat()
                        else asin((rng.nextFloat()*0.98f+0.02f).coerceIn(0f,1f))
                    val az=u*2f*PI.toFloat()
                    val cx=cos(elev)*sin(az)*r
                    val cy=sin(elev)*r
                    val cz=-cos(elev)*cos(az)*r
                    val nx=-cx/r; val ny=-cy/r; val nz=-cz/r
                    // Tangent basis perpendicular to star direction
                    val tx=cos(az); val ty=0f; val tz=sin(az)
                    val bx=ny*tz-nz*ty; val by=nz*tx-nx*tz; val bz=nx*ty-ny*tx
                    val sizeRoll=rng.nextFloat()
                    val half=when {
                        sizeRoll>0.985f -> 0.095f
                        sizeRoll>0.92f -> 0.062f
                        sizeRoll>0.70f -> 0.040f
                        else -> 0.026f
                    }*starScale
                    val base=pts.size
                    pts.add(Vector3(cx-bx*half,cy-by*half,cz-bz*half))
                    pts.add(Vector3(cx+tx*half,cy+ty*half,cz+tz*half))
                    pts.add(Vector3(cx+bx*half,cy+by*half,cz+bz*half))
                    pts.add(Vector3(cx-tx*half,cy-ty*half,cz-tz*half))
                    repeat(4) {
                        norms.add(Vector3(nx,ny,nz))
                        uvs.add(Vector2(0.5f,0.5f))
                    }
                    idx.addAll(listOf(base,base+1,base+2,base,base+2,base+3))
                }
                val mesh=MeshResource.createWithMeshModel(
                    MeshModel(positions=pts,triangleIndices=idx,normals=norms,uv0=uvs),
                    BoundingBox(center=Vector3(0f,0f,0f),halfExtent=Vector3(r+1f,r+1f,r+1f)),
                    "CinemaCrispStars",
                )
                starsEntity.components.set(ModelComponent(mesh,starsMaterial))
                starsEntity.enabled=frame!=null && backdropMode==2
                root.addChild(starsEntity)
            }.onFailure { android.util.Log.w("Projection","Crisp starfield failed",it) }
            root.addChild(level)
            level.addChild(rig)
            rig.addChild(video)
            for(side in listOf(-1,1)) panels.entity("side$side")?.let { panel ->
                panel.enabled=false
                rig.addChild(panel)
                entities[side]=panel
            }
            panels.entity("controls")?.let { panel ->
                rig.addChild(panel)
                val transform=panel.components[TransformComponent::class.java] ?: TransformComponent().also { panel.components.set(it) }
                controlPanel=panel
                controlPose=transform
                transform.position=Vector3(0f,-.54f,-1.6f)
                transform.scaleVector=Vector3(2.7f,2.7f,1f)
                android.util.Log.i("Projection","Attached controls")
            }
            panels.entity("captions")?.let { panel ->
                rig.addChild(panel)
                val transform=panel.components[TransformComponent::class.java] ?: TransformComponent().also { panel.components.set(it) }
                captionPose=transform
                captionPanel=panel
                panel.enabled=!burnsCaptions(view.projection)
                transform.scaleVector=Vector3(2.3f,2.3f,1f)
            }
            panels.entity("danmaku")?.let { panel ->
                panel.enabled=false
            }
            panels.entity("hint")?.let { panel ->
                rig.addChild(panel)
                val transform=panel.components[TransformComponent::class.java] ?: TransformComponent().also { panel.components.set(it) }
                hintPanel=panel
                panel.enabled=false
                transform.position=Vector3(0f,-.10f,-1.55f)
                transform.scaleVector=Vector3(1.1f,1.1f,1f)
            }
            video.addChild(captionOverlay.entity)
            video.addChild(danmakuOverlay.entity)
            video.addChild(scanSweep.entity)
            stageDrawOrder?.let { g ->
                // PICO DrawOrderGroup: larger order draws first (behind), smaller draws last (in front).
                runCatching { video.components.set(com.pico.spatial.core.ecs.DrawOrderGroupComponent(g, 30)) }
                runCatching { danmakuOverlay.setDrawOrderGroup(g, 18) }
                runCatching { captionOverlay.entity.components.set(com.pico.spatial.core.ecs.DrawOrderGroupComponent(g, 10)) }
                runCatching { scanSweep.entity.components.set(com.pico.spatial.core.ecs.DrawOrderGroupComponent(g, 0)) }
            }
            initialized=true
        },
        attachments={
            for(side in listOf(-1,1)) {
                AttachmentPanel("side$side",style=cinemaPanelStyle,size=sideSize,alignment=AttachmentPanelComponent.Alignment.CENTER) {
                    if(frame!=null && (if(side<0) sides.home else sides.details)) {
                        val hoverSource = remember(side) { MutableInteractionSource() }
                        val hovered by hoverSource.collectIsHoveredAsState()
                        var pressed by remember(side) { mutableStateOf(false) }
                        val active = hovered || pressed
                        LaunchedEffect(side, active) {
                            if (side < 0) leftSideActive = active else rightSideActive = active
                        }
                        DisposableEffect(side) {
                            onDispose {
                                if (side < 0) leftSideActive = false else rightSideActive = false
                            }
                        }
                        CinemaGlassTheme {
                            val panelShape = RoundedCornerShape(26.dp)
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clip(panelShape)
                                    .then(
                                        if (active) Modifier.border(
                                            width = if (pressed) 2.5.dp else 2.dp,
                                            color = Color.White.copy(alpha = if (pressed) 0.58f else 0.36f),
                                            shape = panelShape,
                                        ) else Modifier
                                    )
                                    .hoverable(hoverSource)
                                    .pointerInput(side) {
                                        try {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    pressed = awaitPointerEvent(PointerEventPass.Initial)
                                                        .changes.any { it.pressed }
                                                }
                                            }
                                        } finally {
                                            pressed = false
                                        }
                                    },
                            ) {
                                sides.Panel(side < 0)
                            }
                        }
                    }
                }
            }
            AttachmentPanel("captions",IntSize(1600,420),AttachmentPanelComponent.Alignment.CENTER) {
                GlassTheme { CaptionLine(Modifier.fillMaxSize(),true) }
            }
            AttachmentPanel("danmaku",IntSize(2,2),AttachmentPanelComponent.Alignment.CENTER) {
            }
            AttachmentPanel("hint",IntSize(1080,176),AttachmentPanelComponent.Alignment.CENTER) {
                val hint=handEye.gestureHint
                val progress=handEye.gestureProgress
                if(hint.isNotEmpty()) {
                    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                        val pillShape=if(progress!=null) RoundedCornerShape(28.dp) else RoundedCornerShape(999.dp)
                        Column(
                            Modifier
                                .background(Color(0xF01C2029),pillShape)
                                .border(1.dp,Color.White.copy(alpha=0.22f),pillShape)
                                .padding(horizontal=36.dp,vertical=if(progress!=null) 18.dp else 16.dp),
                            horizontalAlignment=Alignment.CenterHorizontally,
                            verticalArrangement=Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text=hint,
                                color=Color(0xFFF5F7FA),
                                fontSize=24.sp,
                                fontWeight=androidx.compose.ui.text.font.FontWeight.Medium,
                                maxLines=1,
                                softWrap=false,
                            )
                            if(progress!=null) {
                                Box(
                                    Modifier
                                        .width(380.dp)
                                        .height(6.dp)
                                        .background(Color.White.copy(alpha=0.24f),RoundedCornerShape(999.dp)),
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth(progress.coerceIn(0.01f,1f))
                                            .height(6.dp)
                                            .background(Color.White,RoundedCornerShape(999.dp)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            AttachmentPanel("controls",style=if(frame!=null) cinemaPanelStyle else AttachmentPanelStyle(cornerRadius=26.dp),alignment=AttachmentPanelComponent.Alignment.TOP_CENTER) {
                ProjectionPanelTheme(frame!=null) {
                    ProjectionControls(sides,placement,::place,route,strength,handEye,{ packing,enable ->
                        manualPacking=true
                        val allowEnable=enable && !disallowConvert3d
                        if(enable && disallowConvert3d) Store.showToast("8K / VR180 视频不支持转 3D")
                        if(allowEnable!=sides.conversion) {
                            scanExpandTo3D=allowEnable
                            scanTrigger++
                            handEye.gestureHint=if(allowEnable) "正在转化为空间 3D..." else "正在切回 2D..."
                            handEye.gestureProgress=null
                            handEye.gestureHintSeq++
                        }
                        sides.conversion=allowEnable
                        prefs.edit().putBoolean("convert3d",allowEnable).putString("cinemaPacking",packing.name).apply()
                        view=view.copy(packing=packing,eyes=EyeCorrection(glow=view.eyes.glow,enhance=view.eyes.enhance,interp=view.eyes.interp,interpMode=view.eyes.interpMode))
                    },view,{
                        if(it.projection==Projection.CINEMA && it.eyes.glow!=view.eyes.glow && view.projection==Projection.CINEMA)
                            prefs.edit().putFloat("glow",it.eyes.glow).apply()
                        if(it.eyes.glowStyle!=view.eyes.glowStyle)
                            prefs.edit().putInt("glowStyle",it.eyes.glowStyle).apply()
                        if(it.eyes.aiDepth!=view.eyes.aiDepth)
                            prefs.edit().putFloat("aiDepth",it.eyes.aiDepth).apply()
                        if(it.eyes.fitOutlines!=view.eyes.fitOutlines)
                            prefs.edit().putBoolean("fitOutlines",it.eyes.fitOutlines).apply()
                        if(it.eyes.autoCrop!=view.eyes.autoCrop)
                            prefs.edit().putBoolean("autoCrop",it.eyes.autoCrop).apply()
                        if(it.curveDeg!=view.curveDeg)
                            prefs.edit().putInt("cinemaCurveDeg",it.curveDeg).apply()
                        if(it.eyes.edgeFeather!=view.eyes.edgeFeather)
                            prefs.edit().putFloat("edgeFeather",it.eyes.edgeFeather).apply()
                        if(it.eyes.enhance!=view.eyes.enhance)
                            prefs.edit().putInt("enhance",it.eyes.enhance).apply()
                        if(it.eyes.interp!=view.eyes.interp || it.eyes.interpMode!=view.eyes.interpMode) {
                            prefs.edit().putBoolean("interp",it.eyes.interpMode!=0).putInt("interpMode",it.eyes.interpMode).apply()
                        }
                        if(it.projection!=view.projection || it.fov!=view.fov) manualProjection=true
                        if(it.projection==view.projection && it.packing!=view.packing) manualPacking=true
                        view=if(!manualPacking && detected!=null) it.copy(packing=detected) else it
                        cinemaEntry=it.projection==Projection.CINEMA
                    },{
                        if(frame!=null) place(placement.copy(yaw=0,pitch=0,roll=0,swayCm=0))
                        else immersivePose=ImmersivePose()
                        centered++
                    },exit,hudVisible,{hudVisible=it},{sliderDragging=it},backdropMode,{ mode ->
                        backdropMode=mode
                        prefs.edit().putInt("cinemaBackdropMode",mode).putBoolean("cinemaDarkBackdrop",mode==1).apply()
                    })
                }
            }
        })
    if(!initialized) return
    LaunchedEffect(centered) {
        if(centered>0) {
            root.components.set(AnchorComponent(AnchorTarget.createCameraTarget(),AnchorComponent.TrackingMode.ONCE))
        }
    }
    LaunchedEffect(initialized,centered,frame!=null) {
        if(!initialized) return@LaunchedEffect
        val transform=level.components[TransformComponent::class.java] ?: TransformComponent().also { level.components.set(it) }
        if(frame==null) {
            transform.quaternion=Quat(0f,0f,0f,1f)
            return@LaunchedEffect
        }
        // Cancel roll only, preserving the gaze direction captured by the anchor.
        repeat(32) {
            withFrameNanos { }
            val origin=root.convertPositionTo(Vector3(0f,0f,0f),null).y
            val right=root.convertPositionTo(Vector3(1f,0f,0f),null).y-origin
            val up=root.convertPositionTo(Vector3(0f,1f,0f),null).y-origin
            if(right*right+up*up>.01f) {
                val half=atan2(-right,up)*.5f
                transform.quaternion=Quat(0f,0f,sin(half),cos(half))
            }
        }
    }
    val geometry=if(frame!=null) view.copy(eyes=EyeCorrection(),yaw=0,zoom=100) else view.copy(eyes=EyeCorrection())
    LaunchedEffect(geometry,aspect,frame,burnCaptions) {
        try {
            val mesh=projectionMesh(geometry,aspect,frame)
            val component=video.components[VideoComponent::class.java]
            if(component==null) {
                val first=displayed.material ?: VideoMaterial(if(frame!=null) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE,displayMode,MaterialCullingMode.NONE)
                video.components.set(VideoComponent(mesh,first))
            } else component.setMesh(mesh)
            android.util.Log.i("Projection","Mesh $geometry eyeAspect=$aspect")
        } catch(e:Exception) {
            android.util.Log.e("Projection","Mesh failed",e)
            exit()
        }
        if(burnCaptions) runCatching { captionOverlay.setMesh(geometry,aspect,frame) }
            .onFailure { android.util.Log.w("Projection","Caption overlay mesh failed",it) }
        if(frame!=null) runCatching { danmakuOverlay.setMesh(geometry,frame,engine.danmakuSettings.area) }
            .onFailure { android.util.Log.w("Projection","Danmaku overlay mesh failed",it) }
        if(frame!=null) runCatching { scanSweep.setMesh(geometry,aspect,frame) }
            .onFailure { android.util.Log.w("Projection","Scan sweep mesh failed",it) }
    }
    LaunchedEffect(scanTrigger) {
        if(scanTrigger<=0 || frame==null) return@LaunchedEffect
        val expand=scanExpandTo3D
        val startMs=android.os.SystemClock.elapsedRealtime()
        val durationMs=1650f
        try {
            while(true) {
                val p=((android.os.SystemClock.elapsedRealtime()-startMs)/durationMs).coerceIn(0f,1f)
                val eased=p*p*(3f-2f*p)
                runCatching { scanSweep.update(eased,expand) }
                if(p>=1f) break
                delay(24L)
            }
        } finally {
            runCatching { scanSweep.hide() }
        }
    }
    LaunchedEffect(initialized,burnCaptions,aspect,captionSnap) {
        if(!initialized || !burnCaptions) {
            captionOverlay.hide()
            return@LaunchedEffect
        }
        runCatching { captionOverlay.show(captionSnap,aspect) }
            .onFailure { android.util.Log.w("Projection","Caption overlay texture failed",it) }
    }
    LaunchedEffect(initialized,frame,engine.danmakuEnabled,danmakuSupported,aspect,engine.danmakuSettings.area) {
        if(!initialized || frame==null || !engine.danmakuEnabled || !danmakuSupported) {
            danmakuOverlay.hide()
            return@LaunchedEffect
        }
        runCatching { danmakuOverlay.setMesh(geometry,frame,engine.danmakuSettings.area) }
            .onFailure { android.util.Log.w("Projection","Danmaku overlay mesh failed",it) }
        val dEngine=engine.danmakuEngine
        while(true) {
            withFrameNanos { }
            // Zero-redraw per-item GPU entities: safe and silky at full native 90fps VSync!
            val items=dEngine.visibleItems
            if(items.isEmpty()) {
                danmakuOverlay.hide()
            } else {
                val ds=engine.danmakuSettings
                val clockSec=engine.danmakuClockMs()/1000.0
                runCatching { danmakuOverlay.update(items,clockSec,ds.seconds,ds,aspect) }
                    .onFailure { android.util.Log.w("Projection","Danmaku overlay render failed",it) }
            }
        }
    }
    DisposableEffect(packedMode,width,height,frame,route,displayMode,frame==null && view.eyes.alphaMode!=0,if(route!=StereoRoute.FLAT) session?.streamUrl else null) {
        val material=VideoMaterial(if(frame!=null || view.eyes.alphaMode!=0) BlendingMode.TRANSPARENT else BlendingMode.OPAQUE,displayMode,MaterialCullingMode.NONE)
        // Let transparent danmaku, subtitles, and scan sweep always pass cleanly in front of the video (matches PlayerWindowScreen).
        material.setDepthWrite(false)
        // setMaterial releases its predecessor. Own the material until the renderer is detached.
        material.toGlobal()
        var obsolete=false
        var released=false
        var myInputSurface:android.view.Surface?=null
        var closePipeline:()->Unit={}
        fun release() {
            if(released) return
            released=true
            // Safely detach MediaCodec ONLY if this pipeline's surface is still attached!
            engine.detachIfCurrent(myInputSurface)
            myInputSurface=null
            material.unbindSurfaceRenderTexture()
            closePipeline()
            material.close()
        }
        fun present() {
            if(obsolete || released || displayed.material===material) return
            video.components[VideoComponent::class.java]?.setMaterial(material)
            displayed.clear()
            displayed.material=material
            displayed.release=::release
            sides.presented=route
            android.util.Log.i("Projection","Presented $route $displayMode")
        }
        val maxDim=if(packedMode==0) 8192.0 else 4096.0
        val maxPixels=if(packedMode==0) 33554432.0 else 8388608.0
        val scale=minOf(1.0,maxDim/maxOf(width,height),kotlin.math.sqrt(maxPixels/width/height))
        val target=runCatching {
            if(frame!=null) SurfaceRenderTexture(frame.width*cinemaEyes,frame.totalHeight,maxBufferCount=3)
            else SurfaceRenderTexture((width*scale).toInt().coerceAtLeast(64),(height*scale).toInt().coerceAtLeast(64),maxBufferCount=3)
        }.getOrElse {
            android.util.Log.w("Projection","Native resolution unavailable, using smaller surface",it)
            val fallback=minOf(1f,4096f/maxOf(width,height))
            SurfaceRenderTexture((width*fallback).toInt().coerceAtLeast(64),(height*fallback).toInt().coerceAtLeast(64),maxBufferCount=3)
        }
        target.toGlobal()
        material.bindSurfaceRenderTexture(target)
        val output=target.acquireSurface()
        var native:NativeStereoOutput?=null
        var ai:StereoRenderer?=null
        val renderer=if(output!=null && packedMode!=0) {
            StereoRenderer(assets,output,{ surface ->
                if(!obsolete) when(route) {
                    StereoRoute.FLAT -> { myInputSurface=surface; engine.attachProjection(surface) }
                    StereoRoute.PICO -> native=NativeStereoOutput(app,strength,{engine.videoColor},{engine.isPlaying},
                        {if(!obsolete) { myInputSurface=it; engine.attachProjection(it) }},{if(!obsolete) nativeFailed=true},
                        onBeforeStop={ s -> engine.detachIfCurrent(s) }).also {
                            it.start(surface,width,height,engine.stereoFrameRate())
                        }
                    StereoRoute.AI -> ai=StereoRenderer(assets,surface,{if(!obsolete) { myInputSurface=it; engine.attachProjection(it) }},{ if(!obsolete) {
                        sides.conversion=false
                        Store.showToast("转 3D 不可用，已恢复 2D")
                    } },videoColor={engine.videoColor}).also { it.start() }
                }
            },{
                if(!obsolete) {
                colorUnavailable=true
                view=view.copy(projection=if(frame!=null) Projection.FLAT else view.projection,eyes=EyeCorrection())
                Store.showToast("画面增强不可用，已恢复原画")
                }
            },packedMode,frame,{if(route==StereoRoute.FLAT) engine.videoColor else com.pico.mydouyin.spatial.player.VideoColor.SDR},::present).also {
                adjuster=it
                it.start()
                it.adjust(view.eyes)
            }
        } else {
            if(output!=null) { myInputSurface=output; engine.attachProjection(output); present() } else exit()
            null
        }
        closePipeline={
            val release:()->Unit={ if(renderer==null) target.close() else renderer.close { target.close() } }
            when {
                native!=null -> native?.close(release)
                ai!=null -> ai?.close(release)
                else -> release()
            }
        }
        // Double-buffered atomic 1-VSync flip: keep the old VideoMaterial + SurfaceRenderTexture
        // live on screen until the replacement's VERY FIRST frame fires onPresented -> ZERO black flash!
        if(displayed.material==null || renderer==null) present()
        onDispose {
            obsolete=true
            adjuster=null
            // Only release immediately if this material was NEVER presented; otherwise keep it
            // live (and its BufferQueue alive!) until the new pipeline's first frame flips in!
            if(displayed.material!==material) release()
        }
    }
}

@Composable
internal fun FullWidthSeekBar(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    var dragging by remember { mutableStateOf(false) }
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val focused = dragging || hovered
    val latestRange by rememberUpdatedState(valueRange)
    val latestChange by rememberUpdatedState(onValueChange)
    val latestFinish by rememberUpdatedState(onValueChangeFinished)
    val trackHeight = if (focused) 9.dp else 7.dp
    val thumbSize = if (dragging) 32.dp else if (hovered) 28.dp else 20.dp
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .hoverable(hoverSource)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        dragging = true
                        fun emit(x: Float) {
                            val f = (x / w).coerceIn(0f, 1f)
                            latestChange(latestRange.start + f * (latestRange.endInclusive - latestRange.start).coerceAtLeast(0f))
                        }
                        emit(down.position.x)
                        down.consume()
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                                if (change == null || !change.pressed) {
                                    change?.consume()
                                    break
                                }
                                emit(change.position.x)
                                change.consume()
                            }
                        } finally {
                            dragging = false
                            latestFinish()
                        }
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val barWidth = maxWidth
        val thumbOffset = (barWidth - thumbSize).coerceAtLeast(0.dp) * fraction
        Box(
            Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .background(GlassInk.copy(alpha = if (focused) 0.36f else 0.24f), RoundedCornerShape(999.dp))
        )
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceAtLeast(0.001f))
                .height(trackHeight)
                .background(Color.White.copy(alpha = if (focused) 1f else 0.92f), RoundedCornerShape(999.dp))
        )
        Box(
            Modifier
                .offset(x = thumbOffset)
                .size(thumbSize)
                .background(Color.White, CircleShape)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProjectionControls(sides:CinemaPanels,placement:CinemaPlacement,place:(CinemaPlacement)->Unit,route:StereoRoute,strength:PicoStrengthControl,handEye:HandEyeState,choose3D:(Packing,Boolean)->Unit,v:ViewSpec,set:(ViewSpec)->Unit,center:()->Unit,exit:()->Unit,visible:Boolean,show:(Boolean)->Unit,onSliderDragging:(Boolean)->Unit,backdropMode:Int,onBackdropMode:(Int)->Unit) {
    val engine=Store.playbackEngine
    var menu by remember { mutableStateOf("") }
    var drag by remember { mutableStateOf<Float?>(null) }
    var pressed by remember { mutableStateOf(false) }
    val duration=engine.durationMs
    LaunchedEffect(drag!=null,pressed) { onSliderDragging(drag!=null || pressed) }
    LaunchedEffect(visible,engine.isPlaying,pressed,drag!=null,menu,handEye.gazingAtHud) {
        if(visible && menu.isEmpty() && engine.isPlaying && !pressed && drag==null && !handEye.gazingAtHud) {
            delay(4000L)
            show(false)
        }
    }
    val panelWidth=with(LocalDensity.current) { 1840.toDp() }
    Column(Modifier.width(panelWidth).wrapContentHeight().pointerInput(Unit) {
        try {
            awaitPointerEventScope {
                while(true) pressed=awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
            }
        } finally { pressed=false }
    },verticalArrangement=Arrangement.Bottom,horizontalAlignment=Alignment.CenterHorizontally) {
        Column(Modifier.fillMaxWidth().cinemaSurface().padding(14.dp),
            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if(menu=="screen" && v.projection==Projection.CINEMA) CinemaAdjustment(placement,place,center) { menu="" }
            if(menu=="quality") {
                Text("解码分辨率  ${engine.videoWidth} × ${engine.videoHeight} · ${engine.videoColor.label}",color=GlassSecondary)
                Row(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("超分",color=GlassInk)
                    listOf("关闭" to 0,"CAS 锐化" to 1,"SGSR 超分" to 2,"Anime4K" to 3).forEach { (label,mode) ->
                        SourceChoice(label,v.eyes.enhance==mode) { set(v.copy(eyes=v.eyes.copy(enhance=mode))) }
                    }
                    SourceChoice("完成",true) { menu="" }
                }
            } else if(menu=="playlist") {
                val queue=Store.playQueue
                val currentIdx=Store.queueIndex
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text("播放列表（${queue.size}）",Modifier.weight(1f),color=GlassInk)
                        SourceChoice("上一条") { if(currentIdx>0) Store.playCard(queue[currentIdx-1],queue) }
                        SourceChoice("下一条") { Store.playNextInQueue() }
                        SourceChoice("完成",true) { menu="" }
                    }
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max=220.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        items(queue.size) { i ->
                            val item=queue[i]
                            val selected=i==currentIdx
                            SourceChoice((if(selected) "▶ " else "${i+1}. ")+item.title.ifBlank { item.id }.take(34),selected) {
                                Store.playCard(item,queue)
                                menu=""
                            }
                        }
                    }
                }
            } else if(menu=="captions") CaptionOptions() else if(menu=="videoformat") {
                Row(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically) {
                    listOf(Projection.CINEMA,Projection.HALF,Projection.FULL,Projection.FISH).forEach { mode ->
                        SourceChoice(mode.label,v.projection==mode) {
                            val packing=when {
                                mode==Projection.CINEMA -> Packing.MONO
                                v.projection==Projection.CINEMA && mode==Projection.HALF -> Packing.SBS
                                else -> v.packing
                            }
                            set(v.copy(projection=mode,packing=packing,eyes=EyeCorrection(glow=v.eyes.glow,glowStyle=v.eyes.glowStyle,edgeFeather=v.eyes.edgeFeather,enhance=v.eyes.enhance,interp=v.eyes.interp,interpMode=v.eyes.interpMode,aiDepth=v.eyes.aiDepth,fitOutlines=v.eyes.fitOutlines,autoCrop=v.eyes.autoCrop),zoom=100))
                        }
                    }
                    SourceChoice("完成",true) { menu="" }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically) {
                    if(v.projection==Projection.CINEMA) {
                        SourceChoice("单眼 2D",v.packing==Packing.MONO) { choose3D(Packing.MONO,false) }
                        SourceChoice("左右 3D",v.packing==Packing.SBS) { choose3D(Packing.SBS,false) }
                        SourceChoice("上下 3D",v.packing==Packing.TB) { choose3D(Packing.TB,false) }
                    } else Packing.entries.forEach { p -> SourceChoice(p.label,v.packing==p) { set(v.copy(packing=p,eyes=EyeCorrection(glow=v.eyes.glow,glowStyle=v.eyes.glowStyle,edgeFeather=v.eyes.edgeFeather,sharp=v.eyes.sharp,enhance=v.eyes.enhance,interp=v.eyes.interp,interpMode=v.eyes.interpMode,aiDepth=v.eyes.aiDepth,fitOutlines=v.eyes.fitOutlines,autoCrop=v.eyes.autoCrop))) } }
                    if(v.packing!=Packing.MONO) SourceChoice("交换左右眼",v.eyes.swap) { set(v.copy(eyes=v.eyes.copy(swap=!v.eyes.swap))) }
                    if(v.projection==Projection.FISH) SourceChoice("${v.fov}°") {
                        set(v.copy(fov=when(v.fov){180->190;190->200;200->220;else->180}))
                    }
                }
            } else if(menu=="format") {
                Row(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically) {
                    if(v.projection==Projection.CINEMA) {
                        SourceChoice("普通 2D",route==StereoRoute.FLAT && v.packing==Packing.MONO) { choose3D(Packing.MONO,false) }
                        if(maxOf(engine.videoWidth,engine.videoHeight)<5120) {
                            SourceChoice("转 3D",route!=StereoRoute.FLAT) { choose3D(Packing.MONO,true) }
                        }
                    }
                    Text("透视",color=GlassInk)
                    val ctx=LocalContext.current
                    listOf("关闭" to 0,"AI抠像" to 3).forEach { (label,am) ->
                        SourceChoice(label,v.eyes.alphaMode==am) {
                            if(am==3 && !com.pico.mydouyin.spatial.player.RvmMatting.isAvailable(ctx)) {
                                Store.showToast("AI抠像模型未就绪")
                            } else {
                                set(v.copy(eyes=v.eyes.copy(alphaMode=am)))
                            }
                        }
                    }
                    if(v.eyes.alphaMode!=0) {
                        SourceChoice("抠边-") { set(v.copy(eyes=v.eyes.copy(alphaEdge=(v.eyes.alphaEdge-.04f).coerceIn(0f,.4f)))) }
                        Text("${(v.eyes.alphaEdge*100).toInt()}%",color=GlassSecondary)
                        SourceChoice("抠边+") { set(v.copy(eyes=v.eyes.copy(alphaEdge=(v.eyes.alphaEdge+.04f).coerceIn(0f,.4f)))) }
                    }
                    SourceChoice("完成",true) { menu="" }
                }
                if(v.projection==Projection.CINEMA && route==StereoRoute.PICO) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("强度",color=GlassInk,modifier=Modifier.width(56.dp))
                    Box(Modifier.weight(1f)) {
                        FullWidthSeekBar(
                            value=strength.sliderDepth,
                            valueRange=0.5f..3.0f,
                            onValueChange={ strength.setDepth(it) },
                            onValueChangeFinished={},
                        )
                    }
                    Box(Modifier.width(74.dp),contentAlignment=Alignment.CenterEnd) {
                        Text("${String.format("%.1f",strength.sliderDepth)} · ${strength.selected.label}",color=GlassSecondary)
                    }
                } else if(v.projection==Projection.CINEMA && route==StereoRoute.AI) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text("深度",color=GlassInk,modifier=Modifier.width(56.dp))
                        Box(Modifier.weight(1f)) {
                            FullWidthSeekBar(
                                value=v.eyes.aiDepth,
                                valueRange=.25f..2.5f,
                                onValueChange={ set(v.copy(eyes=v.eyes.copy(aiDepth=it))) },
                                onValueChangeFinished={},
                            )
                        }
                        Box(Modifier.width(74.dp),contentAlignment=Alignment.CenterEnd) {
                            Text("${(v.eyes.aiDepth*100).toInt()}%",color=GlassSecondary)
                        }
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                        SourceChoice(if(v.eyes.fitOutlines) "轮廓贴合 · 开" else "轮廓贴合",v.eyes.fitOutlines) {
                            set(v.copy(eyes=v.eyes.copy(fitOutlines=!v.eyes.fitOutlines)))
                        }
                        SourceChoice("重置3D") {
                            set(v.copy(eyes=v.eyes.copy(aiDepth=1f,fitOutlines=false,horizontal=0,vertical=0,swap=false)))
                            Store.showToast("已重置 3D 参数")
                        }
                    }
                }
            } else if(menu=="ambient" && v.projection==Projection.CINEMA) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("背景",color=GlassInk,modifier=Modifier.width(56.dp))
                    SourceChoice("透视",backdropMode==0) { onBackdropMode(0) }
                    SourceChoice("黑场",backdropMode==1) { onBackdropMode(1) }
                    SourceChoice("星空",backdropMode==2) { onBackdropMode(2) }
                    Spacer(Modifier.width(1.dp).height(20.dp).background(GlassInk.copy(alpha=.18f)))
                    SourceChoice(if(v.eyes.autoCrop) "裁黑边 · 开" else "裁黑边",v.eyes.autoCrop) {
                        set(v.copy(eyes=v.eyes.copy(autoCrop=!v.eyes.autoCrop)))
                    }
                    Spacer(Modifier.weight(1f))
                    SourceChoice("完成",true) { menu="" }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("光晕",color=GlassInk,modifier=Modifier.width(56.dp))
                    listOf("柔和" to .52f,"标准" to .85f,"浓郁" to 1.15f,"沉浸" to 1.45f).forEach { (label,level) ->
                        SourceChoice(label,v.eyes.glow==level) { set(v.copy(eyes=v.eyes.copy(glow=level))) }
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("风格",color=GlassInk,modifier=Modifier.width(56.dp))
                    listOf("扩散" to 0,"极光" to 1,"聚焦" to 2,"霓虹" to 3,"拾色" to 4).forEach { (label,style) ->
                        SourceChoice(label,v.eyes.glowStyle==style) { set(v.copy(eyes=v.eyes.copy(glowStyle=style))) }
                    }
                }
                Box(Modifier.fillMaxWidth().padding(vertical=2.dp).height(1.dp).background(GlassInk.copy(alpha=.14f)))
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("曲面",color=GlassInk,modifier=Modifier.width(56.dp))
                    Box(Modifier.weight(1f)) {
                        FullWidthSeekBar(
                            value=v.curveDeg.toFloat(),
                            valueRange=0f..144f,
                            onValueChange={ set(v.copy(curveDeg=it.toInt().coerceIn(0,144))) },
                            onValueChangeFinished={},
                        )
                    }
                    Box(Modifier.width(74.dp),contentAlignment=Alignment.CenterEnd) {
                        SourceIconChoice(
                            if(v.curveDeg==0) com.pico.mydouyin.spatial.R.drawable.ic_ctrl_flat else com.pico.mydouyin.spatial.R.drawable.ic_ctrl_curved,
                            if(v.curveDeg==0) "平面" else "曲面 ${v.curveDeg}°",
                            v.curveDeg!=0,
                        ) {
                            set(v.copy(curveDeg=if(v.curveDeg==0) 80 else 0))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                    val pct=(v.eyes.edgeFeather/.22f*100f).toInt().coerceIn(0,100)
                    Text("羽化",color=GlassInk,modifier=Modifier.width(56.dp))
                    Box(Modifier.weight(1f)) {
                        FullWidthSeekBar(
                            value=v.eyes.edgeFeather,
                            valueRange=0f..0.22f,
                            onValueChange={ set(v.copy(eyes=v.eyes.copy(edgeFeather=it))) },
                            onValueChangeFinished={},
                        )
                    }
                    Box(Modifier.width(74.dp),contentAlignment=Alignment.CenterEnd) {
                        Text("${pct}%",color=GlassSecondary)
                    }
                }
                Box(Modifier.fillMaxWidth().padding(vertical=2.dp).height(1.dp).background(GlassInk.copy(alpha=.14f)))
            } else if(menu=="handeye") {
                HandEyeMenu(handEye) { menu="" }
            } else if(menu=="comfort" || menu=="align" || menu=="more") {
                ViewingComfort(v,set,center,menu) { menu=it }
            }
            if(duration>0 && Store.currentSession?.isLive!=true) {
                val time=drag?.toLong() ?: engine.positionMs.coerceIn(0L,duration)
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(formatDurationMs(time),color=GlassInk,modifier=Modifier.width(56.dp))
                    Box(Modifier.weight(1f)) {
                        FullWidthSeekBar(
                            value=time.toFloat(),
                            valueRange=0f..duration.toFloat(),
                            onValueChange={drag=it},
                            onValueChangeFinished={drag?.let { engine.seekTo(it.toLong()) };drag=null},
                        )
                    }
                    Box(Modifier.width(74.dp),contentAlignment=Alignment.CenterEnd) {
                        Text(formatDurationMs(duration),color=GlassInk)
                    }
                }
            }
            FlowRow(
                modifier=Modifier.fillMaxWidth(),
                horizontalArrangement=Arrangement.spacedBy(5.dp,Alignment.CenterHorizontally),
                verticalArrangement=Arrangement.spacedBy(6.dp),
            ) {
                SourceIconChoice(if(engine.isPlaying) com.pico.mydouyin.spatial.R.drawable.ic_ctrl_pause else com.pico.mydouyin.spatial.R.drawable.ic_ctrl_play,if(engine.isPlaying) "暂停" else "播放",true) { engine.togglePlayPause() }
                Spacer(Modifier.width(1.dp).height(24.dp).align(Alignment.CenterVertically).background(GlassInk.copy(alpha=.18f)))
                SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_subtitles,"字幕",menu=="captions") { menu=if(menu=="captions") "" else "captions" }
                if(Store.playQueue.size>1) {
                    SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_playlist,"播放列表",menu=="playlist") { menu=if(menu=="playlist") "" else "playlist" }
                }
                SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_quality,"画质",menu=="quality" || v.eyes.enhance!=0 || v.eyes.interpMode!=0) {
                    menu=if(menu=="quality") "" else "quality"
                }
                SourceChoice("3D",menu=="format") {
                    menu=if(menu=="format") "" else "format"
                }
                SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_format,"格式",menu=="videoformat") {
                    menu=if(menu=="videoformat") "" else "videoformat"
                }
                if(v.projection==Projection.CINEMA) {
                    SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_ambient,"氛围",menu=="ambient") {
                        menu=if(menu=="ambient") "" else "ambient"
                    }
                    Spacer(Modifier.width(1.dp).height(24.dp).align(Alignment.CenterVertically).background(GlassInk.copy(alpha=.18f)))
                    sides.Buttons()
                } else {
                    SourceChoice("舒适",menu=="comfort" || menu=="align" || menu=="more") {
                        menu=if(menu=="comfort" || menu=="align" || menu=="more") "" else "comfort"
                    }
                }
                Spacer(Modifier.width(1.dp).height(24.dp).align(Alignment.CenterVertically).background(GlassInk.copy(alpha=.18f)))
                SourceIconChoice(com.pico.mydouyin.spatial.R.drawable.ic_ctrl_exit,"退出",false,exit)
            }
        }
    }
}






























@Composable
private fun ProjectionPanelTheme(cinema:Boolean,content:@Composable () -> Unit) {
    if(cinema) CinemaGlassTheme(content) else GlassTheme(content)
}
