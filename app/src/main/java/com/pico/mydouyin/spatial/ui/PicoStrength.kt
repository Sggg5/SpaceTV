package com.pico.mydouyin.spatial.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class PicoStrength(val label:String, val level:Int) {
    SUBTLE("轻微",1), MODERATE("适中",2), STRONG("强烈",3);

    companion object {
        fun fromSaved(level:Int) = entries.firstOrNull { it.level==level } ?: MODERATE
    }
}

// Owned by the player window, independent of the lifetime of each decoder surface.
internal class PicoStrengthControl(saved:Int, private val save:(Int)->Unit) {
    var selected by mutableStateOf(PicoStrength.fromSaved(saved))
        private set

    var sliderDepth by mutableStateOf(selected.level.toFloat())
        private set

    @Volatile var frameDepth = selected.level.toFloat()
        private set

    fun select(value:PicoStrength) {
        if(value==selected && sliderDepth==value.level.toFloat()) return
        frameDepth=value.level.toFloat()
        sliderDepth=value.level.toFloat()
        selected=value
        save(value.level)
    }

    fun setDepth(value:Float) {
        val clamped=value.coerceIn(0.5f,3.0f)
        frameDepth=clamped
        sliderDepth=clamped
        val nearest=when {
            clamped<1.5f -> PicoStrength.SUBTLE
            clamped<2.5f -> PicoStrength.MODERATE
            else -> PicoStrength.STRONG
        }
        selected=nearest
        save(nearest.level)
    }
}
