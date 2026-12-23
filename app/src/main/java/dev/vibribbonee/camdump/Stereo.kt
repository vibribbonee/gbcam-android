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
     * An `.MPO` of two JPEGs, as a 3DS writes one: the first picture carries an APP2 "MPF" block (big-endian) whose
     * MP Entry list gives each picture's size and place (the second's from the MPF header), type "disparity".
     */
    fun mpo(left: ByteArray, right: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v ushr 8 and 255); out.write(v and 255) }
        fun u32(v: Int) { u16(v ushr 16); u16(v and 0xFFFF) }
        val app2 = 2 + 4 + 82
        val firstSize = 2 + 2 + app2 + (left.size - 2)
        u16(0xFFD8); u16(0xFFE2); u16(app2); out.write("MPF".toByteArray()); out.write(0)
        val base = out.size()
        out.write("MM".toByteArray()); u16(0x2A); u32(8)
        u16(3)
        u16(0xB000); u16(7); u32(4); out.write("0100".toByteArray())
        u16(0xB001); u16(4); u32(1); u32(2)
        u16(0xB002); u16(7); u32(32); u32(8 + 2 + 3 * 12 + 4)
        u32(0)
        u32(0x20020002); u32(firstSize); u32(0); u16(0); u16(0)
        u32(0x00020002); u32(right.size); u32(firstSize - base); u16(0); u16(0)
        out.write(left, 2, left.size - 2)
        out.write(right)
        return out.toByteArray()
    }

    /**
     * How far (degrees, clockwise on screen) the right eye's picture is tilted against the left: the up-down offset of
     * what both see measured left (a fifth in) and right (four fifths in); 0 when that can't be told.
     */
    fun tilt(l: IntArray, r: IntArray, w: Int, h: Int): Float {
        val (_, a) = align(l, r, w, h, 0.2f, 0.5f); val (_, b) = align(l, r, w, h, 0.8f, 0.5f)
        return Math.toDegrees(kotlin.math.atan2((b - a).toDouble(), 0.6 * w)).toFloat()
    }

    /**
     * How far up or down the right eye sits against the left across the picture (in pixels, right(x + dx, y + dy) ≈
     * left(x, y)): dy = a + b·u + c·v + d·u·v, u and v going -1..1 across and down. a = a plain slip, b = a roll,
     * c = one eye nearer or tipped forward, d = the keystone a turn leaves. Measured at 15 points; ones that don't
     * fit (a blank wall, something that moved) are dropped. Null when too few points agree.
     */
    fun verticalFit(l: IntArray, r: IntArray, w: Int, h: Int): DoubleArray? {
        val pts = ArrayList<DoubleArray>()
        for (py in listOf(0.2f, 0.5f, 0.8f)) for (px in listOf(0.15f, 0.325f, 0.5f, 0.675f, 0.85f)) {
            val (_, dy) = align(l, r, w, h, px, py); pts += doubleArrayOf(px * 2.0 - 1, py * 2.0 - 1, dy.toDouble())
        }
        fun fit(ps: List<DoubleArray>): DoubleArray? {
            // Least squares on the four terms (normal equations, Gaussian elimination).
            val m = Array(4) { DoubleArray(5) }
            for (p in ps) { val f = doubleArrayOf(1.0, p[0], p[1], p[0] * p[1])
                for (i in 0..3) { for (j in 0..3) m[i][j] += f[i] * f[j]; m[i][4] += f[i] * p[2] } }
            for (c in 0..3) {
                val piv = (c..3).maxBy { kotlin.math.abs(m[it][c]) }; if (kotlin.math.abs(m[piv][c]) < 1e-9) return null
                val t = m[c]; m[c] = m[piv]; m[piv] = t
                for (r2 in 0..3) if (r2 != c) { val k = m[r2][c] / m[c][c]; for (j in c..4) m[r2][j] -= k * m[c][j] }
            }
            return DoubleArray(4) { m[it][4] / m[it][it] }
        }
        fun at(k: DoubleArray, p: DoubleArray) = k[0] + k[1] * p[0] + k[2] * p[1] + k[3] * p[0] * p[1]
        var k = fit(pts) ?: return null
        val res = pts.map { kotlin.math.abs(at(k, it) - it[2]) }
        val keep = pts.filterIndexed { i, _ -> res[i] <= maxOf(1.5, 2.5 * res.sorted()[res.size / 2]) }
        if (keep.size < 8) return null
        k = fit(keep) ?: return null
        return k
    }

    /** The up-down slip [k] ([verticalFit]) at pixel (x, y) of a [w] × [h] picture. */
    fun slip(k: DoubleArray, x: Int, y: Int, w: Int, h: Int): Double {
        val u = x * 2.0 / w - 1; val v = y * 2.0 / h - 1
        return k[0] + k[1] * u + k[2] * v + k[3] * u * v
    }

    /**
     * [r] (ARGB, the right eye) with every point moved up or down by its [slip], so each lines up with the left eye's
     * and only the sideways shift (the depth) is left. Rows from outside are left black: cut [slipMax] off both eyes.
     */
    fun rectify(r: IntArray, w: Int, h: Int, k: DoubleArray): IntArray = IntArray(w * h) { i ->
        val x = i % w; val y = i / w; val sy = y + slip(k, x, y, w, h)
        val y0 = kotlin.math.floor(sy).toInt(); val f = sy - y0
        if (y0 < 0 || y0 + 1 >= h) 0xFF000000.toInt() else {
            val a = r[y0 * w + x]; val b = r[(y0 + 1) * w + x]
            fun ch(s: Int) = ((((a shr s) and 255) * (1 - f) + ((b shr s) and 255) * f) + 0.5).toInt()
            (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }

    /** The most a [slip] moves anything, over the picture's edge (where it is largest). */
    fun slipMax(k: DoubleArray, w: Int, h: Int): Double =
        listOf(0 to 0, w - 1 to 0, 0 to h - 1, w - 1 to h - 1, w / 2 to 0, w / 2 to h - 1).maxOf { (x, y) -> kotlin.math.abs(slip(k, x, y, w, h)) }

    /** How far the picture should shift for a good 3D photo: a 25th of its width. */
    const val SLIDE = 1f / 25f

    /**
     * How far everything in [b] has moved against [a] (brightness, [w] × [h]): (dx, dy, quality), to a fraction of a pixel,
     * so b(x + dx, y + dy) ≈ a(x, y). Looked for within [radius] pixels of the guess ([gx], [gy]: where it was last time,
     * plus what the gyro says the phone turned since), over the middle 60 % (brightness changes from the camera's
     * exposure taken out). Quality: how much better the best place matched than the average one (0 = not at all, a
     * blank wall; above ~0.3 it's sure). A best on the edge of the search is followed a few times.
     */
    fun shift(a: IntArray, b: IntArray, w: Int, h: Int, gx: Float = 0f, gy: Float = 0f, radius: Int = 4, depth: Int = 0): FloatArray {
        val x0 = w / 5; val x1 = w - w / 5; val y0 = h / 5; val y1 = h - h / 5
        var ma = 0L; var mb = 0L; var n = 0
        var y = y0; while (y < y1) { var x = x0; while (x < x1) { ma += a[y * w + x]; mb += b[y * w + x]; n++; x += 2 }; y += 2 }
        val off = ((mb - ma) / maxOf(1, n)).toInt()
        val cx = kotlin.math.round(gx).toInt(); val cy = kotlin.math.round(gy).toInt(); val side = 2 * radius + 1
        val costs = DoubleArray(side * side)
        fun cost(dx: Int, dy: Int): Double {
            var s = 0L; var k = 0
            var yy = y0; while (yy < y1) { val by = yy + dy
                if (by in 0 until h) { var xx = x0; while (xx < x1) { val bx = xx + dx
                    if (bx in 0 until w) { val d = a[yy * w + xx] + off - b[by * w + bx]; s += d * d; k++ }; xx += 2 } }
                yy += 2 }
            return if (k < 32) Double.MAX_VALUE else s.toDouble() / k
        }
        var bi = 0; var sum = 0.0; var cnt = 0
        for (i in costs.indices) { costs[i] = cost(cx + i % side - radius, cy + i / side - radius)
            if (costs[i] < costs[bi]) bi = i; if (costs[i] < Double.MAX_VALUE) { sum += costs[i]; cnt++ } }
        val bx = bi % side; val by = bi / side
        // Best on the edge of where it looked: it may be further, so look again round there.
        if ((bx == 0 || by == 0 || bx == side - 1 || by == side - 1) && depth < 3)
            return shift(a, b, w, h, (cx + bx - radius).toFloat(), (cy + by - radius).toFloat(), radius, depth + 1)
        // Squared differences round the best make a bowl: one fitted through the 3 × 3 round it (x and y together, as a
        // slanted pattern ties them) has its lowest point between pixels.
        val c = costs[bi]; var fx = 0.0; var fy = 0.0
        if (bx in 1 until side - 1 && by in 1 until side - 1) {
            var sv = 0.0; var sx = 0.0; var sy = 0.0; var sxx = 0.0; var syy = 0.0; var sxy = 0.0; var ok = true
            for (yy in -1..1) for (xx in -1..1) { val v = costs[bi + yy * side + xx]; if (v == Double.MAX_VALUE) ok = false
                sv += v; sx += xx * v; sy += yy * v; sxx += xx * xx * v; syy += yy * yy * v; sxy += xx * yy * v }
            if (ok) {
                val u = (sxx + syy - 4 * sv / 3) / 2; val d = (u + (sxx - syy) / 2) / 2; val f = (u - (sxx - syy) / 2) / 2
                val gx1 = sx / 6; val gy1 = sy / 6; val e = sxy / 4; val det = 4 * d * f - e * e
                if (d > 0 && det > 1e-9) { fx = ((-2 * f * gx1 + e * gy1) / det).coerceIn(-0.75, 0.75); fy = ((-2 * d * gy1 + e * gx1) / det).coerceIn(-0.75, 0.75) }
            }
        }
        val mean = if (cnt > 0) sum / cnt else c
        val q = if (mean <= 0.0 || c == Double.MAX_VALUE) 0.0 else (1 - c / mean)
        return floatArrayOf((cx + bx - radius + fx).toFloat(), (cy + by - radius + fy).toFloat(), q.toFloat())
    }

    /** How sharp a picture is (brightness, [w] × [h]): the average step between neighbours; shaken or blurred ones score lower. */
    fun sharpness(a: IntArray, w: Int, h: Int): Float {
        var s = 0L; var n = 0
        for (y in 1 until h - 1 step 2) for (x in 1 until w - 1 step 2) { val i = y * w + x
            s += kotlin.math.abs(4 * a[i] - a[i - 1] - a[i + 1] - a[i - w] - a[i + w]); n++ }
        return if (n == 0) 0f else s.toFloat() / n
    }

    /**
     * Which two frames of a burst become the eyes. [par] / [parY]: how far each frame's picture had moved from the first
     * from sliding alone (the turning taken out; pixels, sideways and up-down), [sharp] how sharp it is ([sharpness]),
     * [turned] the degrees the phone turned between two frames. The pair whose sideways move is closest to [target]
     * with the least up-down move, the least turning and the sharpest frames: (left eye, right eye). Null when no two
     * moved even 60 % of the way.
     */
    fun choosePair(par: List<Float>, parY: List<Float>, sharp: List<Float>, target: Float, turned: (Int, Int) -> Float = { _, _ -> 0f }): IntArray? {
        val top = sharp.maxOrNull()?.takeIf { it > 0f } ?: 1f
        var best: IntArray? = null; var cost = Float.MAX_VALUE
        for (i in par.indices) for (j in i + 1 until par.size) {
            val d = par[j] - par[i]; if (kotlin.math.abs(d) < target * 0.6f) continue
            val c = kotlin.math.abs(kotlin.math.abs(d) - target) / target + 2f * kotlin.math.abs(parY[j] - parY[i]) / target +
                0.05f * turned(i, j) + 0.6f * ((1 - sharp[i] / top) + (1 - sharp[j] / top))
            // Sliding right moves the scene left: the frame whose picture moved further left was taken further right.
            if (c < cost) { cost = c; best = if (d <= 0) intArrayOf(i, j) else intArrayOf(j, i) }
        }
        return best
    }

    /**
     * How to line the eyes up ([align]): on the point set in GBCam ([px], [py]), else at the depth the 3DS gave the
     * photo ([own], [CtrPhoto.depth]), else on the middle. A point is looked for round that depth: close-ups are
     * further apart than [align] looks from 0.
     */
    fun lineUp(l: IntArray, r: IntArray, w: Int, h: Int, px: Float?, py: Float?, own: Float?): Pair<Int, Int> =
        (own?.let { CtrPhoto.toShift(it, h).coerceIn(-w / 4, w / 4) } ?: 0).let { near ->
            align(l, r, w, h, px, py, near).let { if (px == null && own != null) near to it.second else it } }

    /**
     * Where the right eye's picture has what the left one has at ([px], [py]) (0..1 across, the middle if null):
     * (dx, dy) so right(x + dx, y + dy) ≈ left(x, y). [l] and [r] are brightness (0..255), [w] × [h]. Looked for coarse
     * at a quarter of the size, then to the pixel. [near]: about how far apart they are, when that's known.
     */
    fun align(l: IntArray, r: IntArray, w: Int, h: Int, px: Float? = null, py: Float? = null, near: Int = 0): Pair<Int, Int> {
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
        for (dy in -3..3) for (dx in near / q - sw / 8..near / q + sw / 8) {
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
    /**
     * Colour glasses: the left eye in the left lens's colours, the right eye in the other's. The left eye's colours
     * are half its brightness, so faces don't glow red through the left lens.
     */
    enum class Glasses(val label: String, val left: Int, val right: Int, val file: String) {
        RED_CYAN("Red / cyan", 0xFF0000, 0x00FFFF, "red-cyan"),
        RED_BLUE("Red / blue", 0xFF0000, 0x0000FF, "red-blue"),
        RED_GREEN("Red / green", 0xFF0000, 0x00FF00, "red-green"),
        GREEN_MAGENTA("Green / magenta", 0x00FF00, 0xFF00FF, "green-magenta"),
        AMBER_BLUE("Amber / blue", 0xFFFF00, 0x0000FF, "amber-blue"),
    }
    fun anaglyph(l: IntArray, r: IntArray, g: Glasses = Glasses.RED_CYAN): IntArray = IntArray(l.size) { i ->
        val a = l[i]; val b = r[i]
        val ly = ((a shr 16 and 255) * 299 + (a shr 8 and 255) * 587 + (a and 255) * 114) / 1000
        val half = ((((a shr 16 and 255) + ly) / 2) shl 16) or ((((a shr 8 and 255) + ly) / 2) shl 8) or (((a and 255) + ly) / 2)
        (0xFF shl 24) or (half and g.left) or (b and g.right)
    }

    /**
     * What a picture of both eyes is made into: side by side at full size (VR players), squeezed side by side or
     * top and bottom in one picture's size (3D TVs), the two in coloured glasses' colours, the left eye alone (2D), or
     * side by side swapped for looking at cross-eyed (the right eye's picture on the left, so crossed eyes each find theirs).
     */
    enum class Layout(val label: String) { VR("For VR"), TV_SIDE("TV side by side"), TV_TOP("TV top and bottom"), GLASSES("3D glasses"), FLAT("2D"), CROSS("Cross-eyed") }
    /**
     * Layouts lined up on the still point (the crops), so it sits at the screen's depth: glasses, cross-eyed (level with
     * the dots: easier to see) and 3D TVs. VR keeps the whole eyes (the headset's viewer sets the depth); 2D is one eye.
     */
    fun lined(l: Layout) = l == Layout.GLASSES || l == Layout.CROSS || l == Layout.TV_SIDE || l == Layout.TV_TOP
    fun size(l: Layout, w: Int, h: Int, dots: Boolean = false) = when {
        l == Layout.CROSS && dots -> (w * 2) to (h + dotStrip(h))
        l == Layout.VR || l == Layout.CROSS -> (w * 2) to h
        else -> w to h
    }
    /** The black strip above a cross-eyed picture that holds its dots (owner: not on the photo); whole 16s, as videos are cut to them. */
    fun dotStrip(h: Int) = (h / 10 + 15) / 16 * 16
    /** The file name each makes (3D TVs and players go by ".3D.HSBS" / ".3D.HTAB"; VR ones by "_SBS_LR"). */
    fun fileName(l: Layout, stem: String, g: Glasses, ext: String) = when (l) {
        Layout.VR -> "${stem}_SBS_LR.$ext"; Layout.TV_SIDE -> "$stem.3D.HSBS.$ext"; Layout.TV_TOP -> "$stem.3D.HTAB.$ext"
        Layout.GLASSES -> "$stem-${g.file}.$ext"; Layout.FLAT -> "$stem-2D.$ext"; Layout.CROSS -> "${stem}_cross.$ext"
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

    /**
     * A picture's fingerprint from its brightness on a 9 × 8 grid ([luma], rows of 9): 64 bits, each whether the next
     * square to the right is lighter. The same photo gives nearly the same bits after it's been re-encoded, resized or
     * rewritten by a 3DS, so copies are found whatever their files look like ([samePicture]).
     */
    fun fingerprint(luma: IntArray): Long {
        var h = 0L
        for (y in 0 until 8) for (x in 0 until 8) if (luma[y * 9 + x + 1] > luma[y * 9 + x]) h = h or (1L shl (y * 8 + x))
        return h
    }
    fun samePicture(a: Long, b: Long) = java.lang.Long.bitCount(a xor b) <= 8

    /** A 3D photo or video with its eyes the other way round (**Swap**), or null if it hasn't two. */
    fun swapped(data: ByteArray): ByteArray? = if (StereoVideo.isAvi(data)) StereoVideo.swapped(data) else split(data)?.let { (l, r) -> mpo(r, l) }

    /** The two eyes' JPEGs: an MPO's two pictures, or a 3DS video's first picture of each eye. */
    fun eyes(data: ByteArray): Pair<ByteArray, ByteArray>? = if (StereoVideo.isAvi(data)) StereoVideo.parse(data)?.let { a ->
        val l = a.left.firstOrNull() ?: return null; val r = a.right.firstOrNull() ?: return null
        data.copyOfRange(l.at, l.at + l.size) to data.copyOfRange(r.at, r.at + r.size) } else split(data)

}

/** A DS photo: a 3D one (.MPO), or [flat], a 2D one (a DSi's, or a 3DS's 2D shot). */
class StereoFile(val name: String, val uri: android.net.Uri, val date: Long, val flat: Boolean = false, val size: Long = 0) {
    /** A 3DS's 3D video ([StereoVideo]). */
    val video get() = name.endsWith(".avi", ignoreCase = true)
}
/** What GBCam takes as a 3D file: a 3D photo (.MPO) or a 3DS video (.AVI). */
internal fun stereoName(n: String) = n.endsWith(".mpo", true) || n.endsWith(".avi", true)

/** Own 3D photos in the bin: a line each, where it is (its uri), a tab, when it went in. */
internal object StereoBin {
    fun read(f: java.io.File): Map<String, Long> = runCatching { f.readLines().mapNotNull { l ->
        val k = l.lastIndexOf('\t'); if (k <= 0) null else l.substring(k + 1).toLongOrNull()?.let { l.substring(0, k) to it } }.toMap() }.getOrDefault(emptyMap())
    fun write(f: java.io.File, m: Map<String, Long>) = f.writeText(m.entries.joinToString("") { "${it.key}\t${it.value}\n" })
}

/**
 * The gyro side of the 3D camera. Quaternions are (w, x, y, z) as Android's rotation vector gives them (the phone's
 * own axes: x right, y up the screen, z out of it, into the world). Turns are worked out in the picture's axes (x
 * right, y down, z out of the back camera), which depend on how the phone is held ([turn]: how far the frame is
 * turned clockwise to stand up, as in PhoneFrames.Hold).
 */
object StereoTurn {
    private fun mul(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3], a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
        a[0] * b[2] - a[1] * b[3] + a[2] * b[0] + a[3] * b[1], a[0] * b[3] + a[1] * b[2] - a[2] * b[1] + a[3] * b[0])

    /** The picture's right, down and forward (out of the back camera), in the phone's axes. */
    private fun axes(turn: Int): Array<DoubleArray> {
        val (r, u) = when (turn) { 270 -> doubleArrayOf(0.0, -1.0, 0.0) to doubleArrayOf(1.0, 0.0, 0.0)
            90 -> doubleArrayOf(0.0, 1.0, 0.0) to doubleArrayOf(-1.0, 0.0, 0.0)
            else -> doubleArrayOf(1.0, 0.0, 0.0) to doubleArrayOf(0.0, 1.0, 0.0) }
        return arrayOf(r, DoubleArray(3) { -u[it] }, doubleArrayOf(0.0, 0.0, -1.0))
    }

    /**
     * The turn between frame [a] and frame [b] as a 3 × 3 matrix (row-major) in the picture's axes: it takes a direction
     * as camera b sees it to how camera a sees it.
     */
    fun between(a: FloatArray, b: FloatArray, turn: Int): DoubleArray {
        val q = mul(floatArrayOf(a[0], -a[1], -a[2], -a[3]), b)
        val w = q[0].toDouble(); val x = q[1].toDouble(); val y = q[2].toDouble(); val z = q[3].toDouble()
        val m = arrayOf(doubleArrayOf(1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)),
            doubleArrayOf(2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)),
            doubleArrayOf(2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)))
        val c = axes(turn)
        // C · M · Cᵀ
        return DoubleArray(9) { k -> val i = k / 3; val j = k % 3
            var s = 0.0; for (p in 0..2) for (r in 0..2) s += c[i][p] * m[p][r] * c[j][r]; s }
    }

    /** How far turning alone ([m], [between]) moved what's in the middle of the picture: (dx, dy) in pixels, for a focal length of [f] pixels. */
    fun shift(m: DoubleArray, f: Double): DoubleArray = doubleArrayOf(-f * m[2] / m[8], -f * m[5] / m[8])

    /** How many degrees [m] turns in all. */
    fun degrees(m: DoubleArray): Double = Math.toDegrees(kotlin.math.acos(((m[0] + m[4] + m[8] - 1) / 2).coerceIn(-1.0, 1.0)))

    /** How many degrees the phone rolled in [m] (+ = its right side up, as seen from the front; the picture turns the other way). */
    fun roll(m: DoubleArray): Double = -Math.toDegrees(kotlin.math.atan2(m[3], m[0]))

    /**
     * The picture-to-picture map (3 × 3, row-major, for android.graphics.Matrix) that redraws camera b's picture as if it
     * had faced like camera a ([m], [between]): K · M · K⁻¹ for a focal length of [f] pixels and a middle at ([cx], [cy]).
     */
    fun undo(m: DoubleArray, f: Double, cx: Double, cy: Double): DoubleArray {
        val k = doubleArrayOf(f, 0.0, cx, 0.0, f, cy, 0.0, 0.0, 1.0); val ki = doubleArrayOf(1 / f, 0.0, -cx / f, 0.0, 1 / f, -cy / f, 0.0, 0.0, 1.0)
        fun mm(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i -> (0..2).sumOf { a[i / 3 * 3 + it] * b[it * 3 + i % 3] } }
        return mm(mm(k, m), ki)
    }

    /** Where [h] ([undo]) puts pixel ([x], [y]). */
    fun map(h: DoubleArray, x: Double, y: Double): DoubleArray { val z = h[6] * x + h[7] * y + h[8]
        return doubleArrayOf((h[0] * x + h[1] * y + h[2]) / z, (h[3] * x + h[4] * y + h[5]) / z) }

    /** A phone camera's focal length in widths of the long side when the phone can't say (about 70° across). */
    const val FOCAL_LONG = 0.72f
}

/** Photos kept in a folder of the app's own. */
internal object StereoKeep {
    /** [data] in [dir] as [name]; there already = that one; another photo with the name = "name (2)". */
    fun keep(dir: java.io.File, name: String, data: ByteArray): java.io.File {
        dir.listFiles().orEmpty().firstOrNull { it.length() == data.size.toLong() && it.readBytes().contentEquals(data) }?.let { return it }
        val stem = name.substringBeforeLast('.'); val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var f = java.io.File(dir, name); var n = 2
        while (f.exists()) f = java.io.File(dir, "$stem (${n++})$ext")
        val part = java.io.File(dir, ".part"); part.writeBytes(data)
        if (!part.renameTo(f)) throw java.io.IOException("Couldn't keep the photo.")
        return f
    }
}
