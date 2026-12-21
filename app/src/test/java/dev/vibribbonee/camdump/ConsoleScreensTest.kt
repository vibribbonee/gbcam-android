package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsoleScreensTest {
    private val black = 0xFF000000.toInt()
    private val white = 0xFFFFFFFF.toInt()

    /** A made-up picture: a diagonal edge, black below-left, white above-right. */
    private fun diagonal(n: Int) = IntArray(n * n) { if (it % n > it / n) white else black }

    private fun mean(px: IntArray, ch: Int = -1) = px.map { c -> if (ch < 0) ((c shr 16 and 255) + (c shr 8 and 255) + (c and 255)) / 3.0 else (c shr (16 - 8 * ch) and 255).toDouble() }.average()

    @Test fun scale2xKeepsFlatAreasAndSmoothsDiagonals() {
        val flat = ConsoleScreens.scale2x(IntArray(16) { white }, 4, 4)
        assertEquals(64, flat.size); assertTrue(flat.all { it == white })
        val n = 6; val d = ConsoleScreens.scale2x(diagonal(n), n, n)
        // Nearest neighbour would make 2×2 steps; Scale2x fills the step's corner, so the edge is a straight diagonal.
        val near = IntArray(4 * n * n) { val x = it % (2 * n) / 2; val y = it / (2 * n) / 2; diagonal(n)[y * n + x] }
        assertNotEquals(near.toList(), d.toList())
        assertEquals(setOf(black, white), d.toSet())
    }

    @Test fun scale3xOnlyUsesTheColoursThatWereThere() {
        val n = 5; val d = ConsoleScreens.scale3x(diagonal(n), n, n)
        assertEquals(9 * n * n, d.size); assertEquals(setOf(black, white), d.toSet())
        assertTrue(ConsoleScreens.scale3x(IntArray(9) { black }, 3, 3).all { it == black })
    }

    @Test fun smoothGivesExactlyTheSizeAskedFor() {
        assertEquals(1 to 1, ConsoleScreens.steps(6)); assertEquals(3 to 0, ConsoleScreens.steps(7)); assertEquals(0 to 2, ConsoleScreens.steps(9))
        for (s in 2..10) assertEquals("×$s", 7 * s * 5 * s, ConsoleScreens.smooth(diagonal(7).copyOf(35), 7, 5, s).size)
        // Exact steps add no colours; a step down in between mixes a few at the edges.
        assertEquals(setOf(black, white), ConsoleScreens.smooth(diagonal(6), 6, 6, 6).toSet())
    }

    @Test fun everyScreenHasTheRightSizeAndKeepsLightAndDarkApart() {
        val w = 8; val h = 6
        for (k in ScreenKind.entries) {
            val spec = LcdSpec(enabled = true, screen = k)
            val dark = ConsoleScreens.renderPixels(IntArray(w * h) { 0xFF303030.toInt() }, w, h, white, spec, 6)
            val light = ConsoleScreens.renderPixels(IntArray(w * h) { 0xFFE0E0E0.toInt() }, w, h, white, spec, 6)
            assertEquals(k.name, w * 6 * h * 6, dark.size)
            assertTrue(k.name, mean(light) > mean(dark) + 40)
        }
    }

    @Test fun pocketIsGreyLightIsBlueGreen() {
        val red = IntArray(16) { 0xFFE03020.toInt() }
        val pocket = ConsoleScreens.renderPixels(red, 4, 4, white, LcdSpec(enabled = true, screen = ScreenKind.POCKET, grain = false), 6)
        assertTrue(kotlin.math.abs(mean(pocket, 0) - mean(pocket, 2)) < 12)
        val light = ConsoleScreens.renderPixels(red, 4, 4, white, LcdSpec(enabled = true, screen = ScreenKind.LIGHT), 6)
        assertTrue(mean(light, 1) > mean(light, 0) + 20)
    }

    @Test fun advanceShowsItsStripes() {
        val px = ConsoleScreens.renderPixels(IntArray(16) { white }, 4, 4, white, LcdSpec(enabled = true, screen = ScreenKind.ADVANCE), 9)
        // Row 4 of the first dot: its left third is redder than its middle third, which is greener.
        val left = px[4 * 36 + 2]; val mid = px[4 * 36 + 4]
        assertTrue((left shr 16 and 255) > (mid shr 16 and 255))
        assertTrue((mid shr 8 and 255) > (left shr 8 and 255))
    }

    @Test fun printsAreGrey() {
        val px = intArrayOf(0xFFE03020.toInt(), 0xFF20C040.toInt(), white)
        ConsoleScreens.greys(px)
        px.forEach { c -> assertEquals(c shr 16 and 255, c and 255); assertEquals(c shr 8 and 255, c and 255) }
        assertEquals(white, px[2])
    }

    @Test fun screensComeWithTheirConsoles() {
        assertEquals(listOf(ScreenKind.DMG, ScreenKind.SMOOTH), ConsoleScreens.shown(emptySet()))
        assertTrue(ScreenKind.ADVANCE in ConsoleScreens.shown(setOf(IntroStyle.GBA)))
        assertTrue(ScreenKind.POCKET !in ConsoleScreens.shown(setOf(IntroStyle.GBC)))
    }

    @Test fun theScreenIsKept() {
        val s = LcdSpec(enabled = true, screen = ScreenKind.SP)
        assertEquals(s, LcdSpec.decode(s.encode()))
        // Older settings without it still read, as the Game Boy screen.
        assertEquals(ScreenKind.DMG, LcdSpec.decode("true,1,false,true,true,false,0,0,false").screen)
    }
}
