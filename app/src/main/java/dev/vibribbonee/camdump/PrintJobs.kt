package dev.vibribbonee.camdump

import java.io.ByteArrayOutputStream
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** The printers GBCam can talk to. All three listen on raw TCP port 9100 and announce `_pdl-datastream._tcp`. */
/**
 * How fast it prints, only for GBCam's own jobs (it goes along with each job; the printer's settings stay as they are).
 * Slower gives the dots more time: cleaner and a little darker. Stored by ordinal: add at the end.
 */
enum class PrintSpeed(val label: String) { NORMAL("Normal"), SLOW("Slow"), FAST("Fast") }

enum class PrinterModel(val label: String, val mdnsTy: String) {
    QL("Brother QL-710W", "ql-710w"),
    PT("Brother PT-E550W", "pt-e550w"),
    EPSON("Epson TM-T70II", "tm-t70ii");

    /** Without the maker, for chips. */
    val short get() = label.substringAfter(' ')

    /** The speeds it can be told, its usual one first. The QL knows quality first or speed first; the PT has no choice. */
    val speeds: List<PrintSpeed> get() = when (this) {
        QL -> listOf(PrintSpeed.SLOW, PrintSpeed.FAST)
        PT -> emptyList()
        EPSON -> listOf(PrintSpeed.NORMAL, PrintSpeed.SLOW, PrintSpeed.FAST)
    }
    val media: List<PrintMedia> get() = when (this) {
        QL -> QlMedia.all
        PT -> PtTape.all
        EPSON -> ReceiptPaper.all
    }

    companion object {
        fun fromTy(ty: String?, name: String): PrinterModel? {
            val s = ((ty ?: "") + " " + name).lowercase()
            return entries.firstOrNull { s.contains(it.mdnsTy) }
        }
    }
}

sealed interface PrintMedia { val id: String; val label: String }

/** Brother DK media. Dots at 300 dpi; numbers from brother_ql's label table (GPL-3.0). */
data class QlMedia(
    override val id: String, val widthMm: Int, val lengthMm: Int,
    val printableW: Int, val printableH: Int, val offsetR: Int, val feedMargin: Int,
) : PrintMedia {
    val endless get() = lengthMm == 0
    override val label get() = if (endless) "${widthMm} mm roll" else "${widthMm}×${lengthMm} mm labels"

    companion object {
        val all = listOf(
            QlMedia("62", 62, 0, 696, 0, 12, 35),
            QlMedia("54", 54, 0, 590, 0, 0, 35),
            QlMedia("50", 50, 0, 554, 0, 12, 35),
            QlMedia("38", 38, 0, 413, 0, 12, 35),
            QlMedia("29", 29, 0, 306, 0, 6, 35),
            QlMedia("12", 12, 0, 106, 0, 29, 35),
            QlMedia("62x100", 62, 100, 696, 1109, 12, 0),
            QlMedia("62x29", 62, 29, 696, 271, 12, 0),
            QlMedia("60x86", 60, 87, 672, 954, 18, 0),
            QlMedia("54x29", 54, 29, 598, 271, 60, 0),
            QlMedia("52x29", 52, 29, 578, 271, 0, 0),
            QlMedia("39x48", 39, 48, 425, 495, 6, 0),
            QlMedia("39x90", 38, 90, 413, 991, 12, 0),
            QlMedia("29x90", 29, 90, 306, 991, 6, 0),
            QlMedia("29x42", 29, 42, 306, 425, 6, 0),
            QlMedia("23x23", 23, 23, 202, 202, 42, 0),
            QlMedia("17x87", 17, 87, 165, 956, 0, 0),
            QlMedia("17x54", 17, 54, 165, 566, 0, 0),
        )
    }
}

/** P-touch TZe tape on the PT-E550W: 128 pins at 180 dpi; pins from the Brother raster spec (via ptouch, LGPL). */
data class PtTape(override val id: String, val widthMm: Int, val leftPins: Int, val printPins: Int) : PrintMedia {
    override val label get() = "$id mm tape"

    companion object {
        val all = listOf(
            PtTape("24", 24, 0, 128), PtTape("18", 18, 8, 112), PtTape("12", 12, 29, 70),
            PtTape("9", 9, 39, 50), PtTape("6", 6, 48, 32), PtTape("3.5", 4, 52, 24),
        )
    }
}

