package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class CrtTest {
    private val w = 64; private val h = 56; private val s = 6
    private fun light(c: Int, ch: Int) = ((c shr (16 - 8 * ch) and 255) / 255.0).pow(2.2)

    @Test fun staysAsBrightAsThePicture() {
        for (v in listOf(30, 60, 128, 200)) {
            val px = CrtRenderer.renderPixels(IntArray(w * h) { (0xFF shl 24) or v * 0x010101 }, w, h, s)
            assertEquals(w * s * h * s, px.size)
            // The middle, away from the darker corners.
            var sum = 0.0; var n = 0
            for (y in h * s / 4 until h * s * 3 / 4) for (x in w * s / 4 until w * s * 3 / 4) { sum += (0..2).sumOf { light(px[y * w * s + x], it) } / 3; n++ }
            val want = (v / 255.0).pow(2.2)
            assertTrue("$v: ${sum / n} for $want", sum / n in want * 0.9..want * 1.1)
        }
    }

    @Test fun showsLines() {
        val px = CrtRenderer.renderPixels(IntArray(w * h) { -0x7f7f80 }, w, h, s)
        fun row(y: Int) = (0 until 3).sumOf { light(px[y * w * s + w * s / 2 + it], 1) }
        val y0 = h / 2 * s
        assertTrue(row(y0 + s / 2) > 1.5 * row(y0))
    }

    @Test fun lookIsRememberedAndOldSettingsStillRead() {
        val crt = LcdSpec(enabled = true, crt = true)
        assertEquals(crt, LcdSpec.decode(crt.encode()))
        assertEquals(LcdSpec(true, 2, true, false, false), LcdSpec.decode("true,2,true,false,false"))
    }
}
