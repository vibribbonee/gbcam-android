package dev.vibribbonee.camdump

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GbExactTest {
    private val photo = ByteArray(128 * 112) { ((it * 7 + it / 128 * 3) and 3).toByte() }
    private val greys = listOf(0xFFFFFF, 0xAAAAAA, 0x555555, 0x000000)
    /** [photo] in the middle of a [w] × [h] picture, [k] times as big. */
    private fun picture(w: Int, h: Int, k: Int, colors: (Int) -> Int) = IntArray(w * k * h * k) { i ->
        val x = i % (w * k) / k - (w - 128) / 2; val y = i / (w * k) / k - (h - 112) / 2
        0xFF000000.toInt() or if (x in 0 until 128 && y in 0 until 112) colors(y * 128 + x) else 0x123456
    }

    @Test fun anOriginalComesBackAsItWas() {
        assertArrayEquals(photo, GbExact.read(picture(128, 112, 1) { greys[photo[it].toInt()] }, 128, 112)!!.pixels)
        // Enlarged, in a frame, in a border, in a palette, in colours it doesn't know.
        assertArrayEquals(photo, GbExact.read(picture(160, 144, 4) { greys[photo[it].toInt()] }, 640, 576)!!.pixels)
        val pal = listOf(0xE0F8D0, 0x88C070, 0x346856, 0x081820)
        assertArrayEquals(photo, GbExact.read(picture(256, 224, 2) { pal[photo[it].toInt()] }, 512, 448, listOf(pal))!!.pixels)
        assertArrayEquals(photo, GbExact.read(picture(128, 112, 3) { pal[photo[it].toInt()] }, 384, 336)!!.pixels)
    }

    @Test fun aColorPhotoKeepsItsThreePhotos() {
        val c = ColorCombine.Layers(128, 112, listOf(photo, ByteArray(photo.size) { ((it / 5) and 3).toByte() }, ByteArray(photo.size) { ((it / 128) and 3).toByte() }, null))
        val argb = c.argb(); val got = GbExact.read(picture(128, 112, 2) { argb[it] and 0xFFFFFF }, 256, 224)!!.color
        assertNotNull(got); for (k in 0..2) assertArrayEquals(c.layers[k], got!!.layers[k])
    }

    @Test fun otherPicturesStillGetConverted() {
        assertNull(GbExact.read(IntArray(200 * 100) { 0xFF000000.toInt() }, 200, 100))
        // The right size, but a smooth picture; and one with uneven blocks.
        assertNull(GbExact.read(IntArray(128 * 112) { 0xFF000000.toInt() or (it * 37 and 0xFFFFFF) }, 128, 112))
        assertNull(GbExact.read(picture(128, 112, 2) { greys[photo[it].toInt()] }.also { it[1] = 0xFF112233.toInt() }, 256, 224))
    }
}
