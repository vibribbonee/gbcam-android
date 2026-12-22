package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class ConsoleFontsTest {
    private fun glyph(c: Char) = PxGlyph(PixelFont.W, PixelFont.H, PixelFont.glyphs[c.code]!!, PixelFont.ADVANCE)

    @Test fun roundedCutsOnlyTurningCorners() {
        val z = ConsoleFonts.rounded(glyph('Z'))
        assertFalse(z[4, 0]); assertTrue(z[3, 0])
        // A straight left stem keeps its corners: B and D stay B and D, not 8 and O.
        for (c in "BDE") assertTrue("$c", ConsoleFonts.rounded(glyph(c))[0, 0])
        // T's arm ends have one neighbour: they stay.
        val t = ConsoleFonts.rounded(glyph('T'))
        assertTrue(t[0, 0]); assertTrue(t[4, 0])
    }

    /** Styling never makes two different letters or digits look the same (Color's D was an O, its B an 8). */
    @Test fun stylingKeepsLettersApart() {
        val chars = ('A'..'Z') + ('0'..'9')
        for (kind in IntroStyle.entries) {
            val g = ConsoleFonts.glyphs(kind, false)
            for (a in chars) for (b in chars) if (a < b) assertFalse("$kind: $a looks like $b", g.getValue(a.code).px contentEquals g.getValue(b.code).px && g.getValue(a.code).w == g.getValue(b.code).w)
        }
        val c = ConsoleFonts.glyphs(IntroStyle.GBC, false)
        assertTrue("Color's D keeps its square corner", c.getValue('D'.code)[0, 0])
    }

    /** Super's heavy strokes thicken flat runs only: G stays open on the right, so it doesn't read as B. */
    @Test fun heavyKeepsOpeningsOpen() {
        val g = glyph('G'); val h = ConsoleFonts.heavy(g)
        for (y in 0 until g.h) if (!g[g.w - 1, y] && (y == 0 || !g[g.w - 2, y - 1] || !g[g.w - 1, y - 1])) assertEquals("row $y", g[g.w - 1, y] || (y > 0 && g[g.w - 1, y - 1] && g[g.w - 2, y - 1]), h[g.w - 1, y])
        assertTrue(h[1, 1])   // the top bar is two thick
    }

    @Test fun proportionalLettersAreAsWideAsTheirInk() {
        val i = ConsoleFonts.proportional(glyph('I')); val w = ConsoleFonts.proportional(glyph('W'))
        assertTrue(i.adv < w.adv)
        assertEquals(i.w + 1, i.adv)
        assertTrue((0 until i.h).any { i[0, it] })   // trimmed: ink in the first column
    }

    @Test fun heavyKeepsTheWidthChunkyAddsOne() {
        val h = ConsoleFonts.heavy(glyph('H')); val c = ConsoleFonts.chunky(glyph('H'))
        assertEquals(PixelFont.W, h.w); assertEquals(PixelFont.H + 1, h.h); assertEquals(PixelFont.ADVANCE, h.adv)
        assertEquals(PixelFont.W + 1, c.w); assertEquals(PixelFont.ADVANCE + 1, c.adv)
    }

    @Test fun smallLettersUseTheCapitals() {
        IntroStyle.entries.filter { it != IntroStyle.OFF }.forEach { k ->
            val g = ConsoleFonts.glyphs(k, bold = false)
            assertTrue(k.name, g['a'.code]!!.px.contentEquals(g['A'.code]!!.px))
        }
    }

    /** Reads a font's table directory: tag → (offset, length). */
    private fun tables(f: ByteArray): Map<String, Pair<Int, Int>> {
        val b = ByteBuffer.wrap(f); val n = b.getShort(4).toInt()
        return (0 until n).associate { i -> val at = 12 + 16 * i
            String(f, at, 4, Charsets.US_ASCII) to (b.getInt(at + 8) to b.getInt(at + 12)) }
    }

    @Test fun builtFontsAreWellFormed() {
        for (k in listOf(IntroStyle.GBC, IntroStyle.GBA, IntroStyle.SGB, IntroStyle.GBP)) for (bold in listOf(false, true)) {
            val f = PixelTtf.build(ConsoleFonts.glyphs(k, bold), em = 8, top = 7, name = "Test", bold = bold)
            assertEquals(0x00010000, ByteBuffer.wrap(f).getInt(0))
            val t = tables(f)
            assertEquals(setOf("OS/2", "cmap", "glyf", "head", "hhea", "hmtx", "loca", "maxp", "name", "post"), t.keys)
            t.values.forEach { (o, l) -> assertTrue(o % 4 == 0 && o + l <= f.size) }
            // The whole file's checksum comes out at the fixed value, as the format asks.
            assertEquals(0xB1B0AFBA.toInt(), PixelTtf.checksum(f))
            val head = t["head"]!!.first
            assertEquals(0x5F0F3CF5, ByteBuffer.wrap(f).getInt(head + 12))
            assertEquals(8 * 128, ByteBuffer.wrap(f).getShort(head + 18).toInt())
            // As many glyphs in maxp as hmtx entries.
            val n = ByteBuffer.wrap(f).getShort(t["maxp"]!!.first + 4).toInt()
            assertEquals(n * 4, t["hmtx"]!!.second)
        }
        // The same glyphs make the same file.
        val g = ConsoleFonts.glyphs(IntroStyle.GBC, false)
        assertTrue(PixelTtf.build(g, 8, 7, "A", false).contentEquals(PixelTtf.build(g, 8, 7, "A", false)))
    }

    /** A made-up sheet in the camera font's layout: a box per letter, a small low dot, a one-row dash. */
    private fun sheet(): ByteArray {
        val order = "ABCDEFGHIJKLMNOPQRSTUVWXYZÁÂÀÄÉÊÈËÍÏÓÖÚÜÑ',.-abcdefghijklmnopqrstuvwxyzáâàäéêèëíïóöúüñçß!?0123456789"
        val d = ByteArray(100 * 64)
        fun set(g: Int, x: Int, y: Int) { val q = (y / 8) * 2 + x / 8; val b = g * 64 + q * 16 + (y % 8) * 2
            d[b] = (d[b].toInt() or (0x80 shr (x % 8))).toByte(); d[b + 1] = d[b] }
        order.forEachIndexed { g, ch ->
            when (ch) {
                '.' -> { set(g, 4, 11); set(g, 5, 11); set(g, 4, 12); set(g, 5, 12) }
                '-' -> for (x in 3..11) set(g, x, 8)
                else -> { for (x in 3..(4 + g % 7)) { set(g, x, 3); set(g, x, 12) }; for (y in 3..12) set(g, 3, y) }
            }
        }
        return d
    }

    @Test fun cameraFontIsReadFromItsSheet() {
        val g = CartFont.glyphs(sheet())
        assertNotNull(g)
        assertEquals(16, g!!['A'.code]!!.h)
        assertTrue(g['a'.code] != null && g['5'.code] != null)
        // A letter the camera has no drawing of comes from our own font, doubled.
        assertEquals(PixelFont.W * 2, g['/'.code]!!.w)
        val f = PixelTtf.build(g, em = 16, top = 13, name = "Camera", bold = false)
        assertEquals(0xB1B0AFBA.toInt(), PixelTtf.checksum(f))
        assertNotNull(CartFont.find(sheet() + ByteArray(0x4000 - 6400)))
    }

    @Test fun anythingElseIsNotTakenForTheCameraFont() {
        assertNull(CartFont.glyphs(ByteArray(6400)))
        assertNull(CartFont.find(ByteArray(0x4000) { 0x55 }))
        assertNull(CartFont.find(ByteArray(10)))
    }

    /** A made-up variable-width font laid out as Photo! keeps its own: found by its shape, letters come back by character. */
    @Test fun photoFontsAreFoundByTheirShape() {
        val bank = ByteArray(0x4000)
        val n = 96; val table = 0x200; val widths = table + 256; val bitmaps = widths + n
        // Character c → glyph c − 0x20 from a space up; below that glyph 0.
        for (c in 0x20 until 0x80) bank[table + c] = (c - 0x20).toByte()
        for (g in 0 until n) { bank[widths + g] = (if (g == 0) 3 else 1 + g % 6).toByte()
            for (r in 0 until 8) bank[bitmaps + 8 * g + r] = if (g == 0) 0 else (0x80 ushr (r % 2)).toByte() }
        fun le(o: Int, v: Int) { bank[o] = v.toByte(); bank[o + 1] = (v shr 8).toByte() }
        bank[0x40] = 2; le(0x41, 0x4000 + table); le(0x43, 0x4000 + widths); le(0x45, 0x4000 + bitmaps)
        val found = VwfFont.find(bank)
        assertEquals(1, found.size)
        val g = VwfFont.glyphs(found[0])!!
        val a = g.getValue('A'.code)
        assertEquals(1 + ('A'.code - 0x20) % 6, a.w); assertEquals(8, a.h)
        assertTrue(a[0, 0]); assertFalse(a[0, 1]); assertTrue(a[1, 1] || a.w == 1)
        assertEquals(3, g.getValue(' '.code).adv)
        // Nothing like it in a blank or noisy bank.
        assertTrue(VwfFont.find(ByteArray(0x4000)).isEmpty())
        assertTrue(VwfFont.find(ByteArray(0x4000) { (it * 7).toByte() }).isEmpty())
    }
}
