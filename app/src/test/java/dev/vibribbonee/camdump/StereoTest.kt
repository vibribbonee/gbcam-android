package dev.vibribbonee.camdump

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
