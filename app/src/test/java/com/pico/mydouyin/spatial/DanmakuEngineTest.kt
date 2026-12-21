package com.pico.mydouyin.spatial

import com.pico.mydouyin.spatial.player.DanmakuEngine
import dev.margbug.mydouyin.tv.core.DanmakuItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuEngineTest {
    @Test
    fun parsesNumericAndHexColors() {
        assertEquals(0xFFFFFFFF.toInt(), DanmakuEngine.parseColor("16777215"))
        assertEquals(0xFFFF0000.toInt(), DanmakuEngine.parseColor("#FF0000"))
        assertEquals(0xFF00FF00.toInt(), DanmakuEngine.parseColor("0x00FF00"))
        assertEquals(0xFFFFFFFF.toInt(), DanmakuEngine.parseColor(""))
    }

    @Test
    fun filtersVodItemsWithinScrollWindow() {
        val items = listOf(
            DanmakuItem(timeSec = 1.0, text = "early"),
            DanmakuItem(timeSec = 10.0, text = "visible1"),
            DanmakuItem(timeSec = 13.5, text = "visible2"),
            DanmakuItem(timeSec = 20.0, text = "future"),
        )
        val active = DanmakuEngine.computeVodActiveItems(items, positionSec = 14.0, scrollWindowSec = 6.0)
        assertEquals(2, active.size)
        assertEquals("visible1", active[0].text)
        assertEquals("visible2", active[1].text)
        assertTrue(active[0].progress in 0f..1f)
    }
    @Test fun denseCommentsKeepTheirRowsAndUseBothHalves() {
        val lanes = com.pico.mydouyin.spatial.player.DanmakuLanes()
        val items = List(60) { DanmakuItem(timeSec = 2.0, text = "评论$it") }
        val first = lanes.update(items, 2.0, 15)
        assertEquals((0..14).toSet(), first.map { it.lane }.toSet())
        assertEquals(15, first.size)
        assertTrue(first[1].lane >= 8)
        val later = lanes.update(items, 3.0, 15)
        assertEquals(first.map { it.lane }, later.map { it.lane })
        assertTrue(lanes.update(items, 16.0, 15).isEmpty())
        assertEquals(6, lanes.update(items, 2.0, 6).size)
    }
    @Test fun respectsAreaAndSpeed() {
        val config = com.pico.mydouyin.spatial.player.DanmakuSettings()
        assertEquals(.125f, config.area, .0001f)
        assertEquals(2, config.rows(900f, 36f))
        assertEquals(1, config.rows(900f, 65f))
        assertEquals(17, config.copy(eighths = 8).rows(900f, 36f))
        assertEquals(127, config.copy(transparency = 50).alpha(255))
        assertEquals(7.0, config.copy(speed = 200).seconds, .001)
        assertEquals(28.0, config.copy(speed = 50).seconds, .001)
    }
}
