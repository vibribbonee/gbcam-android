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

    @org.junit.Test fun shiftMovesAndFillsFromTheEdge() {
        // 3 × 2: rows 0 1 2 / 3 0 1 (shades), moved right by one: the left column repeats.
        val px = byteArrayOf(0, 1, 2, 3, 0, 1)
        org.junit.Assert.assertArrayEquals(byteArrayOf(0, 0, 1, 3, 3, 0), ColorCombine.shift(px, 3, 2, 1, 0))
        org.junit.Assert.assertArrayEquals(byteArrayOf(3, 0, 1, 3, 0, 1), ColorCombine.shift(px, 3, 2, 0, -1))
        org.junit.Assert.assertSame(px, ColorCombine.shift(px, 3, 2, 0, 0))
    }

    @org.junit.Test fun bestShiftFindsTheMoveEvenWhenBrighter() {
        val w = 64; val h = 56
        // A made-up picture with shapes, so only one move fits.
        val ref = ByteArray(w * h) { i -> val x = i % w; val y = i / w; (((x / 5) * 7 + (y / 3) * 3 + (x * y) / 17) % 4).toByte() }
        val moved = ColorCombine.shift(ref, w, h, -3, 2)
        val brighter = ByteArray(moved.size) { (moved[it] + 1).coerceAtMost(3).toByte() }
        org.junit.Assert.assertEquals(3 to -2, ColorCombine.bestShift(moved, ref, w, h))
        org.junit.Assert.assertEquals(3 to -2, ColorCombine.bestShift(brighter, ref, w, h))
        org.junit.Assert.assertEquals(0 to 0, ColorCombine.bestShift(ref, ref, w, h))
    }
}
