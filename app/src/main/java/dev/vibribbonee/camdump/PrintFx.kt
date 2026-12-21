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
import kotlin.math.floor
import kotlin.math.round

/**
 * Printing (GB mode, Settings → Effects → Printing), once the printer has the job: a small printer comes up from the
 * bottom edge, the paper feeds out line by line with the photos on it (up to [STRIP]), tears off and flies up.
 */
class Printing(val photos: List<CameraSave.Photo>) { val done = CompletableDeferred<Unit>() }

private const val STRIP = 3
private const val UP = 240f
private const val FEED = 820f
private const val LINES = 12
private const val TEAR = 160f
private const val AWAY = 320f

@Composable
fun PrintOverlay(vm: CamViewModel) {
    val s = vm.printing ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = vm.fxShades
    var t by remember(s) { mutableFloatStateOf(0f) }
    val pics = remember(s, pal) { s.photos.take(STRIP).map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    val lines = LINES * pics.size
    val feed = FEED * pics.size
    LaunchedEffect(s) {
        val start = withFrameNanos { it }
        var line = 0; var torn = false; var gone = false
        while (t < UP + feed + TEAR + AWAY) {
            t = (withFrameNanos { it } - start) / 1_000_000f
            while (line < lines && t >= UP + feed * line / lines) { if (line % LINES == 0) vm.sfx(Sfx.PRINT) else vm.sendTick(if (line % 2 == 0) 0.35f else 0.2f); line++ }
            if (!torn && t >= UP + feed) { torn = true; vm.sendHit() }
            if (!gone && t >= UP + feed + TEAR) { gone = true; vm.sfx(Sfx.SWISH) }
        }
        s.done.complete(Unit)
    }
    Box(Modifier.fillMaxSize().drawBehind {
        fun snap(v: Float) = round(v / cell) * cell
        val small = minOf(size.width, size.height)
        val pw = snap(small * 0.46f); val ph = snap(pw * 0.42f)
        val end = ((t - UP - feed - TEAR) / AWAY).coerceIn(0f, 1f)
        val rise = if (t < UP) 1f - (1f - t / UP).let { it * it * it } else 1f - end * end
        // Out a line at a time; it rattles while it does.
        val line = floor(((t - UP) / feed).coerceIn(0f, 1f) * lines)
        val busy = t in UP..(UP + feed)
        val px = snap(size.width / 2f - pw / 2f) + if (busy && (t / 45f).toInt() % 2 == 0) cell else 0f
        val py = snap(size.height - rise * ph * 0.92f)
        val iw = snap(pw * 0.62f); val paper = iw + 4 * cell
        val tall = pics.map { snap((iw * it.height / it.width).coerceAtMost(size.height * 0.5f / pics.size)).coerceAtLeast(3 * cell) }
        val long = tall.sum() + 2 * cell * (pics.size + 1)
        val slot = py + 3 * cell
        val hop = if (t > UP + feed) 3 * cell else 0f
        val top = snap(slot - long * (line / lines) - hop - end * end * (size.height + long))
        val left = snap(size.width / 2f - paper / 2f)
        fun printer() {
            // The Player look: a glass block with a dark slot and a cyan light that blinks while it prints.
            if (FxLook.glass) {
                drawGlassBack(Offset(px, py), pw, ph + cell, 1f); drawGlassFront(Offset(px, py), pw, ph + cell, 1f, false, 1f)
                drawRoundRect(Color(0xFF060820), Offset(px + pw * 0.14f, slot - cell), Size(pw * 0.72f, 2 * cell), androidx.compose.ui.geometry.CornerRadius(cell))
                val lit = !busy || (t / 160f).toInt() % 2 == 0
                drawCircle(if (lit) Color(0xFF34D8F4) else Color(0xFF1A4060), ph * 0.08f, Offset(px + pw * 0.16f, py + ph * 0.5f))
                return
            }
            drawRect(shades[3], Offset(px, py), Size(pw, ph + cell)); drawRect(shades[1], Offset(px + cell, py + cell), Size(pw - 2 * cell, ph))
            drawRect(shades[2], Offset(px + cell, py + snap(ph * 0.62f)), Size(pw - 2 * cell, ph))
            // The slot, a button and a light that blinks while it prints.
            drawRect(shades[3], Offset(px + snap(pw * 0.14f), slot - cell), Size(snap(pw * 0.72f), 2 * cell))
            drawRect(shades[3], Offset(px + snap(pw * 0.78f), py + snap(ph * 0.36f)), Size(snap(pw * 0.12f), 3 * cell))
            val lit = !busy || (t / 160f).toInt() % 2 == 0
            drawRect(shades[3], Offset(px + 4 * cell, py + snap(ph * 0.36f)), Size(3 * cell, 3 * cell))
            drawRect(shades[if (lit) 0 else 2], Offset(px + 5 * cell, py + snap(ph * 0.36f) + cell), Size(cell, cell))
        }
        printer()
        // What hasn't come out yet is still inside.
        if (line > 0f) clipRect(top = top - cell, bottom = if (t > UP + feed) size.height else slot) {
            drawRect(shades[3], Offset(left - cell, top - cell), Size(paper + 2 * cell, long + 2 * cell))
            drawRect(shades[0], Offset(left, top), Size(paper, long))
            var y = top + 2 * cell
            pics.forEachIndexed { i, p ->
                // As wide as the paper takes, whole when it's a tall one.
                val h = tall[i]; val w = snap(minOf(iw, h * p.width / p.height))
                drawImage(p, IntOffset.Zero, IntSize(p.width, p.height), IntOffset(snap(size.width / 2f - w / 2f).toInt(), y.toInt()), IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.Low)
                y += h + 2 * cell
            }
        }
    })
}
