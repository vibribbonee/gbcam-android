package dev.vibribbonee.camdump

import kotlin.math.abs

/**
 * Colour pictures from Game Boy Camera photos taken through red, green and blue filters (gels or sheets in front of
 * the lens): each photo's brightness becomes one colour channel. Four shades per channel make up to 64 colours.
 * An optional fourth photo taken without a filter can give the brightness, with the colour from the other three
 * (like LRGB in astrophotography): sharper and less noisy.
 */
object ColorCombine {
    enum class Channel(val label: String) { RED("Red"), GREEN("Green"), BLUE("Blue"), LIGHT("Brightness") }

    /**
     * A colour picture kept as what it's made of: the photo for each channel (red, green, blue, and optionally
     * brightness; same size) and each channel's strength (1.0 = as taken). Can be re-tweaked or split again.
     */
    /** A layer moved by [dx], [dy] pixels to line it up with the others; the edge pixels fill the gap. */
    fun shift(px: ByteArray, w: Int, h: Int, dx: Int, dy: Int): ByteArray {
        if (dx == 0 && dy == 0) return px
        return ByteArray(w * h) { i -> px[(i / w - dy).coerceIn(0, h - 1) * w + (i % w - dx).coerceIn(0, w - 1)] }
    }

    /**
     * The [shift] that lines [px] up best with [ref] (within ±[range] pixels): highest correlation over the middle
     * (the edges, which [shift] fills, are left out). Correlation, not difference, because filter shots differ in
     * brightness. Ties go to the smaller move.
     */
    fun bestShift(px: ByteArray, ref: ByteArray, w: Int, h: Int, range: Int = 8): Pair<Int, Int> {
        var best = 0 to 0; var bestScore = Double.NEGATIVE_INFINITY
        val x0 = range; val x1 = w - range; val y0 = range; val y1 = h - range
        if (x1 <= x0 || y1 <= y0) return best
        val n = ((x1 - x0) * (y1 - y0)).toDouble()
        val cands = (-range..range).flatMap { dy -> (-range..range).map { dx -> dx to dy } }.sortedBy { abs(it.first) + abs(it.second) }
        for ((dx, dy) in cands) {
            var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0
            for (y in y0 until y1) {
                val ra = (y - dy) * w - dx; val rb = y * w
                for (x in x0 until x1) {
                    val a = px[ra + x].toDouble(); val b = ref[rb + x].toDouble()
                    sa += a; sb += b; saa += a * a; sbb += b * b; sab += a * b
                }
            }
            val cov = sab - sa * sb / n; val va = saa - sa * sa / n; val vb = sbb - sb * sb / n
            val score = if (va <= 0 || vb <= 0) -1.0 else cov / Math.sqrt(va * vb)
            if (score > bestScore + 1e-9) { bestScore = score; best = dx to dy }
        }
        return best
    }

    class Layers(val width: Int, val height: Int, val layers: List<ByteArray?>, val gains: FloatArray = FloatArray(4) { 1f }) {
        init { require(layers.size == 4 && gains.size == 4) }
        val complete get() = layers[0] != null && layers[1] != null && layers[2] != null
        fun argb(): IntArray = combine(layers[0]!!, layers[1]!!, layers[2]!!, layers[3], gains)
        /** The picture's brightness in the camera's four shades: for prints and for putting it on the camera. */
        fun grey(): ByteArray = argb().let { px -> ByteArray(px.size) { i ->
            val c = px[i]; val y = (299 * (c shr 16 and 255) + 587 * (c shr 8 and 255) + 114 * (c and 255)) / 1000
            (3 - (y * 4 / 256).coerceIn(0, 3)).toByte()
        } }
    }

    /**
     * The same change done to every photo in colour: [each] gets one channel of all of them at a time and gives that
     * channel of the result (null = can't). A grey photo counts as all three channels alike, so grey and colour mix.
     * Null when none of them is a colour picture. Photos set to different strengths get theirs worked in first.
     */
    fun perChannel(photos: List<CameraSave.Photo>, each: (List<ByteArray>) -> Triple<ByteArray, Int, Int>?): Layers? {
        val cs = photos.map { p -> p.color?.takeIf { it.complete } }
        val first = cs.firstNotNullOfOrNull { it } ?: return null
        val alike = cs.all { it != null && it.gains.contentEquals(first.gains) }
        fun layer(i: Int, ch: Int): ByteArray {
            val c = cs[i] ?: return photos[i].pixels
            val px = c.layers[ch] ?: return photos[i].pixels
            if (alike || c.gains[ch] == 1f) return px
            val w = photos[i].width
            return ByteArray(px.size) { k -> Merge.dither((3f - (3 - px[k]) * c.gains[ch]).coerceIn(0f, 3f), k % w, k / w) }
        }
        val bright = cs.any { it?.layers?.get(3) != null }
        val out = (0..3).map { ch -> if (ch == 3 && !bright) null else each(photos.indices.map { layer(it, ch) }) ?: return null }
        val (_, w, h) = out[0]!!
        return Layers(w, h, out.map { it?.first }, if (alike) first.gains else FloatArray(4) { 1f })
    }

    /** A photo pixel (0 lightest .. 3 darkest) as light, 0..255. */
    private fun light(v: Byte) = (3 - (v.toInt() and 3)) * 85

    /**
     * ARGB pixels from same-size photos: [r], [g], [b] give the channels; [l], if there, replaces the brightness
     * (BT.601 luma) while keeping each pixel's colour.
     */
    fun combine(r: ByteArray, g: ByteArray, b: ByteArray, l: ByteArray? = null, gains: FloatArray = FloatArray(4) { 1f }): IntArray {
        require(r.size == g.size && g.size == b.size && (l == null || l.size == r.size)) { "The photos must be the same size." }
        return IntArray(r.size) { i ->
            var rr = light(r[i]) * gains[0]; var gg = light(g[i]) * gains[1]; var bb = light(b[i]) * gains[2]
            if (l != null) {
                val y = 0.299f * rr + 0.587f * gg + 0.114f * bb
                val target = light(l[i]) * gains[3]
                // Shift every channel by the same amount: keeps the colour difference, takes the new brightness.
                val d = target - y
                rr += d; gg += d; bb += d
            }
            fun c(v: Float) = v.toInt().coerceIn(0, 255)
            (0xFF shl 24) or (c(rr) shl 16) or (c(gg) shl 8) or c(bb)
        }
    }
}
