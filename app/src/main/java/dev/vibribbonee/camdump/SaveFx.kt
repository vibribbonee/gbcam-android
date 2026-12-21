package dev.vibribbonee.camdump

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.round
import kotlin.math.sin

/**
 * Saving to the phone (GB mode, Look & sound → Saving): an open folder slides up from the bottom edge, what's saved
 * drops into it (a print of the photo, several one after another, or a file for a backup) and hits: the
 * folder squashes, dust flies out, the print bounces, the front closes over it and it slides away. Whole grid cells,
 * palette colours; the photo itself is never rotated.
 */
object SaveFx {
    enum class Kind { PHOTO, BACKUP }
}

/** Look & sound → Saving. Stored by ordinal: add at the end. */
enum class SaveStyle(val label: String) {
    FOLDER("Folder"), PHONE("Phone"), DROP("Drop"), OFF("Off"), BOOK("Photo book");
    companion object { val shown = listOf(FOLDER, BOOK, PHONE, DROP, OFF) }
}

class Saving(val kind: SaveFx.Kind, val photos: List<CameraSave.Photo>, val style: SaveStyle = SaveStyle.FOLDER) {
    val done = CompletableDeferred<Unit>()
}

private const val UP = 220f
private const val DROP = 420f
private const val BUMP = 420f
/** Several: up to this many prints fall in, this long after each other. */
private const val MANY = 3
private const val NEXT = 150f
private const val AWAY = 240f

@Composable
fun SaveOverlay(vm: CamViewModel) {
    val s = vm.saving ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = remember(pal) { List(4) { Color(pal.argb(it)) } }
    var t by remember(s) { mutableFloatStateOf(0f) }
    val pics = remember(s, pal) { s.photos.distinctBy { it.pixels.contentHashCode() }.take(MANY).map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    val pic = pics.firstOrNull()
    // Only the folder takes them one by one; the phone and the drop show a stack.
    val items = if (s.style == SaveStyle.FOLDER && s.kind == SaveFx.Kind.PHOTO) pics.size.coerceAtLeast(1) else 1
    val drop = DROP + NEXT * (items - 1)
    val total = UP + drop + BUMP + AWAY
    LaunchedEffect(s) {
        val start = withFrameNanos { it }
        var dropped = false; var landed = 0
        while (t < total) {
            t = (withFrameNanos { it } - start) / 1_000_000f
            if (!dropped && t >= UP) { dropped = true; vm.sfx(Sfx.SWISH) }
            while (landed < items && t >= UP + DROP + NEXT * landed) { landed++; if (landed == items) vm.sendBonkSoft() else vm.sendHit() }
        }
        s.done.complete(Unit)
    }
    Box(Modifier.fillMaxSize().drawBehind {
        fun snap(v: Float) = round(v / cell) * cell
        val fw = snap(size.width * 0.34f); val fh = snap(fw * 0.62f)
        // The folder: up from below, a bump (squash) when the item lands, then back down.
        val rise = when {
            t < UP -> ease(t / UP)
            t < UP + drop + BUMP -> 1f
            // Dips up a little, then drops away.
            else -> ((t - UP - drop - BUMP) / AWAY).coerceIn(0f, 1f).let { 1f - it * it * (2.2f * it - 1.2f) }
        }
        val bt = t - UP - DROP
        val squash = if (bt in 0f..220f) sin(Math.PI.toFloat() * bt / 220f) else 0f
        // The picture's own shape (a panorama is wide or tall), no taller than the folder is wide.
        val shape = pic?.let { it.height.toFloat() / it.width } ?: (112f / 128f)
        val iw = snap(minOf(fw * if (shape < 0.6f) 0.8f else 0.62f, fw * 0.75f / shape)).coerceAtLeast(6 * cell); val ih = snap(iw * shape).coerceAtLeast(3 * cell)
        fun item(ix: Float, iy: Float, iw: Float, ih: Float, pic: androidx.compose.ui.graphics.ImageBitmap? = pics.firstOrNull()) = when {
            s.kind == SaveFx.Kind.BACKUP -> drawFile(Offset(ix + iw * 0.2f, iy), snap(iw * 0.6f), snap(iw * 0.66f), cell, shades)
            pic != null -> {
                if (items == 1 && s.photos.size > 1) drawRect(shades[1], Offset(ix + 2 * cell, iy - 2 * cell), Size(iw, ih + 2 * cell))
                drawRect(shades[0], Offset(ix - cell, iy - cell), Size(iw + 2 * cell, ih + 2 * cell))
                drawRect(shades[3], Offset(ix - cell, iy - cell), Size(iw + 2 * cell, cell))
                drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(ix.toInt(), iy.toInt()), IntSize(iw.toInt(), ih.toInt()),
                    filterQuality = FilterQuality.Low)
            }
            else -> {}
        }
        when (s.style) {
            SaveStyle.PHONE -> {
                // A pixel phone rises; the item falls in, shrinking onto its screen, which then shows it a beat.
                val pw = snap(fw * 0.62f); val ph = snap(pw * 1.7f)
                val px = snap(size.width / 2f - pw / 2f)
                val py = snap(size.height - rise * (ph * 0.8f)) + snap(squash * 2 * cell)
                drawRect(shades[3], Offset(px, py), Size(pw, ph))
                val sw = pw - 4 * cell; val sh = snap(sw * 112f / 128f)
                val sx = px + 2 * cell; val sy = py + 4 * cell
                drawRect(shades[1], Offset(sx, sy), Size(sw, sh))
                drawRect(shades[2], Offset(px + pw / 2f - 2 * cell, py + cell), Size(4 * cell, cell))
                if (t >= UP * 0.6f) {
                    val f = ((t - UP * 0.6f) / (DROP + UP * 0.4f)).coerceIn(0f, 1f)
                    val k = 1f - f * f
                    val cw = snap(sw + (iw - sw) * k); val ch = snap(sh + (ih - sh) * k)
                    val cy = snap((-ih) + (sy + ih) * (f * f).coerceAtMost(1f))
                    if (f < 1f) item(snap(size.width / 2f - cw / 2f), cy.coerceAtMost(sy), cw, ch)
                    else if (pic != null && s.kind != SaveFx.Kind.BACKUP) drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height),
                        IntOffset(sx.toInt(), sy.toInt()), IntSize(sw.toInt(), sh.toInt()), filterQuality = FilterQuality.Low)
                    else drawFile(Offset(sx + sw * 0.25f, sy + cell), snap(sw * 0.5f), snap(sh - 2 * cell), cell, shades)
                    // The screen blinks once as it lands.
                    if (bt in 0f..120f) drawRect(shades[0].copy(alpha = 0.7f), Offset(sx, sy), Size(sw, sh))
                }
                return@drawBehind
            }
            SaveStyle.BOOK -> {
                // A photo book comes up shut, its cover turns over, the picture lands on the page, and it shuts again.
                val pw = snap(fw * 1.05f); val ph = snap(pw * 1.05f)
                val open = ease((t - UP * 0.7f) / 240f) * (1f - ease((t - UP - drop - 160f) / 240f))
                val turn = kotlin.math.cos(Math.PI.toFloat() * open)
                // Shut it's in the middle; open its spine is.
                val spine = snap(size.width / 2f - pw / 2f * (1f - open)); val py = snap(size.height - rise * (ph + 8 * cell)) + snap(squash * 2 * cell)
                fun page(x: Float, w: Float) { if (w < cell) return
                    drawRect(shades[3], Offset(x, py), Size(w, ph)); if (w > 2 * cell) drawRect(shades[0], Offset(x + cell, py + cell), Size(w - 2 * cell, ph - 2 * cell)) }
                // The back cover shows around the pages.
                drawRect(shades[3], Offset(spine, py - cell), Size(pw + 2 * cell, ph + 2 * cell)); drawRect(shades[2], Offset(spine, py), Size(pw + cell, ph))
                page(spine, pw)
                val side = snap(pw * 0.76f); val bw = if (shape > 1f) snap(side / shape) else side; val bh = snap(bw * shape)
                val f = ((t - UP * 0.6f) / (DROP + UP * 0.4f)).coerceIn(0f, 1f)
                val rx = snap(spine + (pw - bw) / 2f); val ry = snap(py + (ph - bh) / 2f)
                fun print() { if (f > 0f) {
                    val iy = snap(-bh + (ry + bh) * f * f); item(rx, iy, bw, bh)
                    // Stuck in: a corner at each corner.
                    if (f >= 1f && s.kind != SaveFx.Kind.BACKUP) for (cx in 0..1) for (cy in 0..1) for (k in 0 until 4) drawRect(shades[3],
                        Offset(if (cx == 0) rx - cell else rx + bw + cell - (4 - k) * cell, if (cy == 0) iy - cell + k * cell else iy + bh - k * cell), Size((4 - k) * cell, cell))
                } }
                if (f >= 1f) print()
                val cw = snap(pw * kotlin.math.abs(turn))
                if (turn > 0f && cw >= cell) {
                    // The cover, from outside, with a little picture on it.
                    drawRect(shades[3], Offset(spine, py - cell), Size(cw + cell, ph + 2 * cell)); drawRect(shades[2], Offset(spine + cell, py), Size((cw - cell).coerceAtLeast(cell), ph))
                    val lw = snap(cw * 0.5f); if (lw > 2 * cell) { drawRect(shades[3], Offset(snap(spine + (cw - lw) / 2f), py + snap(ph * 0.3f)), Size(lw, snap(ph * 0.3f))); drawRect(shades[0], Offset(snap(spine + (cw - lw) / 2f) + cell, py + snap(ph * 0.3f) + cell), Size(lw - 2 * cell, snap(ph * 0.3f) - 2 * cell)) }
                } else { drawRect(shades[3], Offset(spine - cw - cell, py - cell), Size(cw + cell, ph + 2 * cell)); page(spine - cw, cw) }
                if (f < 1f) print()
                return@drawBehind
            }
            SaveStyle.DROP -> {
                // Straight down into the bottom edge, a puff of blocks where it goes in.
                val f = (t / (UP + DROP)).coerceIn(0f, 1f)
                val ix = snap(size.width / 2f - iw / 2f)
                if (f < 1f) item(ix, snap(size.height * 0.2f + f * f * (size.height * 0.8f + ih)), iw, ih)
                val e = (t - UP - DROP) / (BUMP + AWAY)
                if (e in 0f..1f) for (k in 0 until 10) {
                    val a = Math.PI * (k + 0.5) / 10
                    val d = (2f + e * 14f) * cell
                    val bx = snap(size.width / 2f + kotlin.math.cos(a).toFloat() * d * 1.6f)
                    val by = snap(size.height - kotlin.math.sin(a).toFloat() * d)
                    drawRect(shades[3].copy(alpha = 1f - e), Offset(bx, by), Size(2 * cell, 2 * cell))
                }
                return@drawBehind
            }
            else -> {}
        }
        // The folder gives at each landing, most at the last: flatter and wider, then a small spring back.
        var give = 0f
        for (k in 0 until items) {
            val e = t - UP - DROP - NEXT * k
            if (e in 0f..BUMP) give += (if (k == items - 1) 1f else 0.5f) * kotlin.math.exp(-e / 110f) * kotlin.math.cos(e / 45f)
        }
        val w = snap(fw * (1f + 0.16f * give)); val h = snap(fh * (1f - 0.24f * give))
        val x = snap(size.width / 2f - w / 2f)
        val y = snap(size.height - rise * (fh + 6 * cell)) + (fh - h)
        // The front hangs open until everything's in, then closes over it.
        val close = ease((t - UP - drop - 200f) / 160f)
        val front = y + snap(h * (0.5f - 0.3f * close))
        // Back with its tab, then what falls in, then the front: it goes in between.
        drawRect(shades[3], Offset(x, y - 4 * cell), Size(snap(w * 0.4f) + cell, 4 * cell))
        drawRect(shades[2], Offset(x + cell, y - 3 * cell), Size(snap(w * 0.4f) - cell, 3 * cell))
        drawRect(shades[3], Offset(x, y), Size(w, h))
        drawRect(shades[2], Offset(x + cell, y + cell), Size(w - 2 * cell, h - cell))
        for (k in 0 until items) {
            val f = ((t - UP * 0.6f - NEXT * k) / (DROP + UP * 0.4f)).coerceIn(0f, 1f)
            if (f <= 0f) continue
            val e = t - UP - DROP - NEXT * k
            // It lands on the folder's bottom and hops once; the later ones lie a little aside. All go down as it closes.
            val hop = if (e in 0f..200f) sin(Math.PI.toFloat() * e / 200f) * 5 * cell else 0f
            val rest = y + h - ih - 2 * cell - 2 * k * cell + close * ih * 0.35f
            val iy = if (f < 1f) snap(-ih + f * f * (rest + ih)) else snap(rest - hop)
            val ix = snap(size.width / 2f - iw / 2f) + (if (k == 0) 0 else if (k % 2 == 1) 2 else -2) * cell
            clipRect(bottom = if (iy + ih > y) front + cell else size.height) { item(ix, iy, iw, ih, pics.getOrNull(k)) }
        }
        drawRect(shades[3], Offset(x, front), Size(w, y + h - front))
        drawRect(shades[1], Offset(x + cell, front + cell), Size(w - 2 * cell, y + h - front - 2 * cell))
        drawRect(shades[0], Offset(x + cell, front + cell), Size(w - 2 * cell, cell))
        // Dust out of the mouth on both sides, harder for the last one.
        for (k in 0 until items) {
            val f = (t - UP - DROP - NEXT * k) / 360f
            if (f !in 0f..1f) continue
            val hard = if (k == items - 1) 1f else 0.6f
            for (j in 0 until 10) {
                val side = if (j % 2 == 0) -1f else 1f
                val a = 0.25f + 0.22f * (j / 2)
                val d = (1f - (1f - f) * (1f - f)) * (10f + 3f * (j % 3)) * hard * cell
                val z = if (f < 0.5f && j % 3 != 0) 2 * cell else cell
                drawRect(shades[if (j % 3 == 0) 2 else 3].copy(alpha = 1f - f * f),
                    Offset(snap(size.width / 2f + side * (w * 0.42f + kotlin.math.cos(a) * d)), snap(y + h * 0.3f - sin(a) * d * 1.3f + f * f * 6 * cell)), Size(z, z))
            }
        }
    })
}

