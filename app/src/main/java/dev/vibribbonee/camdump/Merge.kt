package dev.vibribbonee.camdump

/**
 * Ways to make one picture out of several, the things Game Boy Camera photographers do by hand: a double exposure
 * (the camera's own "fusion" trick), HDR from shots at different exposures (like Photo!'s bracketing bursts), a
 * panorama, and an animation (a GIF). Pictures are 2-bit shades, 0 = lightest .. 3 = darkest, row by row.
 */
object Merge {
    enum class Mode(val label: String) { DOUBLE("Double exposure"), HDR("HDR"), PANORAMA("Panorama"), MONTAGE("Montage"), ANIMATION("Animation") }

    /**
     * The original camera's montages: parts of different photos put together. Each part is a box in fractions of
     * the picture (left, top, right, bottom). Face = the camera's face montage: eyes, nose and mouth from different faces.
     */
    enum class Layout(val label: String, val parts: List<Pair<String, FloatArray>>) {
        HALVES("Top / bottom", listOf("Top" to floatArrayOf(0f, 0f, 1f, 0.5f), "Bottom" to floatArrayOf(0f, 0.5f, 1f, 1f))),
        SIDES("Left / right", listOf("Left" to floatArrayOf(0f, 0f, 0.5f, 1f), "Right" to floatArrayOf(0.5f, 0f, 1f, 1f))),
        QUARTERS("Quarters", listOf("Top left" to floatArrayOf(0f, 0f, 0.5f, 0.5f), "Top right" to floatArrayOf(0.5f, 0f, 1f, 0.5f),
            "Bottom left" to floatArrayOf(0f, 0.5f, 0.5f, 1f), "Bottom right" to floatArrayOf(0.5f, 0.5f, 1f, 1f))),
        FACE("Face", listOf("Eyes" to floatArrayOf(0f, 0f, 1f, 0.5f), "Nose" to floatArrayOf(0f, 0.5f, 1f, 0.66f), "Mouth" to floatArrayOf(0f, 0.66f, 1f, 1f))),
    }

    /** A montage part in pixels: left, top, right, bottom (right and bottom not included). */
    fun box(part: FloatArray, w: Int, h: Int) = intArrayOf(Math.round(part[0] * w), Math.round(part[1] * h), Math.round(part[2] * w), Math.round(part[3] * h))

    /** Each part of [layout] from the photo [from] names for it (wrapping round when there are fewer photos). */
    fun montage(pics: List<ByteArray>, w: Int, h: Int, layout: Layout, from: List<Int>): ByteArray {
        require(pics.isNotEmpty() && pics.all { it.size == w * h })
        val out = ByteArray(w * h)
        layout.parts.forEachIndexed { k, (_, part) ->
            val src = pics[Math.floorMod(from.getOrElse(k) { k }, pics.size)]
            val (x0, y0, x1, y1) = box(part, w, h).toList()
            for (y in y0 until y1) System.arraycopy(src, y * w + x0, out, y * w + x0, x1 - x0)
        }
        return out
    }

    /** One part cut out of a picture (for the montage's fly-in: each piece flies to its own place). */
    fun cut(px: ByteArray, w: Int, b: IntArray): ByteArray { val bw = b[2] - b[0]
        return ByteArray(bw * (b[3] - b[1])) { i -> px[(b[1] + i / bw) * w + b[0] + i % bw] } }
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

    /**
     * How a panorama's photo joins the one before it: how far it lies over it ([overlap], pixels along the panorama)
     * and how far it's moved across ([slip]: down when side by side, right when stacked).
     */
    data class Join(val overlap: Int = 0, val slip: Int = 0)

    /** Where each photo of a panorama goes, in the result's pixels (a slipped one can stick out: that part is cut off), and the result's size. */
    class Places(val at: List<Pair<Int, Int>>, val width: Int, val height: Int)

