package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SoundFxTest {
    private val hi = 22050 * 4

    @Test fun capacitorRemovesASteadyLevel() {
        // A channel held on (unipolar) is a DC level: the Game Boy's capacitor lets it fade to silence.
        val out = SoundFx.filter(List(hi) { 0.5 }, hi, 4)
        assertTrue(abs(out.first().toInt()) > 1000)
        assertTrue(abs(out.last().toInt()) < 50)
    }

    @Test fun squareComesOutCentredAndSofterAtTheEdges() {
        // 440 Hz, 50% duty, unipolar in: centred output, no hard jumps between neighbouring samples.
        val raw = List(hi / 2) { i -> if ((i * 440.0 / hi) % 1.0 < 0.5) 0.6 else 0.0 }
        val out = SoundFx.filter(raw, hi, 4)
        val tail = out.drop(out.size / 2)
        assertEquals(0.0, tail.map { it.toDouble() }.average(), 400.0)
        val maxStep = tail.zipWithNext { a, b -> abs(a - b) }.max()
        val swing = tail.max() - tail.min()
        assertTrue("edges are rounded off ($maxStep of $swing)", maxStep < swing * 0.8)
    }

    @Test fun aPauseDoesntSilenceTheRest() {
        // Two pings with a pause between them: the second one is there too, and so is the last beep of an alarm.
        for (s in listOf(Sfx.DETECTED, Sfx.WARNING, Sfx.STAMP)) {
            val pcm = SoundFx().synth(s); val end = pcm.drop(pcm.size * 3 / 4)
            assertTrue("$s ends in silence", end.max() - end.min() > 1000)
        }
    }
}
