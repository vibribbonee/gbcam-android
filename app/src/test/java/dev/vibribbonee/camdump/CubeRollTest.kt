package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Player slider's cube rolls the way it's going, never back, and lies flat once it stops. */
class CubeRollTest {
    private fun run(c: PlayerLook.CubeRoll, to: Float, held: Boolean, each: (Float) -> Unit = {}) { var n = 0; while (c.step(to, 8.4f, 16f, held)) { each(c.turn); assertTrue("never stops", ++n < 2000) } }

    @Test fun rollsTowardTheFingerAndLandsFlat() {
        for ((from, to) in listOf(0f to 0.83f, 0.83f to 0.1f, 0.5f to 0.52f, 0.5f to 0.47f)) {
            val c = PlayerLook.CubeRoll(from); var last = c.turn; val way = if (to > from) 1 else -1
            run(c, to, false) { assertTrue("rolled back", (it - last) * way >= -1e-4f); last = it }
            assertEquals(to, c.pos, 1e-4f); assertEquals(0f, c.turn % 1f, 1e-4f); assertTrue(c.turn * way >= 1f)
        }
    }
    @Test fun aSlowDragNeverRollsBack() {
        val c = PlayerLook.CubeRoll(0.1f); var last = 0f; var x = 0.1f
        // Small moves with pauses, then let go.
        repeat(40) { x += 0.013f; run(c, x, true) { assertTrue(it >= last - 1e-4f); last = it }; repeat(3) { c.step(x, 8.4f, 16f, true) } }
        assertEquals(0.52f * 8.4f, c.turn, 0.05f)
        run(c, x, false) { assertTrue(it >= last - 1e-4f); last = it }
        assertEquals(0f, c.turn % 1f, 1e-4f)
    }
}