/** Receipt paper: 8 dots per mm. */
data class ReceiptPaper(override val id: String, override val label: String, val dots: Int) : PrintMedia {
    companion object {
        val all = listOf(ReceiptPaper("80", "80 mm paper", 576), ReceiptPaper("58", "58 mm paper", 416))
    }
}

/**
 * How a printer's output looks, for the print preview: paper and ink colour, how far a dot spreads into its
 * neighbours (0..0.25 each), and how blotchy dense areas are (0 = even). QL measured from test prints; Epson and
 * PT are stand-ins until theirs are photographed.
 */
data class ThermalProfile(val paper: Int, val ink: Int, val spread: Float, val blot: Float) {
    companion object {
        val QL = ThermalProfile(0xF6F6F3, 0x2A292B, 0.16f, 0.2f)
        val EPSON = QL
        val PT = QL
        fun of(model: PrinterModel?) = when (model) { PrinterModel.EPSON -> EPSON; PrinterModel.PT -> PT; else -> QL }
    }
}

/** A 1-bit picture: [ink] true = print a dot. */
class Dots(val w: Int, val h: Int, val ink: BooleanArray)

object PrintJobs {

    /**
     * Turns a Game Boy picture (any palette, with or without frame) into printer dots, the way the
     * Game Boy Printer did: every Game Boy pixel becomes a whole-dot block, and the four shades become
     * ordered-dither patterns. [maxW]/[maxH] is the space on the media (0 = unlimited).
     * [gamma] above 1 lightens the middle shades (thermal dots bleed, so patterns print darker than they are).
     */
    fun dither(argb: IntArray, w: Int, h: Int, maxW: Int, maxH: Int, gamma: Double = 1.0, grid: Boolean = false): Dots {
        var k = min(if (maxW > 0) maxW.toDouble() / w else Double.MAX_VALUE, if (maxH > 0) maxH.toDouble() / h else Double.MAX_VALUE)
        if (k >= 2) k = floor(k)                    // whole dots per pixel when there is room: every pixel the same size
        val ow = max(1, (w * k).toInt()); val oh = max(1, (h * k).toInt())
        val lum = DoubleArray(w * h) {
            val c = argb[it]; 0.2126 * ((c shr 16) and 255) + 0.7152 * ((c shr 8) and 255) + 0.0722 * (c and 255)
        }
        val lo = lum.min(); val hi = lum.max(); val range = max(1.0, hi - lo)
        val cell = k.toInt().coerceIn(1, 4)
        val matrix = when (cell) { 2 -> BAYER2; 3 -> DISPERSED3; else -> BAYER4 }
        val side = when (cell) { 2 -> 2; 3 -> 3; else -> 4 }
        val ink = BooleanArray(ow * oh)
        // LCD-style grid: a white line of one dot between Game Boy pixels, only when a pixel has dots to spare.
        val gridOn = grid && k >= GRID_MIN_DOTS
        // The grid is a dotted line on the last row and column of each pixel: every other dot stays white. A solid line
        // took 7 of 16 dots at 4 per pixel and printed pale; dotted still reads as a grid and keeps blacks dark.
        // The dots left carry the tone the gaps took away.
        val gridBoost = if (gridOn) 1.0 / (1.0 - (2 * k - 1) / 2.0 / (k * k)) else 1.0
        for (y in 0 until oh) {
            val sy = min(h - 1, (y / k).toInt())
            for (x in 0 until ow) {
                val sx = min(w - 1, (x / k).toInt())
                val dark = Math.pow((hi - lum[sy * w + sx]) / range, gamma) * gridBoost
                val t = (matrix[(y % side) * side + x % side] + 0.5) / (side * side)
                // The grid line is the last dot of each pixel, which also works when pixels are uneven (fill).
                val edge = gridOn && (x + y) % 2 == 0 && (((x + 1) / k).toInt() != sx || ((y + 1) / k).toInt() != sy)
                ink[y * ow + x] = dark > t && !edge
            }
        }
        return Dots(ow, oh, ink)
    }

    private val BAYER2 = intArrayOf(0, 2, 3, 1)
    private val DISPERSED3 = intArrayOf(0, 7, 3, 6, 5, 2, 4, 1, 8)
    private val BAYER4 = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

