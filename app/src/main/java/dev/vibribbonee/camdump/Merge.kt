package dev.vibribbonee.camdump

/**
 * Ways to make one picture out of several, the things Game Boy Camera photographers do by hand: a double exposure
 * (the camera's own "fusion" trick), HDR from shots at different exposures (like Photo!'s bracketing bursts), a
 * panorama, and an animation (a GIF). Pictures are 2-bit shades, 0 = lightest .. 3 = darkest, row by row.
 */
object Merge {
    enum class Mode(val label: String) { DOUBLE("Double exposure"), HDR("HDR"), PANORAMA("Panorama"), ANIMATION("Animation") }
    enum class Blend(val label: String) { DARKEN("Darken"), LIGHTEN("Lighten"), AVERAGE("Mix"), CHECKER("Checker") }

    /** 4 × 4 ordered dither thresholds (0..1), for turning in-between shades back into the four. */
    private val BAYER = floatArrayOf(0f, 8f, 2f, 10f, 12f, 4f, 14f, 6f, 3f, 11f, 1f, 9f, 15f, 7f, 13f, 5f).map { (it + 0.5f) / 16f }

    /** A shade between 0 and 3 (as a fraction) to one of the four, dithered by position. */
    fun dither(v: Float, x: Int, y: Int): Byte {
        val lo = kotlin.math.floor(v).toInt().coerceIn(0, 3)
        val f = v - lo
        return (if (lo < 3 && f > BAYER[(y and 3) * 4 + (x and 3)]) lo + 1 else lo).toByte()
    }

    /** One photo over the others: [mix] 0..1 is how much of the later ones goes in (for [Blend.AVERAGE]). */
    fun doubleExposure(pics: List<ByteArray>, w: Int, h: Int, blend: Blend, mix: Float = 0.5f): ByteArray {
        require(pics.size >= 2 && pics.all { it.size == w * h })
        return ByteArray(w * h) { i ->
            val x = i % w; val y = i / w
            when (blend) {
                Blend.DARKEN -> pics.maxOf { it[i] }
                Blend.LIGHTEN -> pics.minOf { it[i] }
                Blend.CHECKER -> pics[(x + y) % pics.size][i]
                Blend.AVERAGE -> {
                    // The first photo, then each one after it mixed in by [mix].
                    var v = pics[0][i].toFloat()
                    for (k in 1 until pics.size) v = v * (1f - mix) + pics[k][i] * mix
                    dither(v, x, y)
                }
            }
        }
    }

    /**
     * Shots of the same scene at different exposures into one with more shades: the mean of all of them per pixel
     * (dark shots carry the highlights, bright ones the shadows), then dithered back to four shades.
     */
    fun hdr(pics: List<ByteArray>, w: Int, h: Int): ByteArray {
        require(pics.size >= 2 && pics.all { it.size == w * h })
        return ByteArray(w * h) { i -> dither(pics.sumOf { it[i].toInt() }.toFloat() / pics.size, i % w, i / w) }
    }

    /** Side by side ([vertical] = one under the other). Returns the pixels and the new width and height. */
    fun panorama(pics: List<Triple<ByteArray, Int, Int>>, vertical: Boolean): Triple<ByteArray, Int, Int> {
        require(pics.isNotEmpty())
        val w = if (vertical) pics.maxOf { it.second } else pics.sumOf { it.second }
        val h = if (vertical) pics.sumOf { it.third } else pics.maxOf { it.third }
        val out = ByteArray(w * h)
        var at = 0
        for ((px, pw, ph) in pics) {
            for (y in 0 until ph) for (x in 0 until pw) {
                val ox = if (vertical) x else at + x; val oy = if (vertical) at + y else y
                out[oy * w + ox] = px[y * pw + x]
            }
            at += if (vertical) ph else pw
        }
        return Triple(out, w, h)
    }

    /**
     * An animated GIF (89a, loops forever) of [frames] (ARGB, all [w] × [h]), [delayMs] per frame. Up to 256
     * colours: the photos have 4 (or up to 64 in colour), anything past 256 takes the nearest one.
     */
    fun gif(frames: List<IntArray>, w: Int, h: Int, delayMs: Int): ByteArray {
        val colors = LinkedHashMap<Int, Int>()
        for (f in frames) for (c in f) { val k = c and 0xFFFFFF; if (k !in colors && colors.size < 256) colors[k] = colors.size }
        val table = colors.keys.toIntArray()
        var bits = 1; while ((1 shl bits) < table.size.coerceAtLeast(2)) bits++
        fun index(c: Int): Int = colors[c and 0xFFFFFF] ?: table.indices.minBy { j ->
            val a = table[j]; val dr = ((a shr 16) and 255) - ((c shr 16) and 255); val dg = ((a shr 8) and 255) - ((c shr 8) and 255); val db = (a and 255) - (c and 255)
            dr * dr + dg * dg + db * db
        }
        val out = java.io.ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v and 255); out.write((v shr 8) and 255) }
        out.write("GIF89a".toByteArray()); u16(w); u16(h)
        out.write(0x80 or ((bits - 1) shl 4) or (bits - 1)); out.write(0); out.write(0)
        for (j in 0 until (1 shl bits)) { val c = table.getOrElse(j) { 0 }; out.write((c shr 16) and 255); out.write((c shr 8) and 255); out.write(c and 255) }
        // Loop forever.
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 11)); out.write("NETSCAPE2.0".toByteArray()); out.write(byteArrayOf(3, 1, 0, 0, 0))
        val delay = (delayMs / 10).coerceAtLeast(2)
        for (f in frames) {
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0)); u16(delay); out.write(0); out.write(0)
            out.write(0x2C); u16(0); u16(0); u16(w); u16(h); out.write(0)
            val min = bits.coerceAtLeast(2)
            out.write(min)
            val data = lzw(IntArray(f.size) { index(f[it]) }, min)
            var p = 0
            while (p < data.size) { val n = minOf(255, data.size - p); out.write(n); out.write(data, p, n); p += n }
            out.write(0)
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    /** GIF's variable-width LZW. */
    private fun lzw(px: IntArray, minBits: Int): ByteArray {
        val clear = 1 shl minBits; val end = clear + 1
        val out = java.io.ByteArrayOutputStream()
        var acc = 0; var accBits = 0
        var width = minBits + 1
        fun emit(code: Int) {
            acc = acc or (code shl accBits); accBits += width
            while (accBits >= 8) { out.write(acc and 255); acc = acc ushr 8; accBits -= 8 }
        }
        val dict = HashMap<Long, Int>()
        var next = end + 1
        // The width grows once the next free code no longer fits, checked after writing (as the decoder lags by one).
        fun emitCode(code: Int) { emit(code); if (next >= (1 shl width) && width < 12) width++ }
        emit(clear)
        if (px.isEmpty()) { emit(end); if (accBits > 0) out.write(acc and 255); return out.toByteArray() }
        var cur = px[0]
        for (i in 1 until px.size) {
            val k = px[i]
            val key = (cur.toLong() shl 12) or k.toLong()
            val found = dict[key]
            if (found != null) { cur = found; continue }
            emitCode(cur)
            if (next < 4096) dict[key] = next++
            else { emit(clear); dict.clear(); next = end + 1; width = minBits + 1 }
            cur = k
        }
        emitCode(cur); emit(end)
        if (accBits > 0) out.write(acc and 255)
        return out.toByteArray()
    }
}
