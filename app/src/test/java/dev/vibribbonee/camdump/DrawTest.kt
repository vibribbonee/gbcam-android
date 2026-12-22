package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawTest {
    private fun blank(w: Int = 8, h: Int = 8) = ByteArray(w * h)

    @Test fun lineHasNoGaps() {
        val px = Draw.line(blank(), 8, 8, 0, 0, 7, 3, 1, 3)
        assertEquals(3.toByte(), px[0]); assertEquals(3.toByte(), px[3 * 8 + 7])
        // One pixel per column on a shallow line.
        for (x in 0 until 8) assertEquals(1, (0 until 8).count { px[it * 8 + x] == 3.toByte() })
    }

    @Test fun fillStopsAtOtherShades() {
        val px = blank()
        for (y in 0 until 8) px[y * 8 + 4] = 2
        Draw.fill(px, 8, 8, 0, 0, 3)
        assertEquals(32, px.count { it == 3.toByte() }); assertEquals(0.toByte(), px[7])
    }

    @Test fun stampKeepsSeeThroughParts() {
        val s = Draw.Stamp(2, 1, intArrayOf(-1, 3))
        val px = Draw.stamp(ByteArray(4) { 1 }, 4, 1, s, 2, 0)
        assertEquals(listOf<Byte>(1, 1, 3, 1), px.toList())
    }

    @Test fun mirrorCopiesTheLeftHalf() {
        val px = byteArrayOf(1, 2, 0, 0)
        assertEquals(listOf<Byte>(1, 2, 2, 1), Draw.mirror(px, 4, 1, true).toList())
    }

    @Test fun enclosedLightPartsStay() {
        // A ring with a light middle: the outside goes see-through, the middle stays.
        val shades = intArrayOf(0, 0, 0, 0, 0, 0, 3, 3, 3, 0, 0, 3, 0, 3, 0, 0, 3, 3, 3, 0, 0, 0, 0, 0, 0)
        val out = Draw.seeThrough(5, 5, shades)
        assertEquals(-1, out[0]); assertEquals(0, out[12]); assertEquals(3, out[6])
    }

    @Test fun cameraSheetIsCutIntoStamps() {
        // A made-up sheet: in each of the eight columns two blobs, an empty row between them.
        val bank = ByteArray(0x4000)
        fun set(x: Int, y: Int) { val t = y / 8 * 32 + x / 8; val r = y % 8; bank[t * 16 + r * 2] = (bank[t * 16 + r * 2].toInt() or (0x80 shr (x % 8))).toByte() }
        for (c in 0 until 8) for (y in 0 until 4) for (x in 4 until 12) { set(c * 32 + x, y); set(c * 32 + x, y + 10) }
        val l = CartStamps.find(bank)
        assertEquals(16, l.size); assertEquals(8, l[0].w); assertEquals(4, l[0].h)
        val back = CartStamps.decode(CartStamps.encode(l))
        assertEquals(l.size, back.size); assertTrue(back[3].px.contentEquals(l[3].px))
    }

    @Test fun nothingIsDrawnWhereTheScreenGoes() {
        val px = Draw.clear(ByteArray(16) { 3 }, 4, 1, 1, 3, 3)
        assertEquals(0.toByte(), px[5]); assertEquals(0.toByte(), px[10]); assertEquals(3.toByte(), px[0])
    }

    @Test fun textStampHasLettersAndAnEdge() {
        val s = Draw.textStamp("Hi", 3, outline = true)!!
        assertEquals(2 * PixelFont.ADVANCE - 1 + 2, s.w); assertEquals(PixelFont.H + 2, s.h)
        // Lower case falls back to the capitals; dark letters get a light edge; the rest stays see-through.
        assertEquals(true, s.px.any { it == 3 }); assertEquals(true, s.px.any { it == 0 }); assertEquals(true, s.px.any { it == -1 })
        assertEquals(null, Draw.textStamp("", 3, true))
        assertEquals(false, Draw.textStamp("A", 1, false)!!.px.any { it == 0 || it == 3 })
    }

    @Test fun ownStampsAreSquare() { Draw.OWN.forEach { assertEquals(it.w * it.h, it.px.size) } }

    /** A made-up symbols bank: a filled square, then hollow boxes; each comes out cut to its ink, its outside see-through. */
    @Test fun cameraSymbolsAreCutToTheirInk() {
        val bank = ByteArray(0x4000)
        fun put(g: Int, x: Int, y: Int) { val b = (CartSymbols.FIRST + g) * 64 + ((y / 8) * 2 + x / 8) * 16 + (y % 8) * 2
            bank[b] = (bank[b].toInt() or (0x80 shr (x % 8))).toByte(); bank[b + 1] = (bank[b + 1].toInt() or (0x80 shr (x % 8))).toByte() }
        for (y in 1 until 15) for (x in 1 until 15) put(0, x, y)
        for (g in 1 until 50) for (k in 0 until 8) { put(g, 4 + k, 4); put(g, 4 + k, 11); put(g, 4, 4 + k); put(g, 11, 4 + k) }
        val l = CartSymbols.find(bank)
        assertEquals(50, l.size)
        assertEquals(14, l[0].w); assertEquals(3, l[0].px[0])
        // The box: 8 × 8, black rim, white inside (not see-through: it's closed).
        assertEquals(8, l[1].w); assertEquals(8, l[1].h); assertEquals(3, l[1].px[0]); assertEquals(0, l[1].px[3 * 8 + 3])
        // Not the sheet we know: nothing.
        assertEquals(0, CartSymbols.find(ByteArray(0x4000)).size)
    }

    /** The camera's pictures: a slot every 0x1000 from bank 0x36; the two placeholders, plain fills and repeats are left out. */
    @Test fun cameraPicturesSkipPlaceholdersAndFills() {
        val banks = HashMap<Int, ByteArray>()
        fun slot(s: Int, shadeOf: (Int, Int) -> Int) {
            val b = banks.getOrPut(CartAlbum.FIRST_BANK + s / 4) { ByteArray(0x4000) }
            val tiles = GbPicture.encodeTiles(ByteArray(128 * 112) { i -> shadeOf(i % 128, i / 128).toByte() }, 128, 112)
            tiles.copyInto(b, (s % 4) * 0x1000)
        }
        // Each slot its own tiles of random shades.
        fun pattern(s: Int, x: Int, y: Int) = ((((s * 73856093) xor (((y / 8) * 16 + x / 8) * 19349663)) * -1640531535) ushr 28) and 3
        for (s in 0 until 32) slot(s) { x, y -> when (s) { 5 -> 3; 9 -> pattern(7, x, y); else -> pattern(s, x, y) } }
        val l = CartAlbum.find { banks[it] ?: ByteArray(0x4000) }
        // 32 − 2 placeholders − 1 fill (slot 5) − 1 repeat (slot 9 = slot 7) = 28.
        assertEquals(28, l.size)
        assertEquals(pattern(2, 0, 0).toByte(), l[0][0])
        assertTrue(CartAlbum.find { ByteArray(0x4000) }.isEmpty())
    }
}
