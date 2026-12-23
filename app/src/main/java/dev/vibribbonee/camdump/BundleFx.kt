package dev.vibribbonee.camdump

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** What several photos travel in together: one thing that swallows them all. [wide] and [high] = how much bigger than a photo. */
enum class Bundle(val wide: Float, val high: Float) {
    ENVELOPE(1.3f, 1.3f), PACKAGE(1.4f, 1.4f), MAILER(1.4f, 1.95f);
    companion object {
        fun of(count: Int) = when { count > 20 -> MAILER; count > 10 -> PACKAGE; else -> ENVELOPE }
        /** How crammed it is with [count] photos: 0 = flat .. 1 = bursting. */
        fun stuffed(count: Int) = when (of(count)) { ENVELOPE -> (count - 1) / 9f; PACKAGE -> (count - 7) / 13f; MAILER -> (count - 19) / 11f }.coerceIn(0f, 1f)
    }
}

/**
 * When things happen to a bundle being filled: it pops up with its mouth down, the photos hop in from below one after
 * another ([STEP] apart, [IN] each), it closes, turns over and is ready to go. Arriving is the same backwards.
 */
internal object BundleTime {
    const val STEP = 90f
    const val IN = 460f
    /** From the last photo setting off. */
    const val CLOSE = 500f
    /** How long it takes to shut: slow enough to see the flap come over. */
    const val SHUT = 280f
    const val TURN = 790f
    const val READY = 960f
    fun swallowed(k: Int) = k * STEP + IN
}

/** Photos in an open bundle stick out of its mouth, fanned: how far photo [i] of [n] does (the ones behind further), and how far aside it sits. */
internal fun peek(i: Int, n: Int, h: Float) = h * (0.18f + (0.12f + 0.024f * n.coerceAtMost(9)) * i / (n - 1).coerceAtLeast(1))
internal fun fan(i: Int, n: Int, w: Float) = if (n < 2) 0f else w * 0.13f * listOf(-1f, 0.9f, 0f, -0.55f, 0.5f)[i % 5]
/** 1 = sticking out .. 0 = tucked in, just before it shuts. */
private fun showing(gt: Float) = 1f - ((gt - BundleTime.CLOSE + 150f) / 140f).coerceIn(0f, 1f)

/** Where a photo is (its middle) on its way from [home] into [mouth] (the opening's middle), [f] 0..1: it hops under it, then straight up until only [out] of it sticks out. */
internal fun hopIn(home: Offset, mouth: Offset, h: Float, f: Float, out: Float): Offset {
    val under = mouth + Offset(0f, h * 0.62f)
    if (f >= UNDER) { val u = ((f - UNDER) / (1f - UNDER)).coerceIn(0f, 1f); return under - Offset(0f, u * u * (h * 1.12f - out)) }
    val g = (f / UNDER).let { it * it * (3f - 2f * it) }; val v = 1f - g
    val c = Offset(home.x + (under.x - home.x) * 0.3f, minOf(home.y, under.y) - h * 0.35f)
    return Offset(v * v * home.x + 2 * v * g * c.x + g * g * under.x, v * v * home.y + 2 * v * g * c.y + g * g * under.y)
}

/** The same with the opening on top: up in an arc, a moment above it, and down in. */
internal fun jumpIn(home: Offset, mouth: Offset, h: Float, f: Float, out: Float): Offset {
    val over = mouth - Offset(0f, h * 0.72f)
    if (f >= OVER) { val u = ((f - OVER) / (1f - OVER)).coerceIn(0f, 1f); return over + Offset(0f, u * u * (h * 1.22f - out)) }
    val g = (f / OVER).let { 1f - (1f - it) * (1f - it) }; val v = 1f - g
    val c = Offset(home.x + (over.x - home.x) * 0.45f, minOf(home.y, over.y) - h * 0.45f)
    return Offset(v * v * home.x + 2 * v * g * c.x + g * g * over.x, v * v * home.y + 2 * v * g * c.y + g * g * over.y)
}
/** How far along a jump is over the opening: up to there it's in front of the bundle, then it's in it. */
private const val OVER = 0.68f
/** The same for [hopIn]: how far along it's right under the opening. */
private const val UNDER = 0.7f

