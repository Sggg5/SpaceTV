package com.pico.mydouyin.spatial

import com.pico.mydouyin.spatial.ui.*
import org.junit.Assert.*
import org.junit.Test

class StereoRouteTest {
    @Test fun nativePreferredForDecodedVideo() {
        assertEquals(StereoRoute.FLAT,stereoRoute(false,false,1920,1080))
        assertEquals(StereoRoute.FLAT,stereoRoute(true,false,0,0))
        for ((w,h) in listOf(1920 to 1080,1080 to 1920,3840 to 2160,720 to 720)) {
            assertEquals(StereoRoute.PICO,stereoRoute(true,false,w,h))
            assertEquals(StereoRoute.AI,stereoRoute(true,true,w,h))
        }
        assertEquals(StereoRoute.AI,stereoRoute(true,false,7680,4320))
    }

    @Test fun silentAndPaused() {
        val watch=PairWatchdog()
        assertFalse(watch.stalled(0,true,-1))
        assertFalse(watch.stalled(4999,true,-1))
        assertTrue(watch.stalled(5000,true,-1))
        assertFalse(watch.stalled(6000,true,1))
        assertFalse(watch.stalled(6100,false,1))
        assertFalse(watch.stalled(50000,true,1))
        assertFalse(watch.stalled(54000,true,2))
        assertTrue(watch.stalled(59000,true,2))
    }
}
