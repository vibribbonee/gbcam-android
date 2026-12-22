package dev.vibribbonee.camdump

/**
 * 3D photos from a 3DS (or any MPO camera): an `.MPO` is two JPEGs, left eye first, the second found through the
 * MP Index in the first one's APP2 "MPF" block (CIPA DC-007). Turned into a wiggle (the two eyes taking turns, lined
 * up on one point so it stays still and the rest rocks around it), a side-by-side picture for VR headsets, or a
 * red / cyan picture for paper glasses.
 */
object Stereo {
    /** The two JPEGs in an MPO (left, right), or null if it isn't one with two pictures. */
    fun split(mpo: ByteArray): Pair<ByteArray, ByteArray>? {
        fun u16(o: Int, big: Boolean) = if (big) ((mpo[o].toInt() and 255) shl 8) or (mpo[o + 1].toInt() and 255)
            else ((mpo[o + 1].toInt() and 255) shl 8) or (mpo[o].toInt() and 255)
        fun u32(o: Int, big: Boolean) = if (big) (u16(o, true) shl 16) or u16(o + 2, true) else (u16(o + 2, false) shl 16) or u16(o, false)
        if (mpo.size < 16 || mpo[0] != 0xFF.toByte() || mpo[1] != 0xD8.toByte()) return null
        // The first picture's markers up to its data, looking for APP2 "MPF".
        var i = 2
        while (i + 4 <= mpo.size && mpo[i] == 0xFF.toByte()) {
            val m = mpo[i + 1].toInt() and 255; val len = u16(i + 2, true)
            if (m == 0xDA || len < 2) break
            if (m == 0xE2 && i + 8 <= mpo.size && String(mpo, i + 4, 4, Charsets.ISO_8859_1) == "MPF\u0000") {
                val base = i + 8
                val big = mpo[base] == 'M'.code.toByte()
                val ifd = base + u32(base + 4, big)
                val n = u16(ifd, big)
                var entries = -1; var count = 0
                for (k in 0 until n) {
                    val e = ifd + 2 + 12 * k
                    if (e + 12 > mpo.size) break
                    if (u16(e, big) == 0xB002) { count = u32(e + 4, big) / 16; entries = base + u32(e + 8, big) }
                }
                if (entries < 0 || count < 2) return null
                fun image(k: Int): Pair<Int, Int> { val e = entries + 16 * k; val size = u32(e + 4, big); val off = u32(e + 8, big)
                    return (if (off == 0) 0 else base + off) to size }
                val (lo, ls) = image(0); val (ro, rs) = image(1)
                if (lo < 0 || ro <= 0 || lo + ls > mpo.size || ro + rs > mpo.size) return null
                return mpo.copyOfRange(lo, lo + ls) to mpo.copyOfRange(ro, ro + rs)
            }
            i += 2 + len
        }
        return null
    }

