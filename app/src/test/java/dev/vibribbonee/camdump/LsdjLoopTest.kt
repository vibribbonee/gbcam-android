package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LsdjLoopTest {
    private val rate = 8000

    /** Square-wave notes, a new pitch and loudness every half second from [seed]'s list; [notes] of them. */
    private fun notes(seed: Long, count: Int): List<Pair<Double, Double>> { val r = java.util.Random(seed); return List(count) { 110.0 + r.nextInt(40) * 20 to 2000.0 + r.nextInt(8000) } }

    private fun play(parts: List<Pair<Double, Double>>, f: LsdjPlayer.LoopFinder): Int? {
        var ph = 0.0; var found: Int? = null
        for ((hz, vol) in parts) {
            val pcm = ShortArray(rate / 2 * 2)
            for (i in 0 until rate / 2) { ph = (ph + hz / rate) % 1.0; val v = (if (ph < 0.5) vol else -vol).toInt().toShort(); pcm[2 * i] = v; pcm[2 * i + 1] = v }
            f.add(pcm); if (found == null) found = f.passEnd()
        }
        return found
    }

    @Test fun findsWhereASongStartsOver() {
        // 3 s of intro, then a 15 s loop played over and over.
        val intro = notes(1, 6); val loop = notes(2, 30)
        val end = play(intro + loop + loop + loop + loop + loop, LsdjPlayer.LoopFinder(rate))
        assertNotNull(end)
        // The first time round ends where the loop begins again: 3 + 15 s (to within a second).
        assertEquals(18.0, end!! / rate.toDouble(), 1.0)
    }

    @Test fun aSongThatNeverRepeatsHasNoLoop() {
        assertNull(play(notes(3, 240), LsdjPlayer.LoopFinder(rate)))
    }
}
