package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneFramesTest {
    /** A 64 × 48 frame (with 8 bytes of row padding) that is white on its left half and black on its right. */
    private val w = 64
    private val h = 48
    private val stride = 72
    private val leftWhite = ByteArray(stride * h) { i -> if (i % stride < w / 2) 255.toByte() else 0 }

    private fun mean(l: IntArray, x0: Int, x1: Int, y0: Int, y1: Int): Int {
        var s = 0; var n = 0
        for (y in y0 until y1) for (x in x0 until x1) { s += l[y * GbPicture.W + x]; n++ }
        return s / n
    }

    @Test fun uprightKeepsLeftAndRight() {
        val l = PhoneFrames.luma(leftWhite, w, h, stride, 0, mirror = false)
        assertEquals(GbPicture.W * GbPicture.H, l.size)
        assertTrue(mean(l, 0, 40, 0, 112) > 200)
        assertTrue(mean(l, 88, 128, 0, 112) < 50)
    }

    @Test fun mirrorSwapsSides() {
        val l = PhoneFrames.luma(leftWhite, w, h, stride, 0, mirror = true)
        assertTrue(mean(l, 0, 40, 0, 112) < 50)
        assertTrue(mean(l, 88, 128, 0, 112) > 200)
    }

    @Test fun rotatedClockwiseLeftBecomesTop() {
        // Turned 90° clockwise to stand upright, the frame's left edge ends up at the top.
        val l = PhoneFrames.luma(leftWhite, w, h, stride, 90, mirror = false)
        assertTrue(mean(l, 0, 128, 0, 40) > 200)
        assertTrue(mean(l, 0, 128, 72, 112) < 50)
    }

    @Test fun sharpenLeavesFlatAreasAlone() {
        val flat = IntArray(GbPicture.W * GbPicture.H) { 120 }
        assertTrue(PhoneFrames.sharpen(flat).all { it == 120 })
    }
}
