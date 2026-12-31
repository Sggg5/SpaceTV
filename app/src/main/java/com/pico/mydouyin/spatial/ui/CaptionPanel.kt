package com.pico.mydouyin.spatial.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap

import com.pico.mydouyin.spatial.player.TrackOption
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.mydouyin.spatial.player.CaptionMode
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField

@Composable
internal fun CaptionOptions() {
    val engine=SpatialAppStore.playbackEngine
    val tracks=engine.mediaTracks
    val captions=engine.captions
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        val external=SpatialAppStore.playbackEngine.smbCaptions
        val preference=engine.trackPreference
        var ai by remember { mutableStateOf(captions.mode!=CaptionMode.OFF) }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            SourceChoice("字幕 / 音轨",!ai) { ai=false }
            SourceChoice("AI 听译",ai) { ai=true }
            SourceChoice("关闭字幕",!tracks.embedded && external.selected==null && captions.mode==CaptionMode.OFF) {
                preference.subtitle()
            }
            SourceChoice("自动匹配") {
                preference.subtitle(auto=true)
                ai=false
            }
        }
        if(!ai) {
            TrackRow("音轨",tracks.audio,preference::audio)
            TrackRow("内封字幕",tracks.text) { option ->
                preference.subtitle(track=option)
            }
        }
        if(!ai && external.video!=null) {
            LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                item { Text("SMB 外挂",color=GlassInk) }
                items(external.files,key={it.name}) { file ->
                    SourceChoice(file.label,external.selected==file) {
                        preference.subtitle(file=file)
                    }
                }
                if(external.status.isNotEmpty()) item { Text(external.status,color=GlassSecondary) }
            }
        }
        if(ai) {
            var showDeepSeek by remember { mutableStateOf(false) }
            Text("优先顺序：DeepSeek（若已配置并开启）→ 本机离线模型 → MyMemory",color=GlassSecondary)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("已预读 ${captions.aheadMs/1000} 秒",color=GlassSecondary,modifier=Modifier.align(Alignment.CenterVertically))
                SourceChoice(if(captions.japaneseSpeech) "原声 · 日语" else "原声 · 自动",captions.japaneseSpeech) {
                    captions.languages(speech=!captions.japaneseSpeech)
                }
                SourceChoice(if(captions.japaneseTarget) "译成 · 日文" else "译成 · 中文",captions.japaneseTarget) {
                    captions.languages(target=!captions.japaneseTarget)
                }
                SourceChoice(if(captions.contextAware) "上下文 · 开" else "上下文 · 关",captions.contextAware) {
                    captions.updateContextAware(!captions.contextAware)
                }
                SourceChoice(
                    when {
                        !captions.deepseekConfigured -> "DeepSeek · 配置"
                        captions.deepseekEnabled -> "DeepSeek · 开"
                        else -> "DeepSeek · 关"
                    },
                    captions.deepseekEnabled && captions.deepseekConfigured,
                ) {
                    if(captions.deepseekConfigured && !showDeepSeek) {
                        captions.toggleDeepSeek(!captions.deepseekEnabled)
                    } else {
                        showDeepSeek=!showDeepSeek
                    }
                }
                if(captions.deepseekConfigured) {
                    SourceChoice("改密钥",showDeepSeek) { showDeepSeek=!showDeepSeek }
                }
            }
            if(showDeepSeek) {
                var keyInput by remember(captions.deepseekApiKey) { mutableStateOf(captions.deepseekApiKey) }
                var modelInput by remember(captions.deepseekModel) { mutableStateOf(captions.deepseekModel) }
                val clipCtx=androidx.compose.ui.platform.LocalContext.current
                Column(
                    Modifier.fillMaxWidth().background(Color.Black.copy(alpha=.25f),RoundedCornerShape(10.dp)).padding(10.dp),
                    verticalArrangement=Arrangement.spacedBy(6.dp),
                ) {
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            TextField(
                                value=keyInput,
                                onValueChange={ keyInput=it },
                                singleLine=true,
                                visualTransformation=PasswordVisualTransformation(),
                                placeholder={ Text("输入 DeepSeek API Key（仅保存在本机）",color=GlassSecondary) },
                                modifier=Modifier.fillMaxWidth(),
                            )
                        }
                        SourceChoice("粘贴") {
                            val cm=clipCtx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            val pasted=cm?.primaryClip?.getItemAt(0)?.coerceToText(clipCtx)?.toString()?.trim().orEmpty()
                            if(pasted.isNotEmpty()) keyInput=pasted
                        }
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            TextField(
                                value=modelInput,
                                onValueChange={ modelInput=it },
                                singleLine=true,
                                placeholder={ Text("模型名，默认 deepseek-chat",color=GlassSecondary) },
                            )
                        }
                        SourceChoice("保存并启用",true) {
                            captions.updateDeepSeekConfig(apiKey=keyInput,model=modelInput,enabled=true)
                            SpatialAppStore.showToast(if(keyInput.isNotBlank()) "已保存 DeepSeek 配置" else "API Key 为空")
                            if(keyInput.isNotBlank()) showDeepSeek=false
                        }
                        if(captions.deepseekConfigured) {
                            SourceChoice("清除密钥") {
                                keyInput=""
                                captions.clearDeepSeekKey()
                                SpatialAppStore.showToast("已清除 DeepSeek 密钥")
                            }
                        }
                    }
                    Text("密钥仅存本机 SharedPreferences，不会上传至仓库；失败自动回退离线模型 / MyMemory。",color=GlassSecondary)
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                CaptionMode.entries.forEach { mode ->
                    SourceChoice(mode.label,captions.mode==mode && external.selected==null && !tracks.embedded) {
                        preference.subtitle(mode=mode)
                    }
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                SourceChoice(if(captions.speakEnabled) "语音朗读 · 开" else "语音朗读 · 关",captions.speakEnabled) {
                    captions.updateSpeakEnabled(!captions.speakEnabled)
                }
                if(captions.speakEnabled) {
                    SourceChoice("语速 · ${captions.speakSpeed}x") {
                        captions.cycleSpeakSpeed()
                    }
                    SourceChoice("音色 · ${captions.speakVoiceLabel}") {
                        captions.cycleSpeakVoice()
                    }
                    SourceChoice(if(captions.duckVideoAudio) "原声压低 · 开" else "原声压低 · 关",captions.duckVideoAudio) {
                        captions.updateDuckVideoAudio(!captions.duckVideoAudio)
                    }
                }
            }
            if(captions.speakStatus.isNotEmpty()) {
                Text(captions.speakStatus,color=GlassSecondary)
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            SourceChoice("无背景",captions.backgroundIndex==0) {
                captions.appearance(background=if(captions.backgroundIndex==0) 2 else 0)
            }
            SourceChoice(listOf("底色","浅背景","半透背景","黑背景")[captions.backgroundIndex]) {
                captions.appearance(background=captions.backgroundIndex%3+1)
            }
            SourceChoice("字号 · "+listOf("小","中","大","特大")[captions.sizeIndex]) {
                captions.appearance(size=(captions.sizeIndex+1)%4)
            }
            SourceChoice("位置 · "+listOf("上","中","下")[captions.positionIndex]) {
                captions.appearance(position=(captions.positionIndex+1)%3)
            }
            SourceChoice("恢复默认") { captions.appearance(1,2,2) }
        }
    }
}