    /**
     * What [d] looks like on thermal paper, for the print preview (from photos of test prints): each dot spreads a
     * little into its neighbours (dot gain), dense areas come out blotchy, the ink is a deep grey, not black.
     */
    fun thermalLook(d: Dots, profile: ThermalProfile = ThermalProfile.QL, seed: Int = 1): IntArray {
        val w = d.w; val h = d.h
        fun ink(x: Int, y: Int) = if (x in 0 until w && y in 0 until h && d.ink[y * w + x]) 1f else 0f
        // Blotches: smooth noise over cells of 6 dots, so it reads as paper texture rather than grain.
        val cw = w / 6 + 2; val ch = h / 6 + 2
        val rnd = java.util.Random(seed.toLong())
        val noise = FloatArray(cw * ch) { rnd.nextFloat() }
        fun blot(x: Int, y: Int): Float {
            val fx = x / 6f; val fy = y / 6f; val ix = fx.toInt(); val iy = fy.toInt(); val tx = fx - ix; val ty = fy - iy
            fun n(a: Int, b: Int) = noise[(b.coerceAtMost(ch - 1)) * cw + a.coerceAtMost(cw - 1)]
            return (n(ix, iy) * (1 - tx) + n(ix + 1, iy) * tx) * (1 - ty) + (n(ix, iy + 1) * (1 - tx) + n(ix + 1, iy + 1) * tx) * ty
        }
        fun rgb(c: Int) = intArrayOf(c shr 16 and 255, c shr 8 and 255, c and 255)
        val paper = rgb(profile.paper); val dark = rgb(profile.ink)
        return IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val near = ink(x - 1, y) + ink(x + 1, y) + ink(x, y - 1) + ink(x, y + 1)
            var c = if (d.ink[i]) 1f else min(0.55f, near * profile.spread)
            // Where there's a lot of ink around, the tone wanders a little.
            if (near >= 2) c = (c * (1f - profile.blot / 2 + profile.blot * blot(x, y))).coerceIn(0f, 1f)
            val r = (paper[0] + (dark[0] - paper[0]) * c).toInt(); val g = (paper[1] + (dark[1] - paper[1]) * c).toInt()
            val bl = (paper[2] + (dark[2] - paper[2]) * c).toInt()
            (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
        }
    }

    const val DARKNESS_STEPS = 5

    /** One calibration row (160 × 24, grey shades): the step's number, the four shades, a fine checker. */
    fun calibrationRow(step: Int): IntArray {
        val w = 160; val h = 24
        val shades = intArrayOf(0xFFFFFFFF.toInt(), 0xFFAAAAAA.toInt(), 0xFF555555.toInt(), 0xFF000000.toInt())
        val px = IntArray(w * h) { shades[0] }
        fun set(x: Int, y: Int, s: Int) { if (x in 0 until w && y in 0 until h) px[y * w + x] = shades[s] }
        PixelFont.draw("$step", 4, 5, 2) { x, y -> set(x, y, 3) }
        for (i in 0 until 4) for (y in 2 until 22) for (x in 0 until 28) set(24 + i * 30 + x, y, i)
        for (x in 24 until 52) { set(x, 2, 3); set(x, 21, 3) }; for (y in 2 until 22) { set(24, y, 3); set(51, y, 3) }
        for (y in 2 until 22) for (x in 146 until 158) set(x, y, if ((x + y) % 2 == 0) 3 else 0)
        return px
    }

    /** What to look for, printed above the rows (black on white, so it reads the same at any darkness). */
    val CALIBRATE_GUIDE = listOf("PICK THE ROW WHERE ALL 4", "BOXES LOOK DIFFERENT:", "LIGHT GREY NOT WHITE,", "DARK GREY NOT BLACK.", "1 LIGHTEST - 5 DARKEST")
    const val GUIDE_H = 50

    /** The guide above the calibration rows: 160 × [GUIDE_H], [CALIBRATE_GUIDE] one line each. */
    fun calibrationGuide(): IntArray {
        val w = 160
        val px = IntArray(w * GUIDE_H) { 0xFFFFFFFF.toInt() }
        CALIBRATE_GUIDE.forEachIndexed { i, line ->
            PixelFont.draw(line, 2, 2 + i * 9, 1) { x, y -> if (x in 0 until w && y in 0 until GUIDE_H) px[y * w + x] = 0xFF000000.toInt() }
        }
        return px
    }

    /** The first calibration strip: the five darkness steps as calibration scales (row 3 = as built). */
    val CALIBRATE_FIRST: List<Double> get() = DARKNESS_GAMMA.map { it / DARKNESS_GAMMA[DARKNESS_DEFAULT - 1] }

