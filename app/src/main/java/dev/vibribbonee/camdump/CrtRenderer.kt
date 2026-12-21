package dev.vibribbonee.camdump

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * A picture the way an old tube TV shows it. Each row is one line drawn by a beam: soft from left to right, with a
 * dark gap to the next line that bright lines spill over; red, green and blue stripes on the glass; and a glow around
 * bright parts. Worked out in light, not in screen values, so it stays as bright as the picture itself.
 */
object CrtRenderer {
    private val toLight = FloatArray(256) { (it / 255f).pow(2.2f) }
    private val toScreen = IntArray(4097) { ((it / 4096f).pow(1 / 2.2f) * 255f + 0.5f).toInt() }

    fun render(src: Bitmap, scale: Int): Bitmap {
        val w = src.width; val h = src.height; val s = max(scale, 3)
        val px = renderPixels(IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }, w, h, s)
        return Bitmap.createBitmap(px, w * s, h * s, Bitmap.Config.ARGB_8888)
    }

    /** On plain ARGB pixels; gives (w·scale)×(h·scale) of them. */
    fun renderPixels(src: IntArray, w: Int, h: Int, s: Int): IntArray {
        val ow = w * s; val oh = h * s
        // Per colour: every row at full width, blurred along the row, and the glow (small, spread wide).
        val lines = Array(3) { ch ->
            val lin = FloatArray(w * h) { toLight[src[it] shr (16 - 8 * ch) and 255] }
            val out = FloatArray(ow * h)
            val reach = 2; val soft = 0.42f
            val weights = Array(s) { sub -> FloatArray(reach * 2 + 1) { k -> val d = (k - reach) + 0.5f - (sub + 0.5f) / s; exp(-d * d / (2 * soft * soft)) }.also { a -> val t = a.sum(); for (i in a.indices) a[i] /= t } }
            for (y in 0 until h) for (ox in 0 until ow) {
                val x = ox / s; val k = weights[ox % s]; var v = 0f
                for (i in k.indices) v += lin[y * w + (x + i - reach).coerceIn(0, w - 1)] * k[i]
                out[y * ow + ox] = v
            }
            out to blur(lin, w, h)
        }
        // The share of a line one row up, on, or down that reaches a height within a row. Brighter lines are thicker, with the
        // same light in total.
        val beam = Array(s) { sub -> Array(3) { k -> FloatArray(257) { q -> val l = q / 256f; val b = 0.27f + 0.15f * l; val d = (sub + 0.5f) / s - (k - 1) - 0.5f; exp(-d * d / (2 * b * b)) / (b * 2.5066f) } } }
        val out = IntArray(ow * oh)
        val rgb = FloatArray(3)
        for (oy in 0 until oh) {
            val gy = (oy + 0.5f) / s; val row = min((gy).toInt(), h - 1)
            // Rounded, slightly darker corners, like the glass.
            val lit = beam[oy % s]
            val ny = abs(gy / h * 2 - 1f)
            for (ox in 0 until ow) {
                val nx = abs((ox + 0.5f) / ow * 2 - 1f)
                for (ch in 0 until 3) {
                    val (line, glow) = lines[ch]
                    var v = 0f
                    for (r in max(0, row - 1)..min(h - 1, row + 1)) { val l = line[r * ow + ox]; v += l * lit[r - row + 1][(l * 256f).toInt().coerceIn(0, 256)] }
                    v *= if (ox % 3 == ch) 1.24f else 0.88f
                    rgb[ch] = v * 0.86f + 0.16f * glow[row * w + ox / s]
                }
                val shade = 1f - 0.20f * (nx * nx * nx * nx + ny * ny * ny * ny) / 2f
                val cx = (nx - 0.94f).coerceAtLeast(0f) / 0.06f; val cy = (ny - 0.94f).coerceAtLeast(0f) / 0.06f
                val edge = ((1.05f - sqrt(cx * cx + cy * cy)) * 6f).coerceIn(0f, 1f)
                fun c(v: Float) = toScreen[(v * shade * edge * 4096f).toInt().coerceIn(0, 4096)]
                out[oy * ow + ox] = (0xFF shl 24) or (c(rgb[0]) shl 16) or (c(rgb[1]) shl 8) or c(rgb[2])
            }
        }
        return out
    }

    /** Three passes of a 5-wide mean each way: close to a wide, soft blur. */
    private fun blur(src: FloatArray, w: Int, h: Int): FloatArray {
        var a = src
        repeat(3) {
            val b = FloatArray(w * h) { i -> var v = 0f; for (d in -2..2) v += a[i / w * w + (i % w + d).coerceIn(0, w - 1)]; v / 5 }
            a = FloatArray(w * h) { i -> var v = 0f; for (d in -2..2) v += b[(i / w + d).coerceIn(0, h - 1) * w + i % w]; v / 5 }
        }
        return a
    }
}
