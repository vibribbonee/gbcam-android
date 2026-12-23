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

    private fun photo(px: ByteArray, color: ColorCombine.Layers? = null) = CameraSave.Photo(0, -1, 4, 4, px, deleted = false, empty = false, color = color)

    @Test fun aGreyPhotoAndAColourPictureMergeInColour() {
        val light = ByteArray(16) { 0 }; val dark = ByteArray(16) { 3 }
        val red = ColorCombine.Layers(4, 4, listOf(light, dark, dark, null))
        val out = ColorCombine.perChannel(listOf(photo(red.grey(), red), photo(light))) { l -> Merge.panorama(l.map { Triple(it, 4, 4) }, vertical = false) }!!
        assertEquals(8, out.width)
        val argb = out.argb()
        assertEquals(0xFFFF0000.toInt(), argb[0]); assertEquals(0xFFFFFFFF.toInt(), argb[7])
        // Nothing in colour: a grey merge.
        assertEquals(null, ColorCombine.perChannel(listOf(photo(light), photo(dark))) { Triple(it[0], 4, 4) })
    }

    @Test fun moreThan256ColoursStillMakeAGif() {
        val frame = IntArray(64 * 64) { (0xFF shl 24) or ((it % 64) * 4 shl 16) or ((it / 64) * 4 shl 8) }
        val gif = Merge.gif(listOf(frame, frame), 64, 64, 100)
        assertEquals("GIF89a", String(gif, 0, 6)); assertEquals(0x3B, gif.last().toInt())
        // The full 256 colours.
        assertEquals(7, gif[10].toInt() and 7)
    }

    /** Big colour frames are made one at a time and thrown away: more of them than fit in memory still make a GIF. */
    @Test fun manyBigFramesFit() {
        val w = 1600; val h = 1440; var made = 0
        val gif = Merge.gif(40, w, h, 100) { k -> made++; IntArray(w * h) { (0xFF shl 24) or ((it % w / 100 + k) % 8 * 36 shl 16) or (it / w / 100 % 8 * 36 shl 8) } }
        assertEquals(80, made); assertEquals(0x3B, gif.last().toInt())
    }

    @Test fun panoramaFindsWhereThePhotosOverlap() {
        // One long view, photographed twice: the second 40 pixels over the first and 3 lower.
        val rnd = java.util.Random(5); val vw = 240; val vh = 130
        val blobs = List(60) { Triple(rnd.nextInt(vw), rnd.nextInt(vh), 4 + rnd.nextInt(14)) }
        val view = ByteArray(vw * vh) { i -> blobs.count { (bx, by, r) -> val dx = i % vw - bx; val dy = i / vw - by; dx * dx + dy * dy < r * r }.coerceAtMost(3).toByte() }
        fun cut(x: Int, y: Int) = Triple(pic { px, py -> view[(y + py) * vw + x + px].toInt() }, w, h)
        val a = cut(0, 4); val b = cut(88, 7)
        assertEquals(Merge.Join(40, 3), Merge.bestJoin(a, b, vertical = false))
        // Joined there it's the view itself, seam and all.
        val (px, pw, ph) = Merge.panorama(listOf(a, b), vertical = false, joins = listOf(Merge.Join(40, 3)))
        assertEquals(88 + w, pw); assertEquals(h - 3, ph)
        for (y in 0 until ph) for (x in 0 until pw) assertEquals(view[(7 + y) * vw + x], px[y * pw + x])
        // Two photos of different things aren't pushed over each other.
        val other = Triple(pic { x, y -> if ((x / 9 + y / 7) % 2 == 0) 3 else 0 }, w, h)
        assertEquals(Merge.Join(), Merge.bestJoin(a, other, vertical = false))
    }

    @Test fun editOpensAsWhatItWas() {
        val one = 128 to 112
        assertEquals(Merge.Mode.ANIMATION to false, Merge.modeOf("My name", 250, 128, 112, one))
        assertEquals(Merge.Mode.PANORAMA to false, Merge.modeOf("My name", 0, 216, 109, one))
        assertEquals(Merge.Mode.PANORAMA to true, Merge.modeOf("Panorama", 0, 128, 224, one))
        assertEquals(Merge.Mode.HDR to false, Merge.modeOf("HDR", 0, 128, 112, one))
        assertEquals(Merge.Mode.DOUBLE to false, Merge.modeOf("Double exposure", 0, 128, 112, one))
    }

    @Test fun montageTakesEachPartFromItsPhoto() {
        val a = pic { _, _ -> 0 }; val b = pic { _, _ -> 1 }; val c = pic { _, _ -> 2 }
        val face = Merge.montage(listOf(a, b, c), w, h, Merge.Layout.FACE, listOf(2, 0, 1))
        // Eyes from the third, nose from the first, mouth from the second; every row of a band from one photo.
        assertEquals(2, face[10 * w + 5].toInt()); assertEquals(0, face[60 * w + 100].toInt()); assertEquals(1, face[100 * w].toInt())
        val four = Merge.montage(listOf(a, b), w, h, Merge.Layout.QUARTERS, listOf(0, 1, 1, 0))
        assertEquals(0, four[0].toInt()); assertEquals(1, four[w - 1].toInt()); assertEquals(1, four[(h - 1) * w].toInt()); assertEquals(0, four.last().toInt())
        // A cut piece is that part of the picture.
        val box = Merge.box(Merge.Layout.SIDES.parts[1].second, w, h)
        assertArrayEquals(ByteArray((w - w / 2) * h) { 2 }, Merge.cut(Merge.montage(listOf(a, c), w, h, Merge.Layout.SIDES, listOf(0, 1)), w, box))
        assertEquals(Merge.Mode.MONTAGE to false, Merge.modeOf("Montage", 0, 128, 112, 128 to 112))
    }

    @Test fun aFingerGrabsTheNearestJoinAndThePhotoUnderIt() {
        val three = List(3) { 128 to 112 }; val joins = listOf(Merge.Join(28), Merge.Join(0))
        // Photos start at 0, 100 and 228: the first overlap's middle is at 114, the second join at 228.
        assertEquals(0 to false, Merge.grab(three, false, joins, 10f))
        assertEquals(0 to true, Merge.grab(three, false, joins, 150f))
        assertEquals(1 to false, Merge.grab(three, false, joins, 190f))
        assertEquals(1 to true, Merge.grab(three, false, joins, 300f))
        assertEquals(0 to true, Merge.grab(List(2) { 128 to 112 }, true, listOf(Merge.Join()), 113f))
    }

    @Test fun aDraggedPhotoStaysUnderTheFinger() {
        val j = Merge.Join(20, 3); val most = Merge.mostOver(List(2) { 128 to 112 }, false, 0)
        // The photo after the join, right and down: less overlap, further down. The one before it: the other way round.
        assertEquals(Merge.Join(12, 8), Merge.moved(j, true, 8, 5, most))
        assertEquals(Merge.Join(28, -2), Merge.moved(j, false, 8, 5, most))
        assertEquals(Merge.Join(0, Merge.MAX_SLIP), Merge.moved(j, true, 500, 500, most))
        assertEquals(Merge.Join(96, -Merge.MAX_SLIP), Merge.moved(j, true, -500, -500, most))
    }
}
