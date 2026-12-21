package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** A made-up game that finds the Super Game Boy, then sends it a border the way real games do. */
class SgbBorderTest {
    private class Asm(val org: Int) {
        private val o = ByteArrayOutputStream()
        val at get() = org + o.size()
        fun b(vararg v: Int) { v.forEach { o.write(it) } }
        fun w(op: Int, a: Int) = b(op, a and 0xFF, a shr 8)
        fun back(op: Int, to: Int) = b(op, (to - at - 2) and 0xFF)
        fun bytes(): ByteArray = o.toByteArray()
    }

    /** 64 KB (MBC1): code in bank 0, border tiles in bank 2, map and colours in bank 3. */
    private fun game(sgb: Boolean = true): ByteArray {
        val rom = ByteArray(0x10000)
        fun put(at: Int, vararg v: Int) = v.forEachIndexed { i, x -> rom[at + i] = x.toByte() }
        // Packets: MLT_REQ (two players), CHR_TRN, PCT_TRN.
        put(0x1000, 0x89, 1); put(0x1010, 0x99, 0); put(0x1020, 0xA1)
        val a = Asm(0x200)
        // send: HL = packet
        val send = a.at
        a.b(0x3E, 0x00, 0xE0, 0x00, 0x3E, 0x30, 0xE0, 0x00, 0x06, 16)                // start; B = 16
        val byte = a.at; a.b(0x0E, 8, 0x2A, 0x57)                                    // C = 8, D = (HL+)
        val bit = a.at; a.b(0xCB, 0x3A, 0x3E, 0x10, 0x38, 2, 0x3E, 0x20, 0xE0, 0x00, 0x3E, 0x30, 0xE0, 0x00, 0x0D); a.back(0x20, bit)
        a.b(0x05); a.back(0x20, byte)
        a.b(0x3E, 0x20, 0xE0, 0x00, 0x3E, 0x30, 0xE0, 0x00, 0xC9)                    // stop bit
        // frames: waits B frames (LY 0 → 144)
        val frames = a.at; val w1 = a.at; a.b(0xF0, 0x44, 0xFE, 0x90); a.back(0x20, w1); val w2 = a.at; a.b(0xF0, 0x44, 0xFE, 0x90); a.back(0x28, w2); a.b(0x05); a.back(0x20, w1); a.b(0xC9)
        // show: ROM bank A onto the tiles with the screen off, map 0, 1, 2 …
        val show = a.at
        a.w(0xEA, 0x2000); a.b(0x06, 1); a.w(0xCD, frames); a.b(0xAF, 0xE0, 0x40)
        a.w(0x21, 0x4000); a.w(0x11, 0x8000); a.w(0x01, 0x1000)
        val copy = a.at; a.b(0x2A, 0x12, 0x13, 0x0B, 0x78, 0xB1); a.back(0x20, copy)
        a.w(0x21, 0x9800); a.b(0xAF, 0x57, 0x0E, 13)                                 // D = tile, C = rows
        val row = a.at; a.b(0x06, 20); val col = a.at; a.b(0x7A, 0x22, 0x14, 0x05); a.back(0x20, col)
        a.b(0xD5); a.w(0x11, 12); a.b(0x19, 0xD1, 0x0D); a.back(0x20, row)
        a.b(0x3E, 0xE4, 0xE0, 0x47, 0x3E, 0x91, 0xE0, 0x40, 0x06, 2); a.w(0xCD, frames); a.b(0xC9)
        val main = a.at
        a.b(0xF3); a.w(0x31, 0xDFFF); a.w(0x21, 0x1000); a.w(0xCD, send); a.b(0x06, 4); a.w(0xCD, frames)
        // Two reads that give different players mean there's a Super Game Boy; else stay here.
        a.b(0x3E, 0x30, 0xE0, 0x00, 0xF0, 0x00, 0x47, 0x3E, 0x20, 0xE0, 0x00, 0x3E, 0x10, 0xE0, 0x00, 0x3E, 0x30, 0xE0, 0x00, 0xF0, 0x00, 0xB8)
        val none = a.at; a.back(0x28, none)
        for ((bank, packet) in listOf(2 to 0x1010, 3 to 0x1020)) { a.b(0x3E, bank); a.w(0xCD, show); a.w(0x21, packet); a.w(0xCD, send); a.b(0x06, 6); a.w(0xCD, frames) }
        val end = a.at; a.back(0x18, end)
        a.bytes().copyInto(rom, 0x200)
        put(0x100, 0x00, 0xC3, main and 0xFF, main shr 8)
        "MADE UP GAME".toByteArray().copyInto(rom, 0x134)
        rom[0x146] = if (sgb) 3 else 0; rom[0x147] = 1; rom[0x148] = 1; rom[0x14B] = 0x33
        var c = 0; for (i in 0x134..0x14C) c = c - rom[i] - 1; rom[0x14D] = c.toByte()
        // Tile 1: all colour 1; tile 2: left half colour 8 (only the fourth plane).
        for (r in 0 until 8) { rom[0x8000 + 32 + r * 2] = 0xFF.toByte(); rom[0x8000 + 64 + 17 + r * 2] = 0xF0.toByte() }
        fun word(at: Int, v: Int) { rom[0xC000 + at] = v.toByte(); rom[0xC000 + at + 1] = (v shr 8).toByte() }
        for (y in 0 until 28) for (x in 0 until 32) if (y !in 5..22 || x !in 6..25) word((y * 32 + x) * 2, 1 or (4 shl 10))
        word(0, 2 or (5 shl 10)); word(2, 2 or (5 shl 10) or 0x4000)                 // the second one mirrored
        word(0x800 + 2, 31); word(0x820 + 16, 31 shl 10)                             // red; blue in the second palette
        return rom
    }
    private fun bankOf(rom: ByteArray) = { n: Int -> rom.copyOfRange(n * 0x4000, (n + 1) * 0x4000) }