/**
 * A bundle at [pos] ([w] × [h]), all in whole cells. [open] 0 = shut .. 1 = mouth wide open; [down] = the mouth is at the
 * bottom. [full] 0..1 = how far it bulges. [front] = an envelope's address side, not its flap side: tipping over shows
 * the other side. [inside] draws what's half in the mouth: over its back, behind its front.
 */
internal fun DrawScope.drawBundle(kind: Bundle, shades: List<Color>, pos: Offset, w: Float, h: Float, cell: Float,
                                  open: Float, down: Boolean, full: Float, front: Boolean = false,
                                  /** The Player look builds it out of blocks: 0..1 as they fly together, and [apart] as they fly off again. */
                                  built: Float = 1f, apart: Float = 0f, inside: DrawScope.() -> Unit = {}) {
    // The Player look: made of glass blocks (it grows a little as it fills).
    if (FxLook.glass) { drawBlockBundle(kind, pos, w, h, open, down, full, front, shades[0].alpha, built, apart, inside); return }
    if (FxLook.soft) { drawSoftBundle(kind, pos, w, h, open, down, full, front, shades[0].alpha, inside); return }
    val paper = shades[0]; val light = shades[1]; val mid = shades[2]; val ink = shades[3]
    val cols = (w / cell).roundToInt().coerceAtLeast(4); val rows = (h / cell).roundToInt().coerceAtLeast(3)
    // Drawn with the mouth on top (row 0); mirrored when it's at the bottom. One piece per call: cheap, however big.
    fun part(x0: Int, y0: Int, x1: Int, y1: Int, c: Color) {
        if (x1 <= x0 || y1 <= y0) return
        val y = if (down) rows - y1 else y0
        drawRect(c, Offset(pos.x + x0 * cell, pos.y + y * cell), Size((x1 - x0) * cell, (y1 - y0) * cell))
    }
    val c2 = cols / 2
    /** A bulge of [part] of its width when it's crammed, less when it isn't: the same shape at every size. */
    fun by(part: Float) = (full * part * cols).roundToInt()
    /** The outline of a box that bulges [side] cells sideways, [top] up and [bottom] down: half its width at row [y], 0 outside it. */
    fun swell(y: Int, side: Int, top: Int, bottom: Int): Int = when {
        y < -top || y >= rows + bottom -> 0
        y < 0 -> (c2 * 0.94f * sqrt(1f - (-y / (top + 1f)).let { it * it })).toInt()
        y >= rows -> (c2 * 0.94f * sqrt(1f - ((y - rows + 1) / (bottom + 1f)).let { it * it })).toInt()
        else -> c2 + (side * sqrt(sin(PI.toFloat() * (y + 0.5f) / rows))).roundToInt()
    }
    /** Fills that outline: ink around, [fill] inside. */
    fun swollen(side: Int, top: Int, bottom: Int, fill: Color) { for (y in -top until rows + bottom) {
        val e = swell(y, side, top, bottom); val i = minOf(swell(y - 1, side, top, bottom), swell(y + 1, side, top, bottom), e - 1)
        part(c2 - e, y, c2 + e, y + 1, ink); part(c2 - i, y, c2 + i, y + 1, fill)
    } }
    /** Too much in it: corners of photos stick out at the top, behind the front. */
    fun corners(up: Int) { if (open <= 0f && full > 0.7f) {
        part(c2 * 3 / 10, -up - by(0.05f), c2, 1, ink); part(c2 * 3 / 10 + 1, -up - by(0.05f) + 1, c2 - 1, 1, paper)
        part(c2 * 11 / 10, -up - by(0.03f), c2 * 17 / 10, 1, ink); part(c2 * 11 / 10 + 1, -up - by(0.03f) + 1, c2 * 17 / 10 - 1, 1, mid)
    } }
    /**
     * An envelope's flap, [tall] of its height and [tip] of its width at the end. It turns over its hinge, the top edge:
     * standing up behind (its inside showing), edge on, then over the front ([outside], over its [shadow]). Halfway it's
     * closest, so it looks bigger, tip and all. Gives how many cells of it show.
     */
    fun flap(out: Boolean, tall: Float, tip: Float, outside: Color, shadow: Color, glue: Boolean = false): Int {
        val turned = PI.toFloat() * (1f - open)
        val n = (rows * tall * abs(cos(turned)) * (1f + 0.3f * sin(turned))).toInt()
        val end = (c2 * (tip + (1f - tip) * 0.38f * sin(turned))).toInt() + 1
        // Its corners are cut off a little.
        fun half(y: Int) = (c2 - (c2 - end) * y / n.coerceAtLeast(1) - (3 - (n - y)).coerceAtLeast(0)).coerceAtLeast(1)
        for (y in 0 until n) {
            val h2 = half(y); val r = if (out) -1 - y else y
            // Its shadow on the front while it's still above it (it never lies flat on a full one).
            if (!out && (open > 0f || full > 0.5f)) part(c2 - h2 + 1, r + 2, c2 + h2 - 1, r + 3, shadow)
            val edge = if (y == n - 1) h2 else (h2 - half(y + 1)).coerceIn(1, 2)
            part(c2 - h2, r, c2 + h2, r + 1, ink); if (out || y > 0) part(c2 - h2 + edge, r, c2 + h2 - edge, r + 1, if (out) mid else outside)
            if (glue && out && y in n * 66 / 100..n * 84 / 100) part(c2 - h2 + 5, r, c2 + h2 - 5, r + 1, paper)
        }
        return n
    }
    /** An envelope's front in [fill], open at the top down to row [dip]: [gap] is half the opening's width at a row. */
    fun mouth(side: Int, sag: Int, dip: Int, fill: Color, gap: (Int) -> Int) { for (y in 0 until rows + sag) {
        val e = swell(y, side, 0, sag); val f = minOf(swell(y + 1, side, 0, sag), e - 1)
        val l = c2 - gap(y); val rt = c2 + gap(y); val lu = c2 - gap((y - 1).coerceAtLeast(0)); val ru = c2 + gap((y - 1).coerceAtLeast(0))
        part(c2 - e, y, l, y + 1, ink); part(rt, y, c2 + e, y + 1, ink)
        part(c2 - f, y, if (y > dip) c2 else minOf(lu, l - 1), y + 1, fill); part(if (y > dip) c2 else maxOf(ru, rt + 1), y, c2 + f, y + 1, fill)
    } }
    /** The address and a stamp, on an envelope's plain side; the mailer has its address on a label. */
    fun address(label: Boolean) {
        val lx = cols * 16 / 100; val ly = rows * 44 / 100; val lw = cols * 46 / 100; val lh = rows * (if (label) 26 else 32) / 100
        if (label) { part(lx, ly, lx + lw, ly + lh, ink); part(lx + 1, ly + 1, lx + lw - 1, ly + lh - 1, paper) }
        for (k in 0 until 3) { val y = ly + lh * (k + 1) / 4; part(lx + 4, y, lx + lw * (if (k == 1) 60 else 85) / 100, y + 1, if (label) mid else ink) }
        val sw = cols * 15 / 100; val sx = cols * 76 / 100; val sy = rows * 10 / 100
        part(sx, sy, sx + sw, sy + sw, ink); part(sx + 1, sy + 1, sx + sw - 1, sy + sw - 1, paper); part(sx + 3, sy + 3, sx + sw - 3, sy + sw - 3, mid)
    }
    if (front && kind != Bundle.PACKAGE) {
        val mailer = kind == Bundle.MAILER
        swollen(by(if (mailer) 0.058f else 0.065f), 0, by(0.045f), if (mailer) light else paper)
        address(mailer)
        return
    }
    when (kind) {
        Bundle.ENVELOPE -> {
            // Like a real one: the back with its flap, what's in it, then a front that dips in a V between the two side folds.
            val side = by(0.065f); val sag = by(0.045f)
            val dip = (rows * 0.52f).toInt().coerceAtLeast(1)
            /** Half the width of the V at row [y]; it ends in a small flat bit. */
            fun gap(y: Int) = if (y >= dip) 0 else (c2 * (1f - y / dip.toFloat())).toInt().coerceAtLeast(c2 / 12)
            if (open > 0.5f) flap(true, 0.64f, 0.09f, paper, light)
            corners(0)
            swollen(side, 0, sag, mid)
            if (open > 0f) inside()
            mouth(side, sag, dip, paper, ::gap)
            // The bottom fold: from the corners up to the V.
            for (y in dip + 1 until rows) { val x = c2 * (rows - y) / (rows - dip); part(x - 1, y, x + 1, y + 1, light); part(cols - x - 1, y, cols - x + 1, y + 1, light) }
            if (open < 0.5f) {
                val tall = flap(false, 0.64f, 0.09f, paper, light)
                // Sealed: a sticker over the tip.
                if (open <= 0f) { val e = (cols / 14).coerceAtLeast(2); val sy = tall - e
                    part(c2 - e, sy - e + 1, c2 + e, sy + e - 1, ink); part(c2 - e + 1, sy - e, c2 + e - 1, sy + e, ink); part(c2 - e + 1, sy - e + 1, c2 + e - 1, sy + e - 1, light) }
            }
        }
        Bundle.PACKAGE -> {
            val tall = (rows * 0.26f * open).toInt()
            // Two lids standing out of the mouth, leaning apart.
            for (y in 0 until tall) { val lean = y / 2; val r = -1 - y
                part(-lean, r, c2 - 1 - lean, r + 1, if (y == tall - 1) ink else mid); part(-lean, r, -lean + 1, r + 1, ink); part(c2 - 2 - lean, r, c2 - 1 - lean, r + 1, ink)
                part(c2 + 1 + lean, r, cols + lean, r + 1, if (y == tall - 1) ink else mid); part(c2 + 1 + lean, r, c2 + 2 + lean, r + 1, ink); part(cols + lean - 1, r, cols + lean, r + 1, ink)
            }
            inside()
            // Its sides, lid and bottom bow out; at the end it's only shut thanks to more tape.
            val side = by(0.052f); val lid = by(0.06f * (1f - open)); val sag = by(0.026f)
            corners(lid)
            swollen(side, lid, sag, light)
            // An address label on the one side (upside down you see the other), and the tape once it's shut.
            val lx = cols * 5 / 9; val ly = rows * 6 / 10
            if (!down) {
                part(lx, ly, cols - 4, rows - 4, ink); part(lx + 1, ly + 1, cols - 5, rows - 5, paper)
                part(lx + 3, ly + 3, cols - 8, ly + 4, mid); part(lx + 3, ly + 6, cols - 11, ly + 7, mid)
            }
            if (open <= 0f) { val tw = (cols / 7).coerceAtLeast(2); part(c2 - tw / 2 - 1, 1 - lid, c2 + tw / 2 + 1, rows * 4 / 10 + 1, ink); part(c2 - tw / 2, 1 - lid, c2 + tw / 2, rows * 4 / 10, paper)
                if (full > 0.6f) for (k in 0 until if (full > 0.9f) 2 else 1) { val y = rows * (22 + 22 * k) / 100; val e = swell(y, side, lid, sag) - 1
                    part(c2 - e, y - 1, c2 + e, y + tw / 2 + 1, ink); part(c2 - e, y, c2 + e, y + tw / 2, paper) } }
        }
        Bundle.MAILER -> {
            // A tall cardboard mailer: the back with a short flap (glue on it), what's in it, then a front whose mouth
            // sits a little lower between its two side folds.
            val side = by(0.058f); val sag = by(0.045f)
            val fold = (cols * 8 / 100).coerceAtLeast(2); val dip = (rows * 7 / 100).coerceAtLeast(1)
            if (open > 0.5f) flap(true, 0.26f, 0.94f, light, mid, glue = true)
            swollen(side, 0, sag, mid)
            if (open > 0f) inside()
            mouth(side, sag, dip, light) { y -> if (y >= dip) 0 else c2 - fold * y / dip }
            for (x in listOf(fold, cols - fold - 1)) part(x, dip + 1, x + 1, rows - 1, mid)
            if (open < 0.5f) flap(false, 0.26f, 0.94f, light, mid)
        }
    }
}

