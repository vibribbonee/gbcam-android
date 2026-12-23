package dev.vibribbonee.camdump

import org.junit.Assert.assertTrue
import org.junit.Test

class HumTest {
    /** What the hum added to [music]: its strength (RMS) over the last second. */
    private fun added(music: (Int) -> Short): Double {
        val rate = 44100; val pcm = ShortArray(rate * 4) { music(it / 2) }; val before = pcm.copyOf()
        LsdjPlayer.Hum(rate).add(pcm)
        val from = pcm.size - rate * 2
        // Measured against the sagged music, so only the buzz and hiss count.
        var sum = 0.0; for (i in from until pcm.size) { val d = pcm[i] - before[i] * (1 - 0.04 * kotlin.math.abs(before[i].toInt()) / 32767.0); sum += d * d }
        return kotlin.math.sqrt(sum / (pcm.size - from))
    }

    @Test fun buzzSwellsWithLoudMusic() {
        val quiet = added { 0 }
        val loud = added { i -> if ((i / 50) % 2 == 0) 12000 else -12000 }
        assertTrue("quiet $quiet, loud $loud", loud > quiet * 2)
    }

    @Test fun silenceStillHums() = assertTrue(added { 0 } > 100.0)
}
