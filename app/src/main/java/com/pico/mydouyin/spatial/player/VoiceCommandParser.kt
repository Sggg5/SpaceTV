package com.pico.mydouyin.spatial.player

/**
 * Structured action parsed from an offline SenseVoice transcript (Chinese or English).
 * Keeps zero dependency on system assistant allowlists or network services.
 */
internal sealed interface VoiceCommand {
    data object Play : VoiceCommand
    data object Pause : VoiceCommand
    data object TogglePlayPause : VoiceCommand
    data class SeekBy(val deltaMs: Long) : VoiceCommand
    data object Next : VoiceCommand
    data object Previous : VoiceCommand
    data class Set3D(val enabled: Boolean) : VoiceCommand
    data class SetPassthrough(val enabled: Boolean) : VoiceCommand
    data class ScaleScreen(val deltaPct: Int) : VoiceCommand
    data object Recenter : VoiceCommand
    data object Exit : VoiceCommand
}

internal object VoiceCommandParser {
    private val numberRegex = Regex("""(\d{1,3})""")

    fun parse(rawTranscript: String): VoiceCommand? {
        val text = rawTranscript.trim().lowercase()
        if (text.isEmpty()) return null
        val seconds = numberRegex.find(text)?.groupValues?.getOrNull(1)?.toLongOrNull()

        return when {
            text.anyOf("退出", "关闭视频", "返回", "exit", "quit", "close video") -> VoiceCommand.Exit
            text.anyOf("居中", "重置视角", "回正", "recenter", "reset view") -> VoiceCommand.Recenter
            text.anyOf("下一集", "下一个", "下一条", "切歌", "next") -> VoiceCommand.Next
            text.anyOf("上一集", "上一个", "上一条", "previous", "prev") -> VoiceCommand.Previous
            text.anyOf("快进", "前进", "往后", "skip forward", "fast forward", "forward") -> {
                val sec = if (text.contains("分")) (seconds ?: 1L) * 60L else (seconds ?: 15L)
                VoiceCommand.SeekBy(sec.coerceIn(1L, 600L) * 1000L)
            }
            text.anyOf("快退", "后退", "往前", "rewind", "skip back", "back") -> {
                val sec = if (text.contains("分")) (seconds ?: 1L) * 60L else (seconds ?: 15L)
                VoiceCommand.SeekBy(-sec.coerceIn(1L, 600L) * 1000L)
            }
            text.anyOf("打开3d", "开启3d", "开3d", "打开立体", "turn on 3d", "enable 3d") -> VoiceCommand.Set3D(true)
            text.anyOf("关闭3d", "关3d", "关掉3d", "普通2d", "2d模式", "turn off 3d", "disable 3d") -> VoiceCommand.Set3D(false)
            text.anyOf("打开透视", "开启透视", "开透视", "抠像", "enable passthrough", "passthrough on") -> VoiceCommand.SetPassthrough(true)
            text.anyOf("关闭透视", "关透视", "关掉透视", "disable passthrough", "passthrough off") -> VoiceCommand.SetPassthrough(false)
            text.anyOf("放大", "大一点", "调大", "bigger", "zoom in") -> VoiceCommand.ScaleScreen(25)
            text.anyOf("缩小", "小一点", "调小", "smaller", "zoom out") -> VoiceCommand.ScaleScreen(-25)
            text.anyOf("暂停", "停一下", "别放了", "pause", "stop") -> VoiceCommand.Pause
            text.anyOf("继续播放", "继续", "播放", "开始播放", "resume", "play") -> VoiceCommand.Play
            text.anyOf("播放暂停", "切换播放") -> VoiceCommand.TogglePlayPause
            else -> null
        }
    }

    private fun String.anyOf(vararg keywords: String): Boolean =
        keywords.any { this.contains(it) }
}
