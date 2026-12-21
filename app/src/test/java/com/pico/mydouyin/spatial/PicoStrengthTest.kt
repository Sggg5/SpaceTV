package com.pico.mydouyin.spatial.ui

import org.junit.Assert.*
import org.junit.Test

class PicoStrengthTest {
    @Test fun validAndMissingLevels() {
        assertEquals(PicoStrength.MODERATE, PicoStrength.fromSaved(0))
        assertEquals(PicoStrength.MODERATE, PicoStrength.fromSaved(4))
        assertEquals(listOf(1,2,3), PicoStrength.entries.map { it.level })
    }

    @Test fun changesNextFrameAndRestoresChoice() {
        val saved=mutableListOf<Int>()
        val control=PicoStrengthControl(2) { saved.add(it) }
        assertEquals(2f,control.frameDepth,0f)
        for (level in listOf(1,2,3,3)) {
            control.select(PicoStrength.fromSaved(level))
            assertEquals(level.toFloat(),control.frameDepth,0f)
            assertEquals(level,control.selected.level)
        }
        assertEquals(listOf(1,2,3),saved)
        val restored=PicoStrengthControl(saved.last()) {}
        assertEquals(PicoStrength.STRONG,restored.selected)
        assertEquals(3f,restored.frameDepth,0f)
    }
}
