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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.round
import kotlin.math.sin

/**
 * Saving to the phone (GB mode, Look & sound → Saving): a folder slides up from the bottom edge, what's saved drops
 * into it (a print of the photo, a stack of prints for several, or a little cartridge for a backup), the folder
 * bumps as it lands and slides away. Whole grid cells, palette colours; the photo itself is never rotated.
 */
object SaveFx {
    enum class Kind { PHOTO, BACKUP }
}

/** Look & sound → Saving. Stored by ordinal: add at the end. */
enum class SaveStyle(val label: String) { FOLDER("Folder"), PHONE("Phone"), DROP("Drop"), OFF("Off") }

class Saving(val kind: SaveFx.Kind, val photos: List<CameraSave.Photo>, val style: SaveStyle = SaveStyle.FOLDER) {
    val done = CompletableDeferred<Unit>()
}

private const val UP = 220f
private const val DROP = 420f
private const val BUMP = 220f
private const val AWAY = 240f
private const val TOTAL = UP + DROP + BUMP + AWAY

@Composable
fun SaveOverlay(vm: CamViewModel) {
    val s = vm.saving ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = remember(pal) { List(4) { Color(pal.argb(it)) } }
    var t by remember(s) { mutableFloatStateOf(0f) }
    val pic = remember(s, pal) { s.photos.firstOrNull()?.let { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    LaunchedEffect(s) {
        val start = withFrameNanos { it }
        var dropped = false; var landed = false
        while (t < TOTAL) {
            t = (withFrameNanos { it } - start) / 1_000_000f
            if (!dropped && t >= UP) { dropped = true; vm.sfx(Sfx.SWISH) }
            if (!landed && t >= UP + DROP) { landed = true; vm.sendHit() }
        }
        s.done.complete(Unit)
    }
    Box(Modifier.fillMaxSize().drawBehind {
        fun snap(v: Float) = round(v / cell) * cell
        val fw = snap(size.width * 0.34f); val fh = snap(fw * 0.62f)
        // The folder: up from below, a bump (squash) when the item lands, then back down.
        val rise = when {
            t < UP -> ease(t / UP)
            t < UP + DROP + BUMP -> 1f
            else -> 1f - ease((t - UP - DROP - BUMP) / AWAY)
        }
        val bt = t - UP - DROP
        val squash = if (bt in 0f..BUMP) sin(Math.PI.toFloat() * bt / BUMP) else 0f
        val iw = snap(fw * 0.62f); val ih = snap(iw * 112f / 128f)
        fun item(ix: Float, iy: Float, iw: Float, ih: Float) = when {
            s.kind == SaveFx.Kind.BACKUP -> drawCart(Offset(ix + iw * 0.2f, iy), snap(iw * 0.6f), snap(iw * 0.66f), cell, shades)
            pic != null -> {
                if (s.photos.size > 1) drawRect(shades[1], Offset(ix + 2 * cell, iy - 2 * cell), Size(iw, ih + 2 * cell))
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
                    else drawCart(Offset(sx + sw * 0.25f, sy + cell), snap(sw * 0.5f), snap(sh - 2 * cell), cell, shades)
                    // The screen blinks once as it lands.
                    if (bt in 0f..120f) drawRect(shades[0].copy(alpha = 0.7f), Offset(sx, sy), Size(sw, sh))
                }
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
        val w = snap(fw * (1f + 0.1f * squash)); val h = snap(fh * (1f - 0.14f * squash))
        val x = snap(size.width / 2f - w / 2f)
        val y = snap(size.height - rise * (fh + 6 * cell)) + (fh - h)
        // The item falls from above into the folder's mouth, behind its front.
        if (t >= UP * 0.6f && t < UP + DROP + 40f) {
            val f = ((t - UP * 0.6f) / (DROP + UP * 0.4f)).coerceIn(0f, 1f)
            val iy = snap(-ih + f * f * (y + h * 0.35f + ih))
            val ix = snap(size.width / 2f - iw / 2f)
            // A print: white border round the photo; several get one more sheet peeking out behind.
            item(ix, iy, iw, ih)
        }
        // Folder: back flap with a tab, then the front.
        drawRect(shades[2], Offset(x, y - 3 * cell), Size(snap(w * 0.4f), 3 * cell))
        drawRect(shades[2], Offset(x, y), Size(w, h))
        drawRect(shades[1], Offset(x, y + snap(h * 0.25f)), Size(w, h - snap(h * 0.25f)))
        drawRect(shades[3], Offset(x, y + snap(h * 0.25f)), Size(w, cell))
        drawRect(shades[3], Offset(x, y + h - cell), Size(w, cell))
        drawRect(shades[3], Offset(x, y), Size(cell, h)); drawRect(shades[3], Offset(x + w - cell, y), Size(cell, h))
    })
}

/** A little cartridge: body, label and the notch. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCart(at: Offset, w: Float, h: Float, cell: Float, shades: List<Color>) {
    drawRect(shades[3], at, Size(w, h))
    drawRect(shades[1], at + Offset(cell, cell), Size(w - 2 * cell, h - 2 * cell))
    drawRect(shades[0], at + Offset(2 * cell, 3 * cell), Size(w - 4 * cell, h * 0.45f))
    drawRect(shades[3], at + Offset(w - 3 * cell, 0f), Size(3 * cell, 3 * cell))
}

private fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }
