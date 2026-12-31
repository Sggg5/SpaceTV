package com.pico.mydouyin.spatial.player

import android.hardware.DataSpace
import androidx.media3.common.C
import java.util.Locale

// The decoder's output can already be SDR even for a PQ/HLG track.
internal enum class VideoColor(val shader:Int, val label:String, val space:Int) {
    SDR(0,"SDR",DataSpace.DATASPACE_UNKNOWN),
    PQ(1,"HDR · PQ",DataSpace.DATASPACE_BT2020_PQ),
    HLG(2,"HDR · HLG",DataSpace.DATASPACE_BT2020_HLG),
    WIDE(3,"BT.2020 SDR",DataSpace.DATASPACE_BT2020),
    // PICO Space Pro Dolby Vision decoder outputs BT.2020 already tone-mapped with gamma 2.16.
    DOLBY(4,"Dolby Vision",DataSpace.DATASPACE_BT2020);

    companion object {
        fun fromTrack(transfer:Int?,primaries:Int?,decoderName:String?=null)=when(transfer) {
            C.COLOR_TRANSFER_ST2084 -> PQ
            C.COLOR_TRANSFER_HLG -> HLG
            else -> {
                val isDolby = decoderName?.lowercase(Locale.ROOT)?.contains(".dolby.") == true
                if (isDolby && primaries == C.COLOR_SPACE_BT2020) DOLBY
                else if (primaries == C.COLOR_SPACE_BT2020) WIDE
                else SDR
            }
        }
    }

    fun decoded(transfer:Int,standard:Int):VideoColor = when(transfer) {
        DataSpace.TRANSFER_ST2084 -> PQ
        DataSpace.TRANSFER_HLG -> HLG
        DataSpace.TRANSFER_UNSPECIFIED -> if(standard==DataSpace.STANDARD_BT709) SDR else this
        DataSpace.TRANSFER_SMPTE_170M, DataSpace.TRANSFER_GAMMA2_2 ->
            if(standard==DataSpace.STANDARD_BT2020) (if(this==DOLBY) DOLBY else WIDE) else SDR
        else -> SDR
    }

    fun frame(dataSpace:Int):VideoColor = if(dataSpace==DataSpace.DATASPACE_UNKNOWN) this
        else decoded(DataSpace.getTransfer(dataSpace),DataSpace.getStandard(dataSpace))
}