    fun places(sizes: List<Pair<Int, Int>>, vertical: Boolean, joins: List<Join> = emptyList()): Places {
        // Along = the way the panorama runs, across = the other way.
        fun along(i: Int) = if (vertical) sizes[i].second else sizes[i].first
        fun across(i: Int) = if (vertical) sizes[i].first else sizes[i].second
        val start = IntArray(sizes.size); val side = IntArray(sizes.size)
        for (i in 1 until sizes.size) {
            val j = joins.getOrNull(i - 1) ?: Join()
            start[i] = start[i - 1] + along(i - 1) - j.overlap.coerceIn(0, maxOverlap(minOf(along(i - 1), along(i))))
            side[i] = side[i - 1] + j.slip
        }
        val length = sizes.indices.maxOf { start[it] + along(it) }
        // Moved photos: only what they all cover stays, so no empty edge. Photos of different sizes keep the largest.
        val even = sizes.indices.all { across(it) == across(0) }
        val top = if (even) side.max() else side.min()
        val bottom = sizes.indices.map { side[it] + across(it) }.let { if (even) it.min() else it.max() }
        val thick = (bottom - top).coerceAtLeast(1)
        return Places(sizes.indices.map { if (vertical) side[it] - top to start[it] else start[it] to side[it] - top },
            if (vertical) thick else length, if (vertical) length else thick)
    }
    /** At most this much of a side that's [n] long can lie over the photo before. */
    fun maxOverlap(n: Int) = n * 3 / 4
    /** How far a photo can slip sideways along its join, by hand. */
    const val MAX_SLIP = 24
    /** The most photo [i] + 1 can lie over photo [i]. */
    fun mostOver(sizes: List<Pair<Int, Int>>, vertical: Boolean, i: Int): Int {
        val a = sizes.getOrNull(i) ?: return 0; val b = sizes.getOrNull(i + 1) ?: return 0
        return maxOverlap(if (vertical) minOf(a.second, b.second) else minOf(a.first, b.first))
    }
    /** A finger on the panorama, [along] result pixels in: the join nearest to it, and whether it's on the photo after that join (else the one before). */
    fun grab(sizes: List<Pair<Int, Int>>, vertical: Boolean, joins: List<Join>, along: Float): Pair<Int, Boolean> {
        val at = places(sizes, vertical, joins).at
        // The middle of where the two overlap.
        val seams = (1 until sizes.size).map { i ->
            val start = if (vertical) at[i].second else at[i].first
            val before = if (vertical) at[i - 1].second + sizes[i - 1].second else at[i - 1].first + sizes[i - 1].first
            (start + before) / 2f }
        val i = seams.indices.minByOrNull { kotlin.math.abs(seams[it] - along) } ?: 0
        return i to (along >= (seams.getOrNull(i) ?: 0f))
    }
    /** [j] with the photo [after] its join (else the one before it) moved by ([along], [across]) pixels. */
    fun moved(j: Join, after: Boolean, along: Int, across: Int, most: Int): Join { val s = if (after) 1 else -1
        return Join((j.overlap - s * along).coerceIn(0, most), (j.slip + s * across).coerceIn(-MAX_SLIP, MAX_SLIP)) }

    /** Side by side ([vertical] = one under the other), joined as [joins] say; where two overlap one fades into the other. Returns the pixels and the new width and height. */
    fun panorama(pics: List<Triple<ByteArray, Int, Int>>, vertical: Boolean, joins: List<Join> = emptyList()): Triple<ByteArray, Int, Int> {
        require(pics.isNotEmpty())
        val sizes = pics.map { it.second to it.third }
        val pl = places(sizes, vertical, joins); val w = pl.width; val h = pl.height
        val out = ByteArray(w * h)
        pics.forEachIndexed { i, (px, pw, ph) ->
            val (ox, oy) = pl.at[i]
            val over = if (i == 0) 0 else sizes[i - 1].let { (bw, bh) -> if (vertical) pl.at[i - 1].second + bh - oy else pl.at[i - 1].first + bw - ox }
            for (y in 0 until ph) for (x in 0 until pw) {
                val tx = ox + x; val ty = oy + y
                if (tx !in 0 until w || ty !in 0 until h) continue
                // The same dots of every channel come from the same photo, so colours stay true.
                val deep = if (vertical) y else x
                if (deep < over && (deep + 0.5f) / over < BAYER[(ty and 3) * 4 + (tx and 3)]) continue
                out[ty * w + tx] = px[y * pw + x]
            }
        }
        return Triple(out, w, h)
    }

    /**
     * How photo [b] best joins [a]: the overlap and slip where the pixels the two share look most alike (highest
     * correlation, so a change in exposure doesn't matter). No overlap when nothing really matches.
     */
    fun bestJoin(a: Triple<ByteArray, Int, Int>, b: Triple<ByteArray, Int, Int>, vertical: Boolean, slip: Int = 10): Join {
        val (ap, aw, ah) = a; val (bp, bw, bh) = b
        val n = if (vertical) minOf(ah, bh) else minOf(aw, bw); val across = if (vertical) minOf(aw, bw) else minOf(ah, bh)
        fun score(over: Int, s: Int, step: Int): Double {
            var c = 0; var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0
            for (d in 0 until over step step) for (k in maxOf(0, s) until minOf(across, across + s) step step) {
                val va = (if (vertical) ap[(ah - over + d) * aw + k] else ap[k * aw + aw - over + d]).toDouble()
                val vb = (if (vertical) bp[d * bw + k - s] else bp[(k - s) * bw + d]).toDouble()
                c++; sa += va; sb += vb; saa += va * va; sbb += vb * vb; sab += va * vb
            }
            val va = saa - sa * sa / c; val vb = sbb - sb * sb / c
            // Flat areas (a wall, the sky) match anything: they don't count.
            return if (c == 0 || va < c * 0.05 || vb < c * 0.05) 0.0 else (sab - sa * sb / c) / Math.sqrt(va * vb)
        }
        var best = Join(); var top = 0.0
        for (over in 12..maxOverlap(n)) for (s in -slip..slip) { val v = score(over, s, 2); if (v > top) { top = v; best = Join(over, s) } }
        // Every pixel this time: a match by chance on some of them falls through.
        return if (score(best.overlap, best.slip, 1) >= 0.6) best else Join()
    }

    /** What a kept merge was made with, for Edit: its mode, and stacked or not. */
    fun modeOf(label: String, frameMs: Int, w: Int, h: Int, first: Pair<Int, Int>): Pair<Mode, Boolean> = when {
        frameMs > 0 -> Mode.ANIMATION to false
        w > first.first -> Mode.PANORAMA to false
        h > first.second -> Mode.PANORAMA to true
        else -> (when (label) { Mode.HDR.label -> Mode.HDR; Mode.MONTAGE.label -> Mode.MONTAGE; else -> Mode.DOUBLE }) to false
    }

    /**
     * The GIF's colours (at most 256) and which one each picture colour becomes. Photos have 4 (or up to 64 in
     * colour), so they come out exact; with more (a screen look, strengths) close colours go together (by their top
     * five bits a channel) and the most used ones stay. Never keeps more than that: a screen look on colour photos has
     * millions of different ones.
     */
    private class GifColors(frames: Int, frame: (Int) -> IntArray) {
        private val exact = HashMap<Int, Int>()
        private val near = IntArray(1 shl 15)
        val table: IntArray
        private val few: Boolean
        private fun bin(c: Int) = ((c shr 19) and 31 shl 10) or ((c shr 11) and 31 shl 5) or ((c shr 3) and 31)
        init {
            // Per bin: how often, and the sums for its average colour.
            val n = LongArray(1 shl 15); val r = LongArray(1 shl 15); val g = LongArray(1 shl 15); val b = LongArray(1 shl 15)
            for (k in 0 until frames) { var last = -1; for (p in frame(k)) {
                val c = p and 0xFFFFFF; val i = bin(c); n[i]++; r[i] += (c shr 16).toLong(); g[i] += (c shr 8 and 255).toLong(); b[i] += (c and 255).toLong()
                if (c != last && exact.size <= 256) { exact.putIfAbsent(c, exact.size); last = c }
            } }
            few = exact.size <= 256
            if (few) table = IntArray(exact.size).also { t -> exact.forEach { (c, i) -> t[i] = c } }
            else {
                val used = n.indices.filter { n[it] > 0 }
                fun mean(i: Int) = ((r[i] / n[i]).toInt() shl 16) or ((g[i] / n[i]).toInt() shl 8) or (b[i] / n[i]).toInt()
                // Median cut: the bins split into 256 boxes, each time the box with the widest spread of one channel
                // (times how much of the picture it is) at its middle by count. Keeps a small bright patch (a purple
                // sticker in a grey room) its own colour, where taking the 256 most used bins dropped it.
                fun ch(i: Int, k: Int) = (mean(i) shr (16 - 8 * k)) and 255
                val boxes = mutableListOf(used.toIntArray())
                while (boxes.size < 256) {
                    var pick = -1; var top = 0.0; var along = 0
                    boxes.forEachIndexed { bi, box -> if (box.size > 1) for (k in 0..2) {
                        var lo = 255; var hi = 0; for (i in box) { val v = ch(i, k); if (v < lo) lo = v; if (v > hi) hi = v }
                        val score = (hi - lo) * Math.sqrt(box.sumOf { n[it] }.toDouble())
                        if (score > top) { top = score; pick = bi; along = k }
                    } }
                    if (pick < 0) break
                    val sorted = boxes[pick].sortedBy { ch(it, along) }
                    val half = sorted.sumOf { n[it] } / 2; var acc = 0L; var cut = 1
                    for ((j, i) in sorted.withIndex()) { acc += n[i]; if (acc >= half) { cut = (j + 1).coerceIn(1, sorted.size - 1); break } }
                    boxes[pick] = sorted.subList(0, cut).toIntArray(); boxes += sorted.subList(cut, sorted.size).toIntArray()
                }
                table = boxes.map { box -> val t = box.sumOf { n[it] }.toDouble()
                    (((box.sumOf { r[it] } / t).toInt() shl 16) or ((box.sumOf { g[it] } / t).toInt() shl 8) or (box.sumOf { b[it] } / t).toInt()) }.toIntArray()
                for (i in used) { val c = mean(i); near[i] = table.indices.minBy { j ->
                    val a = table[j]; val dr = (a shr 16 and 255) - (c shr 16 and 255); val dg = (a shr 8 and 255) - (c shr 8 and 255); val db = (a and 255) - (c and 255)
                    dr * dr + dg * dg + db * db
                } }
            }
        }
        fun of(p: Int): Int = (p and 0xFFFFFF).let { if (few) exact[it]!! else near[bin(it)] }
    }