    /**
     * Where the right eye's picture has what the left one has at ([px], [py]) (0..1 across, the middle if null):
     * (dx, dy) so right(x + dx, y + dy) ≈ left(x, y). [l] and [r] are brightness (0..255), [w] × [h]. Looked for coarse
     * at a quarter of the size, then to the pixel.
     */
    fun align(l: IntArray, r: IntArray, w: Int, h: Int, px: Float? = null, py: Float? = null): Pair<Int, Int> {
        val q = 4; val sw = w / q; val sh = h / q
        fun small(a: IntArray) = IntArray(sw * sh) { i -> val x = i % sw * q; val y = i / sw * q
            var s = 0; for (yy in 0 until q) for (xx in 0 until q) s += a[(y + yy) * w + x + xx]; s / (q * q) }
        val ls = small(l); val rs = small(r)
        val cx = ((px ?: 0.5f) * w).toInt(); val cy = ((py ?: 0.5f) * h).toInt()
        // A window round the point: a quarter of the picture's width (a sixth when it's the whole middle).
        val half = if (px == null) w / 6 else w / 10
        fun cost(a: IntArray, b: IntArray, aw: Int, ah: Int, x0: Int, y0: Int, x1: Int, y1: Int, dx: Int, dy: Int, step: Int): Double {
            var s = 0L; var n = 0
            var y = y0
            while (y < y1) { var x = x0
                while (x < x1) { val bx = x + dx; val by = y + dy
                    if (bx in 0 until aw && by in 0 until ah) { s += kotlin.math.abs(a[y * aw + x] - b[by * aw + bx]); n++ }
                    x += step }
                y += step }
            return if (n < 16) Double.MAX_VALUE else s.toDouble() / n
        }
        // Coarse: dx up to an eighth of the width each way, dy a little.
        val x0 = ((cx - half) / q).coerceIn(0, sw - 1); val x1 = ((cx + half) / q).coerceIn(x0 + 1, sw)
        val y0 = ((cy - half) / q).coerceIn(0, sh - 1); val y1 = ((cy + half) / q).coerceIn(y0 + 1, sh)
        var best = 0 to 0; var top = Double.MAX_VALUE
        for (dy in -3..3) for (dx in -sw / 8..sw / 8) {
            val c = cost(ls, rs, sw, sh, x0, y0, x1, y1, dx, dy, 1) + (kotlin.math.abs(dy) * 0.5)
            if (c < top) { top = c; best = dx to dy }
        }
        // Fine: round it, to the pixel.
        val fx0 = (cx - half).coerceIn(0, w - 1); val fx1 = (cx + half).coerceIn(fx0 + 1, w)
        val fy0 = (cy - half).coerceIn(0, h - 1); val fy1 = (cy + half).coerceIn(fy0 + 1, h)
        var fine = best.first * q to best.second * q; top = Double.MAX_VALUE
        for (dy in best.second * q - q..best.second * q + q) for (dx in best.first * q - q..best.first * q + q) {
            val c = cost(l, r, w, h, fx0, fy0, fx1, fy1, dx, dy, 2)
            if (c < top) { top = c; fine = dx to dy }
        }
        return fine
    }

    /** The part both eyes see once lined up by ([dx], [dy]): left eye's box (left, top, width, height); the right eye's is moved by (dx, dy). */
    fun overlap(w: Int, h: Int, dx: Int, dy: Int): IntArray {
        val x0 = maxOf(0, -dx); val y0 = maxOf(0, -dy)
        return intArrayOf(x0, y0, w - kotlin.math.abs(dx), h - kotlin.math.abs(dy))
    }

    /** Red from the left eye, green and blue from the right ([l], [r] ARGB, same size): for red / cyan glasses. Half-colour, so faces stay natural. */
    fun anaglyph(l: IntArray, r: IntArray): IntArray = IntArray(l.size) { i ->
        val a = l[i]; val b = r[i]
        val ly = ((a shr 16 and 255) * 299 + (a shr 8 and 255) * 587 + (a and 255) * 114) / 1000
        val red = ((a shr 16 and 255) + ly) / 2
        (0xFF shl 24) or (red shl 16) or (b and 0xFFFF)
    }

    /** The darkest and lightest brightness, leaving out the 1 % at each end (a glint, a black corner). */
    fun levels(luma: IntArray): Pair<Int, Int> {
        val hist = IntArray(256); for (v in luma) hist[v.coerceIn(0, 255)]++
        val cut = luma.size / 100; var lo = 0; var acc = 0
        while (lo < 255 && acc + hist[lo] <= cut) { acc += hist[lo]; lo++ }
        var hi = 255; acc = 0
        while (hi > lo && acc + hist[hi] <= cut) { acc += hist[hi]; hi-- }
        return lo to maxOf(hi, lo + 1)
    }
    /** [luma] spread so [lv]'s darkest is black and lightest white. */
    fun stretch(luma: IntArray, lv: Pair<Int, Int>): IntArray = IntArray(luma.size) { ((luma[it] - lv.first) * 255 / (lv.second - lv.first)).coerceIn(0, 255) }

    /** Wiggle speeds: time per eye. */
    val SPEEDS = listOf("Slow" to 250, "Normal" to 140, "Fast" to 80)
}
