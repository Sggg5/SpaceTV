package com.pico.mydouyin.spatial.state

import dev.margbug.mydouyin.tv.core.QualityOption

internal object PlaybackQuality {
    private val resolution = Regex("""(?<!\d)(4320|2160|1440|1080|720|540|480|360|270|240|144)(?!\d)""")
    private val dimensions = Regex("""(\d{3,5})\s*[x×]\s*(\d{3,5})""")

    private fun score(q: QualityOption): Int {
        val label = q.label.lowercase()
        val text = "$label ${q.id.lowercase()}"
        if (q.id.isBlank() || q.id.equals("auto",true) || label == "auto" || label.contains("自动") ||
            label.contains("仅音频") || label.contains("纯音频")) return -1
        val pixels = dimensions.find(text)?.let {
            minOf(it.groupValues[1].toInt(), it.groupValues[2].toInt())
        } ?: resolution.find(text)?.value?.toIntOrNull()
        val height = when {
            pixels != null -> pixels
            "原画" in text || "原始" in text || "origin" in text || "source" == q.id -> 5000
            "8k" in text -> 4320
            "4k" in text || "uhd" in text || "蓝光" in text -> 2160
            "2k" in text -> 1440
            "超清" in text || "fhd" in text || "full_hd" in text -> 1080
            "高清" in text || "hd" in text -> 720
            "标清" in text || "sd" in text -> 480
            "流畅" in text -> 360
            else -> return 0
        }
        return height * 10 + (if ("高码率" in text || "+" in label || "增强" in label) 2 else 0) +
            (if (Regex("""(?<!\d)60(?!\d)""").containsMatchIn(label) || "高帧" in label) 1 else 0)
    }

    fun preferred(options: List<QualityOption>): QualityOption? {
        val best = options.maxByOrNull(::score) ?: return null
        val value = score(best)
        if (value <= 0 || options.any { it.active && score(it) >= value }) return null
        return best
    }
}

