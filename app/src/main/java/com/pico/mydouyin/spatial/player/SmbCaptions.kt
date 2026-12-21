package com.pico.mydouyin.spatial.player

import androidx.compose.runtime.*
import androidx.media3.extractor.text.Subtitle
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.ssa.SsaParser
import androidx.media3.extractor.text.subrip.SubripParser
import androidx.media3.extractor.text.webvtt.WebvttParser
import kotlinx.coroutines.*

internal data class SmbVideo(val host:SmbLocation,val path:String) {
    private val folder=path.substringBeforeLast('/')
    fun matches():List<SubtitleFile> {
        val names=host.list(folder,subtitlesOnly=true).map { it.name }
        return SubtitleMatch.find(path.substringAfterLast('/'),names)
    }

    fun read(file:SubtitleFile):Subtitle {
        val context=host.connect()
        val limit=4*1024*1024
        val raw=try {
            host.file(context,folder+"/"+file.name).use { f ->
                require(f.length() in 1..limit.toLong())
                f.inputStream.use { it.readNBytes(limit+1) }
            }
        } finally { context.close() }
        require(raw.size in 1..limit)
        val bytes=SubtitleMatch.utf8(raw)
        val parser:SubtitleParser=when(file.name.substringAfterLast('.').lowercase()) {
            "srt" -> SubripParser()
            "vtt" -> WebvttParser()
            "ass","ssa" -> SsaParser()
            else -> error("不支持的字幕格式")
        }
        return parser.parseToLegacySubtitle(bytes,0,bytes.size).also { require(it.eventTimeCount>0) }
    }
}

internal class SmbCaptions(private val scope:CoroutineScope,private val position:()->Long) {
    var files by mutableStateOf<List<SubtitleFile>>(emptyList())
        private set
    var selected by mutableStateOf<SubtitleFile?>(null)
        private set
    var line by mutableStateOf("")
        private set
    var status by mutableStateOf("")
        private set
    var video by mutableStateOf<SmbVideo?>(null)
        private set
    private var scan:Job?=null
    private var load:Job?=null


    fun bind(source:SmbVideo?,onScan:()->Unit={}) {
        scan?.cancel()
        disable()
        video=source
        files=emptyList()
        if(source==null) return

        status="正在匹配外挂字幕…"
        scan=scope.launch(Dispatchers.Main.immediate) {
            try {
                files=withContext(Dispatchers.IO) { source.matches() }
                status=if(files.isEmpty()) "未找到同名外挂字幕" else ""

            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { status="无法读取字幕目录" }
            ensureActive()
            onScan()
        }
    }

    fun disable() {

        load?.cancel()
        load=null
        selected=null
        line=""
        status=""
    }

    fun choose(file:SubtitleFile,onFailure:()->Unit={}) {
        val source=video ?: return
        if(file !in files) return
        disable()
        loadFiles(source,listOf(file),onFailure)
    }

    private fun loadFiles(source:SmbVideo,choices:List<SubtitleFile>,onFailure:()->Unit) {
        load=scope.launch(Dispatchers.Main.immediate) {
            for(file in choices) {
                ensureActive()
                status="正在读取 "+file.label
                val subtitle=try {
                    withContext(Dispatchers.IO) { source.read(file) }
                } catch(e:CancellationException) { throw e }
                catch(_:Exception) { continue }
                selected=file
                status=""
                var lastEvent=-2
                while(isActive) {
                    val time=position().coerceAtLeast(0)*1000L
                    val event=subtitle.getNextEventTimeIndex(time)
                    if(event!=lastEvent) {
                        line=subtitle.getCues(time).mapNotNull { it.text?.toString()?.trim() }
                            .filter { it.isNotBlank() }.distinct().joinToString("\n")
                        lastEvent=event
                    }
                    delay(60L)
                }
                return@launch
            }
            status="外挂字幕不可读、格式无效或超过 4 MB"
            onFailure()
        }
    }
}


