package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicReference
import android.os.SystemClock
import kotlin.math.abs

internal fun CinemaPlacement.stick(lx:Float,ly:Float,rx:Float,ry:Float):CinemaPlacement {
    fun step(value:Float)=when {
        abs(value)<.24f || !value.isFinite() -> 0
        value>0 -> 1
        else -> -1
    }
    val x=step(lx)
    val y=step(ly)
    val size=if(abs(rx)>abs(ry)) step(rx) else 0
    val distance=if(abs(ry)>=abs(rx)) step(ry) else 0
    return copy(yaw=yaw+x*(if(abs(lx)>.8f) 3 else 1),pitch=pitch+y*(if(abs(ly)>.8f) 3 else 1),
        zoom=zoom+size*2,decimeters=decimeters+distance).bounded()
}

private data class Input(val time:Long,val lx:Float,val ly:Float,val rx:Float,val ry:Float,val recenter:Boolean)

@Composable
internal fun CinemaAdjustment(p:CinemaPlacement,place:(CinemaPlacement)->Unit,center:()->Unit,done:()->Unit) {
    val latest by rememberUpdatedState(p)
    val update by rememberUpdatedState(place)
    val recenter by rememberUpdatedState(center)
    val input=remember { AtomicReference<Input?>() }
    fun resetDirection() { update(latest.copy(yaw=0,pitch=0,roll=0,swayCm=0)); recenter() }
    DisposableEffect(Unit) {
        val provider=runCatching { ControllerTrackingProvider() }.getOrNull()
        val listener=ControllerTrackingProvider.ControllerActionListener { a ->
            val l=a.left.thumbstickValue
            val r=a.right.thumbstickValue
            if(a.left.triggerPressed || a.right.triggerPressed) input.set(null)
            else input.set(Input(SystemClock.elapsedRealtime(),l.x,l.y,r.x,r.y,a.left.thumbstickPressed))
        }
        runCatching { provider?.addControllerActionListener(listener);provider?.start() }
        onDispose {
            runCatching { provider?.removeControllerActionListener(listener);provider?.stop() }
        }
    }
    LaunchedEffect(Unit) {
        var held=false
        while(true) {
            delay(65)
            val sample=input.get() ?: continue
            if(SystemClock.elapsedRealtime()-sample.time>180) continue
            if(sample.recenter) {
                if(!held) resetDirection()
            } else {
                val value=latest.stick(sample.lx,sample.ly,sample.rx,sample.ry)
                if(value!=latest) update(value)
            }
            held=sample.recenter
        }
    }
    Text("按住扳机晃动/扭转手柄可拖视角与倾斜；右摇杆上下缩放/左右转向，左摇杆前后移动/左右平移，按摇杆回正。",color=GlassInk)
    Row(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically) {
        SourceChoice("拉近") { place(p.copy(decimeters=p.decimeters-5)) }
        Text("${p.distance} 米",color=GlassInk)
        SourceChoice("推远") { place(p.copy(decimeters=p.decimeters+5)) }
        SourceChoice("缩小") { place(p.copy(zoom=p.zoom-5)) }
        Text("${p.zoom}%",color=GlassInk)
        SourceChoice("放大") { place(p.copy(zoom=p.zoom+5)) }
        SourceChoice("左倾") { place(p.copy(roll=p.roll+5)) }
        Text("${p.roll}°",color=GlassInk)
        SourceChoice("右倾") { place(p.copy(roll=p.roll-5)) }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
        SourceChoice("左移") { place(p.copy(yaw=p.yaw-5)) }
        SourceChoice("右移") { place(p.copy(yaw=p.yaw+5)) }
        SourceChoice("上移") { place(p.copy(pitch=p.pitch+5)) }
        SourceChoice("下移") { place(p.copy(pitch=p.pitch-5)) }
        SourceChoice("回正") { resetDirection() }
        SourceChoice("重置") { place(CinemaPlacement()); center() }
        SourceChoice("完成",true,done)
    }
}

