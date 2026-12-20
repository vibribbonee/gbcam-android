package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrinterLogTest {
    private fun packet(cmd: Int, payload: List<Int>, compressed: Boolean = false): String {
        val head = listOf(cmd, if (compressed) 1 else 0, payload.size and 255, payload.size shr 8)
        val sum = (head + payload).sum() and 0xFFFF
        // Sync, header, data, checksum, then the printer's reply bytes, as the emulator logs them.
        return (listOf(0x88, 0x33) + head + payload + listOf(sum and 255, sum shr 8, 0x81, 0x00)).joinToString(" ") { "%02X".format(it) }
    }

    /** One row of 20 tiles where every pixel is colour 1 (low plane set). */
    private val row = List(20) { List(8) { listOf(0xFF, 0x00) }.flatten() }.flatten()

    private fun decode(vararg lines: String): List<Triple<Int, Int, ByteArray>> {
        val out = ArrayList<Triple<Int, Int, ByteArray>>()
        val log = PrinterLog { w, h, px -> out += Triple(w, h, px) }
        lines.forEach(log::line); log.flush()
        return out
    }

    @Test fun rawPacketsMakeAPicture() {
        val pics = decode("// INIT", packet(1, emptyList()), packet(4, row), packet(4, row), packet(4, emptyList()), packet(2, listOf(1, 0x13, 0xE4, 0x40)))
        assertEquals(1, pics.size)
        val (w, h, px) = pics[0]
        assertEquals(160, w); assertEquals(16, h)
        // Colour 1 through palette E4 is shade 1 (light grey).
        assertTrue(px.all { it.toInt() == 1 })
    }

    @Test fun thePaletteMapsColours() {
        // 0x1B reverses the shades: colour 1 becomes shade 2.
        val px = decode(packet(4, row), packet(2, listOf(1, 0, 0x1B, 0x40)))[0].third
        assertTrue(px.all { it.toInt() == 2 })
    }

    @Test fun compressedDataIsUnpacked() {
        // "FF 00" pairs can't be runs, so as literal blocks: a control byte n-1, then n bytes.
        val lit = row.chunked(128).flatMap { listOf(it.size - 1) + it }
        val px = decode(packet(4, lit, compressed = true), packet(2, listOf(1, 0, 0xE4, 0x40)))[0].third
        assertEquals(160 * 8, px.size)
        assertTrue(px.all { it.toInt() == 1 })
    }

    @Test fun runsRepeatABytes() {
        // A whole row of black: both planes 0xFF, 320 bytes as runs of 129 + 129 + 62.
        val runs = listOf(0x80 or 127, 0xFF, 0x80 or 127, 0xFF, 0x80 or 60, 0xFF)
        val px = decode(packet(4, runs, compressed = true), packet(2, listOf(1, 0, 0xE4, 0x40)))[0].third
        assertTrue(px.all { it.toInt() == 3 })
    }

    @Test fun badChecksumsAreSkipped() {
        val good = packet(4, row)
        val bad = good.split(" ").toMutableList().also { it[it.size - 4] = "00" }.joinToString(" ")
        assertTrue(decode(bad, packet(2, listOf(1, 0, 0xE4, 0x40))).isEmpty())
    }

    @Test fun tileLinesMakeAPicture() {
        val tile = List(8) { "FF 00" }.joinToString(" ")
        val pics = decode(*Array(40) { tile }, "// next", *Array(20) { tile })
        assertEquals(2, pics.size)
        assertEquals(16, pics[0].second); assertEquals(8, pics[1].second)
    }

    @Test fun packetsCanBeSplitOverLines() {
        val p = packet(4, row).split(" ")
        val pics = decode(p.take(100).joinToString(" "), p.drop(100).joinToString(" "), packet(2, listOf(1, 0, 0xE4, 0x40)))
        assertEquals(1, pics.size)
    }
}
