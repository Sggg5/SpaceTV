package com.pico.mydouyin.spatial.player

import org.junit.Assert.*
import org.junit.Test

class SmbPlaybackTest {
    @Test fun numericOrder() {
        val files=listOf("a/Show.E10.mkv","a/Show.E1.mkv","a/Other.E2.mkv","a/Show.E2.mkv","b/Show.E2.mkv")
        assertEquals(3,nextSmbIndex(files[1],files))
        assertEquals(0,nextSmbIndex(files[3],files))
        assertNull(nextSmbIndex(files[0],files))
    }
    @Test fun previousEpisode() {
        val files=listOf("a/Show.E10.mkv","a/Show.E1.mkv","a/Other.E9.mkv","a/Show.E2.mkv")
        assertEquals(3,nextSmbIndex(files[0],files,true))
        assertNull(nextSmbIndex(files[1],files,true))
    }
    @Test fun seasonsAndChinese() {
        assertEquals(20003,episodeOrder("Show.S02E03.1080p.mkv"))
        assertEquals(20003,episodeOrder("Show.2x03.mp4"))
        assertEquals(12,episodeOrder("电视剧 第十二集.mkv"))
        assertEquals(23,episodeOrder("电视剧 第二十三集.mkv"))
        assertEquals(1,nextSmbIndex("x/01.mkv",listOf("x/10.mkv","x/02.mkv")))
    }
    @Test fun stopAtEnd() {
        assertNull(nextSmbIndex("x/电影.mp4",listOf("x/电影2.mp4")))
        assertNull(nextSmbIndex("x/Show.E3.mkv",listOf("x/Show.E3.mp4","y/Show.E4.mkv",null)))
    }
    @Test fun progress() {
        assertEquals(12345L,savedPosition(12345,90000,false))
        assertEquals(12345L,savedPosition(12345,-1,false))
        assertEquals(0L,savedPosition(12345,90000,true))
        assertEquals(0L,savedPosition(90000,90000,false))
        assertEquals(0L,savedPosition(0,90000,false))
    }
}