private data class TriggerStick(
    val time:Long,
    val lx:Float,
    val ly:Float,
    val rx:Float,
    val ry:Float,
    val lTrig:Boolean,
    val rTrig:Boolean,
    val recenter:Boolean,
    val grip:Boolean=false,
    val aHeld:Boolean=false
)

private const val TRIGGER_HOLD_MS=260L

private fun deadzone(v:Float):Float=if(abs(v)<.18f || !v.isFinite()) 0f else v

private fun wrapDeltaDeg(delta:Float):Float {
    var d=delta%360f
    if(d>180f) d-=360f
    if(d<-180f) d+=360f
    return d
}

private data class ControllerEuler(val yaw:Float,val pitch:Float,val roll:Float)

// Forward direction (-Z) and right/up axes rotated by quaternion -> (yawDeg, pitchDeg, rollDeg).
private fun controllerAngles(q:com.pico.spatial.core.math.Quat):ControllerEuler {
    val x=q.x; val y=q.y; val z=q.z; val w=q.w
    val fx=-2f*(x*z+w*y)
    val fy=-2f*(y*z-w*x)
    val fz=-(1f-2f*(x*x+y*y))
    val ry=2f*(x*y+w*z)
    val uy=1f-2f*(x*x+z*z)
    val k=180f/kotlin.math.PI.toFloat()
    val yaw=kotlin.math.atan2(-fx,-fz)*k
    val pitch=kotlin.math.asin(fy.coerceIn(-1f,1f))*k
    val roll=kotlin.math.atan2(ry,uy)*k
    return ControllerEuler(yaw,pitch,roll)
}

