package dev.vibribbonee.camdump

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [CtrPhoto] against the layout of photos a 3DS took (offsets measured on them), with made-up pictures and values. */
class CtrPhotoTest {
    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 255 shl 8) or (b[o + 1].toInt() and 255)
    private fun u32(b: ByteArray, o: Int) = (u16(b, o) shl 16) or u16(b, o + 2)

    /** A made-up "JPEG" as Android writes one: APP0 JFIF and an APP2 colour profile, then tables and data. */
    private fun jpeg(fill: Int, n: Int): ByteArray {
        val o = java.io.ByteArrayOutputStream()
        fun seg(m: Int, body: ByteArray) { o.write(0xFF); o.write(m); o.write((body.size + 2) shr 8); o.write((body.size + 2) and 255); o.write(body) }
        o.write(0xFF); o.write(0xD8)
        seg(0xE0, "JFIF\u0000".toByteArray() + ByteArray(9))
        seg(0xE2, "ICC_PROFILE\u0000".toByteArray() + ByteArray(20))
        seg(0xDB, ByteArray(65) { 1 })
        seg(0xC0, byteArrayOf(8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 1, 1, 0x11, 0))
        seg(0xDA, byteArrayOf(1, 1, 0, 0, 0x3F, 0))
        o.write(ByteArray(n) { fill.toByte() }); o.write(0xFF); o.write(0xD9)
        return o.toByteArray()
    }

    /** A console block shaped like a 3DS's: an IFD of two values (80 and 64 bytes) behind it, offsets from 0. */
    private val maker: ByteArray = java.io.ByteArrayOutputStream().apply {
        fun w16(v: Int) { write(v shr 8); write(v and 255) }; fun w32(v: Int) { w16(v ushr 16); w16(v and 0xFFFF) }
        w16(2); w16(0x1100); w16(7); w32(80); w32(30); w16(0x1101); w16(7); w32(64); w32(110); w32(0)
        write(ByteArray(80) { 7 }); write(ByteArray(64) { 9 })
    }.toByteArray()
    private val sample = CtrPhoto.Sample("00000", maker)

    private fun tiffOf(app1: ByteArray) = app1.copyOfRange(10, app1.size)
    private fun ifd(t: ByteArray, o: Int) = List(u16(t, o)) { k -> val e = o + 2 + 12 * k; intArrayOf(u16(t, e), u16(t, e + 2), u32(t, e + 4), u32(t, e + 8)) }
    private fun next(t: ByteArray, o: Int) = u32(t, o + 2 + 12 * u16(t, o))

    @Test fun exifIsLaidOutLikeA3dsPhoto() {
        val t = tiffOf(CtrPhoto.exif("2026:12:22 12:00:00", ByteArray(100), sample))
        assertEquals("MM", String(t, 0, 2))
        val ifd0 = ifd(t, 8)
        assertEquals(listOf(0x10F, 0x110, 0x11A, 0x11B, 0x128, 0x131, 0x132, 0x213, 0x8769), ifd0.map { it[0] })
        // Where a 3DS puts each part: the Exif IFD at 188, the console's block at 354, Interop at 528, IFD1 at 588, the preview at 682.
        val exifAt = ifd0.last()[3]; assertEquals(188, exifAt)
        val exif = ifd(t, exifAt)
        assertEquals(listOf(0x9000, 0x9003, 0x9004, 0x9101, 0x927C, 0xA000, 0xA001, 0xA002, 0xA003, 0xA005), exif.map { it[0] })
        val mk = exif.first { it[0] == 0x927C }; assertEquals(354, mk[3]); assertEquals(174, mk[2])
        assertEquals(640, exif.first { it[0] == 0xA002 }[3]); assertEquals(480, exif.first { it[0] == 0xA003 }[3])
        assertEquals(528, exif.last()[3])
        assertEquals(588, next(t, 8))
        val ifd1 = ifd(t, 588)
        assertEquals(682, ifd1.first { it[0] == 0x201 }[3]); assertEquals(100, ifd1.first { it[0] == 0x202 }[3])
        // The console block's values follow it, pointed at from the TIFF start (384 and 464, as on a 3DS).
        assertEquals(354 + 30, u32(t, 354 + 2 + 8)); assertEquals(354 + 110, u32(t, 354 + 2 + 12 + 8))
        assertEquals(682 + 100, t.size)
    }

    @Test fun mpoSplitsBackAndCarriesWhatA3dsReads() {
        val out = CtrPhoto.build(jpeg(1, 500), jpeg(2, 400), jpeg(3, 50), jpeg(4, 40), "2026:12:22 12:00:00", sample)
        val (l, r) = Stereo.split(out.mpo)!!
        assertEquals(out.mpo.size, l.size + r.size)
        assertArrayEquals(out.mpo.copyOfRange(l.size, out.mpo.size), r)
        for (eye in listOf(l, r)) {
            assertEquals(0xFFD8, u16(eye, 0)); assertEquals(0xFFE1, u16(eye, 2))
            assertTrue(CtrPhoto.fromCtr(eye))
            // No JFIF or colour profile left; the tables and data as they were.
            assertFalse(String(eye, Charsets.ISO_8859_1).contains("JFIF")); assertFalse(String(eye, Charsets.ISO_8859_1).contains("ICC_PROFILE"))
            assertEquals(0xFFD9, u16(eye, eye.size - 2))
        }
        assertTrue(CtrPhoto.fromCtr(out.mpo)); assertTrue(CtrPhoto.fromCtr(out.jpg))
        // The flat JPG is the left eye without its MPF block, as a 3DS keeps it.
        assertArrayEquals(out.jpg, CtrPhoto.flatOf(out.mpo))
        assertFalse(String(out.jpg, Charsets.ISO_8859_1).contains("MPF\u0000"))
        // The right eye has its own MPF attributes (individual number 2).
        val rm = String(r, Charsets.ISO_8859_1).indexOf("MPF\u0000") + 4
        val attrs = ifd(r.copyOfRange(rm, r.size), 8)
        assertEquals(2, attrs.first { it[0] == 0xB101 }[3])
    }

    @Test fun borrowsTheConsoleBlockBack() {
        val out = CtrPhoto.build(jpeg(1, 300), jpeg(2, 300), jpeg(3, 30), jpeg(4, 30), "2026:12:22 12:00:00", sample)
        val got = CtrPhoto.sample(out.jpg)
        assertNotNull(got); assertEquals("00000", got!!.software); assertArrayEquals(maker, got.maker)
        // Without a 3DS photo on the card it's written without the block.
        val bare = CtrPhoto.build(jpeg(1, 300), jpeg(2, 300), jpeg(3, 30), jpeg(4, 30), "2026:12:22 12:00:00", null)
        assertTrue(CtrPhoto.fromCtr(bare.mpo)); assertEquals(null, CtrPhoto.sample(bare.jpg)!!.maker)
        // Pictures from anything else aren't taken for a 3DS's.
        assertFalse(CtrPhoto.fromCtr(jpeg(1, 10))); assertEquals(null, CtrPhoto.sample(jpeg(1, 10)))
    }

    /** The depth goes into the 3DS's own note in each Exif block, little-endian at 0x28, and nowhere else. */
    @Test fun writesTheDepth() {
        fun exif(note: ByteArray): ByteArray { val body = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + ByteArray(10) + note
            return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte()) + body }
        val note = "3DS1".toByteArray(Charsets.ISO_8859_1) + ByteArray(60)
        val pic = byteArrayOf(0xFF.toByte(), 0xDA.toByte()) + "3DS1".toByteArray(Charsets.ISO_8859_1) + ByteArray(60)
        val b = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + exif(note) + pic + exif(note)
        assertTrue(CtrPhoto.setDepth(b, -12.5f))
        val at = (0 until b.size - 4).filter { k -> b[k] == '3'.code.toByte() && b[k + 1] == 'D'.code.toByte() && b[k + 2] == 'S'.code.toByte() && b[k + 3] == '1'.code.toByte() }
        assertEquals(3, at.size)
        fun depthAt(k: Int) = java.nio.ByteBuffer.wrap(b, k + 0x28, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).float
        assertEquals(-12.5f, depthAt(at[0])); assertEquals(0f, depthAt(at[1])); assertEquals(-12.5f, depthAt(at[2]))
        // Half the shift on a 480-tall photo, the other way.
        assertEquals(-5f, CtrPhoto.forShift(10, 480)); assertEquals(5f, CtrPhoto.forShift(-10, 480))
        // Read back, and turned into the same shift; none where there's no note, or a value that can't be one.
        assertEquals(-12.5f, CtrPhoto.depth(b)); assertEquals(null, CtrPhoto.depth(pic))
        for (dx in listOf(-31, 0, 7, 40)) for (h in listOf(240, 480, 1920)) assertEquals(dx, CtrPhoto.toShift(CtrPhoto.forShift(dx, h), h))
        CtrPhoto.setDepth(b, Float.NaN); assertEquals(null, CtrPhoto.depth(b)); CtrPhoto.setDepth(b, 5000f); assertEquals(null, CtrPhoto.depth(b))
    }
}
