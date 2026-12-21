package com.pico.mydouyin.spatial.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleMatchTest {
    @Test fun preference() {
        val names=listOf("Film.zh-CN.SRT","film.zh-Hant.ass","Film.ssa","film.en.vtt","Film.chs.forced.srt")
        assertEquals(names,SubtitleMatch.find("film.mp4",names.reversed()).map { it.name })
    }
    @Test fun rejectUnrelatedFiles() {
        assertEquals(emptyList<SubtitleFile>(),SubtitleMatch.find("Ep1.mkv",listOf("Ep10.srt","Ep1.8.srt","Ep1.S02.ass","Ep1.smi","Ep1/zh.srt","Ep1.1080p.srt")))
    }
    @Test fun suffixes() {
        val names=listOf("电影【简体中文】.ass","电影.chs&eng.srt","电影.jpn.utf-8.srt")
        assertEquals(names.toSet(),SubtitleMatch.find("电影.mkv",names).map { it.name }.toSet())
    }
    @Test fun encoding() {
        val s="中文字幕测试"
        for (bytes in listOf(s.toByteArray(charset("GB18030")),s.toByteArray(Charsets.UTF_16),("\uFEFF"+s).toByteArray()))
            assertEquals(s,SubtitleMatch.utf8(bytes).decodeToString())
    }
}
