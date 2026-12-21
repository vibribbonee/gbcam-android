package dev.vibribbonee.camdump

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Options for the screen look: the original Game Boy (DMG-01), or a tube TV.
 * [shadow]: 0 = off, 1 = soft, 2 = strong.
 */
data class LcdSpec(
    val enabled: Boolean = false,
    val shadow: Int = 1,
    val boldGrid: Boolean = false,
    val bezel: Boolean = true,
    val grain: Boolean = true,
    /** A tube TV ([CrtRenderer]) in place of the Game Boy screen. */
    val crt: Boolean = false,
    /** The TV: what it's plugged in with, its glass, and a European one ([pal]) or not. */
    val cable: Cable = Cable.RGB,
    val mask: Mask = Mask.STRIPES,
    val pal: Boolean = false,
    /** Which screen, when it isn't a TV ([ScreenKind], [ConsoleScreens]). */
    val screen: ScreenKind = ScreenKind.DMG,
) {
    /** What the picture is shown on, or null for nothing. */
    val label: String? get() = if (!enabled) null else if (crt) (if (cable == Cable.RGB) "CRT" else "CRT, ${cable.label}") else screen.label
    fun encode() = listOf(enabled, shadow, boldGrid, bezel, grain, crt, cable.ordinal, mask.ordinal, pal, screen.ordinal).joinToString(",")

    companion object {
        /** The DMG grid needs room: below this many output pixels per Game Boy pixel it turns to mush. */
        const val MIN_SCALE = 6

        fun decode(s: String?): LcdSpec = runCatching {
            val f = s!!.split(",")
            LcdSpec(f[0].toBoolean(), f[1].toInt(), f[2].toBoolean(), f[3].toBoolean(), f[4].toBoolean(), f.getOrNull(5).toBoolean(),
                Cable.entries.getOrNull(f.getOrNull(6)?.toIntOrNull() ?: 0) ?: Cable.RGB, Mask.entries.getOrNull(f.getOrNull(7)?.toIntOrNull() ?: 0) ?: Mask.STRIPES, f.getOrNull(8).toBoolean(),
                ScreenKind.entries.getOrNull(f.getOrNull(9)?.toIntOrNull() ?: 0) ?: ScreenKind.DMG)
        }.getOrDefault(LcdSpec())
    }
}

/**
 * Draws a Game Boy picture the way the original DMG-01 reflective STN screen shows it.
 *
 * The model: the liquid-crystal layer sits a little in front of a reflective panel. Light from the room goes through
 * the crystal, bounces off the panel and comes back out, so
 *  - each pixel is a dot with a thin gap around it, and the gap shows the bare panel (lightest colour);
 *    gaps between dark pixels pick up a little of their ink because the dots are slightly blurry;
 *  - dark pixels throw a soft shadow onto the panel behind them, offset away from the light (down-right),
 *    which shows through light pixels and gaps but hardly over dark ones;
 *  - the panel has a fine, non-directional grain (about ±3.9 %, grains 0.3–0.5 of a dot), visible in bright areas only;
 *  - the bezel shades the top and left edge of the screen a little.
 * Method and numbers follow Harlequin's Game Boy shader (libretro) and the published Brick Boy measurements;
 * this is an independent implementation for still images (no ghosting: that needs motion).
 */
object LcdRenderer {

