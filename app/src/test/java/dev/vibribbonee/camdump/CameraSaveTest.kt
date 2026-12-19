package dev.vibribbonee.camdump

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraSaveTest {

    private fun saveWithOrder(vararg order: Int): ByteArray {
        val b = CameraSave.erasedImage()
        order.forEachIndexed { slot, pos -> b[0x11D7 + slot] = pos.toByte() }
        return b
    }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // Album order as a real camera stored it: 9 photos in slots 0-2 and 6-11, slots 3-5 free.
    private val realOrder = hex("000708ffffff010203040506" + "ff".repeat(18))

    @Test fun checksumMatchesARealCamera() {
        val block = CameraSave.albumBlock(realOrder)
        assertEquals("Magic", String(block, 30, 5, Charsets.US_ASCII))
        assertArrayEquals(hex("3ee2"), block.copyOfRange(35, 37))
        assertArrayEquals(byteArrayOf(0x11, 0x15), CameraSave.ALBUM_EMPTY_BLOCK.copyOfRange(35, 37))
    }

    @Test fun deletingAPhotoFreesItsSlotAndMovesLaterOnesUp() {
        val data = CameraSave.erasedImage()
        CameraSave.albumBlock(realOrder).let { it.copyInto(data, 0x11B2); it.copyInto(data, 0x11D7) }
        val save = CameraSave(data.copyOf())
        val second = save.photos.first { it.index == 1 }
        assertEquals(6, second.slot)

        val album = save.albumWithout(second.slot)
        assertArrayEquals(CameraSave.albumBlock(hex("000607ffffffff0102030405" + "ff".repeat(18))), album)

        album.copyInto(data, 0x11B2); album.copyInto(data, 0x11D7)
        val after = CameraSave(data)
        assertEquals(8, after.activeCount)
        assertEquals(listOf(0, 7, 8, 9, 10, 11, 1, 2), after.photos.filter { !it.deleted }.map { it.slot })
        assertFalse(after.sameAlbumAs(save))
    }

    @Test fun erasedSaveHasNoActivePhotos() {
        val s = CameraSave(CameraSave.erasedImage())
        assertEquals(30, s.photos.size)
        assertEquals(0, s.activeCount)
        assertTrue(s.photos.all { it.deleted })
        assertTrue(s.hasMagic)
    }

    @Test fun albumOrderMapsSlotsToPositions() {
        // Slot 0 is shown second, slot 1 first, slot 2 deleted.
        val data = saveWithOrder(1, 0, 0xFF)
        // Mark slot 1's first pixel row fully dark (both bitplanes set).
        data[0x2000 + 1 * 0x1000] = 0xFF.toByte()
        data[0x2000 + 1 * 0x1000 + 1] = 0xFF.toByte()
        val s = CameraSave(data)
        assertEquals(2, s.activeCount)
        val first = s.photos[0]
        assertFalse(first.deleted)
        assertEquals(3, first.pixels[0].toInt())
        assertEquals(3, first.pixels[7].toInt())
        assertEquals(0, first.pixels[8].toInt())
        assertEquals(0, s.photos[1].pixels[0].toInt())
    }

    @Test fun bitplaneOrderMatchesFlashGbx() {
        val data = saveWithOrder(0)
        // First byte = low bit, second byte = high bit.
        data[0x2000] = 0x80.toByte()       // pixel 0 low bit
        data[0x2000 + 1] = 0x40           // pixel 1 high bit
        val p = CameraSave(data).photos[0].pixels
        assertEquals(1, p[0].toInt())
        assertEquals(2, p[1].toInt())
    }

    @Test fun duplicateOrderEntryCountsAsDeleted() {
        val s = CameraSave(saveWithOrder(0, 0))
        assertEquals(1, s.activeCount)
    }

    @Test fun lastSeenIs128x123() {
        val s = CameraSave(CameraSave.erasedImage())
        assertEquals(123, s.lastSeen.height)
        assertEquals(128 * 123, s.lastSeen.pixels.size)
    }

    @Test fun emptyAlbumBlockMatchesFlashGbx() {
        val expected = ByteArray(30) { 0xFF.toByte() } + byteArrayOf(0x4D, 0x61, 0x67, 0x69, 0x63, 0x11, 0x15)
        assertArrayEquals(expected, CameraSave.ALBUM_EMPTY_BLOCK)
        val img = CameraSave.erasedImage()
        assertArrayEquals(expected, img.copyOfRange(0x11B2, 0x11D7))
        assertArrayEquals(expected, img.copyOfRange(0x11D7, 0x11FC))
    }
}

class RecoverIntoFreeSlotTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun aPhotoCopiedIntoAFreeSlotJoinsTheAlbumAsTheNewest() {
        // Two photos in slots 0 and 1; the camera has since added one in slot 2.
        val data = ByteArray(CameraSave.SAVE_SIZE)
        val order = hex("000102" + "ff".repeat(27))
        val save = CameraSave(data).withAlbum(CameraSave.albumBlock(order))
        val album = save.albumWith(5)
        val after = save.withAlbum(album)
        org.junit.Assert.assertEquals(4, after.activeCount)
        org.junit.Assert.assertEquals(5, after.photos[3].slot)
    }
}