    @Test fun catchesTheBorderAGameSends() {
        val rom = game(); val h = SgbBorder.Header(rom)
        assertTrue(h.valid); assertTrue(h.sgb); assertEquals("MADE UP GAME", h.title); assertEquals(4, h.banks)
        val found = SgbBorder.find(h, 10, bank = bankOf(rom)).borders
        assertEquals(1, found.size)
        val p = found[0]; val red = 0xFFFF0000.toInt(); val blue = 0xFF0000FF.toInt()
        assertEquals(blue, p[0]); assertEquals(0, p[7]); assertEquals(0, p[8]); assertEquals(blue, p[15])
        assertEquals(red, p[16]); assertEquals(red, p[p.size - 1])
        // The Game Boy's screen stays open.
        assertEquals(0, p[SgbBorder.HOLE_Y * SgbBorder.W + SgbBorder.HOLE_X]); assertEquals(red, p[SgbBorder.HOLE_Y * SgbBorder.W + SgbBorder.HOLE_X - 1])
        assertEquals(0, p[(SgbBorder.HOLE_Y + 143) * SgbBorder.W + SgbBorder.HOLE_X + 159]); assertEquals(red, p[(SgbBorder.HOLE_Y + 144) * SgbBorder.W + 128])
    }

    @Test fun aBadReadIsNotAGame() {
        assertFalse(SgbBorder.Header(ByteArray(0x4000)).valid)
        assertFalse(SgbBorder.Header(ByteArray(0x4000) { -1 }).valid)
        assertFalse(SgbBorder.Header(game(sgb = false)).sgb)
        // Garbage behind a good header ends instead of hanging.
        val rom = game(); java.util.Random(1).nextBytes(rom); game().copyInto(rom, 0x100, 0x100, 0x150)
        SgbBorder.find(SgbBorder.Header(rom), 3, bank = bankOf(rom))
    }
}