@Composable
internal fun CaptionLine(modifier:Modifier=Modifier,immersive:Boolean=false) {
    val engine=SpatialAppStore.playbackEngine
    val tracks=engine.mediaTracks
    val captions=engine.captions
    if(tracks.embedded && tracks.cues.any { it.bitmap!=null }) {
        Column(modifier,horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            tracks.cues.mapNotNull { it.bitmap }.forEach { bitmap ->
                Image(bitmap.asImageBitmap(),null,Modifier.fillMaxWidth(listOf(.45f,.60f,.75f,.90f)[captions.sizeIndex]).heightIn(max=140.dp))
            }
        }
        return
    }
    val text=if(tracks.embedded) tracks.cues.mapNotNull { it.text?.toString() }.distinct().joinToString("\n")
        else if(captions.mode==CaptionMode.OFF) SpatialAppStore.playbackEngine.smbCaptions.line
        else listOf(captions.line,captions.status).filter { it.isNotEmpty() }.joinToString("\n")
    if(text.isBlank()) return
    val size=(if(immersive) listOf(17,21,26,32) else listOf(21,26,32,38))[captions.sizeIndex]
    val alpha=listOf(0f,.32f,.65f,1f)[captions.backgroundIndex]
    val plate=if(alpha==0f) Modifier else Modifier.background(Color.Black.copy(alpha=alpha),RoundedCornerShape(12.dp))
    Box(modifier,contentAlignment=Alignment.Center) {
        Text(text,color=Color(0xFFEAEAEA),fontSize=size.sp,lineHeight=(size+6).sp,textAlign=TextAlign.Center,
            modifier=plate.padding(horizontal=16.dp,vertical=6.dp))
    }
}






@Composable
private fun TrackRow(title:String,options:List<TrackOption>,choose:(TrackOption)->Unit) {
    LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
        item { Text(title,color=GlassInk) }
        if(options.isEmpty()) item { Text("暂无",color=GlassSecondary) }
        items(options) { option ->
            if(option.supported) SourceChoice(option.label,option.selected) { choose(option) }
            else Text(option.label+" · 不支持",color=GlassSecondary)
        }
    }
}


