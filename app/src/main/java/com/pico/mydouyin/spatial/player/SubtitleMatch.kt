package com.pico.mydouyin.spatial.player

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CharacterCodingException
import java.text.Normalizer

internal data class SubtitleFile(val name:String,val label:String,val priority:Int)

internal object SubtitleMatch {
    val extensions=setOf("srt","vtt","ass","ssa")
    private val simplified=setOf("zh","chs","chi","zho","cn","zhcn","zhhans","hans","gb","gbk","简","简体","简中","中文","简体中文","中文字幕","简体中文字幕","中英","中英双语","中日双语","双语","chinese")
    private val traditional=setOf("cht","tw","hk","zhtw","zhhk","zhhant","hant","繁","繁中","繁体","繁體","繁体中文","繁體中文","繁體中文字幕")
    private val english=setOf("en","eng","english","英文","英语")
    private val japanese=setOf("ja","jp","jpn","japanese","日文","日语")
    private val flags=setOf("default","sdh","cc","forced","字幕","特效","双字","双语","简英","繁英","utf8","us","uk","gb2312","big5")
    private val split=Regex("""[\s._+\-&()\[\]（）【】]+""")
    private fun normalize(s:String)=Normalizer.normalize(s,Normalizer.Form.NFC).lowercase()

    fun find(video:String,names:List<String>):List<SubtitleFile> {
        val base=normalize(video.substringBeforeLast('.'))
        if(base.isBlank()) return emptyList()
        return names.distinct().mapNotNull { name ->
            val ext=name.substringAfterLast('.',"").lowercase()
            if(ext !in extensions || '/' in name || '\\' in name) return@mapNotNull null
            val stem=normalize(name.substringBeforeLast('.'))
            if(!stem.startsWith(base)) return@mapNotNull null
            val suffix=stem.removePrefix(base)
            if(suffix.isNotEmpty() && !split.containsMatchIn(suffix.take(1))) return@mapNotNull null
            val parts=suffix.replace("utf-8","utf8").split(split).filter { it.isNotEmpty() }
            if(parts.any { it !in simplified && it !in traditional && it !in english && it !in japanese &&
                it !in flags && it !in setOf("fr","fra","fre","de","deu","ger","es","spa","it","ita","ko","kor","kr","rus","ru","pt","por","ar","ara","th","tha","vi","vie","id","ind") }) return@mapNotNull null
            val rank=when {
                parts.any { it in traditional } -> 1
                parts.any { it in simplified || it=="简英" } -> 0
                parts.isEmpty() -> 2
                else -> 3
            }
            val label=if(parts.isEmpty()) "同名" else parts.joinToString(" · ")
            SubtitleFile(name,label+" · "+ext.uppercase(),rank+if("forced" in parts) 10 else 0)
        }.sortedWith(compareBy({it.priority},{it.name.lowercase()}))
    }

    fun utf8(bytes:ByteArray):ByteArray {
        val encoding=when {
            bytes.size>=2 && bytes[0]==(-1).toByte() && bytes[1]==(-2).toByte() -> Charsets.UTF_16LE
            bytes.size>=2 && bytes[0]==(-2).toByte() && bytes[1]==(-1).toByte() -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        val text=try {
            encoding.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch(_:CharacterCodingException) {
            String(bytes,Charset.forName("GB18030"))
        }
        return text.removePrefix("\uFEFF").toByteArray(Charsets.UTF_8)
    }
}

