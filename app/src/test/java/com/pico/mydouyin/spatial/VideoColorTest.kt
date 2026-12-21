package com.pico.mydouyin.spatial.player

import android.hardware.DataSpace
import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoColorTest {
    @Test fun transferAndPrimaries() {
        assertEquals(VideoColor.SDR, VideoColor.fromTrack(null,null))
        assertEquals(VideoColor.SDR, VideoColor.fromTrack(C.COLOR_TRANSFER_SDR,C.COLOR_SPACE_BT709))
        assertEquals(VideoColor.PQ, VideoColor.fromTrack(C.COLOR_TRANSFER_ST2084,C.COLOR_SPACE_BT2020))
        assertEquals(VideoColor.HLG, VideoColor.fromTrack(C.COLOR_TRANSFER_HLG,null))
        assertEquals(VideoColor.WIDE, VideoColor.fromTrack(C.COLOR_TRANSFER_SDR,C.COLOR_SPACE_BT2020))
    }
    @Test fun decoderOverridesSource() {
        for (track in VideoColor.entries) {
            assertEquals(track, track.frame(DataSpace.DATASPACE_UNKNOWN))
            assertEquals(VideoColor.SDR,track.decoded(DataSpace.TRANSFER_SMPTE_170M,DataSpace.STANDARD_BT709))
            assertEquals(VideoColor.SDR,track.decoded(DataSpace.TRANSFER_SRGB,DataSpace.STANDARD_BT709))
            assertEquals(VideoColor.PQ,track.decoded(DataSpace.TRANSFER_ST2084,DataSpace.STANDARD_BT2020))
            assertEquals(VideoColor.HLG,track.decoded(DataSpace.TRANSFER_HLG,DataSpace.STANDARD_BT2020))
            assertEquals(VideoColor.WIDE,track.decoded(DataSpace.TRANSFER_SMPTE_170M,DataSpace.STANDARD_BT2020))
        }
    }
}