@Composable
internal fun CinemaShortcut(
    p:CinemaPlacement,
    place:(CinemaPlacement)->Unit,
    onLive:(yaw:Float,pitch:Float,roll:Float,zoom:Float,dist:Float,sway:Float)->Unit,
    center:()->Unit,
    onEyeShift:((Int)->Unit)?=null,
    dragLocked:Boolean=false
) {
    val latest by rememberUpdatedState(p)
    val update by rememberUpdatedState(place)
    val live by rememberUpdatedState(onLive)
    val recenter by rememberUpdatedState(center)
    val eyeShift by rememberUpdatedState(onEyeShift)
    val locked by rememberUpdatedState(dragLocked)
    val input=remember { AtomicReference<TriggerStick?>() }
    val provider=remember { runCatching { ControllerTrackingProvider() }.getOrNull() }
    DisposableEffect(provider) {
        val listener=ControllerTrackingProvider.ControllerActionListener { a ->
            val lTrig=a.left.triggerPressed
            val rTrig=a.right.triggerPressed
            val grip=a.left.gripPressed || a.right.gripPressed
            val aHeld=a.right.aButtonPressed
            if(!lTrig && !rTrig && !grip && !aHeld) {
                input.set(null)
            } else {
                val l=a.left.thumbstickValue
                val r=a.right.thumbstickValue
                input.set(TriggerStick(
                    SystemClock.elapsedRealtime(),
                    l.x,l.y,r.x,r.y,lTrig,rTrig,
                    a.left.thumbstickPressed || a.right.thumbstickPressed,
                    grip,
                    aHeld
                ))
            }
        }
        runCatching { provider?.addControllerActionListener(listener);provider?.start() }
        onDispose { runCatching { provider?.removeControllerActionListener(listener);provider?.stop() } }
    }
    LaunchedEffect(provider) {
        var lastNanos=0L
        var active=false
        var holdStartMs=0L
        var clickHeld=false
        var prevAngles:ControllerEuler?=null
        var dragRight=true
        var curYaw=0f; var curPitch=0f; var curRoll=0f; var curZoom=100f; var curDist=75f; var curSway=0f
        var tgtYaw=0f; var tgtPitch=0f; var tgtRoll=0f; var tgtZoom=100f; var tgtDist=75f; var tgtSway=0f
        while(true) {
            val now=withFrameNanos { it }
            val dt=if(lastNanos==0L) 0f else ((now-lastNanos)/1e9f).coerceIn(0f,.05f)
            lastNanos=now
            val nowMs=SystemClock.elapsedRealtime()
            val sample=input.get()
            if(locked) {
                if(active) { active=false; prevAngles=null; clickHeld=false }
                holdStartMs=0L
                continue
            }
            if(sample==null || nowMs-sample.time>200) {
                if(active) {
                    val committed=CinemaPlacement(
                        tgtDist.toInt(),tgtZoom.toInt(),tgtYaw.toInt(),tgtPitch.toInt(),tgtSway.toInt(),tgtRoll.toInt()
                    ).bounded()
                    update(committed)
                    active=false
                    prevAngles=null
                    clickHeld=false
                }
                holdStartMs=0L
                continue
            }
            if(sample.recenter) {
                if(!clickHeld) {
                    tgtYaw=0f; tgtPitch=0f; tgtRoll=0f; tgtSway=0f
                    curYaw=0f; curPitch=0f; curRoll=0f; curSway=0f
                    update(latest.copy(yaw=0,pitch=0,roll=0,swayCm=0))
                    recenter()
                }
                clickHeld=true
                holdStartMs=0L
                continue
            }
            clickHeld=false
            val lx=deadzone(sample.lx)
            val ly=deadzone(sample.ly)
            val rx=deadzone(sample.rx)
            val ry=deadzone(sample.ry)
            val stickActive=lx!=0f || ly!=0f || rx!=0f || ry!=0f
            // Hold A + stick X to step 3D horizontal eye convergence (左右瞳距).
            if(sample.aHeld && !sample.lTrig && !sample.rTrig && !sample.grip) {
                val axis=if(abs(rx)>=abs(lx)) rx else lx
                if(abs(axis)>0.45f) {
                    if(!clickHeld) {
                        eyeShift?.invoke(if(axis>0f) 1 else -1)
                        clickHeld=true
                    }
                } else clickHeld=false
                continue
            }
            if(!active) {
                if(holdStartMs==0L) holdStartMs=nowMs
                if(!stickActive && nowMs-holdStartMs<TRIGGER_HOLD_MS) continue
                active=true
                val base=latest
                curYaw=base.yaw.toFloat(); tgtYaw=curYaw
                curPitch=base.pitch.toFloat(); tgtPitch=curPitch
                curRoll=base.roll.toFloat(); tgtRoll=curRoll
                curZoom=base.zoom.toFloat(); tgtZoom=curZoom
                curDist=base.decimeters.toFloat(); tgtDist=curDist
                curSway=base.swayCm.toFloat(); tgtSway=curSway
                dragRight=sample.rTrig
                prevAngles=runCatching {
                    val data=provider?.latestData
                    val pose=if(dragRight) data?.right else data?.left
                    pose?.rotation?.let { controllerAngles(it) }
                }.getOrNull()
            }
            // 1) Grab-and-drag + wrist roll twist while holding the index trigger (disabled while HUD is open so sliders never pull the screen).
            val nowAngles=if(!locked && (sample.lTrig || sample.rTrig)) runCatching {
                val data=provider?.latestData
                val pose=if(dragRight) data?.right else data?.left
                pose?.rotation?.let { controllerAngles(it) }
            }.getOrNull() else null
            if(nowAngles!=null && prevAngles!=null) {
                val dyaw=wrapDeltaDeg(nowAngles.yaw-prevAngles.yaw)
                val dpitch=nowAngles.pitch-prevAngles.pitch
                val droll=wrapDeltaDeg(nowAngles.roll-prevAngles.roll)
                tgtYaw=(tgtYaw-dyaw*0.90f).coerceIn(-90f,90f)
                tgtPitch=(tgtPitch+dpitch*0.90f).coerceIn(-65f,75f)
                tgtRoll=(tgtRoll+droll*0.85f).coerceIn(-45f,45f)
            }
            prevAngles=nowAngles
            // 2) Smooth frame-rate-independent thumbstick adjustments.
            // Hold Grip for clean screen pan (左右/上下平移); hold Trigger for yaw/zoom/distance/sway.
            if(dt>0f) {
                if(sample.grip && !sample.lTrig && !sample.rTrig) {
                    val panX=if(abs(rx)>=abs(lx)) rx else lx
                    val panY=if(abs(ry)>=abs(ly)) ry else ly
                    tgtSway=(tgtSway+panX*110f*dt).coerceIn(-150f,150f)
                    tgtPitch=(tgtPitch+panY*42f*dt).coerceIn(-60f,75f)
                } else {
                    tgtYaw=(tgtYaw+rx*48f*dt).coerceIn(-90f,90f)
                    tgtZoom=(tgtZoom+ry*75f*dt).coerceIn(50f,350f)
                    tgtDist=(tgtDist-ly*65f*dt).coerceIn(25f,300f)
                    tgtSway=(tgtSway+lx*105f*dt).coerceIn(-150f,150f)
                }
                val alpha=1f-kotlin.math.exp(-20f*dt)
                curYaw+=(tgtYaw-curYaw)*alpha
                curPitch+=(tgtPitch-curPitch)*alpha
                curRoll+=(tgtRoll-curRoll)*alpha
                curZoom+=(tgtZoom-curZoom)*alpha
                curDist+=(tgtDist-curDist)*alpha
                curSway+=(tgtSway-curSway)*alpha
                // True sub-degree floating-point transform update on every VSync — ZERO
                // integer stepping and ZERO Compose recomposition while dragging!
                live(curYaw,curPitch,curRoll,curZoom/100f,curDist/10f,curSway/100f)
            }
        }
    }
}

