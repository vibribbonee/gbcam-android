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

    /** Held sideways: what's up in the world is up in the picture, and "level" is measured along its long side. */
    @Test fun sidewaysFramesStandUp() {
        val w = 160; val h = 120
        // Bright on the picture's right: that's the sky when the phone's right edge points up.
        fun frame(bright: (Int) -> Boolean) = PhoneFrames.Frame(ByteArray(w * h) { if (bright(it % w)) -1 else 0 }, ByteArray(0), ByteArray(0), w, h, w, w, 2, 0, false)
        fun topIsBright(f: PhoneFrames.Frame) = PhoneFrames.luma(f).let { it.take(GbPicture.W).average() > 200 && it.takeLast(GbPicture.W).average() < 50 }
        val hold = PhoneFrames.Hold.of(1f, 0f, PhoneFrames.Hold.UPRIGHT)
        assertEquals(PhoneFrames.Hold.RIGHT_UP, hold); assertTrue(topIsBright(frame { it >= w / 2 }.turned(hold.turn)))
        val other = PhoneFrames.Hold.of(-1f, 0f, hold)
        assertEquals(PhoneFrames.Hold.LEFT_UP, other); assertTrue(topIsBright(frame { it < w / 2 }.turned(other.turn)))
        assertEquals(PhoneFrames.Hold.UPRIGHT, PhoneFrames.Hold.of(0.05f, 0.98f, other))
        // Between the two, and flat on its back: stays as it was.
        assertEquals(other, PhoneFrames.Hold.of(0.7f, 0.7f, other)); assertEquals(other, PhoneFrames.Hold.of(0.1f, 0.1f, other))
        // Turned on from sideways, right edge up: its top edge (the picture's left) a bit up = the right side is down.
        assertEquals(-5.7f, hold.roll(0.99f, 0.1f), 0.2f); assertEquals(5.7f, other.roll(-0.99f, 0.1f), 0.2f); assertEquals(5.7f, PhoneFrames.Hold.UPRIGHT.roll(0.1f, 0.99f), 0.2f)
    }
}
