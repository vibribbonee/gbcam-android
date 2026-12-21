package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class ColorSetsTest {
    private val w = 128; private val h = 112
    private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
    /** A made-up scene of coloured blobs on a sky, as the camera takes it through one filter: noisy, dithered to 4 shades, moved a little. */
    private fun shot(scene: Int, filter: Int, seed: Int, dx: Int = 0, dy: Int = 0, index: Int = 0): CameraSave.Photo {
        val r = java.util.Random(scene * 1000L); val noise = java.util.Random(seed * 77L)
        val blobs = List(9) { floatArrayOf(r.nextFloat() * w, r.nextFloat() * h, 8 + r.nextFloat() * 22, r.nextFloat(), r.nextFloat(), r.nextFloat()) }
        val ground = 60 + r.nextInt(30)
        val px = ByteArray(w * h) { i -> val x = i % w + dx; val y = i / w + dy
            val b = blobs.lastOrNull { (x - it[0]) * (x - it[0]) + (y - it[1]) * (y - it[1]) < it[2] * it[2] }
            // A blob is some grey with a tint; the sky is bluish, the ground brown.
            val v = if (b != null) 0.5f * b[3] + 0.5f * b[3 + filter.coerceAtMost(2)] else if (y > ground) floatArrayOf(0.4f, 0.3f, 0.15f)[filter] else floatArrayOf(0.65f, 0.75f, 0.95f)[filter] - y / 400f
            // The camera's 4 × 4 dot pattern stays where it is on the sensor.
            val d = BAYER[(i / w % 4) * 4 + i % w % 4] / 16f
            ((1f - v) * 3f + d + 0.12f * noise.nextGaussian().toFloat()).toInt().coerceIn(0, 3).toByte() }
        return CameraSave.Photo(index, index, w, h, px, deleted = false, empty = false)
    }
    private fun List<CameraSave.Photo>.numbered() = mapIndexed { i, p -> CameraSave.Photo(i, i, p.width, p.height, p.pixels, false, false) }
    private fun sets(l: List<CameraSave.Photo>) = ColorSets.find(l.numbered()).map { s -> s.map { it.index } }

    /** Among other photos: those three, or nothing; never with a neighbour or a wrong one. */
    @Test fun filterShotsAreFound() {
        val found = (1..30).map { scene ->
            sets(List(3) { shot(100 + scene + it, 1, it) } + List(3) { shot(scene, it, 10 + it, dx = it * 3 - 3, dy = it * 2 - 2) } + List(3) { shot(200 + scene + it, 1, 20 + it) })
        }
        assertTrue("$found", found.all { it.isEmpty() || it == listOf(listOf(3, 4, 5)) })
        assertTrue("${found.count { it.isNotEmpty() }} of 30", found.count { it.isNotEmpty() } >= 24)
    }

    /** Not every one is found (some scenes hardly look alike through red and blue), but most are. */
    @Test fun mostAreFound() {
        val found = (1..60).count { sc -> sets(List(3) { shot(sc, it, 10 + it, dx = it * 3 - 3, dy = it * 2 - 2) }) == listOf(listOf(0, 1, 2)) }
        val again = (1..60).count { sc -> sets(List(3) { shot(sc, 1, 10 + it, dx = it * 2 - 2, dy = it - 1) }).isNotEmpty() }
        println("MEASURE found $found of 60, retakes taken for a set $again of 60")
        assertTrue("found $found", found >= 54); assertTrue("retakes $again", again <= 2)
    }

    @Test fun differentPhotosArent() {
        assertEquals(emptyList<List<Int>>(), sets(List(30) { shot(300 + it, 1, it) }))
        assertEquals(emptyList<List<Int>>(), sets(List(6) { val k = it; CameraSave.Photo(k, k, w, h, ByteArray(w * h) { i -> if (k % 2 == 0) 3 else (sin(i.toFloat()) > 0.99f).compareTo(false).toByte() }, false, false) }))
    }

    /** Taken again right after: two sets. */
    @Test fun twoTriesAreTwoSets() {
        val found = (1..30).count { sc -> sets(List(6) { shot(sc, it % 3, 10 + it, dx = it - 2, dy = it % 2) }) == listOf(listOf(0, 1, 2), listOf(3, 4, 5)) }
        assertTrue("$found of 30", found >= 22)
        assertEquals(0, (1..30).count { sc -> sets(List(6) { shot(sc, 1, 10 + it, dx = it, dy = it % 2) }).isNotEmpty() })
    }

    /** A burst is too many; the same picture three times has no colours in it. */
    @Test fun burstsAndCopiesArent() {
        assertEquals(emptyList<List<Int>>(), sets(List(8) { shot(5, 1, it, dx = it / 2) }))
        val one = shot(6, 1, 1); assertEquals(emptyList<List<Int>>(), sets(List(3) { one }))
    }
}
