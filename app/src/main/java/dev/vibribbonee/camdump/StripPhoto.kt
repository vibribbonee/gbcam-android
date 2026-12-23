package dev.vibribbonee.camdump

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Reads a photo of a printed Calibrate strip ([PrintJobs.stripPage]): finds the target in each corner, however the
 * photo was held, and measures how light the grey boxes of every row came out next to the paper around them.
 */
object StripPhoto {
    /** What the greys should be between black (0) and paper (1): evenly spread. */
    const val LIGHT = 2.0 / 3; const val DARK = 1.0 / 3
    /** The straightened strip, for on the screen: [W] × [H] units of [FLAT] pixels. */
    const val FLAT = 3
    val W get() = PrintJobs.STRIP_W; val H get() = PrintJobs.STRIP_H

    /** Per row how light its two greys came out, 0 = as black as its black, 1 = paper; and the strip itself, straight. */
    class Read(val light: List<Double>, val dark: List<Double>, val flat: IntArray)
    sealed interface Result { class Found(val read: Read) : Result; object TooFar : Result; object None : Result }

    /** [px]: how bright each spot is, as light (not as a screen value). */
    class Grey(val w: Int, val h: Int, val px: FloatArray) {
        fun at(x: Double, y: Double): Double {
            val cx = x.coerceIn(0.0, w - 1.001); val cy = y.coerceIn(0.0, h - 1.001); val ix = cx.toInt(); val iy = cy.toInt(); val fx = cx - ix; val fy = cy - iy; val i = iy * w + ix
            return (px[i] * (1 - fx) + px[i + 1] * fx) * (1 - fy) + (px[i + w] * (1 - fx) + px[i + w + 1] * fx) * fy
        }
    }
    private val toLight = FloatArray(256) { val c = it / 255.0; (if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)).toFloat() }
    internal fun toScreen(l: Double): Double = if (l <= 0.0031308) l * 12.92 else 1.055 * l.pow(1 / 2.4) - 0.055

    /** The photo at a size to work with. Dots are averaged as light: averaging screen values would make greys darker. */
    fun shrink(w: Int, h: Int, most: Int = 1600, row: (Int, IntArray) -> Unit): Grey {
        val k = max(1.0, max(w, h) / most.toDouble()); val gw = (w / k).toInt().coerceAtLeast(2); val gh = (h / k).toInt().coerceAtLeast(2)
        val sum = FloatArray(gw * gh); val n = IntArray(gw * gh); val line = IntArray(w); val to = IntArray(w) { min(gw - 1, (it / k).toInt()) }
        for (y in 0 until h) { row(y, line); val o = min(gh - 1, (y / k).toInt()) * gw
            for (x in 0 until w) { val c = line[x]; val i = o + to[x]
                sum[i] += 0.2126f * toLight[c shr 16 and 255] + 0.7152f * toLight[c shr 8 and 255] + 0.0722f * toLight[c and 255]; n[i]++ } }
        for (i in sum.indices) sum[i] /= max(1, n[i])
        return Grey(gw, gh, sum)
    }

    fun read(g: Grey, rows: Int = PrintJobs.DARKNESS_STEPS): Result {
        val marks = targets(g); if (marks.size < 4) return Result.None
        // Something else can look like a target: every four of the biggest ones, every way round; the strip fits one.
        val c = marks.take(9); var best: DoubleArray? = null; var bestScore = 0.0
        for (a in c.indices) for (b in a + 1 until c.size) for (d in b + 1 until c.size) for (e in d + 1 until c.size) {
            val four = listOf(c[a], c[b], c[d], c[e]); if (four.maxOf { it[2] } > four.minOf { it[2] } * 3) continue
            val mx = four.sumOf { it[0] } / 4; val my = four.sumOf { it[1] } / 4
            val round = four.sortedBy { atan2(it[1] - my, it[0] - mx) }
            for (r in 0 until 4) { val m = map(List(4) { round[(it + r) % 4] }) ?: continue; val s = fits(g, m, rows); if (s > bestScore) { bestScore = s; best = m } }
        }
        val m = best ?: return Result.None
        // Under about two pixels a unit the greys and the paper between them run together.
        val (x0, y0) = m.on(8.0, 6.0); val (x1, y1) = m.on(W - 8.0, 6.0); val (x2, y2) = m.on(8.0, H - 6.0)
        if (min(hypot(x1 - x0, y1 - y0) / (W - 16), hypot(x2 - x0, y2 - y0) / (H - 12)) < 2.0) return Result.TooFar
        val tones = List(rows) { row -> val b = List(4) { shade(g, m, row, it) }; val k = toScreen(b[3]); List(4) { ((toScreen(b[it]) - k) / (1 - k)).coerceIn(-0.1, 1.1) } }
        val flat = IntArray(W * FLAT * H * FLAT) { i -> val (x, y) = m.on((i % (W * FLAT) + 0.5) / FLAT, (i / (W * FLAT) + 0.5) / FLAT)
            val v = (toScreen(g.at(x, y)) * 255).toInt().coerceIn(0, 255); (255 shl 24) or v * 0x10101 }
        return Result.Found(Read(tones.map { it[1] }, tones.map { it[2] }, flat))
    }

    /** The scale between the rows' [scales] whose greys come closest to evenly spread; [off]: even the end row is too light (1) or too dark (-1). */
    class Best(val scale: Double, val light: Double, val dark: Double, val off: Int)
    fun best(r: Read, scales: List<Double>): Best {
        fun at(u: Double): Pair<Double, Double> {
            val order = scales.indices.sortedBy { scales[it] }; val x = ln(u)
            val hi = order.indexOfFirst { ln(scales[it]) >= x - 1e-9 }.let { if (it < 0) order.lastIndex else max(1, it) }; val a = order[hi - 1]; val b = order[hi]
            val f = ((x - ln(scales[a])) / (ln(scales[b]) - ln(scales[a]))).coerceIn(0.0, 1.0)
            return (r.light[a] + (r.light[b] - r.light[a]) * f) to (r.dark[a] + (r.dark[b] - r.dark[a]) * f)
        }
        val lo = scales.min(); val hi = scales.max()
        // How light the two greys are together: it only ever falls from the lightest row to the darkest, so there's one answer.
        // The light grey counts double, it's the first to vanish into the paper. Rows that print alike: the one nearest as built.
        fun tone(p: Pair<Double, Double>) = (p.first * 2 + p.second) / 3
        val aim = tone(LIGHT to DARK); val s = (0..200).map { lo * (hi / lo).pow(it / 200.0) }.minByOrNull { abs(tone(at(it)) - aim) + abs(ln(it)) * 0.02 }!!
        val (l, d) = at(s); val bias = tone(l to d) - aim
        return Best(s, l, d, if (s <= lo * 1.01 && bias > 0.05) 1 else if (s >= hi * 0.99 && bias < -0.05) -1 else 0)
    }

    // ----- finding it -----
    private fun DoubleArray.on(x: Double, y: Double): Pair<Double, Double> { val z = this[6] * x + this[7] * y + 1; return (this[0] * x + this[1] * y + this[2]) / z to (this[3] * x + this[4] * y + this[5]) / z }

    /** The strip's units onto the photo, from where its four targets are (clockwise from the top left). */
    private fun map(at: List<DoubleArray>): DoubleArray? {
        val from = listOf(8.0 to 6.0, W - 8.0 to 6.0, W - 8.0 to H - 6.0, 8.0 to H - 6.0); val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) { val (x, y) = from[i]; val u = at[i][0]; val v = at[i][1]
            a[i * 2] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u); a[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v) }
        for (c in 0 until 8) { val p = (c until 8).maxByOrNull { abs(a[it][c]) }!!; if (abs(a[p][c]) < 1e-9) return null; val t = a[c]; a[c] = a[p]; a[p] = t
            for (r in 0 until 8) if (r != c) { val f = a[r][c] / a[c][c]; for (k in c until 9) a[r][k] -= f * a[c][k] } }
        return DoubleArray(8) { a[it][8] / a[it][it] }
    }
    private fun mean(g: Grey, m: DoubleArray, x0: Double, y0: Double, x1: Double, y1: Double, nx: Int, ny: Int): Double {
        var s = 0.0; for (j in 0 until ny) for (i in 0 until nx) { val (x, y) = m.on(x0 + (x1 - x0) * (i + 0.5) / nx, y0 + (y1 - y0) * (j + 0.5) / ny); s += g.at(x, y) }; return s / (nx * ny)
    }
    /** How much light box [i] of [row] gives back, against the paper just above and under it: a shadow across the strip falls out. */
    private fun shade(g: Grey, m: DoubleArray, row: Int, i: Int): Double {
        val x = 24.0 + i * 30; val y = PrintJobs.STRIP_BAND + row * 24.0
        val paper = (mean(g, m, x + 5, y - 1, x + 23, y + 1, 18, 3) + mean(g, m, x + 5, y + 23, x + 23, y + 25, 18, 3)) / 2
        return (mean(g, m, x + 5, y + 6, x + 23, y + 18, 24, 16) / max(1e-4, paper)).coerceIn(0.0, 1.2)
    }
    /** How well the rows are where they should be: boxes from paper to black, in every row; 0 = not the strip. */
    private fun fits(g: Grey, m: DoubleArray, rows: Int): Double {
        var s = 0.0
        for (r in 0 until rows) { val b = List(4) { toScreen(shade(g, m, r, it)) }
            if (b[0] < 0.8 || b[0] - b[3] < 0.3 || b[1] > b[0] + 0.06 || b[2] > b[1] + 0.06 || b[3] > b[2] + 0.06) return 0.0; s += b[0] - b[3] }
        return s
    }

    /** The targets in the photo, biggest first: a square in a square ring. Each is its middle (x, y) and its size. */
    private fun targets(g: Grey): List<DoubleArray> {
        val w = g.w; val h = g.h; val v = FloatArray(w * h) { toScreen(g.px[it].toDouble()).toFloat() }
        // Ink = clearly darker than what's around it, so a shadow or a dim room doesn't matter.
        val sum = DoubleArray((w + 1) * (h + 1)); for (y in 0 until h) { var line = 0.0; for (x in 0 until w) { line += v[y * w + x]; sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + line } }
        val r = max(w, h) / 24; val name = IntArray(w * h) { -1 }
        val up = IntArray(w * h) { it }; fun root(a: Int): Int { var i = a; while (up[i] != i) { up[i] = up[up[i]]; i = up[i] }; return i }
        for (y in 0 until h) { val y0 = max(0, y - r); val y1 = min(h, y + r + 1)
            for (x in 0 until w) { val x0 = max(0, x - r); val x1 = min(w, x + r + 1)
                val mean = (sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] - sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0]) / ((y1 - y0) * (x1 - x0))
                val i = y * w + x; if (v[i] >= mean * 0.8) continue
                name[i] = i; if (x > 0 && name[i - 1] >= 0) up[root(i)] = root(i - 1); if (y > 0 && name[i - w] >= 0) { val a = root(i); val b = root(i - w); if (a != b) up[a] = b } } }
        class Blob(var x0: Int, var y0: Int, var x1: Int, var y1: Int, var n: Int, var sx: Double, var sy: Double) { val w get() = x1 - x0 + 1; val h get() = y1 - y0 + 1; val fill get() = n / (this.w * this.h).toDouble() }
        val blobs = HashMap<Int, Blob>()
        for (i in name.indices) if (name[i] >= 0) { val x = i % w; val y = i / w; val b = blobs.getOrPut(root(i)) { Blob(x, y, x, y, 0, 0.0, 0.0) }
            b.x0 = min(b.x0, x); b.x1 = max(b.x1, x); b.y0 = min(b.y0, y); b.y1 = max(b.y1, y); b.n++; b.sx += x; b.sy += y }
        val some = blobs.values.filter { it.w >= 3 && it.h >= 3 && it.w < it.h * 2.5 && it.h < it.w * 2.5 }
        val rings = some.filter { it.w >= 8 && it.h >= 8 && it.fill in 0.2..0.72 }
        return some.filter { it.fill > 0.45 }.mapNotNull { c ->
            rings.filter { o -> o !== c && o.x0 < c.x0 && o.y0 < c.y0 && o.x1 > c.x1 && o.y1 > c.y1 && o.w in c.w * 2..c.w * 5 && o.h in c.h * 2..c.h * 5 && o.n in c.n * 2..c.n * 11 &&
                abs(o.x0 + o.x1 - c.x0 - c.x1) < o.w * 0.4 && abs(o.y0 + o.y1 - c.y0 - c.y1) < o.h * 0.4 }.minByOrNull { it.n }
                ?.let { o -> doubleArrayOf((c.sx / c.n), (c.sy / c.n), max(o.w, o.h).toDouble()) }
        }.sortedByDescending { it[2] }
    }
}