    /** An animated GIF (89a, loops forever) of [frames] (ARGB, all [w] × [h]), [delayMs] per frame. */
    fun gif(frames: List<IntArray>, w: Int, h: Int, delayMs: Int): ByteArray = gif(frames.size, w, h, delayMs) { frames[it] }

    /** The same with each [frame] made when it's needed (twice), so only one is in memory at a time. */
    fun gif(count: Int, w: Int, h: Int, delayMs: Int, frame: (Int) -> IntArray): ByteArray {
        val colors = GifColors(count, frame); val table = colors.table
        var bits = 1; while ((1 shl bits) < table.size.coerceAtLeast(2)) bits++
        val out = java.io.ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v and 255); out.write((v shr 8) and 255) }
        out.write("GIF89a".toByteArray()); u16(w); u16(h)
        out.write(0x80 or ((bits - 1) shl 4) or (bits - 1)); out.write(0); out.write(0)
        for (j in 0 until (1 shl bits)) { val c = table.getOrElse(j) { 0 }; out.write((c shr 16) and 255); out.write((c shr 8) and 255); out.write(c and 255) }
        // Loop forever.
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 11)); out.write("NETSCAPE2.0".toByteArray()); out.write(byteArrayOf(3, 1, 0, 0, 0))
        val delay = (delayMs / 10).coerceAtLeast(2)
        val px = IntArray(w * h)
        for (k in 0 until count) {
            frame(k).let { from -> for (i in px.indices) px[i] = colors.of(from[i]) }
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0)); u16(delay); out.write(0); out.write(0)
            out.write(0x2C); u16(0); u16(0); u16(w); u16(h); out.write(0)
            val min = bits.coerceAtLeast(2)
            out.write(min)
            val data = lzw(px, min)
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
        // The strings seen so far, (code, next pixel) → code: a flat hash table, at most half full.
        val keys = IntArray(8192) { -1 }; val codes = IntArray(8192)
        var next = end + 1
        // The width grows once the next free code no longer fits, checked after writing (as the decoder lags by one).
        fun emitCode(code: Int) { emit(code); if (next >= (1 shl width) && width < 12) width++ }
        emit(clear)
        if (px.isEmpty()) { emit(end); if (accBits > 0) out.write(acc and 255); return out.toByteArray() }
        var cur = px[0]
        for (i in 1 until px.size) {
            val k = px[i]
            val key = (cur shl 8) or k
            var at = (key * -0x61c88647) ushr 19
            while (keys[at] != -1 && keys[at] != key) at = (at + 1) and 8191
            if (keys[at] == key) { cur = codes[at]; continue }
            emitCode(cur)
            if (next < 4096) { keys[at] = key; codes[at] = next++ }
            else { emit(clear); keys.fill(-1); next = end + 1; width = minBits + 1 }
            cur = k
        }
        emitCode(cur); emit(end)
        if (accBits > 0) out.write(acc and 255)
        return out.toByteArray()
    }
}