/** A save file: a sheet with its corner folded over and a cartridge on it. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFile(at: Offset, w: Float, h: Float, cell: Float, shades: List<Color>) {
    val fold = 4 * cell
    drawRect(shades[3], at, Size(w - fold, h)); drawRect(shades[3], at + Offset(0f, fold), Size(w, h - fold))
    drawRect(shades[0], at + Offset(cell, cell), Size(w - fold - cell, h - 2 * cell)); drawRect(shades[0], at + Offset(cell, fold), Size(w - 2 * cell, h - fold - cell))
    // The corner, a step at a time.
    for (k in 0 until 4) { drawRect(shades[3], at + Offset(w - fold + k * cell, k * cell), Size(cell, cell)); drawRect(shades[1], at + Offset(w - fold, k * cell), Size(k * cell, cell)) }
    drawRect(shades[3], at + Offset(w - fold, 3 * cell), Size(fold, cell))
    val cw = round(w * 0.5f / cell) * cell; val ch = round(h * 0.42f / cell) * cell; val c = at + Offset(round((w - cw) / 2f / cell) * cell, round(h * 0.4f / cell) * cell)
    drawRect(shades[3], c, Size(cw, ch)); drawRect(shades[1], c + Offset(cell, cell), Size(cw - 2 * cell, ch * 0.5f))
}

private fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }
