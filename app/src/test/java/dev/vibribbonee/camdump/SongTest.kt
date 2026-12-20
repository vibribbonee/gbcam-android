package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongTest {
    @Test fun encodesAndDecodes() {
        val s = Song.blank(150).with(0, 3, 7).with(2, 15, 11)
        val back = Song.decode(s.encode())!!
        assertEquals(150, back.bpm); assertEquals(7, back.notes[0][3]); assertEquals(11, back.notes[2][15]); assertEquals(-1, back.notes[1][0])
    }

    @Test fun badTextGivesNothing() {
        assertNull(Song.decode(null)); assertNull(Song.decode("hello"))
    }

    @Test fun stepsAreSixteenthNotes() {
        assertEquals(125, Song.blank(120).stepMs)
        assertTrue(Song.blank(120).empty); assertTrue(!Song.blank().with(1, 0, 0).empty)
    }

    @Test fun notesAreInTune() {
        assertEquals(261.63, Song.hz(0), 0.01); assertEquals(523.26, Song.hz(12), 0.01)
    }
}
