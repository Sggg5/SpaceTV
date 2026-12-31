package com.pico.mydouyin.spatial.player

import android.content.Context
import androidx.compose.runtime.*
import androidx.media3.common.*
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.source.MediaSource
import com.k2fsa.sherpa.onnx.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal enum class CaptionMode(val label:String) {
    OFF("关闭"), LOCAL("本地听写"), BOTH("双语"), TRANSLATED("仅译文")
}

internal class LiveCaptions(
    private val context:Context,
    private val scope:CoroutineScope,
    private val onDuckChanged:(Boolean)->Unit = {},
) {
    private val preferences=context.getSharedPreferences("caption_appearance",Context.MODE_PRIVATE)
    var mode by mutableStateOf(runCatching { CaptionMode.valueOf(preferences.getString("mode",CaptionMode.OFF.name).orEmpty()) }.getOrDefault(CaptionMode.OFF))
        private set
    var line by mutableStateOf("")
        private set
    var status by mutableStateOf("")
        private set
    var japaneseSpeech by mutableStateOf(preferences.getBoolean("ja_speech",false))
        private set
    var japaneseTarget by mutableStateOf(preferences.getBoolean("ja_target",false))
        private set
    var sizeIndex by mutableIntStateOf(preferences.getInt("size",1).coerceIn(0,3))
        private set
    var backgroundIndex by mutableIntStateOf(preferences.getInt("background",2).coerceIn(0,3))
        private set
    var positionIndex by mutableIntStateOf(preferences.getInt("position",2).coerceIn(0,2))
        private set
    var speakEnabled by mutableStateOf(preferences.getBoolean("speak_enabled",false))
        private set
    var speakSpeed by mutableFloatStateOf(preferences.getFloat("speak_speed",1.15f).coerceIn(0.9f,1.5f))
        private set
    var speakVoiceIndex by mutableIntStateOf(preferences.getInt("speak_voice",0).coerceIn(0,CaptionSpeaker.VOICES.lastIndex))
        private set
    var duckVideoAudio by mutableStateOf(preferences.getBoolean("duck_video",true))
        private set
    var contextAware by mutableStateOf(preferences.getBoolean("context_aware",true))
        private set
    fun updateContextAware(enabled:Boolean) {
        contextAware=enabled
        preferences.edit().putBoolean("context_aware",enabled).apply()
    }
    var deepseekEnabled by mutableStateOf(preferences.getBoolean("deepseek_enabled",false))
        private set
    var deepseekApiKey by mutableStateOf(preferences.getString("deepseek_api_key","").orEmpty())
        private set
    var deepseekBaseUrl by mutableStateOf(preferences.getString("deepseek_base_url",DEFAULT_DEEPSEEK_URL).orEmpty().ifBlank { DEFAULT_DEEPSEEK_URL })
        private set
    var deepseekModel by mutableStateOf(preferences.getString("deepseek_model",DEFAULT_DEEPSEEK_MODEL).orEmpty().ifBlank { DEFAULT_DEEPSEEK_MODEL })
        private set
    val deepseekConfigured:Boolean get() = deepseekApiKey.isNotBlank()
    fun updateDeepSeekConfig(apiKey:String,baseUrl:String=deepseekBaseUrl,model:String=deepseekModel,enabled:Boolean=apiKey.isNotBlank()) {
        val cleanKey=apiKey.trim()
        val cleanUrl=baseUrl.trim().ifBlank { DEFAULT_DEEPSEEK_URL }
        val cleanModel=model.trim().ifBlank { DEFAULT_DEEPSEEK_MODEL }
        deepseekApiKey=cleanKey
        deepseekBaseUrl=cleanUrl
        deepseekModel=cleanModel
        deepseekEnabled=enabled && cleanKey.isNotBlank()
        preferences.edit()
            .putString("deepseek_api_key",cleanKey)
            .putString("deepseek_base_url",cleanUrl)
            .putString("deepseek_model",cleanModel)
            .putBoolean("deepseek_enabled",deepseekEnabled)
            .apply()
    }
    fun toggleDeepSeek(enabled:Boolean) {
        deepseekEnabled=enabled && deepseekApiKey.isNotBlank()
        preferences.edit().putBoolean("deepseek_enabled",deepseekEnabled).apply()
    }
    fun clearDeepSeekKey() {
        deepseekApiKey=""
        deepseekEnabled=false
        preferences.edit().remove("deepseek_api_key").putBoolean("deepseek_enabled",false).apply()
    }
    suspend fun testDeepSeekConnection(
        apiKey:String=deepseekApiKey,
        baseUrl:String=deepseekBaseUrl,
        model:String=deepseekModel,
    ):Result<String> = withContext(Dispatchers.IO) {
        val cleanKey=apiKey.trim()
        val cleanUrl=baseUrl.trim().ifBlank { DEFAULT_DEEPSEEK_URL }
        val cleanModel=model.trim().ifBlank { DEFAULT_DEEPSEEK_MODEL }
        if(cleanKey.isBlank()) return@withContext Result.failure(IllegalArgumentException("API Key 为空"))
        runCatching {
            val start=System.currentTimeMillis()
            val messages=JSONArray()
                .put(JSONObject().put("role","system").put("content","只输出中文译文，不要解释。"))
                .put(JSONObject().put("role","user").put("content","Hello"))
            val payload=JSONObject()
                .put("model",cleanModel)
                .put("messages",messages)
                .put("temperature",0.0)
                .put("max_tokens",16)
                .put("stream",false)
            val req=Request.Builder()
                .url(cleanUrl)
                .header("Authorization","Bearer $cleanKey")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            http.newCall(req).execute().use { resp ->
                if(!resp.isSuccessful) {
                    val hint=when(resp.code) {
                        401 -> "密钥无效或已过期"
                        402 -> "账户余额不足"
                        404 -> "接口地址或模型名不存在"
                        429 -> "请求过于频繁"
                        else -> "请求失败"
                    }
                    error("HTTP ${resp.code}：$hint")
                }
                val content=JSONObject(resp.body?.string().orEmpty())
                    .optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    ?.trim()
                    .orEmpty()
                val ms=System.currentTimeMillis()-start
                "连接成功（${ms}ms）：${content.ifBlank { "OK" }}"
            }
        }
    }
    private val contextHistory=ArrayDeque<Pair<String,String>>(4)
    private fun recordContext(source:String,translated:String) {
        if(source.isBlank() || translated.isBlank()) return
        synchronized(contextHistory) {
            if(contextHistory.size>=3) contextHistory.removeFirst()
            contextHistory.addLast(source to translated)
        }
    }
    private fun snapshotContext():List<Pair<String,String>> = synchronized(contextHistory) { contextHistory.toList() }
    companion object {
        const val DEFAULT_DEEPSEEK_URL="https://api.deepseek.com/chat/completions"
        const val DEFAULT_DEEPSEEK_MODEL="deepseek-chat"
        private val JSON_MEDIA="application/json; charset=utf-8".toMediaType()
    }
    val speakStatus:String get() = speaker.status
    val speakVoiceLabel:String get() = CaptionSpeaker.VOICES[speakVoiceIndex].first
    private val speaker=CaptionSpeaker(context,scope) { ducking -> onDuckChanged(ducking && duckVideoAudio) }
    private var lastSpokenCue:Cue?=null
    fun updateSpeakEnabled(enabled:Boolean) {
        speakEnabled=enabled
        preferences.edit().putBoolean("speak_enabled",enabled).apply()
        if(enabled) speaker.ensureReady() else speaker.stopSpeaking()
    }
    fun cycleSpeakSpeed() {
        val steps=listOf(1.0f,1.15f,1.3f,1.5f)
        val idx=steps.indexOfFirst { kotlin.math.abs(it-speakSpeed)<0.03f }
        speakSpeed=steps[(idx+1)%steps.size]
        preferences.edit().putFloat("speak_speed",speakSpeed).apply()
    }
    fun cycleSpeakVoice() {
        speakVoiceIndex=(speakVoiceIndex+1)%CaptionSpeaker.VOICES.size
        preferences.edit().putInt("speak_voice",speakVoiceIndex).apply()
    }
    fun updateDuckVideoAudio(enabled:Boolean) {
        duckVideoAudio=enabled
        preferences.edit().putBoolean("duck_video",enabled).apply()
        if(!enabled) onDuckChanged(false)
    }
    fun pauseSpeech() { speaker.stopSpeaking() }
    fun appearance(size:Int=sizeIndex,background:Int=backgroundIndex,position:Int=positionIndex) {
        sizeIndex=size
        backgroundIndex=background
        positionIndex=position
        preferences.edit().putInt("size",size).putInt("background",background).putInt("position",position).apply()
    }
    var aheadMs by mutableLongStateOf(0L)
        private set
    private var player:ExoPlayer?=null
    private var factory:(()->MediaSource)?=null
    private var reader:ExoPlayer?=null
    private var batch:Job?=null
    private var resume=false
    private var readyUntil=0L
    private var complete=false
    private var deadline=0L
    private val http=OkHttpClient.Builder().callTimeout(6,TimeUnit.SECONDS).build()
    private val cache=android.util.LruCache<String,String>(200)
    private val offlineMt=OfflineTranslator(OfflineTranslator.defaultRoot(context))
    private val slots=Semaphore(3)
    private class Cue(val start:Long,val end:Long,val text:String) {
        var translation=""
        var pending=false
        var failed=false
    }
    private val cues=mutableListOf<Cue>()
    private val models=kotlinx.coroutines.sync.Mutex()
    private var model:OfflineRecognizer?=null
    private var loadedLanguage=""
    @Volatile private var cursor=0L

    fun languages(speech:Boolean=japaneseSpeech,target:Boolean=japaneseTarget) {
        if(speech==japaneseSpeech && target==japaneseTarget) return
        japaneseSpeech=speech
        japaneseTarget=target
        preferences.edit().putBoolean("ja_speech",speech).putBoolean("ja_target",target).apply()
        restart(cursor)
    }
    fun select(value:CaptionMode) {
        if(mode==value && reader!=null) return
        mode=value
        preferences.edit().putString("mode",value.name).apply()
        restart(player?.currentPosition ?: 0)
    }
    fun restoreMode(value:CaptionMode) {
        mode=value
        preferences.edit().putString("mode",value.name).apply()
    }
    fun refreshAudio() { seek(player?.currentPosition ?: 0L) }
    fun bind(main:ExoPlayer,live:Boolean,source:()->MediaSource) {
        player=main
        factory=if(live) null else source
        resume=false
        restart(main.currentPosition)
    }
    fun stop() {
        resume=false
        player=null
        factory=null
        speaker.stopSpeaking()
        select(CaptionMode.OFF)
    }
    fun cancelResume() { resume=false }
    fun seek(ms:Long) { if(mode!=CaptionMode.OFF) restart(ms) }
    private fun resumeIfNeeded() {
        if(resume) { resume=false;player?.play() }
    }
    private fun clear() {
        batch?.cancel()
        batch=null
        http.dispatcher.cancelAll()
        reader?.release()
        reader=null
        line=""
        status=""
        cues.clear()
        synchronized(contextHistory) { contextHistory.clear() }
        lastSpokenCue=null
        speaker.stopSpeaking()
        complete=false
        aheadMs=0
    }
    private fun restart(from:Long) {
        clear()
        cursor=from.coerceAtLeast(0)
        readyUntil=cursor
        if(mode==CaptionMode.OFF || factory==null) {
            if(mode!=CaptionMode.OFF && player!=null) status="直播无法提前听译"
            speaker.stopSpeaking()
            resumeIfNeeded()
            scope.launch(Dispatchers.Default) {
                models.lock()
                try { model?.release();model=null } finally { models.unlock() }
            }
            return
        }
        val main=player ?: return
        // Non-blocking: never pause the video while waiting for subtitles to be generated.
        resume=false
        status=""
        deadline=0L
        val audio=Channel<SpeechChunk>(Channel.UNLIMITED)
        val start=cursor
        val renderer=CaptionReader(context,start,{cursor+19000}) { audio.trySend(it) }
        val task=scope.launch(Dispatchers.Main) {
            try {
                val language=if(japaneseSpeech) "ja" else "auto"
                for(chunk in audio) {
                    if(chunk.last) { complete=true;break }
                    val samples=chunk.audio
                    if(samples!=null) {
                        val (text,lang)=withContext(Dispatchers.Default) { recognize(samples,language) }
                        if(text.isNotEmpty()) {
                            val prevCue=cues.lastOrNull()
                            val cue=Cue(chunk.start,chunk.end,text)
                            cues.add(cue)
                            if(mode!=CaptionMode.LOCAL) translate(cue,lang,prevCue)
                        }
                    }
                    readyUntil=chunk.end
                }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { fail(e) }
            catch(e:LinkageError) { fail(e) }
        }
        batch=task
        try {
            val exo=ExoPlayer.Builder(context,renderer)
                .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1000,5000,250,500).build()).build()
            reader=exo
            exo.trackSelectionParameters=main.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true).build()
            exo.addListener(object:Player.Listener {
                override fun onPlayerError(error:PlaybackException) { if(reader===exo) fail(error) }
                override fun onTracksChanged(tracks:Tracks) {
                    if(reader===exo && !tracks.isEmpty && !tracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
                        fail(IllegalStateException("No decodable audio"))
                }
            })
            exo.setMediaSource(checkNotNull(factory).invoke(),start)
            exo.prepare()
            exo.play()
        } catch(e:Exception) { fail(e) }
    }
    private fun fail(e:Throwable) {
        android.util.Log.w("LiveCaptions","Ahead reader failed: "+e.javaClass.simpleName)
        clear()
        status="无法预读音轨，请重试或切换片源"
        resumeIfNeeded()
    }
    fun tick(position:Long) {
        cursor=position
        if(reader==null) return
        val limit=cues.firstOrNull { it.pending }?.start ?: readyUntil
        aheadMs=(limit-position).coerceAtLeast(0)
        cues.removeAll { it.end<position-2000 }
        val cue=cues.firstOrNull { position>=it.start && position<it.end }
        status=if(cue?.failed==true) "翻译暂不可用，显示原文" else ""
        line=when {
            cue==null -> ""
            cue.translation.isBlank() -> cue.text
            mode==CaptionMode.TRANSLATED -> cue.translation
            else -> cue.text+"\n"+cue.translation
        }
        if(!speakEnabled || japaneseTarget || mode==CaptionMode.OFF) {
            return
        }
        if(player?.isPlaying!=true) {
            speaker.stopSpeaking()
            return
        }
        if(cue!=null && cue!==lastSpokenCue) {
            val spoken=when {
                cue.translation.isNotBlank() -> cue.translation
                mode==CaptionMode.LOCAL -> cue.text
                else -> ""
            }
            if(spoken.isNotBlank()) {
                lastSpokenCue=cue
                val sid=CaptionSpeaker.VOICES[speakVoiceIndex].second
                speaker.speak(spoken,sid,speakSpeed,(cue.end-position).coerceAtLeast(800L))
            }
        }
    }
    private suspend fun recognize(samples:FloatArray,source:String):Pair<String,String> {
        models.lock()
        try {
            if(loadedLanguage!=source) { model?.release();model=null }
            val recognizer=model ?: load(source).also { model=it;loadedLanguage=source }
            val stream=recognizer.createStream()
            try {
                stream.acceptWaveform(samples,16000)
                recognizer.decode(stream)
                val result=recognizer.getResult(stream)
                val raw=result.text.replace(Regex("<\\|[^>]+\\|>"),"").trim()
                val tag=result.lang.trim('<','>','|').lowercase()
                val lang=when {
                    source=="ja" || raw.any { it in 'ぁ'..'ヿ' } || tag=="ja" -> "ja"
                    raw.any { it in '가'..'힣' } -> "ko"
                    raw.any { it in '一'..'龥' } -> "zh-CN"
                    else -> "en"
                }
                return (if(lang=="ja") raw.replace(Regex("(?<=[ぁ-ヿ一-龥]) +(?=[ぁ-ヿ一-龥])"),"") else raw) to lang
            } finally { stream.release() }
        } finally { models.unlock() }
    }
    private fun load(source:String):OfflineRecognizer {
        val cfg=OfflineRecognizerConfig()
        cfg.modelConfig.apply {
            numThreads=2
            tokens="sensevoice/tokens.txt"
            senseVoice=OfflineSenseVoiceModelConfig().apply {
                model="sensevoice/model.int8.onnx"
                language=source
                useInverseTextNormalization=true
            }
        }
        return OfflineRecognizer(context.assets,cfg)
    }
    private fun endsSentence(text:String):Boolean {
        val last=text.trimEnd().lastOrNull() ?: return true
        return last in setOf('。','！','？','.','!','?','…')
    }
    private fun shouldStitchContext(prev:Cue?,current:Cue):Boolean {
        if(!contextAware || prev==null) return false
        val gap=current.start-prev.end
        if(gap<0 || gap>1600L) return false
        if(prev.text.length>64 || current.text.length>80) return false
        return !endsSentence(prev.text) || (current.text.length<=14 && gap<=1200L)
    }
    private fun extractTailSegment(raw:String):String? {
        val parts=raw.split(Regex("\\s*[／/｜|]\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
        return if(parts.size>=2) parts.last() else null
    }
    private fun CoroutineScope.translate(cue:Cue,lang:String,prevCue:Cue?) {
        val target=if(japaneseTarget) "ja" else "zh-CN"
        if(lang==target) return
        val stitched=if(shouldStitchContext(prevCue,cue)) prevCue else null
        val key=if(stitched!=null) "$lang/$target/ctx:${stitched.text.hashCode()}/${cue.text}" else "$lang/$target/"+cue.text
        cache.get(key)?.let {
            cue.translation=it
            if(speakEnabled && !japaneseTarget && it.isNotBlank()) {
                speaker.prefetch(it,CaptionSpeaker.VOICES[speakVoiceIndex].second,speakSpeed)
            }
            return
        }
        cue.pending=true
        launch {
            try {
                // 1) Prefer DeepSeek API with rolling multi-turn context when configured & enabled.
                if(deepseekEnabled && deepseekApiKey.isNotBlank()) {
                    val dsResult=runCatching {
                        slots.withPermit {
                            translateWithDeepSeek(cue.text,lang,target,if(contextAware) snapshotContext() else emptyList())
                        }
                    }.getOrNull()
                    if(!dsResult.isNullOrBlank()) {
                        recordContext(cue.text,dsResult)
                        cache.put(key,dsResult)
                        if(dsResult!=cue.text) {
                            cue.translation=dsResult
                            if(speakEnabled && !japaneseTarget) {
                                speaker.prefetch(dsResult,CaptionSpeaker.VOICES[speakVoiceIndex].second,speakSpeed)
                            }
                        }
                        return@launch
                    }
                }
                // 2) Prefer local offline MarianMT (ja-zh / en-zh) when translating to Chinese.
                if(!japaneseTarget) {
                    val pair=OfflineTranslator.detectSourcePair(cue.text,japaneseSpeech)
                    if(offlineMt.hasModel(pair)) {
                        val localResult=withContext(Dispatchers.Default) {
                            if(stitched!=null) {
                                val combined="${stitched.text} / ${cue.text}"
                                val out=offlineMt.translate(combined,pair)
                                val tail=out?.let { extractTailSegment(it) }
                                if(!tail.isNullOrBlank()) tail else offlineMt.translate(cue.text,pair)
                            } else {
                                offlineMt.translate(cue.text,pair)
                            }
                        }
                        if(!localResult.isNullOrBlank()) {
                            recordContext(cue.text,localResult)
                            cache.put(key,localResult)
                            if(localResult!=cue.text) {
                                cue.translation=localResult
                                if(speakEnabled && !japaneseTarget) {
                                    speaker.prefetch(localResult,CaptionSpeaker.VOICES[speakVoiceIndex].second,speakSpeed)
                                }
                            }
                            return@launch
                        }
                    }
                }
                slots.withPermit {
                    suspend fun queryOnline(q:String):String {
                        val url="https://api.mymemory.translated.net/get".toHttpUrl().newBuilder()
                            .addQueryParameter("langpair","$lang|$target").addQueryParameter("q",q).build()
                        val call=http.newCall(Request.Builder().url(url).build())
                        return withContext(Dispatchers.IO) {
                            call.execute().use { response ->
                                check(response.isSuccessful)
                                val json=JSONObject(response.body!!.string())
                                check(json.optInt("responseStatus")==200 && !json.optBoolean("quotaFinished"))
                                val value=json.getJSONObject("responseData").getString("translatedText")
                                android.text.Html.fromHtml(value,0).toString().trim().also { check(it.isNotEmpty()) }
                            }
                        }
                    }
                    val translated=if(stitched!=null) {
                        val combined=queryOnline("${stitched.text} / ${cue.text}")
                        extractTailSegment(combined) ?: queryOnline(cue.text)
                    } else {
                        queryOnline(cue.text)
                    }
                    recordContext(cue.text,translated)
                    cache.put(key,translated)
                    if(translated!=cue.text) {
                        cue.translation=translated
                        if(speakEnabled && !japaneseTarget) {
                            speaker.prefetch(translated,CaptionSpeaker.VOICES[speakVoiceIndex].second,speakSpeed)
                        }
                    }
                }
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { cue.failed=true }
            finally { cue.pending=false }
        }
    }
    private suspend fun translateWithDeepSeek(
        text:String,
        sourceLang:String,
        targetLang:String,
        history:List<Pair<String,String>>,
    ):String? = withContext(Dispatchers.IO) {
        val targetName=if(targetLang=="ja") "日语" else "简体中文"
        val systemPrompt="你是实时视频字幕翻译助手。结合上文语境、人称和语气，把当前字幕自然准确地翻译成$targetName。只输出当前句的最终译文，不要解释、不要加引号或序号。"
        val messages=JSONArray().put(JSONObject().put("role","system").put("content",systemPrompt))
        val userContent=buildString {
            if(history.isNotEmpty()) {
                append("上文参考：\n")
                history.forEach { (src,dst) ->
                    append("- ").append(src).append(" => ").append(dst).append('\n')
                }
                append('\n')
            }
            append("当前字幕（").append(sourceLang).append("）：").append(text)
        }
        messages.put(JSONObject().put("role","user").put("content",userContent))
        val payload=JSONObject()
            .put("model",deepseekModel)
            .put("messages",messages)
            .put("temperature",0.2)
            .put("max_tokens",96)
            .put("stream",false)
        val req=Request.Builder()
            .url(deepseekBaseUrl)
            .header("Authorization","Bearer $deepseekApiKey")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        http.newCall(req).execute().use { resp ->
            if(!resp.isSuccessful) {
                android.util.Log.w("LiveCaptions","DeepSeek HTTP ${resp.code}")
                return@use null
            }
            val body=resp.body?.string().orEmpty()
            val json=JSONObject(body)
            val content=json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?.trim()
                ?.trim('"','“','”','「','」')
            content?.takeIf { it.isNotBlank() }
        }
    }
}



