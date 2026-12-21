package com.pico.mydouyin.spatial.player

import org.junit.Assert.*
import org.junit.Test

class MediaTracksTest {
    @Test fun unnamedTracks() {
        assertEquals("2 · 未标注",trackLabel(2,"und",null,-1))
    }
    @Test fun labelsIncludeLanguageAndChannels() {
        val label=trackLabel(1,"ja","原声",6)
        assertTrue(label.contains("日语"))
        assertTrue(label.contains("原声"))
        assertTrue(label.endsWith("5.1"))
    }
}