    /** Calibration by hand, in steps either side of as built (0): plus is darker. */
    const val NUDGES = 12
    private const val NUDGE = 1.06
    fun nudged(n: Int): Double = if (n == 0) 1.0 else Math.pow(NUDGE, -n.toDouble())
    fun nudgeOf(scale: Double): Int = Math.round(-Math.log(scale) / Math.log(NUDGE)).toInt()

    /** The next strip when every row of [last] was too light ([darker]) or too dark: five steps further that way. */
    fun calibrateNext(last: List<Double>, darker: Boolean): List<Double> =
        if (darker) List(DARKNESS_STEPS) { last.min() * Math.pow(0.88, it + 1.0) }
        else List(DARKNESS_STEPS) { last.max() * Math.pow(1.14, it + 1.0) }.reversed()

    /** The strip on a page of [STRIP_W] × [STRIP_H]: a target in each corner ([StripPhoto] looks for them), the rows between them. */
    const val STRIP_W = 160
    const val STRIP_BAND = 12
    const val STRIP_H = STRIP_BAND * 2 + DARKNESS_STEPS * 24
    fun stripPage(): IntArray {
        val white = 0xFFFFFFFF.toInt(); val px = IntArray(STRIP_W * STRIP_H) { white }
        for (r in 0 until DARKNESS_STEPS) calibrationRow(r + 1).copyInto(px, (STRIP_BAND + r * 24) * STRIP_W)
        // Target: a ring of two around a square of four, with two of white between.
        for (x0 in intArrayOf(2, STRIP_W - 14)) for (y0 in intArrayOf(0, STRIP_H - 12)) for (y in 0 until 12) for (x in 0 until 12) {
            val edge = minOf(x, y, 11 - x, 11 - y); if (edge < 2 || edge >= 4) px[(y0 + y) * STRIP_W + x0 + x] = 0xFF000000.toInt()
        }
        return px
    }

    /** One row per scale in [scales], numbered 1.., one under the other (along the tape on a PT), each at the middle darkness. */
    fun calibration(media: PrintMedia, scales: List<Double> = CALIBRATE_FIRST): Dots {
        if (media is PtTape) {
            val rows = listOf(layout(calibrationGuide(), 160, GUIDE_H, media, DARKNESS_DEFAULT)) +
                scales.mapIndexed { i, sc -> layout(calibrationRow(i + 1), 160, 24, media, DARKNESS_DEFAULT, scale = sc) }
            val h = rows.maxOf { it.h }; val w = rows.sumOf { it.w }
            val ink = BooleanArray(w * h); var x0 = 0
            for (r in rows) { for (y in 0 until r.h) for (x in 0 until r.w) ink[y * w + x0 + x] = r.ink[y * r.w + x]; x0 += r.w }
            return Dots(w, h, ink)
        }
        // A cut label has just enough room for the strip; on a roll what to look for goes above it.
        val label = (media as? QlMedia)?.takeIf { !it.endless }
        val top = if (label == null) GUIDE_H else 0; val h = top + STRIP_H
        val page = (if (label == null) calibrationGuide() else IntArray(0)) + stripPage()
        val across = when (media) { is QlMedia -> media.printableW; is ReceiptPaper -> media.dots; is PtTape -> 0 }
        // The same page once per scale, and from each its own row: every row on the same dots as a photo would be.
        val all = scales.map { dither(page, STRIP_W, h, across, label?.printableH ?: 0, DARKNESS_GAMMA[DARKNESS_DEFAULT - 1] * it) }
        val w = all[0].w; val oh = all[0].h
        val d = Dots(w, oh, BooleanArray(w * oh) { i -> all[(((i / w) * h / oh - top - STRIP_BAND) / 24).coerceIn(0, all.lastIndex)].ink[i] })
        return when { label != null -> center(d, label.printableW, label.printableH); media is QlMedia -> center(d, across, oh + 48); else -> center(d, across, oh) }
    }

    /** The printer's job for [d] on [media]. */
    fun job(d: Dots, media: PrintMedia, speed: PrintSpeed = PrintSpeed.NORMAL): ByteArray = when (media) {
        is QlMedia -> brotherQl(d, media, best = speed != PrintSpeed.FAST)
        is PtTape -> brotherPt(d, media)
        is ReceiptPaper -> escPos(d, speed = speed)
    }

