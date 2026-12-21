package com.pico.mydouyin.spatial.ui

import org.junit.Assert.*
import org.junit.Test

class StereoLayoutTest {
    @Test fun matchesShiftedPairsAndRejectsUnrelatedAndBlankPictures() {
        val w=480
        val h=270
        val random=java.util.Random(42)
        val picture=FloatArray(w*h) { random.nextInt(256).toFloat() }
        fun classify(frame:FloatArray)=StereoMatch.classify(frame,w,h,null)
        assertEquals(StereoMatch.UNSURE,classify(FloatArray(w*h)))
        assertEquals(StereoMatch.MONO,classify(picture))
        val lr=FloatArray(w*h) {
            val x=it%w
            picture[it/w*w+if(x<w/2) x else x-w/2+6]
        }
        val tb=FloatArray(w*h) {
            val y=it/w
            picture[(y%(h/2))*w+(it%w+if(y<h/2) 0 else 9)%w]
        }
        assertEquals(StereoMatch.SBS,classify(lr))
        assertEquals(StereoMatch.TB,classify(tb))
    }
    @Test fun fullAndHalf() {
        assertEquals(StereoLayout.SBS_HALF,StereoLayout.variant(1,1920,1080,""))
        assertEquals(StereoLayout.SBS_FULL,StereoLayout.variant(1,3840,1080,""))
        assertEquals(StereoLayout.TB_HALF,StereoLayout.variant(2,1920,1080,""))
        assertEquals(StereoLayout.TB_FULL,StereoLayout.variant(2,1920,2160,""))
        assertEquals(StereoLayout.TB_HALF,StereoLayout.variant(2,1280,1440,"film.HOU.mkv"))
        assertEquals(StereoLayout.SBS_FULL,StereoLayout.variant(1,2560,1440,"film.FSBS.mp4"))
        assertEquals(1920,StereoLayout.SBS_FULL.eyeWidth(3840))
        assertEquals(1080,StereoLayout.TB_FULL.eyeHeight(2160))
        assertEquals(1,StereoLayout.hint("film.3D.HSBS.mkv"))
        assertEquals(2,StereoLayout.hint("film.top-bottom.mp4"))
        assertEquals(-1,StereoLayout.hint("ordinary.mp4"))
    }
    @Test fun singleFrameCannotDecide() {
        val votes=StereoVotes()
        assertEquals(-1,votes.add(1))
        assertEquals(-1,votes.add(-1))
        assertEquals(-1,votes.add(2))
        assertEquals(2,votes.add(2))
    }
}
