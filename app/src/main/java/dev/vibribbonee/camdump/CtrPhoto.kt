package dev.vibribbonee.camdump

/**
 * 3D photos laid out the way a 3DS writes them, so its Camera lists them (it skips any other MPO): each eye 640 × 480
 * with the console's EXIF (Make, Model, dates, a 160 × 120 preview) and an MPF block (the MP index and attributes in the
 * left eye, attributes in the right), and the flat left eye as HNI_nnnn.JPG beside the MPO. Matched field by field and
 * offset by offset with photos a 3DS took ([CtrPhotoTest]). Not yet tried on a 3DS.
 *
 * The console's own block (MakerNote) and its Software field are borrowed from a 3DS photo already on the card
 * ([sample]), as Put on cartridge borrows a camera photo's info block: nothing of anyone's console is in the app.
 */
object CtrPhoto {
    const val W = 640; const val H = 480; const val TW = 160; const val TH = 120

    /** From a 3DS photo on the card: its Software and its MakerNote, the MakerNote's offsets made relative to itself. */
    class Sample(val software: String?, val maker: ByteArray?)
    class Out(val mpo: ByteArray, val jpg: ByteArray)

    // --- reading ---

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 255 shl 8) or (b[o + 1].toInt() and 255)
    private fun u32(b: ByteArray, o: Int) = (u16(b, o) shl 16) or u16(b, o + 2)
    private val TYPE_SIZE = intArrayOf(0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8)
    private fun size(type: Int, count: Int) = (if (type in 1..12) TYPE_SIZE[type] else 1) * count

    /** The TIFF block of the first EXIF in [jpeg] (big-endian only, as a 3DS writes it), or null. */
    private fun tiff(jpeg: ByteArray): ByteArray? {
        if (jpeg.size < 4 || u16(jpeg, 0) != 0xFFD8) return null
        var i = 2
        while (i + 4 <= jpeg.size && jpeg[i] == 0xFF.toByte()) {
            val m = jpeg[i + 1].toInt() and 255; if (m == 0xDA) return null
            val len = u16(jpeg, i + 2)
            if (m == 0xE1 && i + 10 <= jpeg.size && String(jpeg, i + 4, 6, Charsets.ISO_8859_1) == "Exif\u0000\u0000") {
                val t = jpeg.copyOfRange(i + 10, minOf(jpeg.size, i + 2 + len))
                return if (t.size >= 8 && t[0] == 'M'.code.toByte() && t[1] == 'M'.code.toByte()) t else null
            }
            i += 2 + len
        }
        return null
    }

    /** (tag, type, count, value-or-offset, entry position) of the IFD at [o]. */
    private fun entries(t: ByteArray, o: Int): List<IntArray> {
        if (o < 8 || o + 2 > t.size) return emptyList()
        val n = u16(t, o); if (o + 2 + 12 * n > t.size) return emptyList()
        return List(n) { k -> val e = o + 2 + 12 * k; intArrayOf(u16(t, e), u16(t, e + 2), u32(t, e + 4), u32(t, e + 8), e) }
    }
    private fun ascii(t: ByteArray, e: IntArray): String? {
        val n = e[2]; val at = if (n > 4) e[3] else e[4] + 8
        if (at < 0 || at + n > t.size) return null
        return String(t, at, n, Charsets.ISO_8859_1).trimEnd('\u0000')
    }

    /** Whether [jpeg] (a JPG or an MPO) was written by a 3DS. */
    /**
     * The photo's depth as the 3DS keeps it: a little-endian float at 0x28 of the console's own camera note (the
     * block starting "3DS1"), changed when depth is set on the console. It is about minus half the shift between the
     * eyes on a 640 × 480 photo (measured on the owner's photos), so [forShift] makes it from one. Written into every
     * Exif block of [b] (an MPO has one per eye) in place; false if there's no such note.
     */
    fun setDepth(b: ByteArray, depth: Float): Boolean = notes(b).onEach { k ->
        java.nio.ByteBuffer.wrap(b, k + 0x28, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putFloat(depth) }.isNotEmpty()
    /** The depth it has ([setDepth]), null when there's no note or it can't be one. */
    fun depth(b: ByteArray): Float? = notes(b).firstOrNull()?.let { java.nio.ByteBuffer.wrap(b, it + 0x28, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).float }
        ?.takeIf { it.isFinite() && kotlin.math.abs(it) <= 80f }
    /** Where the console's notes start in [b]. */
    private fun notes(b: ByteArray): List<Int> {
        val found = ArrayList<Int>(); var i = 0
        while (true) {
            // Only inside the Exif segments: the same four letters could turn up in picture data.
            i = indexOf(b, EXIF_TAG, i); if (i < 4) break
            val end = minOf(b.size, i - 2 + ((b[i - 2].toInt() and 255) shl 8 or (b[i - 1].toInt() and 255)))
            var k = indexOf(b, CTR_NOTE, i, end)
            while (k >= 0 && k + 0x2C <= end) {
                found += k
                k = indexOf(b, CTR_NOTE, k + 4, end)
            }
            i += EXIF_TAG.size
        }
        return found
    }
    /** The 3DS's depth that puts what moved [dx] pixels between the eyes of a picture [h] tall on the screen. */
    fun forShift(dx: Int, h: Int) = -dx * (240f / h)
    /** The other way: how far the eyes are apart at [depth] on a picture [h] tall. */
    fun toShift(depth: Float, h: Int) = Math.round(-depth * h / 240f)
    private val EXIF_TAG = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
    private val CTR_NOTE = "3DS1".toByteArray(Charsets.ISO_8859_1)
    private fun indexOf(b: ByteArray, w: ByteArray, from: Int, to: Int = b.size): Int {
        var i = maxOf(0, from)
        while (i + w.size <= to) { if ((w.indices).all { b[i + it] == w[it] }) return i; i++ }
        return -1
    }

    fun fromCtr(jpeg: ByteArray): Boolean {
        val t = tiff(jpeg) ?: return false
        return entries(t, u32(t, 4)).any { it[0] == 0x10F && ascii(t, it) == "Nintendo" }
    }

    /** What to borrow from a photo a 3DS took ([jpeg] is its JPG or MPO, the first ~64 KB are enough), or null. */
    fun sample(jpeg: ByteArray): Sample? {
        val t = tiff(jpeg) ?: return null
        val ifd0 = entries(t, u32(t, 4))
        if (ifd0.none { it[0] == 0x10F && ascii(t, it) == "Nintendo" }) return null
        val software = ifd0.firstOrNull { it[0] == 0x131 }?.let { ascii(t, it) }
        val exif = ifd0.firstOrNull { it[0] == 0x8769 }?.let { entries(t, it[3]) }.orEmpty()
        val maker = exif.firstOrNull { it[0] == 0x927C && it[2] > 4 }?.let { e ->
            val at = e[3]; val n = e[2]
            if (at + n > t.size) null else rebase(t.copyOfRange(at, at + n), -at)
        }
        return Sample(software, maker)
    }

    /**
     * A MakerNote is an IFD whose longer values sit at offsets from the TIFF start: moved by [by], or null when it
     * isn't laid out that way (then it's left out rather than written broken).
     */
    internal fun rebase(maker: ByteArray, by: Int): ByteArray? {
        if (maker.size < 2) return null
        val n = u16(maker, 0); if (2 + 12 * n + 4 > maker.size) return null
        val out = maker.copyOf()
        for (k in 0 until n) {
            val e = 2 + 12 * k; val bytes = size(u16(maker, e + 2), u32(maker, e + 4))
            if (bytes <= 4) continue
            val to = u32(maker, e + 8) + by
            if (by < 0 && (to < 0 || to + bytes > maker.size)) return null
            out[e + 8] = (to ushr 24).toByte(); out[e + 9] = (to ushr 16).toByte(); out[e + 10] = (to ushr 8).toByte(); out[e + 11] = to.toByte()
        }
        return out
    }

    /** The flat JPG a 3DS keeps beside [mpo] (its own): the left eye without its MPF block. */
    fun flatOf(mpo: ByteArray): ByteArray? {
        val left = Stereo.split(mpo)?.first ?: return null
        val out = java.io.ByteArrayOutputStream(); out.write(left, 0, 2)
        var i = 2
        while (i + 4 <= left.size && left[i] == 0xFF.toByte() && left[i + 1] != 0xDA.toByte()) {
            val len = u16(left, i + 2)
            val mpf = left[i + 1] == 0xE2.toByte() && i + 8 <= left.size && String(left, i + 4, 4, Charsets.ISO_8859_1) == "MPF\u0000"
            if (!mpf) out.write(left, i, 2 + len)
            i += 2 + len
        }
        out.write(left, i, left.size - i)
        return out.toByteArray()
    }

    // --- writing ---

    private class Out16 { val b = java.io.ByteArrayOutputStream()
        fun u8(v: Int) = b.write(v and 255); fun u16(v: Int) { u8(v ushr 8); u8(v) }; fun u32(v: Int) { u16(v ushr 16); u16(v) }
        fun bytes(a: ByteArray) = b.write(a); val size get() = b.size() }

    /** One IFD entry and its value bytes (big-endian). */
    private class Tag(val tag: Int, val type: Int, val count: Int, val value: ByteArray)
    private fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun be16(v: Int) = byteArrayOf((v ushr 8).toByte(), v.toByte(), 0, 0)
    private fun text(s: String) = (s + "\u0000").toByteArray(Charsets.ISO_8859_1)
    private fun asc(tag: Int, s: String) = text(s).let { Tag(tag, 2, it.size, it) }
    private fun und(tag: Int, s: String) = Tag(tag, 7, 4, s.toByteArray(Charsets.ISO_8859_1))
    private fun short(tag: Int, v: Int) = Tag(tag, 3, 1, be16(v))
    private fun long(tag: Int, v: Int) = Tag(tag, 4, 1, be32(v))
    private fun rational(tag: Int, a: Int, b: Int, signed: Boolean = false) = Tag(tag, if (signed) 10 else 5, 1, be32(a) + be32(b))

    /** Bytes an IFD takes with its values that don't fit in an entry (each kept at an even offset). */
    private fun ifdSize(tags: List<Tag>) = 2 + 12 * tags.size + 4 + tags.sumOf { if (it.value.size > 4) it.value.size + (it.value.size and 1) else 0 }

    /** Writes the IFD at [o.size] (its offset): entries, next-IFD [next], then the longer values in order. */
    private fun writeIfd(o: Out16, base: Int, tags: List<Tag>, next: Int, place: (Tag, Int) -> ByteArray = { t, _ -> t.value }) {
        val at = o.size - base
        var data = at + 2 + 12 * tags.size + 4
        val later = ArrayList<ByteArray>()
        o.u16(tags.size)
        for (t in tags) {
            o.u16(t.tag); o.u16(t.type); o.u32(t.count)
            if (t.value.size <= 4) o.bytes(t.value.copyOf(4))
            else { val v = place(t, data); o.u32(data); later += v; data += v.size + (v.size and 1) }
        }
        o.u32(next)
        for (v in later) { o.bytes(v); if (v.size and 1 == 1) o.u8(0) }
    }

    /** The EXIF APP1 segment (marker included) a 3DS writes for one eye. [date] is "yyyy:MM:dd HH:mm:ss". */
    internal fun exif(date: String, thumb: ByteArray, sample: Sample?, w: Int = W, h: Int = H): ByteArray {
        val maker = sample?.maker
        fun ifd0(exifAt: Int) = listOfNotNull(asc(0x10F, "Nintendo"), asc(0x110, "Nintendo 3DS"), rational(0x11A, 72, 1), rational(0x11B, 72, 1),
            short(0x128, 2), sample?.software?.let { asc(0x131, it) }, asc(0x132, date), short(0x213, 2), long(0x8769, exifAt))
        fun exifIfd(interopAt: Int) = listOfNotNull(und(0x9000, "0220"), asc(0x9003, date), asc(0x9004, date), Tag(0x9101, 7, 4, byteArrayOf(1, 2, 3, 0)),
            maker?.let { Tag(0x927C, 7, it.size, it) }, und(0xA000, "0100"), short(0xA001, 1), long(0xA002, w), long(0xA003, h), long(0xA005, interopAt))
        val interop = listOf(asc(0x0001, "R98"), und(0x0002, "0100"), asc(0x1000, "JPEG Exif Ver 2.2"))
        fun ifd1(thumbAt: Int) = listOf(short(0x103, 6), rational(0x11A, 72, 1), rational(0x11B, 72, 1), short(0x128, 2), long(0x201, thumbAt), long(0x202, thumb.size))
        // Offsets from the TIFF start; sizes don't depend on the pointers' values, so one pass with zeros lays it out.
        val exifAt = 8 + ifdSize(ifd0(0)); val interopAt = exifAt + ifdSize(exifIfd(0)); val ifd1At = interopAt + ifdSize(interop)
        val thumbAt = ifd1At + ifdSize(ifd1(0))
        val t = Out16(); t.bytes("MM".toByteArray()); t.u16(0x2A); t.u32(8)
        writeIfd(t, 0, ifd0(exifAt), ifd1At)
        writeIfd(t, 0, exifIfd(interopAt), 0) { tag, at -> if (tag.tag == 0x927C) rebase(tag.value, at) ?: tag.value else tag.value }
        writeIfd(t, 0, interop, 0)
        writeIfd(t, 0, ifd1(thumbAt), 0)
        check(t.size == thumbAt); t.bytes(thumb)
        val body = t.b.toByteArray()
        val seg = Out16(); seg.u16(0xFFE1); seg.u16(2 + 6 + body.size); seg.bytes("Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)); seg.bytes(body)
        require(2 + 6 + body.size <= 0xFFFF) { "EXIF too big" }
        return seg.b.toByteArray()
    }

    private val unknown = listOf(rational(0xB205, -1, -1, signed = true), rational(0xB206, -1, -1))

    /** The left eye's MPF APP2 (marker included): MP index for two images, then its attributes. */
    private fun mpfLeft(firstSize: Int, secondSize: Int, secondAt: Int): ByteArray {
        val t = Out16(); t.bytes("MM".toByteArray()); t.u16(0x2A); t.u32(8)
        val entries = Out16()
        entries.u32(0x20020002); entries.u32(firstSize); entries.u32(0); entries.u16(0); entries.u16(0)
        entries.u32(0x00020002); entries.u32(secondSize); entries.u32(secondAt); entries.u16(0); entries.u16(0)
        val index = listOf(und(0xB000, "0100"), long(0xB001, 2), Tag(0xB002, 7, 32, entries.b.toByteArray()))
        val attrs = listOf(long(0xB101, 1), long(0xB204, 1)) + unknown
        writeIfd(t, 0, index, 8 + ifdSize(index)); writeIfd(t, 0, attrs, 0)
        return app2(t.b.toByteArray())
    }
    /** The right eye's MPF APP2: its attributes only. */
    private fun mpfRight(): ByteArray {
        val t = Out16(); t.bytes("MM".toByteArray()); t.u16(0x2A); t.u32(8)
        writeIfd(t, 0, listOf(und(0xB000, "0100"), long(0xB101, 2), long(0xB204, 1)) + unknown, 0)
        return app2(t.b.toByteArray())
    }
    private fun app2(body: ByteArray): ByteArray { val o = Out16(); o.u16(0xFFE2); o.u16(2 + 4 + body.size); o.bytes("MPF\u0000".toByteArray(Charsets.ISO_8859_1)); o.bytes(body); return o.b.toByteArray() }

    /** A JPEG without its SOI and APPn / COM segments (as Android writes JFIF and colour profiles a 3DS doesn't). */
    internal fun bare(jpeg: ByteArray): ByteArray {
        require(jpeg.size >= 4 && u16(jpeg, 0) == 0xFFD8) { "not a JPEG" }
        val out = java.io.ByteArrayOutputStream(); var i = 2
        while (i + 4 <= jpeg.size && jpeg[i] == 0xFF.toByte() && jpeg[i + 1] != 0xDA.toByte()) {
            val m = jpeg[i + 1].toInt() and 255; val len = u16(jpeg, i + 2)
            if (m !in 0xE0..0xEF && m != 0xFE) out.write(jpeg, i, 2 + len)
            i += 2 + len
        }
        out.write(jpeg, i, jpeg.size - i)
        return out.toByteArray()
    }

    /**
     * The MPO and its flat JPG from two eyes already encoded at [w] × [h] ([left], [right]: 640 × 480, or 480 × 640
     * upright, both shown by a 3DS) and the left eye's quarter-size preview ([leftThumb], [rightThumb] for the right eye).
     */
    fun build(left: ByteArray, right: ByteArray, leftThumb: ByteArray, rightThumb: ByteArray, date: String, sample: Sample?, w: Int = W, h: Int = H): Out {
        val soi = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
        val exL = exif(date, soi + bare(leftThumb), sample, w, h); val exR = exif(date, soi + bare(rightThumb), sample, w, h)
        val bodyL = bare(left); val bodyR = bare(right)
        val second = soi + exR + mpfRight() + bodyR
        val mpfLen = mpfLeft(0, 0, 0).size
        val firstSize = 2 + exL.size + mpfLen + bodyL.size
        // The second image's offset counts from the MPF block's TIFF header: SOI, APP1, the APP2 marker, length, "MPF\0".
        val first = soi + exL + mpfLeft(firstSize, second.size, firstSize - (2 + exL.size + 8)) + bodyL
        return Out(first + second, soi + exL + bodyL)
    }

    /** "yyyy:MM:dd HH:mm:ss" of [millis] in this phone's time zone, as EXIF writes dates. */
    fun date(millis: Long): String = java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(millis))
}
