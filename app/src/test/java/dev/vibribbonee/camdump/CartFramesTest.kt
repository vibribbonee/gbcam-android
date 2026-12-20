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

    @Test fun knowsTheCameraTitles() {
        assert(CartFrames.knownTitle("GAMEBOYCAMERA")); assert(CartFrames.knownTitle("POCKETCAMERA"))
        assert(!CartFrames.knownTitle("POCKETCAMERA_SN")); assert(!CartFrames.knownTitle("TETRIS"))
    }
}
