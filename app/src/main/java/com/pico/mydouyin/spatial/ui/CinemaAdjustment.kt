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
    fun resetDirection() { update(latest.copy(yaw=0,pitch=0)); recenter() }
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
    Text("按住扳机时：右摇杆上下缩放、左右转视角；左摇杆前后移距离、左右晃动平移。按下摇杆回正。",color=GlassInk)
    Row(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically) {
        SourceChoice("拉近") { place(p.copy(decimeters=p.decimeters-5)) }
        Text("${p.distance} 米",color=GlassInk)
        SourceChoice("推远") { place(p.copy(decimeters=p.decimeters+5)) }
        SourceChoice("缩小") { place(p.copy(zoom=p.zoom-5)) }
        Text("${p.zoom}%",color=GlassInk)
        SourceChoice("放大") { place(p.copy(zoom=p.zoom+5)) }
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
    val bothTriggers:Boolean,
    val recenter:Boolean
)

private fun deadzone(v:Float):Float=if(abs(v)<.22f || !v.isFinite()) 0f else v

@Composable
internal fun CinemaShortcut(p:CinemaPlacement,place:(CinemaPlacement)->Unit,center:()->Unit) {
    val latest by rememberUpdatedState(p)
    val update by rememberUpdatedState(place)
    val recenter by rememberUpdatedState(center)
    val input=remember { AtomicReference<TriggerStick?>() }
    DisposableEffect(Unit) {
        val provider=runCatching { ControllerTrackingProvider() }.getOrNull()
        val listener=ControllerTrackingProvider.ControllerActionListener { a ->
            val lTrig=a.left.triggerPressed
            val rTrig=a.right.triggerPressed
            if(!lTrig && !rTrig) {
                input.set(null)
            } else {
                val l=a.left.thumbstickValue
                val r=a.right.thumbstickValue
                input.set(TriggerStick(
                    SystemClock.elapsedRealtime(),
                    l.x,l.y,r.x,r.y,
                    lTrig && rTrig,
                    a.left.thumbstickPressed || a.right.thumbstickPressed
                ))
            }
        }
        runCatching { provider?.addControllerActionListener(listener);provider?.start() }
        onDispose { runCatching { provider?.removeControllerActionListener(listener);provider?.stop() } }
    }
    LaunchedEffect(Unit) {
        var held=false
        while(true) {
            delay(55)
            val sample=input.get()
            if(sample==null) { held=false; continue }
            if(SystemClock.elapsedRealtime()-sample.time>180) continue
            if(sample.recenter) {
                if(!held) {
                    update(latest.copy(yaw=0,pitch=0,swayCm=0))
                    recenter()
                }
                held=true
                continue
            }
            held=false
            val lx=deadzone(sample.lx)
            val ly=deadzone(sample.ly)
            val rx=deadzone(sample.rx)
            val ry=deadzone(sample.ry)
            if(lx==0f && ly==0f && rx==0f && ry==0f) continue
            val yawDelta=(rx*2.5f).toInt()
            val zoomDelta=(ry*3f).toInt()
            val distDelta=(-ly*2.2f).toInt()
            val swayDelta=(lx*4f).toInt()
            val next=latest.copy(
                yaw=latest.yaw+yawDelta,
                zoom=latest.zoom+zoomDelta,
                decimeters=latest.decimeters+distDelta,
                swayCm=latest.swayCm+swayDelta
            ).bounded()
            if(next!=latest) update(next)
        }
    }
}

@Composable
internal fun ImmersiveShortcut(
    pose:ImmersivePose,
    full360:Boolean,
    onPose:(ImmersivePose)->Unit,
    center:()->Unit
) {
    val latest by rememberUpdatedState(pose)
    val update by rememberUpdatedState(onPose)
    val recenter by rememberUpdatedState(center)
    val is360 by rememberUpdatedState(full360)
    val input=remember { AtomicReference<TriggerStick?>() }
    DisposableEffect(Unit) {
        val provider=runCatching { ControllerTrackingProvider() }.getOrNull()
        val listener=ControllerTrackingProvider.ControllerActionListener { a ->
            val lTrig=a.left.triggerPressed
            val rTrig=a.right.triggerPressed
            if(!lTrig && !rTrig) {
                input.set(null)
            } else {
                val l=a.left.thumbstickValue
                val r=a.right.thumbstickValue
                input.set(TriggerStick(
                    SystemClock.elapsedRealtime(),
                    l.x,l.y,r.x,r.y,
                    lTrig && rTrig,
                    a.left.thumbstickPressed || a.right.thumbstickPressed
                ))
            }
        }
        runCatching { provider?.addControllerActionListener(listener);provider?.start() }
        onDispose { runCatching { provider?.removeControllerActionListener(listener);provider?.stop() } }
    }
    LaunchedEffect(Unit) {
        var held=false
        while(true) {
            delay(40)
            val sample=input.get()
            if(sample==null) { held=false; continue }
            if(SystemClock.elapsedRealtime()-sample.time>180) continue
            if(sample.recenter) {
                if(!held) {
                    update(ImmersivePose())
                    recenter()
                }
                held=true
                continue
            }
            held=false
            val lx=deadzone(sample.lx)
            val ly=deadzone(sample.ly)
            val rx=deadzone(sample.rx)
            val ry=deadzone(sample.ry)
            if(lx==0f && ly==0f && rx==0f && ry==0f) continue
            // Hold both triggers + right stick up/down tilts pitch; otherwise zooms in/out.
            val next=latest.copy(
                yaw=latest.yaw+rx*2.2f,
                pitch=if(sample.bothTriggers) latest.pitch+ry*1.8f else latest.pitch,
                zoom=if(sample.bothTriggers) latest.zoom else latest.zoom+ry*.035f,
                swayX=latest.swayX+lx*.14f,
                moveZ=latest.moveZ+ly*.20f
            ).bounded(is360)
            if(next!=latest) update(next)
        }
    }
}