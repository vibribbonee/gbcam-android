package dev.vibribbonee.camdump

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LsdjPadTest {
    private val l = Pad.Layout(1000f, 1000f)

    @Test fun aQuickTapIsHeldForTwoFrames() {
        val q = PadQueue(); q.press(Pad.A); q.press(0)
        assertEquals(listOf(Pad.A, Pad.A, 0, 0), List(4) { q.frame() })
    }

    @Test fun pressesStayInOrder() {
        val q = PadQueue(); q.press(Pad.SELECT); q.press(Pad.SELECT or Pad.RIGHT); q.press(Pad.SELECT); q.press(0)
        assertEquals(listOf(Pad.SELECT, Pad.SELECT or Pad.RIGHT, Pad.SELECT, 0), List(8) { q.frame() }.chunked(2).map { it[0] })
        q.press(Pad.A); q.clear(); assertEquals(0, q.frame()); assertEquals(0, q.held)
    }

    @Test fun theCrossGivesOneDirection() {
        for (deg in 0 until 360 step 5) { val a = Math.toRadians(deg.toDouble())
            val m = l.at(l.cross + Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat()) * (l.r * 0.7f))
            assertEquals("at $deg", 1, Integer.bitCount(m)); assertTrue(m and 0xF0 != 0) }
        // A little past the diagonal it keeps the way it had.
        assertEquals(Pad.RIGHT, l.at(l.cross + Offset(50f, 60f), Pad.RIGHT)); assertEquals(Pad.DOWN, l.at(l.cross + Offset(50f, 60f)))
    }

    @Test fun aSlidingFingerKeepsItsPart() {
        val f = Pad.Fingers()
        assertEquals(Pad.A, f.move(l, listOf(1L to l.a)))
        assertEquals("slid off", Pad.A, f.move(l, listOf(1L to Offset(l.a.x, 990f))))
        assertEquals("rolled", Pad.A or Pad.B, f.move(l, listOf(1L to (l.a + l.b) / 2f)))
        assertEquals("with a direction", Pad.B or Pad.LEFT, f.move(l, listOf(1L to l.b, 2L to l.cross - Offset(l.r, 0f))))
        assertEquals("far out", Pad.B or Pad.LEFT, f.move(l, listOf(1L to l.b, 2L to Offset(-200f, l.cross.y))))
        assertEquals(0, f.move(l, emptyList()))
        assertEquals(Pad.START, f.move(l, listOf(3L to l.start)))
    }

    /** The sound doesn't depend on how often the chip is run: small steps and long ones give the same samples. */
    @Test fun longAndShortStepsSoundTheSame() {
        fun play(step: Int): ShortArray { val a = GbApu(44100)
            a.write(0x26, 0x80); a.write(0x24, 0x77); a.write(0x25, 0xFF)
            a.write(0x11, 0x80); a.write(0x12, 0xF3); a.write(0x13, 0x0B); a.write(0x14, 0x86)
            a.write(0x1A, 0x80); for (i in 0..15) a.write(0x30 + i, i * 17); a.write(0x1C, 0x20); a.write(0x1D, 0x00); a.write(0x1E, 0x87)
            a.write(0x21, 0xA1); a.write(0x22, 0x53); a.write(0x23, 0x80)
            var t = 0; while (t < 1 shl 20) { a.tick(step); t += step }
            return a.drain() }
        val fine = play(4)
        assertEquals(11024.0, fine.size / 2.0, 2.0); assertTrue(fine.any { it > 2000 })
        assertArrayEquals(fine, play(4096))
    }
}
