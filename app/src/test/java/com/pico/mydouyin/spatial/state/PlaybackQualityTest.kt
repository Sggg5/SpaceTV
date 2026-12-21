package com.pico.mydouyin.spatial.state

import dev.margbug.mydouyin.tv.core.QualityOption
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackQualityTest {
    private fun choose(vararg labels: String) = PlaybackQuality.preferred(
        labels.mapIndexed { i, label -> QualityOption(i.toString(), label, i == 0) }
    )?.label

    @Test fun picksHighest() {
        assertEquals("4K", choose("自动","4K","1080P 高码率","720P"))
        assertEquals("原画", choose("高清","原画","超清"))
        assertEquals("1080P+", choose("1080P","720P","1080P+"))
        assertEquals("2160x3840", choose("1080x1920","2160x3840"))
    }

    @Test fun avoidsRedundantRequests() {
        assertEquals(null, choose("4K","720P","自动"))
        assertEquals(null, choose("自动","纯音频","未知"))
        assertEquals(null, choose())
    }
}
