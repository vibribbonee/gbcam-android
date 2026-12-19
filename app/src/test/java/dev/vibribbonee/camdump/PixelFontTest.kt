package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelFontTest {
    @Test fun anEmojiIsOneLetter() {
        assertEquals(2, PixelFont.length("💡A"))
        assertEquals(PixelFont.width("BA", 1), PixelFont.width("💡A", 1))
    }

    @Test fun everyOfferedSymbolHasPixels() {
        for (s in PixelFont.symbols) {
            var lit = 0
            PixelFont.draw(s, 0, 0, 1) { _, _ -> lit++ }
            assertTrue("$s draws nothing", lit > 0)
        }
    }

    @Test fun lowercaseAccentsUseTheCapitals() {
        var a = 0; var b = 0
        PixelFont.draw("ü", 0, 0, 1) { _, _ -> a++ }
        PixelFont.draw("Ü", 0, 0, 1) { _, _ -> b++ }
        assertEquals(b, a)
        assertTrue(a > 0)
    }
}
