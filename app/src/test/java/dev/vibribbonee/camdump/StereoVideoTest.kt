package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

/** A made-up AVI laid out as a 3DS writes its 3D videos: two picture streams and one IMA ADPCM sound stream. */
class StereoVideoTest {
    private class Le { val b = ByteArrayOutputStream()
        fun id(s: String) = apply { b.write(s.toByteArray(Charsets.ISO_8859_1)) }
        fun u16(v: Int) = apply { b.write(v and 255); b.write(v shr 8 and 255) }
        fun u32(v: Int) = apply { u16(v and 0xFFFF); u16(v ushr 16) }
        fun bytes(x: ByteArray) = apply { b.write(x) }
        fun done(): ByteArray = b.toByteArray() }
    private fun chunk(id: String, data: ByteArray) = Le().id(id).u32(data.size).bytes(data).bytes(if (data.size % 2 == 1) byteArrayOf(0) else ByteArray(0)).done()
    private fun list(type: String, vararg parts: ByteArray): ByteArray { val body = Le().id(type).also { l -> parts.forEach { l.bytes(it) } }.done()
        return Le().id("LIST").u32(body.size).bytes(body).done() }
    private fun strh(type: String, handler: String, scale: Int, rate: Int) = chunk("strh", Le().id(type).id(handler).u32(0).u32(0).u32(0).u32(scale).u32(rate).bytes(ByteArray(28)).done())
    private fun vidFmt(w: Int, h: Int) = chunk("strf", Le().u32(40).u32(w).u32(h).u16(1).u16(24).id("MJPG").bytes(ByteArray(20)).done())
    private val audFmt = chunk("strf", Le().u16(0x11).u16(1).u32(16000).u32(8110).u16(256).u16(4).u16(2).u16(505).done())

    private fun avi(frames: Int, block: ByteArray): ByteArray {
        val hdrl = list("hdrl", chunk("avih", Le().u32(50000).bytes(ByteArray(28)).u32(480).u32(240).bytes(ByteArray(16)).done()),
            list("strl", strh("vids", "mjpg", 10, 200), vidFmt(480, 240)),
            list("strl", strh("auds", "\u0000\u0000\u0000\u0000", 1, 16000), audFmt),
            list("strl", strh("vids", "mjpg", 10, 200), vidFmt(480, 240)))
        val movi = list("movi", *(0 until frames).flatMap { i ->
            listOf(chunk("00dc", byteArrayOf(1, i.toByte())), chunk("01wb", block), chunk("02dc", byteArrayOf(2, i.toByte(), 9))) }.toTypedArray())
        val body = Le().id("AVI ").bytes(hdrl).bytes(movi).done()
        return Le().id("RIFF").u32(body.size).bytes(body).done()
    }

    @Test fun findsBothEyesAndTheSound() {
        val block = Le().u16(0).u16(0).bytes(ByteArray(252)).done()
        val b = avi(3, block); val a = StereoVideo.parse(b)
        assertNotNull(a); a!!
        assertEquals(480, a.w); assertEquals(240, a.h); assertEquals(50_000L, a.frameUs)
        assertEquals(3, a.frames); assertEquals(150L, a.durationMs)
        assertEquals(16000, a.rate); assertEquals(1, a.channels); assertEquals(256, a.blockAlign)
        // Left is the first picture stream, right the second, each in order.
        assertEquals(listOf(1, 2), a.left[2].let { listOf(b[it.at].toInt(), b[it.at + 1].toInt()) })
        assertEquals(3, a.right[0].size); assertEquals(2, b[a.right[0].at].toInt())
    }

    @Test fun decodesTheSound() {
        // A block of nothing stays at its start; one rising step a sample climbs as IMA ADPCM says.
        val still = Le().u16(1000).u16(0).bytes(ByteArray(252)).done()
        val p = StereoVideo.pcm(avi(1, still).let { it }, StereoVideo.parse(avi(1, still))!!)
        assertEquals(505, p.size)
        // Code 0 with step 7 adds 7 >> 3 = 0: it stays put.
        assertEquals(1000, p[0].toInt()); assertEquals(1000, p[504].toInt())
        val up = Le().u16(0).u16(0).bytes(ByteArray(252) { 0x77 }).done()
        val q = StereoVideo.pcm(avi(1, up), StereoVideo.parse(avi(1, up))!!)
        // Code 7, step 7: 7>>3 + 7 + 3 + 1 = 11, then the step grows (index + 8).
        assertEquals(11, q[1].toInt()); assertEquals(true, q[2] > q[1]); assertEquals(true, q.last() > 10000)
    }

    @Test fun swapTradesTheEyes() {
        val b = avi(2, Le().u16(0).u16(0).bytes(ByteArray(252)).done()); val a = StereoVideo.parse(StereoVideo.swapped(b)!!)!!
        // What was the right eye is now read as the left, and the other way round; the sound stays.
        assertEquals(3, a.left[0].size); assertEquals(2, a.right[0].size); assertEquals(2, a.sound.size)
    }

    @Test fun notAVideo() {
        assertNull(StereoVideo.parse(ByteArray(64)))
        assertEquals(false, StereoVideo.isAvi("RIFF0000WAVE".toByteArray()))
    }
}
