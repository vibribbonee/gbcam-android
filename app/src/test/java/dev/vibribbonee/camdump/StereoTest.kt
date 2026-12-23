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

    /** A 3DS photo of something close: further apart than is looked from 0, found from the depth the photo has; with no point, that depth itself. */
    @Test fun closeUpsLineUpRoundTheirOwnDepth() {
        val w = 640; val h = 480; val rnd = java.util.Random(4); val cells = IntArray((w / 8 + 40) * (h / 8 + 1)) { rnd.nextInt(256) }
        fun at(x: Int, y: Int) = cells[(y / 8) * (w / 8 + 40) + (x + 160) / 8]
        val l = IntArray(w * h) { at(it % w, it / w) }; val r = IntArray(w * h) { at(it % w - 112, it / w) }
        val own = CtrPhoto.forShift(100, h)
        assertEquals(112 to 0, Stereo.lineUp(l, r, w, h, 0.4f, 0.5f, own))
        assertEquals(100 to 0, Stereo.lineUp(l, r, w, h, null, null, own))
        assertEquals(Stereo.align(l, r, w, h), Stereo.lineUp(l, r, w, h, null, null, null))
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

    /** A burst sliding right a hundredth of the width a frame: the pair a 25th apart, left eye first; a blurred or turned frame is left out. */
    @Test fun picksTheBestPair() {
        val par = List(8) { -0.01f * it }; val parY = List(8) { 0f }
        val p = Stereo.choosePair(par, parY, List(8) { 10f }, 0.04f)!!
        assertEquals(4, p[1] - p[0])
        // Frame 0 shaken: 1 and 5 instead.
        assertArrayEquals(intArrayOf(1, 5), Stereo.choosePair(par, parY, List(8) { if (it == 0) 3f else 10f }, 0.04f))
        // Slid left instead: the later frame is the left eye.
        val q = Stereo.choosePair(List(8) { 0.01f * it }, parY, List(8) { 10f }, 0.04f)!!
        assertEquals(4, q[0] - q[1])
        // Not far enough: none.
        assertEquals(null, Stereo.choosePair(List(8) { -0.003f * it }, parY, List(8) { 10f }, 0.04f))
    }

    /** A smooth scene moved by a fraction of a pixel is found to within a quarter pixel, also with the exposure changed. */
    @Test fun shiftFindsSubPixelMoves() {
        val w = 120; val h = 160
        fun scene(x: Double, y: Double) = 128 + 45 * kotlin.math.sin(0.21 * x + 0.13 * y) + 35 * kotlin.math.sin(0.07 * x - 0.17 * y) + 25 * kotlin.math.sin(0.31 * y + 0.05 * x)
        val a = IntArray(w * h) { i -> scene((i % w).toDouble(), (i / w).toDouble()).toInt() }
        for ((dx, dy) in listOf(2.3 to -1.6, -3.7 to 0.4, 0.0 to 0.0)) {
            val b = IntArray(w * h) { i -> (scene(i % w - dx, i / w - dy) + 12).toInt() }
            val s = Stereo.shift(a, b, w, h, 0f, 0f, 4)
            assertEquals("dx", dx, s[0].toDouble(), 0.25); assertEquals("dy", dy, s[1].toDouble(), 0.25)
            assertTrue("quality ${s[2]}", s[2] > 0.3f)
        }
        // Further than it looks: found from a guess near it, or by looking wider.
        val b = IntArray(w * h) { i -> scene(i % w - 9.4, i / w + 0.0).toInt() }
        assertEquals(9.4, Stereo.shift(a, b, w, h, 8f, 0f, 4)[0].toDouble(), 0.25)
        assertEquals(9.4, Stereo.shift(a, b, w, h, 0f, 0f, 12)[0].toDouble(), 0.25)
        // A blank wall: nothing to be sure of.
        assertTrue(Stereo.shift(IntArray(w * h) { 90 }, IntArray(w * h) { 90 }, w, h)[2] < 0.06f)
    }

    /**
     * The gyro's turn in the picture's axes: turning the phone left (about its up axis) moves the scene right by f·tan,
     * held upright or sideways; tipping it back moves it down; rolling it (right side up) reads as roll +; and the undo
     * map puts the new middle back where it was.
     */
    @Test fun gyroTurnsMoveThePictureTheRightWay() {
        fun q(ax: Double, ay: Double, az: Double, deg: Double): FloatArray { val h = Math.toRadians(deg) / 2
            return floatArrayOf(kotlin.math.cos(h).toFloat(), (ax * kotlin.math.sin(h)).toFloat(), (ay * kotlin.math.sin(h)).toFloat(), (az * kotlin.math.sin(h)).toFloat()) }
        val id = floatArrayOf(1f, 0f, 0f, 0f); val f = 500.0; val t = f * kotlin.math.tan(Math.toRadians(3.0))
        // Upright, turned left 3° (about the phone's y): the scene moves right.
        val m = StereoTurn.between(id, q(0.0, 1.0, 0.0, 3.0), 0)
        assertEquals(t, StereoTurn.shift(m, f)[0], 0.5); assertEquals(0.0, StereoTurn.shift(m, f)[1], 0.5)
        assertEquals(3.0, StereoTurn.degrees(m), 0.01)
        // Sideways, right side up: the picture's up is the phone's x.
        assertEquals(t, StereoTurn.shift(StereoTurn.between(id, q(1.0, 0.0, 0.0, 3.0), 270), f)[0], 0.5)
        assertEquals(t, StereoTurn.shift(StereoTurn.between(id, q(-1.0, 0.0, 0.0, 3.0), 90), f)[0], 0.5)
        // Upright, tipped to look up (about the phone's x): the scene moves down.
        assertEquals(t, StereoTurn.shift(StereoTurn.between(id, q(1.0, 0.0, 0.0, 3.0), 0), f)[1], 0.5)
        // Rolled 2° counter-clockwise (about z, out of the screen): right side up.
        assertEquals(2.0, StereoTurn.roll(StereoTurn.between(id, q(0.0, 0.0, 1.0, 2.0), 0)), 0.01)
        // The undo map takes the turned camera's middle to where that spot was before it turned.
        val u = StereoTurn.map(StereoTurn.undo(m, f, 60.0, 80.0), 60.0, 80.0)
        assertEquals(60.0 - t, u[0], 0.5); assertEquals(80.0, u[1], 0.5)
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

    /**
     * The tracker on a made-up burst, frame by frame: sliding right while turning left counts only the slide; turning
     * alone counts as nothing (the owner barely moved and it passed); sliding far enough says so.
     */
    @Test fun trackerCountsSlidingNotTurning() {
        val w = 120; val h = 160; val f = 0.72 * h
        fun scene(x: Double, y: Double) = 128 + 45 * kotlin.math.sin(0.21 * x + 0.13 * y) + 35 * kotlin.math.sin(0.07 * x - 0.17 * y) + 25 * kotlin.math.sin(0.31 * y + 0.05 * x)
        fun frame(dx: Double) = IntArray(w * h) { i -> scene(i % w - dx, (i / w).toDouble()).toInt() }
        fun yaw(deg: Double) = floatArrayOf(kotlin.math.cos(Math.toRadians(deg) / 2).toFloat(), 0f, kotlin.math.sin(Math.toRadians(deg) / 2).toFloat(), 0f)
        fun run(slidePx: Double, turnDeg: Double): Pair<FloatArray, Guide> {
            val t = StereoTrack(frame(0.0), yaw(0.0), w, h, f, 0); var at = floatArrayOf(0f, 0f)
            for (i in 1..12) { val turn = f * kotlin.math.tan(Math.toRadians(turnDeg * i))
                at = t.add(frame(-slidePx * i + turn), yaw(turnDeg * i), 100L * i) }
            return at to t.guide
        }
        // 0.4 px a frame right, while turning 0.4° a frame left (the scene shifts the other way): 4.8 px of slide.
        val (a, ga) = run(0.4, 0.4)
        assertEquals(-4.8, a[0].toDouble(), 0.5); assertEquals(0.0, a[1].toDouble(), 0.5)
        assertEquals(4.8 / (w * Stereo.SLIDE), ga.slide.toDouble(), 0.12)
        // Turning only: no slide, and it says not to turn.
        val (b, gb) = run(0.0, 1.2)
        assertEquals(0.0, b[0].toDouble(), 0.5); assertTrue(gb.slide < 0.12f); assertEquals("Don't turn it, slide it", gb.say)
        // Held straight and slid a 25th of the width: enough.
        val (_, gc) = run(w * Stereo.SLIDE * 1.1 / 12, 0.0)
        assertTrue("slide ${gc.slide}", gc.slide >= 1f); assertEquals("Got it!", gc.say)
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
