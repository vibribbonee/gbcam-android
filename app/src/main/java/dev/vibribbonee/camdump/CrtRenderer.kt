package dev.vibribbonee.camdump

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Stored by ordinal: add at the end. */
enum class Cable(val label: String) { RGB("RGB"), COMPONENT("Component"), S_VIDEO("S-Video"), COMPOSITE("Composite") }
/** The colour dots on the glass: stripes from top to bottom, short slots like most living room TVs, or a monitor's dots. */
enum class Mask(val label: String) { STRIPES("Stripes"), SLOTS("Slots"), DOTS("Dots") }

/**
 * A picture the way an old tube TV shows it. Each row is one line drawn by a beam: soft from left to right, with a
 * dark gap to the next line that bright lines spill over; red, green and blue stripes on the glass; and a glow around
 * bright parts. Worked out in light, not in screen values, so it stays as bright as the picture itself.
 * [Cable] is how the picture gets to the TV, [Mask] what's on the glass.
 */
object CrtRenderer {
    private val toLight = FloatArray(256) { (it / 255f).pow(2.2f) }
    private val toScreen = IntArray(4097) { ((it / 4096f).pow(1 / 2.2f) * 255f + 0.5f).toInt() }

    fun render(src: Bitmap, scale: Int, spec: LcdSpec = LcdSpec()): Bitmap {
        val w = src.width; val h = src.height; val s = max(scale, 3)
        val px = renderPixels(IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }, w, h, s, spec.cable, spec.mask, spec.pal)
        return Bitmap.createBitmap(px, w * s, h * s, Bitmap.Config.ARGB_8888)
    }

    /** On plain ARGB pixels; gives (w·scale)×(h·scale) of them. */
    fun renderPixels(src: IntArray, w: Int, h: Int, s: Int, cable: Cable = Cable.RGB, mask: Mask = Mask.STRIPES, pal: Boolean = false): IntArray {
        val ow = w * s; val oh = h * s
        val sent = if (cable == Cable.RGB) null else overCable(src, w, h, cable, pal)
        // Per colour: every row at full width, blurred along the row, and the glow (small, spread wide).
        val lines = Array(3) { ch ->
            val out = FloatArray(ow * h)
            if (sent != null) {
                // Finer than the picture's own pixels: the beam goes over it the same way.
                val fine = sent[ch]; val fw = w * FINE; val reach = 2 * FINE
                val lin = FloatArray(w * h) { i -> var v = 0f; for (k in 0 until FINE) v += fine[i / w * fw + i % w * FINE + k]; v / FINE }
                val weights = Array(s) { sub -> FloatArray(reach * 2 + 1) { k -> val d = (k - reach + sub * FINE / s + 0.5f) / FINE - (sub + 0.5f) / s; exp(-d * d / (2 * 0.36f * 0.36f)) }.also { a -> val t = a.sum(); for (i in a.indices) a[i] /= t } }
                for (y in 0 until h) for (ox in 0 until ow) {
                    val at = ox / s * FINE + ox % s * FINE / s; val k = weights[ox % s]; var v = 0f
                    for (i in k.indices) v += fine[y * fw + (at + i - reach).coerceIn(0, fw - 1)] * k[i]
                    out[y * ow + ox] = v
                }
                return@Array out to blur(lin, w, h)
            }
            val lin = FloatArray(w * h) { toLight[src[it] shr (16 - 8 * ch) and 255] }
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
                    v *= when (mask) {
                        Mask.STRIPES -> if (ox % 3 == ch) 1.24f else 0.88f
                        // Short stripes with a dark bar between them, every other column half a slot lower.
                        Mask.SLOTS -> (if (ox % 3 == ch) 1.24f else 0.88f) * if ((oy + ox / 3 % 2 * 2) % 4 == 0) 0.70f else 1.10f
                        // Rows of dots, each row shifted from the one above.
                        Mask.DOTS -> if ((ox + oy / 2 % 2 * 2) % 3 == ch) 1.30f else 0.85f
                    }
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

    /** Samples per Game Boy pixel of the signal in the cable. */
    private const val FINE = 6

    /**
     * What's left of the picture after the cable, as light, [FINE] samples per pixel. RGB arrives as it is. The others send
     * brightness and colour apart, colour with less detail. Composite puts the two on one wire, colour as a wave on top of the
     * brightness, and the TV has to guess them apart again: fine patterns turn into colours that were never there, and colours
     * into fine patterns. American and Japanese TVs ([pal] off) do it with 1.5 pixels to a wave; European ones have shorter
     * waves and even out the colour over two lines, so they do it less.
     */
    private fun overCable(src: IntArray, w: Int, h: Int, cable: Cable, pal: Boolean): Array<FloatArray> {
        val fw = w * FINE
        val y = FloatArray(fw * h); val u = FloatArray(fw * h); val v = FloatArray(fw * h)
        for (i in 0 until w * h) {
            val c = src[i]; val r = (c shr 16 and 255) / 255f; val g = (c shr 8 and 255) / 255f; val b = (c and 255) / 255f
            val l = 0.299f * r + 0.587f * g + 0.114f * b; val at = i / w * fw + i % w * FINE
            for (k in 0 until FINE) { y[at + k] = l; u[at + k] = 0.492f * (b - l); v[at + k] = 0.877f * (r - l) }
        }
        val soft = when (cable) { Cable.COMPONENT -> 0.45f; Cable.S_VIDEO -> 1.3f; else -> 1.1f } * FINE
        if (cable != Cable.COMPOSITE) { smear(u, fw, h, soft); smear(v, fw, h, soft) } else {
            smear(u, fw, h, soft * 0.6f); smear(v, fw, h, soft * 0.6f)
            // Waves per sample, and how far the wave has moved on a line later.
            val turn = 2 * Math.PI * (if (pal) 0.833 else 0.667) / FINE; val next = 2 * Math.PI * if (pal) 0.75 else 1 / 3.0
            val cos = FloatArray(fw * h); val sin = FloatArray(fw * h)
            for (row in 0 until h) for (x in 0 until fw) { val a = turn * x + next * row; cos[row * fw + x] = kotlin.math.cos(a).toFloat(); sin[row * fw + x] = (if (pal && row % 2 == 1) -1 else 1) * kotlin.math.sin(a).toFloat() }
            for (i in y.indices) y[i] += u[i] * cos[i] + v[i] * sin[i]
            for (i in y.indices) { u[i] = 2 * y[i] * cos[i]; v[i] = 2 * y[i] * sin[i] }
            smear(u, fw, h, soft); smear(v, fw, h, soft)
            for (i in y.indices) y[i] -= u[i] * cos[i] + v[i] * sin[i]
            // The TV keeps the last line's colour and shows the mean of the two.
            if (pal) for (row in h - 1 downTo 1) for (x in 0 until fw) { val i = row * fw + x; u[i] = (u[i] + u[i - fw]) / 2; v[i] = (v[i] + v[i - fw]) / 2 }
        }
        fun light(x: Float) = toLight[(x * 255f + 0.5f).toInt().coerceIn(0, 255)]
        return arrayOf(FloatArray(fw * h) { light(y[it] + 1.140f * v[it]) }, FloatArray(fw * h) { light(y[it] - 0.395f * u[it] - 0.581f * v[it]) }, FloatArray(fw * h) { light(y[it] + 2.032f * u[it]) })
    }

    /** Softens along the rows only, in place. */
    private fun smear(a: FloatArray, w: Int, h: Int, soft: Float) {
        val reach = (soft * 2.5f).toInt().coerceAtLeast(1)
        val k = FloatArray(reach * 2 + 1) { val d = (it - reach).toFloat(); exp(-d * d / (2 * soft * soft)) }.also { val t = it.sum(); for (i in it.indices) it[i] /= t }
        val row = FloatArray(w)
        for (y in 0 until h) {
            for (x in 0 until w) { var v = 0f; for (i in k.indices) v += a[y * w + (x + i - reach).coerceIn(0, w - 1)] * k[i]; row[x] = v }
            row.copyInto(a, y * w)
        }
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
