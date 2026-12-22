package dev.vibribbonee.camdump

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Which screen a photo is shown on (the screen look, when it isn't a TV). Stored by ordinal: new ones go at the end.
 * [unlock] is the console whose unlock brings it ([ConsoleScreens.shown]); null = always there.
 */
enum class ScreenKind(val label: String, val chip: String, val unlock: IntroStyle?) {
    /** "Original": Nintendo's own names stay out of our labels where a plain word does. */
    DMG("Original screen", "Original", null),
    POCKET("Pocket screen", "Pocket", IntroStyle.DMG),
    LIGHT("Light screen", "Light", IntroStyle.DMG),
    COLOR("Color screen", "Color", IntroStyle.GBC),
    ADVANCE("Advance screen", "Advance", IntroStyle.GBA),
    SP("SP screen", "SP", IntroStyle.GBA),
    SMOOTH("Smooth pixels", "Smooth", null),
    /** The Player's own Soft filter: the picture blown up with its pixels blended. */
    SOFT("Soft", "Soft", IntroStyle.GBP);
    val icon get() = ScreenIcons.of(this)
}

/**
 * The screen looks besides the Game Boy's own ([LcdRenderer]) and the TV ([CrtRenderer]):
 *  - Pocket: the same reflective screen, in its grey-black instead of the palette's tint, a sharper, lighter shadow;
 *  - Light: the backlit one: blue-green glow, lit gaps, no shadow, a little bloom;
 *  - Color: a small dark grid, colours as its dim screen showed them;
 *  - Advance: the first, unlit Advance: dark, with its red, green and blue stripes in each pixel;
 *  - SP: the backlit SP: bright and full colour, finer stripes;
 *  - Smooth: pixel-art smoothing (Scale2x and Scale3x, then an even step down to the size asked for).
 * Colour corrections follow the published handheld colour formulas used by emulators (independent implementation).
 */
object ConsoleScreens {

    /** The screen look a console theme brings ([theme] just picked); null = leave it. */
    fun forTheme(theme: IntroStyle, now: LcdSpec): LcdSpec? = when (theme) {
        IntroStyle.GBC -> now.copy(enabled = true, crt = false, screen = ScreenKind.COLOR)
        IntroStyle.GBA -> now.copy(enabled = true, crt = false, screen = ScreenKind.ADVANCE)
        IntroStyle.SGB -> now.copy(enabled = true, crt = true, cable = Cable.COMPOSITE, mask = Mask.SLOTS)
        IntroStyle.GBP -> now.copy(enabled = true, crt = false, screen = ScreenKind.SOFT)
        else -> null
    }

    /** The screens to offer: those whose console is in [unlocked], and the ones that are always there. */
    fun shown(unlocked: Set<IntroStyle>): List<ScreenKind> = ScreenKind.entries.filter { it.unlock == null || it.unlock in unlocked }

    fun render(src: Bitmap, paperRgb: Int, spec: LcdSpec, scale: Int): Bitmap {
        val w = src.width; val h = src.height; val s = max(scale, 2)
        val px = renderPixels(IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }, w, h, paperRgb, spec, s)
        return Bitmap.createBitmap(px, w * s, h * s, Bitmap.Config.ARGB_8888)
    }

    /** On plain ARGB pixels; gives (w·scale)×(h·scale) of them. */
    fun renderPixels(src: IntArray, w: Int, h: Int, paperRgb: Int, spec: LcdSpec, scale: Int): IntArray {
        val s = max(scale, 2)
        return when (spec.screen) {
            ScreenKind.DMG -> LcdRenderer.renderPixels(src, w, h, paperRgb, spec, s)
            ScreenKind.POCKET -> {
                val grey = IntArray(src.size) { ramp(src[it], 0x1C2024, 0xC4C8C0) }
                LcdRenderer.renderPixels(grey, w, h, ramp(paperRgb, 0x1C2024, 0xC4C8C0), spec.copy(shadow = min(spec.shadow, 1), boldGrid = false), s)
            }
            ScreenKind.LIGHT -> panel(IntArray(src.size) { ramp(src[it], 0x0C2C2A, 0x58E0C4) }, w, h, s, Panel(gap = 0.12f, litGaps = true, glow = 0.30f))
            ScreenKind.COLOR -> panel(IntArray(src.size) { colorLcd(src[it]) }, w, h, s, Panel(gap = 0.10f, gapDark = 0.62f))
            ScreenKind.ADVANCE -> panel(IntArray(src.size) { advanceLcd(src[it], dim = true) }, w, h, s, Panel(gap = 0.14f, gapDark = 0.45f, stripes = 0.40f))
            ScreenKind.SP -> panel(IntArray(src.size) { advanceLcd(src[it], dim = false) }, w, h, s, Panel(gap = 0.06f, gapDark = 0.70f, stripes = 0.16f, glow = 0.08f))
            ScreenKind.SMOOTH -> smooth(src, w, h, s)
            ScreenKind.SOFT -> soft(src, w, h, s)
        }
    }

    /** Prints are grey: the screen's light, as grey (a CRT's or a coloured screen's too). */
    fun greys(px: IntArray) {
        for (i in px.indices) {
            val c = px[i]; val l = (2126 * (c shr 16 and 255) + 7152 * (c shr 8 and 255) + 722 * (c and 255)) / 10000
            px[i] = (0xFF shl 24) or (l shl 16) or (l shl 8) or l
        }
    }

    /** [c]'s brightness on a ramp from [dark] to [light]. */
    internal fun ramp(c: Int, dark: Int, light: Int): Int {
        val t = (2126 * (c shr 16 and 255) + 7152 * (c shr 8 and 255) + 722 * (c and 255)) / 10000 / 255f
        fun ch(sh: Int) = ((dark shr sh and 255) + ((light shr sh and 255) - (dark shr sh and 255)) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** The Color's screen: colours bleed into each other a little and come out dimmer. */
    internal fun colorLcd(c: Int): Int {
        val r = (c shr 16 and 255) / 255f; val g = (c shr 8 and 255) / 255f; val b = (c and 255) / 255f
        val lr = r.pow(2.2f); val lg = g.pow(2.2f); val lb = b.pow(2.2f)
        val or = (26 * lr + 4 * lg + 2 * lb) / 32f; val og = (24 * lg + 8 * lb) / 32f; val ob = (6 * lr + 4 * lg + 22 * lb) / 32f
        fun out(v: Float) = ((v * 0.93f).coerceIn(0f, 1f).pow(1 / 2.2f) * 255f + 0.5f).toInt()
        return (0xFF shl 24) or (out(or) shl 16) or (out(og) shl 8) or out(ob)
    }

    /** The Advance's screen: [dim] = the unlit first one (dark, washed out), else the backlit SP (bright, slightly cooler). */
    internal fun advanceLcd(c: Int, dim: Boolean): Int {
        val r = (c shr 16 and 255) / 255f; val g = (c shr 8 and 255) / 255f; val b = (c and 255) / 255f
        if (!dim) {
            fun o(v: Float) = (v.pow(0.94f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (o(r) shl 16) or (o(g) shl 8) or o((b * 1.02f).coerceAtMost(1f))
        }
        val lr = r.pow(4f); val lg = g.pow(4f); val lb = b.pow(4f)
        val or = (255 * lr + 50 * lg) / 255f; val og = (10 * lr + 230 * lg + 30 * lb) / 255f; val ob = (50 * lr + 10 * lg + 220 * lb) / 255f
        fun out(v: Float) = ((0.05f + 0.95f * v.coerceIn(0f, 1f).pow(1 / 2.2f)) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (out(or) shl 16) or (out(og) shl 8) or out(ob)
    }

    /**
     * A plain LCD: [gap] of the pitch between dots (darker by [gapDark], or lit like the backlight with [litGaps]),
     * [stripes] = how much each third of a dot is only its own red, green or blue, [glow] = light spilling over.
     */
    internal data class Panel(val gap: Float, val gapDark: Float = 0.6f, val litGaps: Boolean = false, val stripes: Float = 0f, val glow: Float = 0f)

    internal fun panel(src: IntArray, w: Int, h: Int, s: Int, p: Panel): IntArray {
        val ow = w * s; val oh = h * s
        val out = IntArray(ow * oh)
        val soft = 0.5f / s
        // Light is kept: what the stripes take from a third is given back over the dot.
        val keep = 1f / (1f - p.stripes * 2f / 3f)
        val brightest = src.maxOf { lum(it) }.coerceAtLeast(1)
        val lit = src.maxBy { lum(it) }
        val glow = if (p.glow > 0f) FloatArray(w * h * 3).also { g -> for (y in 0 until h) for (x in 0 until w) neighbours(src, w, h, x, y).copyInto(g, (y * w + x) * 3) } else null
        for (oy in 0 until oh) {
            val gy = (oy + 0.5f) / s; val cy = min(gy.toInt(), h - 1); val v = gy - cy
            for (ox in 0 until ow) {
                val gx = (ox + 0.5f) / s; val cx = min(gx.toInt(), w - 1); val u = gx - cx
                // How much of this spot is dot (edges anti-aliased).
                val d = max(abs(u - 0.5f), abs(v - 0.5f)) - (0.5f - p.gap / 2f)
                val cov = ((soft - d) / (2 * soft)).coerceIn(0f, 1f)
                val ci = cy * w + cx; val c = src[ci]
                val third = min((u * 3).toInt(), 2)
                val bright = (lum(c) / brightest.toFloat()).coerceAtLeast(0.25f)
                var px = 0xFF shl 24
                for (ch in 0 until 3) {
                    val sh = 16 - 8 * ch
                    var dot = (c shr sh and 255).toFloat()
                    if (p.stripes > 0f) dot *= (if (ch == third) 1f else 1f - p.stripes) * keep
                    val gap = if (p.litGaps) dot + ((lit shr sh and 255) * 0.92f - dot) * 0.45f else dot * p.gapDark
                    var o = gap + (dot - gap) * cov
                    if (glow != null) o += p.glow * (glow[ci * 3 + ch] - o).coerceAtLeast(0f) * bright
                    px = px or (o.toInt().coerceIn(0, 255) shl sh)
                }
                out[oy * ow + ox] = px
            }
        }
        return out
    }

    private fun lum(c: Int) = (2126 * (c shr 16 and 255) + 7152 * (c shr 8 and 255) + 722 * (c and 255)) / 10000

    /** The average of a pixel's 3×3 neighbourhood: light spread around by the backlight. */
    private fun neighbours(src: IntArray, w: Int, h: Int, x: Int, y: Int): FloatArray {
        val o = FloatArray(3)
        for (dy in -1..1) for (dx in -1..1) {
            val c = src[(y + dy).coerceIn(0, h - 1) * w + (x + dx).coerceIn(0, w - 1)]
            for (ch in 0 until 3) o[ch] += (c shr (16 - 8 * ch) and 255) / 9f
        }
        return o
    }

    /**
     * Pixel-art smoothing to exactly [s] times the size: Scale2x / Scale3x (AdvMAME's rules: a corner takes a neighbour's
     * colour where two neighbours meet in a diagonal edge) up to the smallest 2^a·3^b at least [s], then an area-average
     * step down if that overshoots. New colours appear only in that last step.
     */
    fun smooth(src: IntArray, w: Int, h: Int, s: Int): IntArray {
        val (twos, threes) = steps(s)
        var px = src; var cw = w; var ch = h
        repeat(threes) { px = scale3x(px, cw, ch); cw *= 3; ch *= 3 }
        repeat(twos) { px = scale2x(px, cw, ch); cw *= 2; ch *= 2 }
        return if (cw == w * s) px else areaDown(px, cw, ch, w * s, h * s)
    }

    /** How many ×2 and ×3 steps make the smallest 2^a·3^b that is at least [s]. */
    internal fun steps(s: Int): Pair<Int, Int> {
        var best = Triple(Int.MAX_VALUE, 0, 0)
        for (b in 0..4) for (a in 0..6) {
            val f = (1 shl a) * Math.pow(3.0, b.toDouble()).toInt()
            if (f >= s && f < best.first) best = Triple(f, a, b)
        }
        return best.second to best.third
    }

    fun scale2x(src: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(w * h * 4); val ow = w * 2
        for (y in 0 until h) for (x in 0 until w) {
            val p = src[y * w + x]
            val a = src[max(y - 1, 0) * w + x]; val d = src[min(y + 1, h - 1) * w + x]
            val c = src[y * w + max(x - 1, 0)]; val b = src[y * w + min(x + 1, w - 1)]
            val o = y * 2 * ow + x * 2
            out[o] = if (c == a && c != d && a != b) a else p
            out[o + 1] = if (a == b && a != c && b != d) b else p
            out[o + ow] = if (d == c && d != b && c != a) c else p
            out[o + ow + 1] = if (b == d && b != a && d != c) d else p
        }
        return out
    }

    fun scale3x(src: IntArray, w: Int, h: Int): IntArray {
        val ow = w * 3; val out = IntArray(w * h * 9)
        fun at(x: Int, y: Int) = src[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)]
        for (y in 0 until h) for (x in 0 until w) {
            val a = at(x - 1, y - 1); val b = at(x, y - 1); val c = at(x + 1, y - 1)
            val d = at(x - 1, y); val e = at(x, y); val f = at(x + 1, y)
            val g = at(x - 1, y + 1); val hh = at(x, y + 1); val i = at(x + 1, y + 1)
            val r = IntArray(9) { e }
            if (b != hh && d != f) {
                r[0] = if (d == b) d else e
                r[1] = if ((d == b && e != c) || (b == f && e != a)) b else e
                r[2] = if (b == f) f else e
                r[3] = if ((d == b && e != g) || (d == hh && e != a)) d else e
                r[5] = if ((b == f && e != i) || (hh == f && e != c)) f else e
                r[6] = if (d == hh) d else e
                r[7] = if ((d == hh && e != i) || (hh == f && e != g)) hh else e
                r[8] = if (hh == f) f else e
            }
            val o = y * 3 * ow + x * 3
            for (k in 0 until 9) out[o + k / 3 * ow + k % 3] = r[k]
        }
        return out
    }

    /** Blown up [s] times with each spot a blend of the four nearest pixels (bilinear), like the Player's Soft filter. */
    fun soft(src: IntArray, w: Int, h: Int, s: Int): IntArray {
        val ow = w * s; val oh = h * s; val out = IntArray(ow * oh)
        for (oy in 0 until oh) {
            val fy = (oy + 0.5f) / s - 0.5f; val y0 = kotlin.math.floor(fy).toInt(); val ty = fy - y0
            val ya = y0.coerceIn(0, h - 1); val yb = (y0 + 1).coerceIn(0, h - 1)
            for (ox in 0 until ow) {
                val fx = (ox + 0.5f) / s - 0.5f; val x0 = kotlin.math.floor(fx).toInt(); val tx = fx - x0
                val xa = x0.coerceIn(0, w - 1); val xb = (x0 + 1).coerceIn(0, w - 1)
                val a = src[ya * w + xa]; val b = src[ya * w + xb]; val c = src[yb * w + xa]; val d = src[yb * w + xb]
                var px = 0xFF shl 24
                for (sh in intArrayOf(16, 8, 0)) {
                    val v = ((a shr sh and 255) * (1 - tx) + (b shr sh and 255) * tx) * (1 - ty) + ((c shr sh and 255) * (1 - tx) + (d shr sh and 255) * tx) * ty
                    px = px or ((v + 0.5f).toInt().coerceIn(0, 255) shl sh)
                }
                out[oy * ow + ox] = px
            }
        }
        return out
    }

    /** Area-average resize to a smaller size (each output pixel = the mean of what it covers). */
    internal fun areaDown(src: IntArray, w: Int, h: Int, ow: Int, oh: Int): IntArray {
        fun weights(n: Int, on: Int): List<List<Pair<Int, Float>>> = List(on) { o ->
            val l = o.toFloat() * n / on; val r = (o + 1f) * n / on
            (l.toInt() until min(n, kotlin.math.ceil(r).toInt())).map { i -> i to (min(r, i + 1f) - max(l, i.toFloat())) }
        }
        val wx = weights(w, ow); val wy = weights(h, oh)
        val out = IntArray(ow * oh)
        for (oy in 0 until oh) for (ox in 0 until ow) {
            var r = 0f; var g = 0f; var b = 0f; var t = 0f
            for ((y, fy) in wy[oy]) for ((x, fx) in wx[ox]) {
                val c = src[y * w + x]; val k = fx * fy
                r += (c shr 16 and 255) * k; g += (c shr 8 and 255) * k; b += (c and 255) * k; t += k
            }
            out[oy * ow + ox] = (0xFF shl 24) or ((r / t + 0.5f).toInt() shl 16) or ((g / t + 0.5f).toInt() shl 8) or (b / t + 0.5f).toInt()
        }
        return out
    }
}