/**
 * The bundle filling up, its top left at [hold]: [gt] ms since the last photo set off, [t] since the first. [homes] are
 * the photos' middles. Until [BundleTime.READY]; then it's shut, right way up and fully [full]. [upright]: it stands the right
 * way up all along, and the photos jump in from above.
 */
internal fun DrawScope.drawFilling(kind: Bundle, shades: List<Color>, pics: List<ImageBitmap>, homes: List<Offset?>, photo: Size,
                                   hold: Offset, w: Float, h: Float, cell: Float, t: Float, gt: Float, full: Float, upright: Boolean = false) {
    fun snap(v: Float) = fxSnap(v, cell)
    val n = pics.size
    val eaten = (0 until n).count { t >= BundleTime.swallowed(it) }
    // A gulp: shorter and fatter for a moment.
    val since = if (eaten == 0) 999f else t - BundleTime.swallowed(eaten - 1)
    val gulp = if (since < 130f) sin(PI.toFloat() * since / 130f) else 0f
    val pop = if (t < 180f) { val u = t / 180f; if (u < 0.7f) 0.3f + 1.1f * u else 1.07f - 0.07f * (u - 0.7f) / 0.3f } else 1f
    val turn = if (upright) 0f else ((gt - BundleTime.TURN) / (BundleTime.READY - BundleTime.TURN)).coerceIn(0f, 1f)
    val ww = snap(w * pop * (1f + 0.10f * gulp)).coerceAtLeast(6 * cell)
    val hh = snap(h * pop * (1f - 0.12f * gulp) * abs(cos(PI.toFloat() * turn))).coerceAtLeast(3 * cell)
    val at = Offset(snap(hold.x + (w - ww) / 2f), snap(hold.y + (h - hh) * if (upright) 1f else 0.5f))
    val mouth = Offset(at.x + ww / 2f, if (upright) at.y else at.y + hh)
    val way = if (upright) OVER else UNDER
    fun along(i: Int) = ((t - i * BundleTime.STEP) / BundleTime.IN).coerceIn(0f, 1f)
    fun spot(i: Int, home: Offset) = mouth.plus(Offset(fan(i, n, photo.width), 0f)).let { m -> val out = peek(i, n, photo.height) * showing(gt)
        if (upright) jumpIn(home, m, photo.height, along(i), out) else hopIn(home, m, photo.height, along(i), out) }
    drawBundle(kind, shades, at, ww, hh, cell, open = 1f - ((gt - BundleTime.CLOSE) / BundleTime.SHUT).coerceIn(0f, 1f), down = !upright && turn < 0.5f, full = full * eaten / n, front = turn >= 0.5f) {
        // In an envelope you see them until the flap's over; a box hides them once they're down.
        if (kind != Bundle.PACKAGE || showing(gt) > 0f) for (i in n - 1 downTo 0) {
            if (along(i) < way) continue
            drawPhoto(pics[i], spot(i, homes[i] ?: continue), photo, cell, shades[3])
        }
    }
    // On the way to its opening they pass in front of it: only what's gone in is behind the front.
    for (i in n - 1 downTo 0) if (along(i) < way) drawPhoto(pics[i], spot(i, homes[i] ?: continue), photo, cell, shades[3])
}

