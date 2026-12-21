package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsolesTest {
    /** A made-up Advance header: the fixed byte and a matching check byte, nothing else. */
    private fun advance(): ByteArray {
        val b = ByteArray(0x200); "MADE UP".toByteArray().copyInto(b, 0xA0); b[0xB2] = 0x96.toByte()
        var c = 0; for (i in 0xA0..0xBC) c -= b[i]; b[0xBD] = ((c - 0x19) and 0xFF).toByte()
        return b
    }

    @Test fun anAdvanceGameIsAnAdvanceGame() {
        assertTrue(Consoles.advance(advance())); assertEquals(IntroStyle.GBA, Consoles.of(advance()))
    }

    @Test fun aWrongCheckByteIsNoGame() {
        val b = advance(); b[0xBD] = (b[0xBD] + 1).toByte()
        assertFalse(Consoles.advance(b)); assertEquals(null, Consoles.of(b))
    }

    @Test fun aBackupIsNoGame() = assertEquals(null, Consoles.of(CameraSave.erasedImage()))
}
