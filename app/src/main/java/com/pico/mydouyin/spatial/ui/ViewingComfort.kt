package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text

@Composable
internal fun ViewingComfort(v:ViewSpec, change:(ViewSpec)->Unit, recenter:()->Unit, menu:String, open:(String)->Unit) {
    val eyes=v.eyes
    val stereo=v.packing!=Packing.MONO
    val minimum=when(v.projection) {
        Projection.CINEMA,Projection.FLAT,Projection.CURVED -> 50
        Projection.FISH -> 100
        else -> 80
    }
    fun zoom(n:Int) { change(v.copy(zoom=n.coerceIn(minimum,160))) }
    fun update(e:EyeCorrection) { change(v.copy(eyes=e)) }

    if(menu=="align" && stereo) {
        Text("看画面中央的物体，先左右调，再上下调。重影变明显就往反方向调。",color=GlassSecondary)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            SourceChoice("往左调") { update(eyes.copy(horizontal=(eyes.horizontal-1).coerceAtLeast(-8))) }
            Text("左右 ${eyes.horizontal}",color=GlassInk)
            SourceChoice("往右调") { update(eyes.copy(horizontal=(eyes.horizontal+1).coerceAtMost(8))) }
            SourceChoice("往下调") { update(eyes.copy(vertical=(eyes.vertical-1).coerceAtLeast(-6))) }
            Text("上下 ${eyes.vertical}",color=GlassInk)
            SourceChoice("往上调") { update(eyes.copy(vertical=(eyes.vertical+1).coerceAtMost(6))) }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            SourceChoice("撤销对齐") { update(eyes.copy(horizontal=0,vertical=0)) }
            SourceChoice("完成",true) { open("comfort") }
        }
        return
    }
    if(menu=="more" && v.projection!=Projection.CINEMA) {
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            SourceChoice("缩小") { zoom(v.zoom-5) }
            Text("${v.zoom}%",color=GlassInk)
            SourceChoice("放大") { zoom(v.zoom+5) }
            SourceChoice("左转") { change(v.copy(yaw=v.yaw-10)) }
            SourceChoice("右转") { change(v.copy(yaw=v.yaw+10)) }
            SourceChoice("完成",true) { open("comfort") }
        }
        return
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        if(v.projection==Projection.CINEMA) {
            SourceChoice("调屏") { open("screen") }
        } else if(minimum<100) SourceChoice(if(v.zoom<100) "原始大小" else "人物太近",v.zoom<100) {
            zoom(if(v.zoom<100) 100 else 90)
        }
        if(stereo && !eyes.flat) SourceChoice("调重影",eyes.horizontal!=0 || eyes.vertical!=0) { open("align") }
        SourceChoice("清晰增强",eyes.sharp) { update(eyes.copy(sharp=!eyes.sharp)) }
        if(stereo) SourceChoice("关闭立体",eyes.flat) { update(eyes.copy(flat=!eyes.flat)) }
        SourceChoice("回正") { change(v.copy(yaw=0)); recenter() }
        if(v.projection!=Projection.CINEMA) SourceChoice("更多") { open("more") }
        SourceChoice("重置") { change(v.copy(eyes=EyeCorrection(),zoom=100,yaw=0,radius=20)) }
    }
    if(eyes.flat) Text("双眼显示同一幅画面，仍可转头环看",color=GlassSecondary)
}