/** A photo with its middle at [c], on whole cells, with a hard shadow. */
internal fun DrawScope.drawPhoto(pic: ImageBitmap, c: Offset, sz: Size, cell: Float, ink: Color, grow: Float = 1f) {
    if (FxLook.soft) { softPrint(pic, c - Offset(sz.width / 2f, sz.height / 2f), sz); return }
    if (FxLook.glass) { glassPrint(pic, androidx.compose.ui.geometry.Rect(c - Offset(sz.width / 2f, sz.height / 2f), sz), fit = true, grow = grow); return }
    val x = kotlin.math.round((c.x - sz.width / 2f) / cell) * cell; val y = kotlin.math.round((c.y - sz.height / 2f) / cell) * cell
    drawRect(ink.copy(alpha = 0.25f), Offset(x + cell, y + cell), sz)
    drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(x.toInt(), y.toInt()), IntSize(sz.width.toInt(), sz.height.toInt()), filterQuality = FilterQuality.Low)
}

/** How several photos get into their bundle (Settings → Effects → Several at once). Stored by ordinal: add at the end. */
enum class BundleLook(val label: String) { SCOOP("Scoop"), GULP("Gulp"), HOP("Hop in") }

/**
 * The scoop: the bundle swoops up from below the screen with its mouth open upwards, leaning towards the photos it's
 * passing, and takes each one in as it goes by ([homes] = their middles), then ends up at [hold] (its top left).
 */
