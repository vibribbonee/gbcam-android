package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PickTest {
    private val order = (1..10).toList()

    @Test fun slidingPicksEverythingBetween() {
        assertEquals(setOf(3, 4, 5, 6), pickedBetween(order, setOf(3), 3, 6))
        assertEquals(setOf(3, 2, 1), pickedBetween(order, setOf(3), 3, 1))
        // Back again: only what was picked before stays.
        assertEquals(setOf(9, 3), pickedBetween(order, setOf(9, 3), 3, 3))
        // A photo that went away meanwhile changes nothing.
        assertEquals(setOf(3), pickedBetween(order, setOf(3), 3, 42))
    }

    /** Text stays readable in a game's own colours, and colours that are too close are left out. */
    @Test fun superColorsStayReadable() {
        assertEquals(3, SuperColors.sets(emptyList()).size)
        val flat = listOf(0x808080, 0x888888, 0x909090, 0x989898); val good = listOf(0x102040, 0xF8F8F8, 0x80A0C0, 0x405080)
        assertEquals(SuperColors.sets(emptyList()), SuperColors.sets(listOf(flat)))
        val sets = SuperColors.sets(listOf(flat, good))
        assertTrue(sets.all { it.first() == 0xF8F8F8 && it.last() == 0x102040 })
    }
}
