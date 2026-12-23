package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CartFramesTest {
    /** Two made-up ROM banks: frame 1 uses tile 1 (solid black) on the top-left cell, tile 0 (white) elsewhere. */
    private fun rom(): ByteArray {
        val r = ByteArray(2 * 0x4000)
        // Tile 1 of frame 1: every row both planes set = shade 3.
        for (b in 0 until 16) r[16 + b] = 0xFF.toByte()
        r[0x600] = 1  // first map cell (row 0, column 0) → tile 1
        // Frame 10 lives in the second bank; give it an impossible tile number so it's rejected.
        r[0x4000 + 0x600] = 200.toByte()
        return r
    }

    @Test fun decodesTheBorderAndLeavesTheHole() {
        val f = CartFrames.decode(rom(), 0)!!
        assertEquals(3, f[0]); assertEquals(3, f[7 * 160 + 7]); assertEquals(0, f[8])
        assertEquals(-1, f[72 * 160 + 80])          // middle of the photo
        assertEquals(0, f[143 * 160 + 159])         // bottom-right border cell
    }

    @Test fun rejectsMapsThatAreNotFrames() {
        assertNull(CartFrames.decode(rom(), 9))
        assertEquals(17, CartFrames.count(rom()))
    }

    /** Tall ones: tile after tile, above the photo, below it, then its sides; nothing after them. */
    @Test fun decodesATallFrame() {
        val r = ByteArray(3 * 0x4000); val at = 0x1800 // the second one
        fun black(k: Int) { for (b in 0 until 16) r[at + k * 16 + b] = 0xFF.toByte() }
        black(0); black(5 * 20); black(14 * 20 + 2); black(336 - 1)
        val f = CartFrames.decodeTall(r, 1)!!; fun cell(c: Int, y: Int) = f[(y * 8 + 3) * 160 + c * 8 + 3]
        assertEquals(160 * 224, f.size)
        assertEquals(3, cell(0, 0)); assertEquals(3, cell(0, 19)); assertEquals(3, cell(18, 5)); assertEquals(3, cell(19, 18)); assertEquals(0, cell(1, 0))
        for (y in 5 until 19) for (c in 2 until 18) assertEquals(-1, cell(c, y))
        // One that's nearly the same as another isn't kept twice.
        r.copyInto(r, 3 * at, at, 2 * at); assertEquals(1, CartFrames.tall(r).size)
        r.fill(0x55, 3 * at, 3 * at + 100 * 16); assertEquals(2, CartFrames.tall(r).size)
        // Blank ones, and something else in that place.
        assertNull(CartFrames.decodeTall(r, 0)); r[at + 0x1700] = 1; assertNull(CartFrames.decodeTall(r, 1))
    }

    @Test fun knowsTheCameraTitles() {
        assert(CartFrames.knownTitle("GAMEBOYCAMERA")); assert(CartFrames.knownTitle("POCKETCAMERA"))
        assert(!CartFrames.knownTitle("POCKETCAMERA_SN")); assert(!CartFrames.knownTitle("TETRIS"))
    }
}
