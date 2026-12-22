package dev.vibribbonee.camdump

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class StereoTest {
    /** A made-up MPO: a first "JPEG" carrying the MP Index (big-endian, as a 3DS writes it), then a second one. */
    private fun mpo(second: ByteArray): Pair<ByteArray, ByteArray> {
        val out = java.io.ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v shr 8 and 255); out.write(v and 255) }
        fun u32(v: Int) { u16(v ushr 16); u16(v and 0xFFFF) }
        u16(0xFFD8)
        // APP2: "MPF\0", TIFF header, an IFD with version, count and the entry list (2 × 16 bytes at offset 50).
        val app2 = 2 + 4 + 8 + 2 + 3 * 12 + 4 + 32
        u16(0xFFE2); u16(app2); out.write("MPF".toByteArray()); out.write(0)
        val base = out.size()
        out.write("MM".toByteArray()); u16(0x2A); u32(8)
        u16(3)
        u16(0xB000); u16(7); u32(4); out.write("0100".toByteArray())
        u16(0xB001); u16(4); u32(1); u32(2)
        u16(0xB002); u16(7); u32(32); u32(50)
        u32(0)
        val entries = out.size()
        // Sizes and offsets are filled in once the first picture's length is known.
        repeat(32) { out.write(0) }
        u16(0xFFDA); out.write(byteArrayOf(1, 2, 3, 4)); u16(0xFFD9)
        val first = out.toByteArray(); val all = first + second
        fun put(at: Int, v: Int) { all[at] = (v ushr 24).toByte(); all[at + 1] = (v ushr 16).toByte(); all[at + 2] = (v ushr 8).toByte(); all[at + 3] = v.toByte() }
        assertEquals(base + 50, entries)
        put(entries, 0x20020002); put(entries + 4, first.size); put(entries + 8, 0)
        put(entries + 16, 0x20002); put(entries + 20, second.size); put(entries + 24, first.size - base)
        return all to all.copyOf(first.size)
    }

    /** A copy re-encoded or rewritten (a little noise, brighter) is the same picture; another picture isn't. */
    @Test fun fingerprintFindsCopies() {
        val r = java.util.Random(4)
        val a = IntArray(72) { r.nextInt(256) }; val b = IntArray(72) { r.nextInt(256) }
        val copy = IntArray(72) { (a[it] * 0.9 + 20 + r.nextInt(3)).toInt() }
        assertTrue(Stereo.samePicture(Stereo.fingerprint(a), Stereo.fingerprint(copy)))
        assertFalse(Stereo.samePicture(Stereo.fingerprint(a), Stereo.fingerprint(b)))
    }

    @Test fun splitsTheTwoEyes() {
        val right = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 9, 9, 9, 0xFF.toByte(), 0xD9.toByte())
        val (file, left) = mpo(right)
        val (l, r) = Stereo.split(file)!!
        assertArrayEquals(left, l); assertArrayEquals(right, r)
        // A plain JPEG has no second picture.
        assertNull(Stereo.split(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDA.toByte(), 0, 2) + ByteArray(20)))
        assertNull(Stereo.split(ByteArray(40)))
    }

    @Test fun linesUpOnThePointAsked() {
        // A scene with things at two depths: the background moved 6 px between the eyes, a box in front 30 px.
        val w = 320; val h = 240; val rnd = java.util.Random(3)
        // Patches of 7 × 7 pixels, so they still show at a quarter of the size.
        val back = IntArray(60 * 40) { rnd.nextInt(256) }; val boxTex = IntArray(15 * 15) { rnd.nextInt(256) }
        fun eye(bx: Int, fx: Int) = IntArray(w * h) { i -> val x = i % w; val y = i / w
            val inBox = x - fx in 110 until 210 && y in 70 until 170
            if (inBox) boxTex[(y - 70) / 7 * 15 + (x - fx - 110) / 7] else back[y / 7 * 60 + (x + bx) / 7] }
        val l = eye(40, 0); val r = eye(34, 30)
        // On the box: it moved 30 right in the right eye.
        assertEquals(30 to 0, Stereo.align(l, r, w, h, 160f / w, 120f / h))
        // On the background (top left corner): only 6.
        assertEquals(6 to 0, Stereo.align(l, r, w, h, 40f / w, 30f / h))
    }

    @Test fun overlapKeepsWhatBothEyesSee() {
        assertArrayEquals(intArrayOf(0, 3, 630, 477), Stereo.overlap(640, 480, 10, -3))
        assertArrayEquals(intArrayOf(10, 0, 630, 480), Stereo.overlap(640, 480, -10, 0))
    }

    @Test fun anaglyphTakesRedFromTheLeft() {
        val c = Stereo.anaglyph(intArrayOf(0xFFFF0000.toInt()), intArrayOf(0xFF00FFFF.toInt()))[0]
        assertEquals(0x00FFFF, c and 0xFFFF)
        assert((c shr 16 and 255) > 128)
    }

    /** What [Stereo.mpo] writes, [Stereo.split] reads back: the same two pictures. */
    @Test fun mpoRoundTrip() {
        val l = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
        val r = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 9, 8, 7, 6, 0xFF.toByte(), 0xD9.toByte())
        val (a, b) = Stereo.split(Stereo.mpo(l, r))!!
        assertArrayEquals(r, b)
        // The first comes back with the MPF block in it, the rest as it was.
        assertArrayEquals(l.copyOfRange(2, l.size), a.copyOfRange(a.size - (l.size - 2), a.size))
    }

    /** A burst of a patterned scene moving left 0, 3, 6 … pixels a frame: the pair closest to 12 apart is picked, left eye first. */
    @Test fun picksTheBestSpacedPair() {
        val w = 160; val h = 120; val rnd = java.util.Random(3)
        val scene = IntArray((w + 60) * h) { 0 }
        for (k in 0 until 400) { val x = rnd.nextInt(w + 50); val y = rnd.nextInt(h - 6); val v = rnd.nextInt(255)
            for (dy in 0 until 6) for (dx in 0 until 6) scene[(y + dy) * (w + 60) + x + dx] = v }
        val frames = (0 until 6).map { f -> IntArray(w * h) { i -> scene[(i / w) * (w + 60) + i % w + 3 * f] } }
        val p = Stereo.pickPair(frames, w, h, 12)!!
        // Frame f shows the scene from 3f further right: the later one is the right eye; 4 frames apart = 12 px.
        assertEquals(4, kotlin.math.abs(p[1] - p[0])); assertEquals(0, p[3])
        assertEquals(-12, p[2])
        // The phone turned while frames 0 to 4 came in: another pair the same distance apart wins.
        val q = Stereo.pickPair(frames, w, h, 12) { i, j -> if (minOf(i, j) == 0) 10f else 0f }!!
        assertEquals(4, kotlin.math.abs(q[1] - q[0])); assertTrue(minOf(q[0], q[1]) != 0)
    }

    /** A right eye sheared down toward its right side reads as tilted clockwise by about that slope. */
    @Test fun tiltIsMeasuredSideToSide() {
        val w = 320; val h = 240; val sw = w + 40; val sh = h + 60
        val rnd = java.util.Random(5); val scene = IntArray(sw * sh)
        for (k in 0 until 1500) { val x = rnd.nextInt(sw - 6); val y = rnd.nextInt(sh - 6); val v = rnd.nextInt(255)
            for (dy in 0 until 6) for (dx in 0 until 6) scene[(y + dy) * sw + x + dx] = v }
        val l = IntArray(w * h) { i -> scene[(i / w + 20) * sw + i % w] }
        // 0.05 px down per px across: about 2.9°.
        val r = IntArray(w * h) { i -> val x = i % w; scene[(i / w + 20 - (x * 0.05).toInt()) * sw + x] }
        val t = Stereo.tilt(l, r, w, h)
        assertTrue("tilt $t", t in 2.0f..3.8f)
        assertEquals(0f, Stereo.tilt(l, l, w, h), 0.01f)
    }

    /**
     * A right eye slipped down, rolled, nearer and turned (dy = 3 + 2u - 1.5v + uv pixels) is measured to within a
     * pixel everywhere, and after [Stereo.rectify] every part lines up with the left eye up and down.
     */
    @Test fun rectifyLinesUpEveryPart() {
        val w = 320; val h = 240; val sw = w + 60; val sh = h + 60
        val rnd = java.util.Random(9); val scene = IntArray(sw * sh)
        for (k in 0 until 2500) { val x = rnd.nextInt(sw - 6); val y = rnd.nextInt(sh - 6); val v = rnd.nextInt(255)
            for (dy in 0 until 6) for (dx in 0 until 6) scene[(y + dy) * sw + x + dx] = v }
        fun truth(x: Int, y: Int): Double { val u = x * 2.0 / w - 1; val v = y * 2.0 / h - 1; return 3 + 2 * u - 1.5 * v + u * v }
        val l = IntArray(w * h) { i -> scene[(i / w + 30) * sw + i % w + 30] }
        // right(x + 8, y + D) = left(x, y).
        val r = IntArray(w * h) { i -> val x = i % w; val y = i / w; scene[(y + 30 - kotlin.math.round(truth(x, y)).toInt()) * sw + x - 8 + 30] }
        val k = Stereo.verticalFit(l, r, w, h)!!
        for ((x, y) in listOf(40 to 40, w - 40 to 40, 40 to h - 40, w - 40 to h - 40, w / 2 to h / 2))
            assertEquals("at $x,$y", truth(x, y), Stereo.slip(k, x, y, w, h), 1.2)
        val grey = IntArray(w * h) { (0xFF shl 24) or (r[it] shl 16) or (r[it] shl 8) or r[it] }
        val fixed = Stereo.rectify(grey, w, h, k).map { it and 255 }.toIntArray()
        for ((px, py) in listOf(0.2f to 0.25f, 0.8f to 0.25f, 0.2f to 0.75f, 0.8f to 0.75f))
            assertTrue("dy at $px,$py", kotlin.math.abs(Stereo.align(l, fixed, w, h, px, py).second) <= 1)
    }

    /** Turning the phone moves the picture as much as sliding it would; only what turning can't explain counts. */
    @Test fun turningIsNotSliding() {
        // 3° of turn moves the picture about 4 % of its width: no slide left.
        assertEquals(0f, Stereo.netSlide(0.04f, 3f), 0.002f)
        // Held straight, the whole shift is slide, whichever way.
        assertEquals(0.05f, Stereo.netSlide(-0.05f, 0f), 1e-6f)
        // A slide with a little turn keeps most of it.
        assertTrue(Stereo.netSlide(0.06f, 1f) in 0.044f..0.048f)
    }

    @Test fun openedPhotosAreKeptOnce() {
        val dir = java.nio.file.Files.createTempDirectory("ds").toFile()
        try {
            val a = StereoKeep.keep(dir, "HNI_0001.MPO", byteArrayOf(1, 2, 3))
            org.junit.Assert.assertEquals(a, StereoKeep.keep(dir, "HNI_0001.MPO", byteArrayOf(1, 2, 3)))
            org.junit.Assert.assertEquals("HNI_0001 (2).MPO", StereoKeep.keep(dir, "HNI_0001.MPO", byteArrayOf(9, 2, 3)).name)
            org.junit.Assert.assertEquals(2, dir.listFiles()!!.size)
        } finally { dir.deleteRecursively() }
    }
}
