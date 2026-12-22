package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrSetsTest {
    private val w = 128; private val h = 112
    private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
    /** A made-up scene (blobs on a sky) taken at exposure [gain]: brighter as it grows, dithered to 4 shades, a little noise. */
    private fun shot(scene: Int, gain: Float, seed: Int, dx: Int = 0): CameraSave.Photo {
        val r = java.util.Random(scene * 1000L); val noise = java.util.Random(seed * 77L)
        val blobs = List(9) { floatArrayOf(r.nextFloat() * w, r.nextFloat() * h, 8 + r.nextFloat() * 22, r.nextFloat()) }
        val px = ByteArray(w * h) { i -> val x = i % w + dx; val y = i / w
            val b = blobs.lastOrNull { (x - it[0]) * (x - it[0]) + (y - it[1]) * (y - it[1]) < it[2] * it[2] }
            val v = ((b?.get(3) ?: (0.7f - y / 400f)) * gain).coerceIn(0f, 1f)
            val d = BAYER[(i / w % 4) * 4 + i % w % 4] / 16f
            ((1f - v) * 3f + d + 0.1f * noise.nextGaussian().toFloat()).toInt().coerceIn(0, 3).toByte() }
        return CameraSave.Photo(0, 0, w, h, px, deleted = false, empty = false)
    }
    private fun List<CameraSave.Photo>.numbered() = mapIndexed { i, p -> CameraSave.Photo(i, i, p.width, p.height, p.pixels, false, false) }
    private fun found(l: List<CameraSave.Photo>) = ColorSets.brackets(l.numbered()).map { s -> s.map { it.index } }

    @Test fun aBracketAmongOtherPhotosIsFound() {
        val hits = (1..20).count { sc ->
            found(listOf(shot(100 + sc, 1f, 1), shot(200 + sc, 1f, 2)) + listOf(0.5f, 0.8f, 1.15f, 1.6f).mapIndexed { k, g -> shot(sc, g, 10 + k, dx = k % 2) } + listOf(shot(300 + sc, 1f, 3))) ==
                listOf(listOf(2, 3, 4, 5))
        }
        assertTrue("$hits of 20", hits >= 17)
    }

    @Test fun burstsAtOneExposureAndDifferentPhotosArent() {
        assertEquals(0, (1..20).count { sc -> found(List(5) { shot(sc, 1f, it, dx = it % 2) }).isNotEmpty() })
        assertEquals(0, (1..20).count { sc -> found(List(5) { shot(sc * 10 + it, 0.6f + it * 0.25f, it) }).isNotEmpty() })
    }
}
