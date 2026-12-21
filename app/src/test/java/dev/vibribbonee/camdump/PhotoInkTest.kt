package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoInkTest {
    @Test fun fourColoursLightestFirst() {
        // A made-up colour picture: a quarter each of white, light red, dark blue and black.
        val px = IntArray(400) { listOf(0xFFFFFF, 0xF08080, 0x202080, 0x000000)[it / 100] }
        assertEquals(listOf(0xFFFFFF, 0xF08080, 0x202080, 0x000000), PhotoInk.four(px))
    }
}