    /** Places [d] centred on a white canvas of [cw]×[ch]. */
    fun center(d: Dots, cw: Int, ch: Int): Dots {
        val out = BooleanArray(cw * ch)
        val ox = (cw - d.w) / 2; val oy = (ch - d.h) / 2
        for (y in 0 until d.h) for (x in 0 until d.w) {
            val tx = x + ox; val ty = y + oy
            if (tx in 0 until cw && ty in 0 until ch) out[ty * cw + tx] = d.ink[y * d.w + x]
        }
        return Dots(cw, ch, out)
    }

    /**
     * The screen look puts grain and shading over white paper too (border, text background). Anything closer to white
     * than to the light gray (0xAA) becomes clean white, so only the picture's own shades get dots.
     */
    fun cleanWhites(argb: IntArray, threshold: Int = 0xD4) {
        for (i in argb.indices) {
            val c = argb[i]
            val lum = (2126 * ((c shr 16) and 255) + 7152 * ((c shr 8) and 255) + 722 * (c and 255)) / 10000
            if (lum >= threshold) argb[i] = 0xFFFFFFFF.toInt()
        }
    }

    /** Cuts away columns at the left and right that are all white, keeping a small margin. */
    fun cropWhiteSides(argb: IntArray, w: Int, h: Int, margin: Int = 2): Pair<IntArray, Int> {
        val white = 0xFFFFFFFF.toInt()
        fun blank(x: Int) = (0 until h).all { argb[it * w + x] or 0xFF000000.toInt() == white }
        var l = 0; while (l < w - 1 && blank(l)) l++
        var r = w - 1; while (r > l && blank(r)) r--
        l = (l - margin).coerceAtLeast(0); r = (r + margin).coerceAtMost(w - 1)
        val cw = r - l + 1
        if (cw == w) return argb to w
        val out = IntArray(cw * h)
        for (y in 0 until h) System.arraycopy(argb, y * w + l, out, y * cw, cw)
        return out to cw
    }

    /** How many border pixels a framed picture may lose at each side: the frame is 16 wide around the 128-pixel photo. */
    const val MAX_TRIM = 16

    /**
     * Fill without stretching: one more dot per pixel, trimming the outer edge of the border so the picture still fits
     * the width the printer can reach. Only for framed pictures (160 wide), and never into the photo itself.
     * Returns the picture unchanged when that isn't possible.
     */
    fun trimToFill(argb: IntArray, w: Int, h: Int, maxW: Int, maxH: Int): Triple<IntArray, Int, Int> {
        if (w != 160 || maxW <= 0) return Triple(argb, w, h)
        val k = maxW / w + 1
        if (maxH > 0 && h * k > maxH) return Triple(argb, w, h)
        val keep = maxW / k
        val left = (w - keep) / 2
        if (left > MAX_TRIM || w - keep - left > MAX_TRIM) return Triple(argb, w, h)
        val out = IntArray(keep * h)
        for (y in 0 until h) System.arraycopy(argb, y * w + left, out, y * keep, keep)
        return Triple(out, keep, h)
    }

    /** The photo as it will come out of the printer, for a preview. */
    fun layout(argb: IntArray, w: Int, h: Int, media: PrintMedia, darkness: Int = DARKNESS_DEFAULT, grid: Boolean = false, fill: Boolean = false,
               /** A printer's calibration ([calibration]): scales every darkness step's curve, 1 = as built. */
               scale: Double = 1.0): Dots {
        val g = DARKNESS_GAMMA[(darkness - 1).coerceIn(0, DARKNESS_GAMMA.lastIndex)] * scale
        return when (media) {
            is QlMedia -> {
                val (argb, w, h) = if (fill) trimToFill(argb, w, h, media.printableW, if (media.endless) 0 else media.printableH) else Triple(argb, w, h)
                val margin = 24 // 2 mm white above and below on rolls
                if (media.endless) {
                    val d = dither(argb, w, h, media.printableW, 0, g, grid)
                    center(d, media.printableW, d.h + margin * 2)
                } else center(dither(argb, w, h, media.printableW, media.printableH, g, grid), media.printableW, media.printableH)
            }
            // On tape the picture runs along the tape: rows = tape width.
            is PtTape -> dither(argb, w, h, 0, media.printPins, g, grid).let { center(it, it.w + 8, media.printPins) }
            is ReceiptPaper -> (if (fill) trimToFill(argb, w, h, media.dots, 0) else Triple(argb, w, h)).let { (a, tw, th) -> dither(a, tw, th, media.dots, 0, g, grid) }.let { center(it, media.dots, it.h) }
        }
    }