@Composable
internal fun ImmersiveShortcut(
    pose:ImmersivePose,
    full360:Boolean,
    onPose:(ImmersivePose)->Unit,
    onLive:(ImmersivePose)->Unit,
    center:()->Unit,
    onEyeShift:((Int)->Unit)?=null,
    dragLocked:Boolean=false
) {
    val latest by rememberUpdatedState(pose)
    val update by rememberUpdatedState(onPose)
    val live by rememberUpdatedState(onLive)
    val recenter by rememberUpdatedState(center)
    val is360 by rememberUpdatedState(full360)
    val eyeShift by rememberUpdatedState(onEyeShift)
    val locked by rememberUpdatedState(dragLocked)
    val input=remember { AtomicReference<TriggerStick?>() }
    val provider=remember { runCatching { ControllerTrackingProvider() }.getOrNull() }
    DisposableEffect(provider) {
        val listener=ControllerTrackingProvider.ControllerActionListener { a ->
            val lTrig=a.left.triggerPressed
            val rTrig=a.right.triggerPressed
            val grip=a.left.gripPressed || a.right.gripPressed
            val aHeld=a.right.aButtonPressed
            if(!lTrig && !rTrig && !grip && !aHeld) {
                input.set(null)
            } else {
                val l=a.left.thumbstickValue
                val r=a.right.thumbstickValue
                input.set(TriggerStick(
                    SystemClock.elapsedRealtime(),
                    l.x,l.y,r.x,r.y,lTrig,rTrig,
                    a.left.thumbstickPressed || a.right.thumbstickPressed,
                    grip,
                    aHeld
                ))
            }
        }
        runCatching { provider?.addControllerActionListener(listener);provider?.start() }
        onDispose { runCatching { provider?.removeControllerActionListener(listener);provider?.stop() } }
    }
    LaunchedEffect(provider) {
        var lastNanos=0L
        var active=false
        var holdStartMs=0L
        var clickHeld=false
        var prevAngles:ControllerEuler?=null
        var dragRight=true
        var cur=ImmersivePose()
        var tgt=ImmersivePose()
        while(true) {
            val now=withFrameNanos { it }
            val dt=if(lastNanos==0L) 0f else ((now-lastNanos)/1e9f).coerceIn(0f,.05f)
            lastNanos=now
            val nowMs=SystemClock.elapsedRealtime()
            val sample=input.get()
            if(locked) {
                if(active) { active=false; prevAngles=null; clickHeld=false }
                holdStartMs=0L
                continue
            }
            if(sample==null || nowMs-sample.time>200) {
                if(active) {
                    update(tgt.bounded(is360))
                    active=false
                    prevAngles=null
                    clickHeld=false
                }
                holdStartMs=0L
                continue
            }
            if(sample.recenter) {
                if(!clickHeld) {
                    cur=ImmersivePose()
                    tgt=ImmersivePose()
                    update(cur)
                    recenter()
                }
                clickHeld=true
                holdStartMs=0L
                continue
            }
            clickHeld=false
            val lx=deadzone(sample.lx)
            val ly=deadzone(sample.ly)
            val rx=deadzone(sample.rx)
            val ry=deadzone(sample.ry)
            val stickActive=lx!=0f || ly!=0f || rx!=0f || ry!=0f
            // Hold A + stick X to step 3D horizontal eye convergence (左右瞳距) in VR180/360.
            if(sample.aHeld && !sample.lTrig && !sample.rTrig && !sample.grip) {
                val axis=if(abs(rx)>=abs(lx)) rx else lx
                if(abs(axis)>0.45f) {
                    if(!clickHeld) {
                        eyeShift?.invoke(if(axis>0f) 1 else -1)
                        clickHeld=true
                    }
                } else clickHeld=false
                continue
            }
            if(!active) {
                if(holdStartMs==0L) holdStartMs=nowMs
                if(!stickActive && nowMs-holdStartMs<TRIGGER_HOLD_MS) continue
                active=true
                cur=latest
                tgt=latest
                dragRight=sample.rTrig
                prevAngles=runCatching {
                    val data=provider?.latestData
                    val p=if(dragRight) data?.right else data?.left
                    p?.rotation?.let { controllerAngles(it) }
                }.getOrNull()
            }
            // 1) Grab-and-drag view by waving/rotating the controller while holding index trigger (disabled while HUD is open).
            val nowAngles=if(!locked && (sample.lTrig || sample.rTrig)) runCatching {
                val data=provider?.latestData
                val p=if(dragRight) data?.right else data?.left
                p?.rotation?.let { controllerAngles(it) }
            }.getOrNull() else null
            if(nowAngles!=null && prevAngles!=null) {
                val dyaw=wrapDeltaDeg(nowAngles.yaw-prevAngles.yaw)
                val dpitch=nowAngles.pitch-prevAngles.pitch
                tgt=tgt.copy(yaw=tgt.yaw-dyaw*0.90f,pitch=tgt.pitch+dpitch*0.90f).bounded(is360)
            }
            prevAngles=nowAngles
            // 2) Smooth frame-rate-independent thumbstick zoom/pan/move/rotate.
            if(dt>0f) {
                tgt=tgt.copy(
                    yaw=tgt.yaw-rx*48f*dt,
                    zoom=tgt.zoom+ry*1.05f*dt,
                    swayX=tgt.swayX+lx*3.4f*dt,
                    moveZ=tgt.moveZ+ly*4.8f*dt
                ).bounded(is360)
                val alpha=1f-kotlin.math.exp(-20f*dt)
                cur=ImmersivePose(
                    yaw=cur.yaw+(tgt.yaw-cur.yaw)*alpha,
                    pitch=cur.pitch+(tgt.pitch-cur.pitch)*alpha,
                    swayX=cur.swayX+(tgt.swayX-cur.swayX)*alpha,
                    moveZ=cur.moveZ+(tgt.moveZ-cur.moveZ)*alpha,
                    zoom=cur.zoom+(tgt.zoom-cur.zoom)*alpha
                ).bounded(is360)
                // ZERO Compose recomposition during drag; state commits on trigger release.
                live(cur)
            }
        }
    }
}