    fun render(src: Bitmap, paperRgb: Int, spec: LcdSpec, scale: Int): Bitmap {
        val w = src.width; val h = src.height
        val s = max(scale, 2)
        val px = renderPixels(IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }, w, h, paperRgb, spec, s)
        return Bitmap.createBitmap(px, w * s, h * s, Bitmap.Config.ARGB_8888)
    }

    /** Same as [render] on plain ARGB pixels; returns (w·scale)×(h·scale) pixels. */
    fun renderPixels(srcPx: IntArray, w: Int, h: Int, paperRgb: Int, spec: LcdSpec, scale: Int): IntArray {
        val s = max(scale, 2)
        val r = FloatArray(w * h); val g = FloatArray(w * h); val b = FloatArray(w * h)
        for (i in srcPx.indices) {
            val c = srcPx[i]
            r[i] = ((c shr 16) and 0xFF) / 255f; g[i] = ((c shr 8) and 0xFF) / 255f; b[i] = (c and 0xFF) / 255f
        }
        val pr = ((paperRgb shr 16) and 0xFF) / 255f
        val pg = ((paperRgb shr 8) and 0xFF) / 255f
        val pb = (paperRgb and 0xFF) / 255f
        val paperLum = max(luma(pr, pg, pb), 0.05f)

        // How much each Game Boy pixel blocks light (0 = bare panel, 1 = darkest).
        val ink = FloatArray(w * h) { (1f - luma(r[it], g[it], b[it]) / paperLum).coerceIn(0f, 1f) }

        // Shadow: the ink layer, shifted down-right and blurred, on a 4× sub-grid.
        val (shOpacity, shOffset, shSigma) = when (spec.shadow) {
            0 -> Triple(0f, 0f, 0f)
            1 -> Triple(0.38f, 0.45f, 0.75f)
            else -> Triple(0.58f, 0.90f, 0.95f)
        }
        val k = 4
        val sw = w * k; val shh = h * k
        val shadow = if (shOpacity > 0f) {
            val m = FloatArray(sw * shh) { ink[(it / sw / k) * w + (it % sw) / k] }
            gaussianBlur(m, sw, shh, shSigma * k)
        } else null

        val gap = if (spec.boldGrid) 0.20f else 0.12f   // fraction of the pixel pitch
        val corner = 0.10f                                // dots have slightly rounded corners
        val soft = 0.55f / s + 0.035f                     // anti-aliasing + the DMG's own blur
        val gapBlend = 0.62f                              // how much ink bleeds into the gaps
        val cellDarken = 0.07f                           // unlit dots are a touch darker than the bare gaps
        val grainAmp = if (spec.grain) 0.039f else 0f

        val ow = w * s; val oh = h * s
        val out = IntArray(ow * oh)
        val half = 0.5f - gap / 2f - corner
        for (oy in 0 until oh) {
            val gy = (oy + 0.5f) / s
            val cy = min(gy.toInt(), h - 1)
            val v = gy - cy
            val bezelY = if (spec.bezel) 0.20f * exp(-gy / 1.6f) + 0.05f * exp(-(h - gy) / 1.6f) else 0f
            for (ox in 0 until ow) {
                val gx = (ox + 0.5f) / s
                val cx = min(gx.toInt(), w - 1)
                val u = gx - cx
                val ci = cy * w + cx

                // Dot coverage from a rounded-box distance field.
                val qx = abs(u - 0.5f) - half
                val qy = abs(v - 0.5f) - half
                val ox2 = max(qx, 0f); val oy2 = max(qy, 0f)
                val sdf = sqrt(ox2 * ox2 + oy2 * oy2) + min(max(qx, qy), 0f) - corner
                val cov = smooth(soft, -soft, sdf)

                // Gap colour: bare panel with a little of the neighbouring ink.
                val (ir, ig, ib) = bilinearRgb(r, g, b, w, h, gx - 0.5f, gy - 0.5f)
                val gr = pr + (ir - pr) * gapBlend
                val gg = pg + (ig - pg) * gapBlend
                val gb = pb + (ib - pb) * gapBlend

                val dk = 1f - cellDarken * cov
                var cr = (gr + (r[ci] - gr) * cov) * dk
                var cg = (gg + (g[ci] - gg) * cov) * dk
                var cb = (gb + (b[ci] - gb) * cov) * dk

                // Light that reaches the panel (and so shows its grain and the shadow).
                val t = (luma(cr, cg, cb) / paperLum).coerceIn(0f, 1f)
                var f = 1f
                if (grainAmp > 0f) f *= 1f + grainAmp * grain(gx / 0.4f, gy / 0.4f) * t
                if (shadow != null) f *= 1f - shOpacity * sample(shadow, sw, shh, (gx - shOffset) * k - 0.5f, (gy - shOffset) * k - 0.5f) * t
                if (spec.bezel) f *= 1f - bezelY - 0.12f * exp(-gx / 2.0f) - 0.04f * exp(-(w - gx) / 2.0f)

                cr *= f; cg *= f; cb *= f
                out[oy * ow + ox] = (0xFF shl 24) or (to8(cr) shl 16) or (to8(cg) shl 8) or to8(cb)
            }
        }
        return out
    }

    private fun luma(r: Float, g: Float, b: Float) = 0.2126f * r + 0.7152f * g + 0.0722f * b
    private fun to8(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)
    private fun smooth(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun bilinearRgb(r: FloatArray, g: FloatArray, b: FloatArray, w: Int, h: Int, x: Float, y: Float): Triple<Float, Float, Float> {
        val x0 = floor(x).toInt(); val y0 = floor(y).toInt()
        val fx = x - x0; val fy = y - y0
        fun idx(xx: Int, yy: Int) = yy.coerceIn(0, h - 1) * w + xx.coerceIn(0, w - 1)
        val a = idx(x0, y0); val bb = idx(x0 + 1, y0); val c = idx(x0, y0 + 1); val d = idx(x0 + 1, y0 + 1)
        fun mix(arr: FloatArray) = (arr[a] * (1 - fx) + arr[bb] * fx) * (1 - fy) + (arr[c] * (1 - fx) + arr[d] * fx) * fy
        return Triple(mix(r), mix(g), mix(b))
    }

    private fun sample(m: FloatArray, w: Int, h: Int, x: Float, y: Float): Float {
        val x0 = floor(x).toInt(); val y0 = floor(y).toInt()
        val fx = x - x0; val fy = y - y0
        fun at(xx: Int, yy: Int) = if (xx < 0 || yy < 0 || xx >= w || yy >= h) 0f else m[yy * w + xx]
        return (at(x0, y0) * (1 - fx) + at(x0 + 1, y0) * fx) * (1 - fy) + (at(x0, y0 + 1) * (1 - fx) + at(x0 + 1, y0 + 1) * fx) * fy
    }

    /** Separable Gaussian blur. */
    private fun gaussianBlur(src: FloatArray, w: Int, h: Int, sigma: Float): FloatArray {
        if (sigma < 0.3f) return src
        val rad = (sigma * 3).toInt().coerceAtLeast(1)
        val kernel = FloatArray(rad * 2 + 1) { exp(-((it - rad) * (it - rad)) / (2 * sigma * sigma)) }
        val sum = kernel.sum(); for (i in kernel.indices) kernel[i] /= sum
        val tmp = FloatArray(w * h); val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var a = 0f
            for (i in kernel.indices) { val xx = x + i - rad; if (xx in 0 until w) a += src[y * w + xx] * kernel[i] }
            tmp[y * w + x] = a
        }
        for (y in 0 until h) for (x in 0 until w) {
            var a = 0f
            for (i in kernel.indices) { val yy = y + i - rad; if (yy in 0 until h) a += tmp[yy * w + x] * kernel[i] }
            out[y * w + x] = a
        }
        return out
    }

    /** Smooth value noise in [-1, 1], two octaves, so the grain has no direction. */
    private fun grain(x: Float, y: Float): Float = 0.65f * valueNoise(x, y) + 0.35f * valueNoise(x * 2.3f + 17.1f, y * 2.3f + 5.7f)

    private fun valueNoise(x: Float, y: Float): Float {
        val x0 = floor(x).toInt(); val y0 = floor(y).toInt()
        val fx = x - x0; val fy = y - y0
        val sx = fx * fx * (3 - 2 * fx); val sy = fy * fy * (3 - 2 * fy)
        val a = hash(x0, y0); val b = hash(x0 + 1, y0); val c = hash(x0, y0 + 1); val d = hash(x0 + 1, y0 + 1)
        return (a * (1 - sx) + b * sx) * (1 - sy) + (c * (1 - sx) + d * sx) * sy
    }

    private fun hash(x: Int, y: Int): Float {
        var n = x * 374761393 + y * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        n = n xor (n ushr 16)
        return (n and 0xFFFF) / 32767.5f - 1f
    }
}
