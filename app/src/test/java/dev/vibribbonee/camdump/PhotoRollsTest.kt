package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoRollsTest {
    @Test fun rollsSitAfterTheFirst128kOfRom() {
        // gb-photo: slot_to_sector(slot, ofs) = ((slot + 1) << 3) + (ofs << 2), in 16 KB banks.
        assertEquals(8, CameraCart.rollBank(0, 0)); assertEquals(15, CameraCart.rollBank(0, 7))
        assertEquals(56, CameraCart.rollBank(6, 0)); assertEquals(63, CameraCart.rollBank(6, 7))
        assertEquals(0x20000, CameraCart.rollBank(0, 0) * CameraCart.ROM_BANK_SIZE)
    }

    @Test fun albumBlocksAreChecked() {
        val order = ByteArray(30) { if (it < 3) it.toByte() else 0xFF.toByte() }
        val good = CameraSave.albumBlock(order)
        assertTrue(CameraSave.validAlbumBlock(good))
        assertTrue(CameraSave.validAlbumBlock(CameraSave.ALBUM_EMPTY_BLOCK))
        assertFalse(CameraSave.validAlbumBlock(good.copyOf().also { it[36] = (it[36] + 1).toByte() }))
        assertFalse(CameraSave.validAlbumBlock(ByteArray(37) { 0xFF.toByte() }))
        assertFalse(CameraSave.validAlbumBlock(ByteArray(37)))
    }
}
