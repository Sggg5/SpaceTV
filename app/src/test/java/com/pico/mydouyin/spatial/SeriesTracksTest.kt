package com.pico.mydouyin.spatial.player

import org.junit.Assert.*
import org.junit.Test

class SeriesTracksTest {
    @Test fun names() {
        for((a,b) in listOf("剧名.S01E01.1080p.mkv" to "剧名.S01E02.2160p.mkv",
            "故事 第1集 开始.mp4" to "故事 第十二集.mp4",
            "Show EP01.mkv" to "Show EP02.mkv","01.mkv" to "02.mkv","Title - 01.mkv" to "Title - 02.mkv")) {
            assertNotNull(seriesForFile("dir",a))
            assertEquals(seriesForFile("dir",a),seriesForFile("dir",b))
        }
    }
    @Test fun avoidMixing() {
        assertNotEquals(seriesForFile("A","01.mkv"),seriesForFile("B","01.mkv"))
        assertNotEquals(seriesForFile("A","甲.S01E01.mkv"),seriesForFile("A","乙.S01E02.mkv"))
        assertNull(seriesForFile("A","电影 2026.mkv"))
        assertNull(seriesForFile("A","电影 2.mkv"))
        assertNull(seriesForFile("","第02集"))
    }
    @Test fun changingAudio() {
        val ja="ja|原声|aac|2|0#0"
        val changed="ja|原声|ac3|6|0#0"
        assertEquals(changed,compatibleTrack(ja,listOf("zh|国语|aac|2|0#0",changed)))
        assertNull(compatibleTrack(ja,listOf("en|英语|aac|2|0#0")))
    }
    @Test fun changingSubtitle() {
        assertEquals("zh|简中|ass|-1|0#0",compatibleTrack("zh|简体|srt|-1|0#0",
            listOf("zh|繁体|srt|-1|0#0","zh|简中|ass|-1|0#0")))
    }
    @Test fun externalBySuffix() {
        val files=SubtitleMatch.find("Show.E02.mkv",listOf("Show.E02.chs.srt","Show.E02.en.ass"))
        assertEquals("Show.E02.en.ass",matchingFile("en · SRT",files))
        assertNull(matchingFile("ja · SRT",files))
    }
}