    /** Print darkness steps 1 (lightest) to 5; the middle one makes up a little for thermal dot gain. */
    /** Dots per Game Boy pixel the grid needs: with fewer, the white lines would eat the picture. */
    const val GRID_MIN_DOTS = 4

    /** Whether [media] is big enough for the grid on a [w]-pixel-wide picture (160 with a frame). */
    fun gridFits(media: PrintMedia, w: Int = 160, h: Int = 144): Boolean = when (media) {
        is QlMedia -> min(media.printableW.toDouble() / w, if (media.endless) Double.MAX_VALUE else media.printableH.toDouble() / h) >= GRID_MIN_DOTS
        is PtTape -> media.printPins.toDouble() / h >= GRID_MIN_DOTS
        is ReceiptPaper -> media.dots.toDouble() / w >= GRID_MIN_DOTS
    }

    const val DARKNESS_DEFAULT = 3
    // Test prints on a QL (2026-12): 1.9 lost the light grey in the paper and 0.8 ran the dark grey into black,
    // so the ends are pulled in; 3 kept all four shades apart and stays the default.
    private val DARKNESS_GAMMA = doubleArrayOf(1.6, 1.4, 1.25, 1.1, 0.95)

    // ---------------------------------------------------------------- Brother QL raster (port of brother_ql)

