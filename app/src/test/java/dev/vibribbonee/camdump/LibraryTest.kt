package dev.vibribbonee.camdump

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class LibraryTest {
    private val pixels = ByteArray(128 * 112) { ((it * 7 + it / 128) % 4).toByte() }

    @Test fun keepsEveryPixelAndTheDetails() {
        val item = Library.Item(1234L, 1_700_000_000_000L, "Photo 05", 128, 112, pixels)
        val back = Library.decode(Library.encode(item))!!
        assertEquals(1234L, back.id); assertEquals(1_700_000_000_000L, back.savedAt); assertEquals("Photo 05", back.from)
        assertEquals(128, back.width); assertEquals(112, back.height)
        assertArrayEquals(pixels, back.pixels)
    }

    @Test fun packsFourPixelsPerByte() {
        val size = Library.encode(Library.Item(1L, 2L, "x", 128, 112, pixels)).size
        assertEquals(true, size < 128 * 112 / 4 + 64)
    }

    @Test fun oddSizesAndTheLastSeenImageWork() {
        val px = ByteArray(128 * 123) { (it % 4).toByte() }
        assertArrayEquals(px, Library.decode(Library.encode(Library.Item(9L, 9L, "Last Seen Image", 128, 123, px)))!!.pixels)
    }

    @Test fun rejectsOtherFiles() {
        assertNull(Library.decode("hello".toByteArray()))
        assertNull(Library.decode(ByteArray(0)))
    }

    @Test fun libraryPhotosHaveTheirOwnNumbersAndNames() {
        val p = Library.Item(42L, 0L, "Photo 05", 128, 112, pixels).photo(3)
        assertEquals(true, p.inLibrary)
        assertEquals("GBCam-library-42", p.fileStem)
        assertEquals(true, p.title.startsWith("Photo 05 · "))
    }

    @Test fun colourPicturesKeepTheirLayersAndStrengths() {
        val r = ByteArray(128 * 112) { 0 }; val g = ByteArray(128 * 112) { 3 }; val b = ByteArray(128 * 112) { 2 }
        val layers = ColorCombine.Layers(128, 112, listOf(r, g, b, null), floatArrayOf(1f, 1f, 0.5f, 1f))
        val back = Library.decode(Library.encode(Library.Item(5L, 6L, "Color", 128, 112, layers.grey(), layers)))!!
        val c = back.color!!
        assertArrayEquals(r, c.layers[0]); assertArrayEquals(g, c.layers[1]); assertArrayEquals(b, c.layers[2])
        assertNull(c.layers[3])
        assertEquals(0.5f, c.gains[2], 0f)
    }

    @Test fun greyPhotosHaveNoColour() {
        assertNull(Library.decode(Library.encode(Library.Item(1L, 2L, "x", 128, 112, pixels)))!!.color)
    }

    @Test fun binnedPhotosAreCrossedOutAndLeaveAfterADay() {
        val pixels = ByteArray(128 * 112)
        assertTrue(Library.Item(1L, 2L, "x", 128, 112, pixels, binnedAt = 5L).photo(0).deleted)
        assertFalse(Library.Item(1L, 2L, "x", 128, 112, pixels).photo(0).deleted)
        val t = 1_000_000L
        val day = 24 * Library.HOUR_MS
        assertFalse(Library.expired(t, t + day - 1, hours = 24))
        assertTrue(Library.expired(t, t + day, hours = 24))
        assertFalse(Library.expired(t, t + 1000 * day, hours = -1))
        assertEquals(24L, Library.hoursLeft(t, t + 1, hours = 24))
        assertEquals(1L, Library.hoursLeft(t, t + day - 1, hours = 24))
        assertNull(Library.hoursLeft(t, t, hours = -1))
    }
}
