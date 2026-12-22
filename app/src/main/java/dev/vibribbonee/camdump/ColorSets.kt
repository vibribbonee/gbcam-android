package dev.vibribbonee.camdump

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Finds photos that look like one colour picture: three or four in a row on the cartridge, of the same thing but not the
 * same (each through another filter). More alike than that is a burst, unless they go round and round through the filters.
 */
object ColorSets {
    private const val CELL = 4
    private const val BLOCK = 2
    /** Compared after shifting up to this many blocks: a hand moves between shots. */
    private const val SHIFT = 4
    private const val ALIKE = 0.33f
    /** The same light and dark too: the same picture again, not another filter. */
    private const val SAME = 0.94f

    /** The sets in [photos], which are in the cartridge's order. */
    fun find(photos: List<CameraSave.Photo>): List<List<CameraSave.Photo>> {
        val small = photos.map(::blocks)
        val out = ArrayList<List<CameraSave.Photo>>(); var i = 0
        while (i < photos.size) {
            // As long as each next one looks like one before it (red and blue can differ a lot; green is in between) and repeats none.
            var j = i + 1; var again = false
            while (j < photos.size && photos[i].width == photos[j].width && photos[i].height == photos[j].height) {
                val near = (i until j).filter { best(small[it], small[j]) >= ALIKE }
                if (near.isEmpty()) break
                if (near.any { shade(small[it], small[j]) > SAME }) again = true
                j++
            }
            if (j - i in 3..4 && !again) out += photos.subList(i, j).toList()
            // The same thing taken twice or more, each time through every filter: each is most like the one a round later.
            else for (round in 3..4) if (j - i > round && (j - i) % round == 0) {
                val later = (i until j - round).map { shade(small[it], small[it + round]) }.average(); val next = (i until j - 1).map { shade(small[it], small[it + 1]) }.average()
                if (later > next + 0.05) { for (k in i until j step round) out += photos.subList(k, k + round).toList(); break }
            }
            i = j
        }
        return out
    }

    /**
     * Exposure brackets (Photo!'s bursts, or the same shot taken lighter and darker): three or more in a row of the same
     * thing whose brightness steps one way each time, clearly (at least [STEP] of a shade a step, [SPREAD] in all).
     */
    fun brackets(photos: List<CameraSave.Photo>): List<List<CameraSave.Photo>> {
        val small = photos.map(::blocks)
        val mean = photos.map { p -> p.pixels.sumOf { it.toInt() } / p.pixels.size.toFloat() }
        val out = ArrayList<List<CameraSave.Photo>>(); var i = 0
        while (i < photos.size) {
            var j = i + 1; var dir = 0f
            while (j < photos.size && photos[j].width == photos[i].width && photos[j].height == photos[i].height &&
                best(small[j - 1], small[j]) >= ALIKE) {
                val d = mean[j] - mean[j - 1]
                if (kotlin.math.abs(d) < STEP || (dir != 0f && d * dir < 0)) break
                dir = d; j++
            }
            if (j - i >= 3 && kotlin.math.abs(mean[j - 1] - mean[i]) >= SPREAD) { out += photos.subList(i, j).toList(); i = j } else i++
        }
        return out
    }
    private const val STEP = 0.08f
    private const val SPREAD = 0.4f

    /** [edges] of a photo at half size, and its [light]. */
    private class Small(val w: Int, val h: Int, val edges: FloatArray, val light: FloatArray)
    /** Where a photo changes, and how much: edges are in the same place through every filter, whichever side of them is lighter. */
    private fun blocks(p: CameraSave.Photo): Small {
        // Averaged over the camera's own 4 × 4 dot pattern, so that drops out.
        val w = (p.width - CELL) / BLOCK; val h = (p.height - CELL) / BLOCK
        val sum = IntArray((p.width + 1) * (p.height + 1)); val row = p.width + 1
        for (y in 0 until p.height) { var line = 0; for (x in 0 until p.width) { line += p.pixels[y * p.width + x]; sum[(y + 1) * row + x + 1] = sum[y * row + x + 1] + line } }
        val v = FloatArray(w * h) { i -> val x = i % w * BLOCK; val y = i / w * BLOCK
            (sum[(y + CELL) * row + x + CELL] - sum[y * row + x + CELL] - sum[(y + CELL) * row + x] + sum[y * row + x]) / (CELL * CELL).toFloat() }
        return Small(w, h, FloatArray(w * h) { i -> val x = i % w; val y = i / w
            if (x == 0 || y == 0 || x == w - 1 || y == h - 1) 0f else (abs(v[i + 1] - v[i - 1]) + abs(v[i + w] - v[i - w])).coerceAtMost(1.5f) }, v)
    }
    private fun best(a: Small, b: Small) = shift(a, b).second
    /** How alike their light and dark are, laid over each other by their edges. */
    private fun shade(a: Small, b: Small): Float { val at = shift(a, b).first; return alike(a, b, a.light, b.light, at.first, at.second) }
    /** Where [b] fits [a] best, and how well. */
    private fun shift(a: Small, b: Small): Pair<Pair<Int, Int>, Float> {
        var at = 0 to 0; var most = -1f
        for (dy in -SHIFT..SHIFT) for (dx in -SHIFT..SHIFT) { val k = alike(a, b, a.edges, b.edges, dx, dy); if (k > most) { most = k; at = dx to dy } }
        return at to most
    }
    /** How alike [u] of [a] and [w] of [b] are where they overlap, [b] moved by ([dx], [dy]) blocks: 1 = the same up to brightness and contrast. */
    private fun alike(a: Small, b: Small, u: FloatArray, w: FloatArray, dx: Int, dy: Int): Float {
        var n = 0; var sa = 0f; var sb = 0f; var aa = 0f; var bb = 0f; var ab = 0f
        for (y in maxOf(0, dy) until minOf(a.h, a.h + dy)) for (x in maxOf(0, dx) until minOf(a.w, a.w + dx)) {
            val p = u[y * a.w + x]; val q = w[(y - dy) * a.w + x - dx]
            n++; sa += p; sb += q; aa += p * p; bb += q * q; ab += p * q
        }
        if (n == 0) return 0f
        val va = aa - sa * sa / n; val vb = bb - sb * sb / n
        // Next to nothing in it (black, or all one grey): nothing to go by.
        if (va < n * 0.002f || vb < n * 0.002f) return 0f
        return (ab - sa * sb / n) / sqrt(va * vb)
    }
}
