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

    /** Whatever the cable and the glass, a plain picture keeps its colour and brightness. */
    @Test fun everyCableAndGlassKeepsPlainColours() {
        for (c in listOf(0x808080, 0xC08040, 0x4060A0)) for (cable in Cable.entries) for (mask in Mask.entries) for (pal in listOf(false, true)) {
            val px = CrtRenderer.renderPixels(IntArray(w * h) { (0xFF shl 24) or c }, w, h, s, cable, mask, pal)
            for (ch in 0..2) {
                var sum = 0.0; var n = 0
                for (y in h * s / 4 until h * s * 3 / 4) for (x in w * s / 4 until w * s * 3 / 4) { sum += light(px[y * w * s + x], ch); n++ }
                val want = ((c shr (16 - 8 * ch) and 255) / 255.0).pow(2.2)
                assertEquals("$cable $mask $pal ${Integer.toHexString(c)} $ch", want, sum / n, want * 0.12 + 0.01)
            }
        }
    }

    /** Composite makes colours out of a grey pattern of single dots, less so on a European TV; the other cables don't. */
    @Test fun compositeColoursFinePatterns() {
        val grey = IntArray(w * h) { if ((it % w + it / w) % 2 == 0) -1 else (0xFF shl 24) }
        fun colour(cable: Cable, pal: Boolean = false): Double {
            val px = CrtRenderer.renderPixels(grey, w, h, s, cable, Mask.STRIPES, pal); var sum = 0.0; var n = 0
            // Means over whole stripes, so the glass itself doesn't count.
            for (y in h * s / 4 until h * s * 3 / 4) for (x in w * s / 4 / 3 * 3 until w * s * 3 / 4 step 6) {
                val m = (0..2).map { ch -> (0 until 6).sumOf { light(px[y * w * s + x + it], ch) } / 6 }; sum += m.max() - m.min(); n++ }
            return sum / n
        }
        val rgb = colour(Cable.RGB); val ntsc = colour(Cable.COMPOSITE); val pal = colour(Cable.COMPOSITE, true)
        println("colour: rgb $rgb component ${colour(Cable.COMPONENT)} s-video ${colour(Cable.S_VIDEO)} ntsc $ntsc pal $pal")
        assertTrue(ntsc > rgb + 0.04); assertTrue(pal < ntsc); assertTrue(colour(Cable.S_VIDEO) < rgb + 0.02)
    }

    @Test fun tvOptionsAreRemembered() {
        val tv = LcdSpec(enabled = true, crt = true, cable = Cable.COMPOSITE, mask = Mask.DOTS, pal = true)
        assertEquals(tv, LcdSpec.decode(tv.encode()))
        assertEquals(Cable.RGB, LcdSpec.decode("true,2,true,false,false,true").cable)
    }
}
