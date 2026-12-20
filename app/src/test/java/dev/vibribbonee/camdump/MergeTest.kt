package dev.vibribbonee.camdump

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class MergeTest {
    private val w = 128; private val h = 112
    private fun pic(f: (Int, Int) -> Int) = ByteArray(w * h) { f(it % w, it / w).coerceIn(0, 3).toByte() }

    @Test fun darkenKeepsTheDarkerShade() {
        val a = pic { x, _ -> x % 4 }; val b = pic { _, y -> y % 4 }
        val out = Merge.doubleExposure(listOf(a, b), w, h, Merge.Blend.DARKEN)
        for (i in out.indices) assertEquals(maxOf(a[i], b[i]), out[i])
        val light = Merge.doubleExposure(listOf(a, b), w, h, Merge.Blend.LIGHTEN)
        for (i in out.indices) assertEquals(minOf(a[i], b[i]), light[i])
    }

    @Test fun hdrOfTwoFlatShotsLandsBetween() {
        // Shade 1 and shade 2 everywhere average to 1.5: half the pixels each way.
        val out = Merge.hdr(listOf(pic { _, _ -> 1 }, pic { _, _ -> 2 }), w, h)
        assertEquals(out.size / 2, out.count { it == 2.toByte() })
        assertEquals(out.size / 2, out.count { it == 1.toByte() })
    }

    @Test fun panoramaPutsThemSideBySide() {
        val (px, pw, ph) = Merge.panorama(listOf(Triple(pic { _, _ -> 0 }, w, h), Triple(pic { _, _ -> 3 }, w, h)), vertical = false)
        assertEquals(2 * w, pw); assertEquals(h, ph)
        assertEquals(0.toByte(), px[5 * pw + 10]); assertEquals(3.toByte(), px[5 * pw + w + 10])
    }

    @Test fun gifDecodesToTheSameFrames() {
        val shades = intArrayOf(0xFFFFFFFF.toInt(), 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())
        // Noisy enough to fill the LZW table and clear it.
        val rnd = java.util.Random(3)
        val frames = List(3) { IntArray(w * h) { shades[rnd.nextInt(4)] } }
        val gif = Merge.gif(frames, w, h, 200)
        // The JVM's own GIF reader (javax.imageio isn't on Android's compile path, so by reflection).
        val io = Class.forName("javax.imageio.ImageIO")
        val readers = io.getMethod("getImageReadersByFormatName", String::class.java).invoke(null, "gif") as Iterator<*>
        val reader = readers.next()!!
        val rc = Class.forName("javax.imageio.ImageReader")
        val stream = io.getMethod("createImageInputStream", Any::class.java).invoke(null, java.io.ByteArrayInputStream(gif))
        rc.getMethod("setInput", Any::class.java).invoke(reader, stream)
        assertEquals(3, rc.getMethod("getNumImages", Boolean::class.javaPrimitiveType).invoke(reader, true))
        for (k in 0 until 3) {
            val img = rc.getMethod("read", Int::class.javaPrimitiveType).invoke(reader, k)
            val rgb = img.javaClass.getMethod("getRGB", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            val got = IntArray(w * h) { rgb.invoke(img, it % w, it / w) as Int }
            assertArrayEquals(frames[k], got)
        }
    }
}