internal class Scoop(val homes: List<Offset>, val photo: Size, val w: Float, val h: Float, val screen: Size, val hold: Offset) {
    private fun smooth(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    private val start = screen.height + h * 0.7f
    /** Its mouth's height at [t] ms. */
    fun top(t: Float) = start + (hold.y - start) * smooth(t / TRAVEL)
    /** The photos row by row, lowest first; next to each other they're lifted a little apart, so they go in one by one. */
    private val rows: List<List<Int>> = homes.indices.sortedByDescending { homes[it].y }.fold(mutableListOf<MutableList<Int>>()) { l, i ->
        if (l.isNotEmpty() && homes[l.last()[0]].y - homes[i].y < photo.height / 2) l.last() += i else l += mutableListOf(i); l
    }
    private val lifted = FloatArray(homes.size).also { a ->
        for (r in rows) r.sortedBy { homes[it].x }.forEachIndexed { n, i -> a[i] = (homes[i].y - n * photo.height * 0.4f).coerceAtLeast(hold.y + h * 0.55f) }
    }
    private val stops = rows.map { r -> r.map { lifted[it] }.average().toFloat() to r.map { homes[it].x }.average().toFloat() } + (hold.y to hold.x + w / 2f)
    /** Its middle at [t]: over the row it's passing, on to the next. */
    fun middle(t: Float): Float {
        val y = top(t)
        val n = stops.indexOfFirst { it.first < y }
        if (n < 0) return stops.last().second
        if (n == 0) return stops[0].second
        val (y0, x0) = stops[n - 1]; val (y1, x1) = stops[n]
        return x0 + (x1 - x0) * smooth((y0 - y) / (y0 - y1).coerceAtLeast(1f))
    }
    private fun whenAt(y: Float): Float { var t = 0f; while (t < TRAVEL && top(t) > y) t += 4f; return t }
    private val reached = FloatArray(homes.size) { whenAt(lifted[it] + photo.height / 2) }
    /** When each photo is in: from then on it rides along, its edge sticking out. */
    val inAt = FloatArray(homes.size) { whenAt(lifted[it] - photo.height / 2 + peek(it, homes.size, photo.height)) }
    // Ones at the bottom are reached sooner than a slide takes: theirs is shorter, so nothing jumps at the start.
    private fun slide(i: Int) = minOf(SLIDE, reached[i]).coerceAtLeast(1f)
    /** Whether the opening has reached photo [i] by [t]: until then it's in front of the bundle, not in it. */
    fun entering(i: Int, t: Float) = t >= reached[i]
    /** When photo [i] leaves its spot. */
    fun leaves(i: Int) = reached[i] - slide(i)
    /** In the bundle at [t]: photo [i] of [n], riding along; [show] 1 = sticking out .. 0 = tucked in. */
    fun riding(i: Int, n: Int, t: Float, show: Float) = Offset(middle(t) + fan(i, n, photo.width), top(t) + photo.height / 2 - peek(i, n, photo.height) * show)
    /** Where photo [i] is (its middle), having left from [home]. */
    fun at(i: Int, home: Offset, t: Float, cell: Float, show: Float = 1f): Offset {
        val n = homes.size; val x = middle(t) + fan(i, n, photo.width)
        if (t >= inAt[i]) return riding(i, n, t, show)
        val f = smooth((t - leaves(i)) / slide(i))
        return Offset(home.x + (x - home.x) * f, home.y + (lifted[i] - home.y) * f - sin(PI.toFloat() * f) * 3 * cell)
    }
    companion object {
        const val TRAVEL = 1000f; private const val SLIDE = 240f
        /** From further up the page: when the [k]th drops, and how long it falls. */
        const val DROP = 260f
        fun late(k: Int) = TRAVEL - 120f + k * 120f
    }
}

/**
 * The [scoop] at [t] ms; [gt] as in [drawFilling]: it shuts from [BundleTime.CLOSE]. [from] = where each photo left from
 * (null: not yet, its tile still has it). [riders] are some of the [below] that were in it already, [late] some of the
 * [above] that drop in from over the screen once it's up.
 */
internal fun DrawScope.drawScoop(kind: Bundle, scoop: Scoop, shades: List<Color>, pics: List<ImageBitmap>, from: (Int) -> Offset?,
                                 riders: List<ImageBitmap>, late: List<ImageBitmap>, below: Int, above: Int, cell: Float, t: Float, gt: Float, full: Float) {
    fun snap(v: Float) = fxSnap(v, cell)
    val eaten = scoop.inAt.count { t >= it }
    val since = scoop.inAt.filter { t >= it }.maxOrNull()?.let { t - it } ?: 999f
    // Each one that drops in makes it sag; at the top it bobs once.
    val sag = if (since < 130f) sin(PI.toFloat() * since / 130f) else 0f
    val bob = ((t - Scoop.TRAVEL) / 160f).let { if (it in 0f..1f) sin(PI.toFloat() * it) else 0f }
    val ww = snap(scoop.w * (1f + 0.08f * sag + 0.05f * bob)); val hh = snap(scoop.h * (1f - 0.09f * sag - 0.07f * bob)).coerceAtLeast(3 * cell)
    val at = Offset(snap(scoop.middle(t) - ww / 2f), snap(scoop.top(t) + scoop.h - hh))
    val dropped = late.indices.count { t >= Scoop.late(it) + Scoop.DROP }
    val share = (below + eaten + if (late.isEmpty()) 0f else above * dropped / late.size.toFloat()) / (below + pics.size + above)
    drawBundle(kind, shades, at, ww, hh, cell, open = 1f - ((gt - BundleTime.CLOSE) / BundleTime.SHUT).coerceIn(0f, 1f), down = false, full = full * share) {
        // In the bag they sag and bob along with its mouth.
        val dip = at.y - scoop.top(t)
        val show = showing(gt)
        if (kind == Bundle.PACKAGE && show <= 0f) return@drawBundle
        riders.forEachIndexed { k, pic -> drawPhoto(pic, scoop.riding(k + 1, 4, t, show) + Offset(0f, dip), scoop.photo, cell, shades[3]) }
        for (i in pics.indices.reversed()) { if (!scoop.entering(i, t)) continue; val home = from(i) ?: continue
            drawPhoto(pics[i], scoop.at(i, home, t, cell, show).let { if (t >= scoop.inAt[i]) it + Offset(0f, dip) else it }, scoop.photo, cell, shades[3]) }
        late.forEachIndexed { k, pic ->
            val f = (t - Scoop.late(k)) / Scoop.DROP; if (f < 0f) return@forEachIndexed
            val rest = scoop.riding(k, 3, t, show) + Offset(0f, dip); val g = f.coerceAtMost(1f).let { it * it }
            drawPhoto(pic, Offset(rest.x, -scoop.photo.height + (rest.y + scoop.photo.height) * g), scoop.photo, cell, shades[3])
        }
    }
    for (i in pics.indices.reversed()) { if (scoop.entering(i, t)) continue; drawPhoto(pics[i], scoop.at(i, from(i) ?: continue, t, cell), scoop.photo, cell, shades[3]) }
}
