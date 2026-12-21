package com.pico.mydouyin.spatial.player

import org.junit.Assert.*
import org.junit.Test

class TrackPreferenceTest {
    @Test fun chineseOrder() {
        assertEquals(0,subtitleRank("zh-Hans",null))
        assertEquals(0,subtitleRank("chi","简体中文"))
        assertEquals(1,subtitleRank("zho",null))
        assertEquals(2,subtitleRank("zh","繁體中文"))
        assertEquals(2,subtitleRank("zh-TW",null))
        assertTrue(subtitleRank("zh-CN","forced")>subtitleRank("zh-TW",null))
    }
    @Test fun chineseFilenameTags() {
        assertEquals(0,subtitleRank(null,"zh · cn · SRT"))
        assertEquals(2,subtitleRank(null,"zh · tw · ASS"))
        assertEquals(0,subtitleRank("zh","CHS & ENG"))
    }
    private val inner=listOf("ja" to 4,"cht" to 2)
    private val external=listOf("chs" to 0)
    @Test fun restoreManual() {
        assertEquals("ja",preferredTrack("ja",inner,external))
        assertEquals("chs",preferredTrack("chs",inner,external))
    }
    @Test fun missingOrNew() {
        assertEquals("chs",preferredTrack("missing",inner,external))
        assertEquals("cht",preferredTrack(null,inner,emptyList()))
        assertNull(preferredTrack(null,emptyList(),emptyList()))
    }
    @Test fun tiePrefersEmbedded() {
        assertEquals("cn",preferredTrack(null,inner+("cn" to 0),external))
    }
}

