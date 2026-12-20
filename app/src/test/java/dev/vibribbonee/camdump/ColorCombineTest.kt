package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Test

class ColorCombineTest {
    private fun px(v: Int) = ByteArray(4) { v.toByte() }

    @Test fun lightRedOnlyIsRed() {
        // Bright through the red filter (0 = lightest), dark through green and blue.
        val c = ColorCombine.combine(px(0), px(3), px(3))[0]
        assertEquals(0xFFFF0000.toInt(), c)
    }

    @Test fun allLightIsWhiteAllDarkIsBlack() {
        assertEquals(0xFFFFFFFF.toInt(), ColorCombine.combine(px(0), px(0), px(0))[0])
        assertEquals(0xFF000000.toInt(), ColorCombine.combine(px(3), px(3), px(3))[0])
    }

    @Test fun middleShadesStepEvenly() {
        assertEquals(0xFFAAAAAA.toInt(), ColorCombine.combine(px(1), px(1), px(1))[0])
        assertEquals(0xFF555555.toInt(), ColorCombine.combine(px(2), px(2), px(2))[0])
    }

    @Test fun brightnessPhotoSetsTheLevelOfAGrey() {
        // A mid grey from the filters, but the unfiltered photo says white: the grey becomes white.
        assertEquals(0xFFFFFFFF.toInt(), ColorCombine.combine(px(2), px(2), px(2), px(0))[0])
    }
}
