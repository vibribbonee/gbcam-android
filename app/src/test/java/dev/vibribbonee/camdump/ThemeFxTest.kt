package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Player look's effects are glass: the pixel gadgets aren't offered there, and the rest keep their choices. */
class ThemeFxTest {
    @Test fun playerOffersNoPixelGadgets() {
        assertFalse(SendLook.VACUUM in SendLook.shownIn(true))
        assertEquals(SendLook.BITS, SendLook.shownIn(true).first())
        assertEquals(listOf(SaveStyle.FOLDER, SaveStyle.OFF), SaveStyle.shownIn(true))
    }

    @Test fun otherLooksKeepEveryChoice() {
        assertEquals(SendLook.shown, SendLook.shownIn(false))
        assertEquals(SaveStyle.shown, SaveStyle.shownIn(false))
    }

    @Test fun playerNamesWhatItShows() {
        assertEquals("Blocks", SendLook.BITS.labelIn(true))
        assertEquals("Copy", SaveStyle.FOLDER.labelIn(true))
        assertEquals(SendLook.BITS.label, SendLook.BITS.labelIn(false))
        assertEquals(SaveStyle.FOLDER.label, SaveStyle.FOLDER.labelIn(false))
    }

    @Test fun everyShownChoiceIsOneOfTheFull() {
        assertTrue(SendLook.shown.containsAll(SendLook.shownIn(true)))
        assertTrue(SaveStyle.shown.containsAll(SaveStyle.shownIn(true)))
    }

    @Test fun playerBlocksFollowTheTransfer() {
        // To the library: quick, whatever the count.
        assertTrue(BlockPace.gap(16, 1, toCart = false, written = false) in 18f..70f)
        assertTrue(BlockPace.gap(96, 6, toCart = false, written = false) * 96 <= 1800f + 1f)
        // To the cartridge: spread over the write, then quick once it's done.
        val writing = BlockPace.gap(32, 2, toCart = true, written = false)
        assertEquals(BlockPace.CART_MS_PER_PHOTO * 2, writing * 32, 1f)
        assertTrue(BlockPace.gap(32, 2, toCart = true, written = true) < writing)
        assertEquals(listOf(SendLook.BITS, SendLook.OFF), SendLook.shownIn(true))
    }

    @Test fun playerMaskIsFaintAndStaggered() {
        val cell = 6; val px = Phosphor.pixels(cell, dark = true); val w = 2 * cell
        assertEquals(2 * cell * 3 * cell, px.size)
        // The first cell's slot break is at the top, the second cell's halfway down.
        assertTrue((px[0 * w + 1] ushr 24) > (px[0 * w + cell + 1] ushr 24))
        assertTrue((px[(3 * cell / 2) * w + cell + 1] ushr 24) > (px[(3 * cell / 2) * w + 1] ushr 24))
        // Faint everywhere: never more than about a third opaque.
        assertTrue(px.all { (it ushr 24) <= 0x60 })
        // Red, green and blue stripes in a cell.
        val row = 2 * w
        assertEquals(0xFF3030, px[row] and 0xFFFFFF); assertEquals(0x4050FF, px[row + cell - 2] and 0xFFFFFF)
    }
}