    fun brotherQl(d: Dots, media: QlMedia, copies: Int = 1, best: Boolean = true): ByteArray {
        val rowBytes = 90; val pixelW = rowBytes * 8
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x1B, 0x69, 0x61, 0x01))       // ESC i a 1: raster mode
        out.write(ByteArray(200))                               // invalidate
        out.write(byteArrayOf(0x1B, 0x40))                      // ESC @
        out.write(byteArrayOf(0x1B, 0x69, 0x61, 0x01))
        repeat(copies) { copy ->
            out.write(byteArrayOf(0x1B, 0x69, 0x53))            // ESC i S: status
            // ESC i z: media type/width/length valid, recover on, quality before speed (0x40)
            out.write(byteArrayOf(0x1B, 0x69, 0x7A, (if (best) 0xCE else 0x8E).toByte(), if (media.endless) 0x0A else 0x0B, media.widthMm.toByte(), media.lengthMm.toByte()))
            out.write(le32(d.h)); out.write(byteArrayOf(0, 0))
            out.write(byteArrayOf(0x1B, 0x69, 0x4D, 0x40))      // ESC i M: auto cut
            out.write(byteArrayOf(0x1B, 0x69, 0x41, 0x01))      // ESC i A 1: cut every label
            out.write(byteArrayOf(0x1B, 0x69, 0x4B, 0x08))      // ESC i K: cut at end
            out.write(byteArrayOf(0x1B, 0x69, 0x64)); out.write(le16(media.feedMargin))
            out.write(byteArrayOf(0x4D, 0x02))                  // M 2: PackBits
            // The head is 720 dots; the label sits [offsetR] dots from the right, and rows are sent mirrored.
            val x0 = pixelW - d.w - media.offsetR
            for (y in 0 until d.h) {
                val row = ByteArray(rowBytes)
                for (x in 0 until d.w) if (d.ink[y * d.w + x]) {
                    val px = pixelW - 1 - (x0 + x)
                    if (px in 0 until pixelW) row[px / 8] = (row[px / 8].toInt() or (0x80 ushr (px % 8))).toByte()
                }
                val packed = packBits(row)
                out.write(byteArrayOf(0x67, 0x00, packed.size.toByte())); out.write(packed)
            }
            out.write(if (copy == copies - 1) 0x1A else 0x0C)
        }
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- Brother PT raster (port of ptouch)

    /** [d] rows are the tape width (top row = first print pin); columns run along the tape. */
    fun brotherPt(d: Dots, tape: PtTape, copies: Int = 1): ByteArray {
        val bytesPerLine = 16
        val out = ByteArrayOutputStream()
        out.write(ByteArray(200)); out.write(byteArrayOf(0x1B, 0x40))
        repeat(copies) { copy ->
            val last = copy == copies - 1
            val halfCut = copies > 1
            out.write(byteArrayOf(0x1B, 0x69, 0x61, 0x01))
            out.write(byteArrayOf(0x1B, 0x69, 0x7A, 0x86.toByte(), 0x00, tape.widthMm.toByte(), 0x00))
            out.write(le32(d.w)); out.write(byteArrayOf(0, 0))
            out.write(byteArrayOf(0x1B, 0x69, 0x4D, if (halfCut) 0x00 else 0x40))
            if (!halfCut) out.write(byteArrayOf(0x1B, 0x69, 0x41, 0x01))
            out.write(byteArrayOf(0x1B, 0x69, 0x4B, 0x0C))                // ESC i K: half cut, no chain (as ptouch)
            out.write(byteArrayOf(0x1B, 0x69, 0x64)); out.write(le16(14))   // 2 mm margin at 180 dpi
            out.write(byteArrayOf(0x4D, 0x02))
            for (x in 0 until d.w) {
                val line = ByteArray(bytesPerLine)
                for (y in 0 until min(d.h, tape.printPins)) if (d.ink[y * d.w + x]) {
                    val pin = tape.leftPins + y
                    line[pin / 8] = (line[pin / 8].toInt() or (0x80 ushr (pin % 8))).toByte()
                }
                if (line.all { it.toInt() == 0 }) out.write(0x5A)
                else { val p = packBits(line); out.write(0x47); out.write(le16(p.size)); out.write(p) }
            }
            out.write(if (last) 0x1A else 0x0C)
        }
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- ESC/POS raster (GS v 0)

    fun escPos(d: Dots, cut: Boolean = true, speed: PrintSpeed = PrintSpeed.NORMAL): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x1B, 0x40))
        out.write(byteArrayOf(0x1B, 0x61, 0x00))
        // GS ( K 50: speed level, until the next ESC @. Its length is in the command, so a printer without it skips it.
        if (speed != PrintSpeed.NORMAL) out.write(byteArrayOf(0x1D, 0x28, 0x4B, 0x02, 0x00, 0x32, if (speed == PrintSpeed.SLOW) 1 else 9))
        val rowBytes = (d.w + 7) / 8
        // Send in bands so printers with small buffers keep up.
        var y0 = 0
        while (y0 < d.h) {
            val bh = min(256, d.h - y0)
            out.write(byteArrayOf(0x1D, 0x76, 0x30, 0x00, (rowBytes and 255).toByte(), (rowBytes shr 8).toByte(), (bh and 255).toByte(), (bh shr 8).toByte()))
            val band = ByteArray(rowBytes * bh)
            for (y in 0 until bh) for (x in 0 until d.w) if (d.ink[(y0 + y) * d.w + x])
                band[y * rowBytes + x / 8] = (band[y * rowBytes + x / 8].toInt() or (0x80 ushr (x % 8))).toByte()
            out.write(band)
            y0 += bh
        }
        out.write(byteArrayOf(0x1B, 0x64, 0x04))               // feed 4 lines
        if (cut) out.write(byteArrayOf(0x1D, 0x56, 0x41, 0x32)) // partial cut after feeding
        if (speed != PrintSpeed.NORMAL) out.write(byteArrayOf(0x1B, 0x40)) // back to the printer's own speed for the next app
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- helpers

    /** TIFF PackBits. */
    fun packBits(src: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < src.size) {
            var run = 1
            while (i + run < src.size && run < 128 && src[i + run] == src[i]) run++
            if (run >= 2) {
                out.write(1 - run); out.write(src[i].toInt()); i += run
            } else {
                val start = i
                var n = 0
                while (i < src.size && n < 128) {
                    if (i + 1 < src.size && src[i + 1] == src[i] && (i + 2 >= src.size || src[i + 2] == src[i])) break
                    i++; n++
                }
                if (n == 0) { i++; n = 1 }
                out.write(n - 1); out.write(src, start, n)
            }
        }
        return out.toByteArray()
    }

    fun unpackBits(src: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(); var i = 0
        while (i < src.size) {
            val n = src[i++].toInt()
            if (n >= 0) { out.write(src, i, n + 1); i += n + 1 }
            else if (n != -128) { repeat(1 - n) { out.write(src[i].toInt()) }; i++ }
        }
        return out.toByteArray()
    }

    private fun le16(v: Int) = byteArrayOf((v and 255).toByte(), ((v shr 8) and 255).toByte())
    private fun le32(v: Int) = byteArrayOf((v and 255).toByte(), ((v shr 8) and 255).toByte(), ((v shr 16) and 255).toByte(), ((v shr 24) and 255).toByte())
}
