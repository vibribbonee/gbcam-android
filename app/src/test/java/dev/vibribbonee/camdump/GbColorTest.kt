package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [MiniGb] as a Game Boy Color, with a made-up program. */
class GbColorTest {
    private fun run(color: Boolean, vararg code: Int): MiniGb {
        val rom = ByteArray(0x8000); (code.toList() + listOf(0x18, 0xFE)).forEachIndexed { i, b -> rom[0x100 + i] = b.toByte() }
        return MiniGb(2, 0, superGb = false, color = color) { n -> rom.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }.also { it.draws = true }
    }
    private fun MiniGb.frames(n: Int): Int { var k = 0; onFrame = { k++ }; val end = clock + 70224L * n; while (clock < end) step(); return k }

    // Background colour 0 of palette 0 becomes red.
    private val red = intArrayOf(0x3E, 0x80, 0xE0, 0x68, 0x3E, 0x1F, 0xE0, 0x69, 0x3E, 0x00, 0xE0, 0x69)

    @Test fun palettesColourThePicture() { val gb = run(true, *red); gb.frames(3); assertTrue(gb.colors.all { it == 0x1F }) }

    @Test fun doubleSpeedKeepsTheScreensPace() {
        val gb = run(true, 0x3E, 0x01, 0xE0, 0x4D, 0x10, 0x00); val n = gb.frames(60)
        assertEquals(0x80, gb.read(0xFF4D) and 0x81); assertTrue("$n", n in 59..61)
    }

    @Test fun memoryBanksAreSeparate() {
        val gb = run(true); gb.write(0xFF70, 2); gb.write(0xD000, 22); gb.write(0xFF70, 3); gb.write(0xD000, 33); gb.write(0xC000, 11)
        gb.write(0xFF70, 2); assertEquals(22, gb.read(0xD000)); assertEquals(11, gb.read(0xC000))
        gb.write(0xFF4F, 1); gb.write(0x8000, 5); gb.write(0xFF4F, 0); assertEquals(0, gb.read(0x8000))
    }

    @Test fun fastCopyFillsPictureMemory() {
        val gb = run(true); for (i in 0 until 32) gb.write(0xC000 + i, i + 1)
        gb.write(0xFF51, 0xC0); gb.write(0xFF52, 0); gb.write(0xFF53, 0x81); gb.write(0xFF54, 0); gb.write(0xFF55, 1)
        assertEquals(32, gb.read(0x811F)); assertEquals(0, gb.read(0x8120)); assertEquals(0xFF, gb.read(0xFF55))
    }

    @Test fun aPlainGameBoyKnowsNoneOfIt() { val gb = run(false, *red); gb.frames(3); assertEquals(0xFF, gb.read(0xFF4D)); assertEquals(0xFF, gb.read(0xFF69)); assertEquals(0, gb.colors.size) }

    /** LSDj reads FF26 at start: F0 (no start-up ding) means a Super Game Boy to it, and it plays 2.4 % low and slow. */
    @Test fun soundStartsAsAGameBoyLeavesIt() { for (c in listOf(false, true)) assertEquals(0xF1, GbApu(color = c).read(0x26)) }
}
