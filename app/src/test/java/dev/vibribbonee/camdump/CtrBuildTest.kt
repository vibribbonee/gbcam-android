package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The 3DS build-up's sound keeps time with what's drawn. */
class CtrBuildTest {
    /** Loudness of [pcm] (stereo) from [ms] for [len] ms. */
    private fun loud(pcm: ShortArray, ms: Int, len: Int): Double { val a = ms * PlayerSounds.RATE / 1000 * 2; val b = minOf(pcm.size, a + len * PlayerSounds.RATE / 1000 * 2)
        return (a until b).sumOf { abs(pcm[it].toDouble()) } / (b - a) }

    @Test fun everyTileIsHeardAsItLands() {
        for (n in 5..8) { val pcm = CtrSounds.build(n)
            for (i in 0 until n) { val at = BuildTimes.tileLands(i)
                assertTrue("tile $i of $n", loud(pcm, at, 25) > loud(pcm, at - 30, 25) * 1.2) }
            assertTrue(pcm.size / 2 * 1000L / PlayerSounds.RATE < BUILD_MS + 700)
            assertTrue("clips", pcm.maxOf { abs(it.toInt()) } < 32700) }
    }
    @Test fun landingIsWhereTheTileReachesItsPlace() {
        // The first time the pop curve crosses 1.
        val c = 1.8f; fun pop(q: Float): Float { val x = q - 1f; return 1f + (c + 1f) * x * x * x + c * x * x }
        assertEquals(1f, pop(BuildTimes.REACH), 0.01f); assertTrue(pop(BuildTimes.REACH - 0.05f) < 1f)
    }
    @Test fun startUpDoesNotClip() { assertTrue(CtrSounds.boot().maxOf { abs(it.toInt()) } < 32700) }
}
