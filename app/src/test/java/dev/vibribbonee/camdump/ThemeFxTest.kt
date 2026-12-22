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
        assertEquals(listOf(SaveStyle.FOLDER, SaveStyle.DROP, SaveStyle.OFF), SaveStyle.shownIn(true))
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
}
