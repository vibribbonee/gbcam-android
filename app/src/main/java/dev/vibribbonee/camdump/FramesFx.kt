package dev.vibribbonee.camdump

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sin

/**
 * Frames just read shooting out of the port one after another, with a crackle. Where their tiles are on screen ([home]:
 * the Frames page, or an open photo's row) they drop onto them; anywhere else they land spread out, are pushed together
 * and go to the menu's Frames item. Part of The rest ([CamViewModel.extraFx]).
 */
class FramesOut(val pics: List<ImageBitmap>, val ids: List<Long>, val home: Boolean, val inside: Boolean) {
    var t by mutableFloatStateOf(0f)
    val done = CompletableDeferred<Unit>()
    /** Frame [k] is on its tile. */
    fun landed(k: Int) = t >= k * STEP + FLY
    val ms get() = pics.size * STEP + FLY + if (home) 160f else HOLD + STACK + OFF
    companion object { const val STEP = 85f; const val FLY = 420f; const val HOLD = 450f; const val STACK = 220f; const val OFF = 420f }
}

/** [inside]: this one is in the photo's window, the other on the page under it. */
@Composable
fun FramesOutOverlay(vm: CamViewModel, inside: Boolean) {
    val s = vm.framesOut ?: return
    if (inside != s.inside) return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val shades = vm.fxShades
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(s) {
        val start = withFrameNanos { it }; var out = 0; var down = 0; var cue = 0
        while (s.t < s.ms) {
            s.t = (withFrameNanos { it } - start) / 1e6f
            while (out < s.pics.size && s.t >= out * FramesOut.STEP) { vm.sendTick(0.2f + 0.6f * out / s.pics.size); out++ }
            while (down < s.pics.size && s.landed(down)) { if (down % 3 == 0) vm.sfx(Sfx.LAND); down++ }
            if (!s.home) {
                val end = s.pics.size * FramesOut.STEP + FramesOut.FLY + FramesOut.HOLD
                if (cue == 0 && s.t >= end + FramesOut.STACK) { cue = 1; vm.sendHit(); vm.sfx(Sfx.SWISH); if (!s.inside && s.ids.isNotEmpty()) vm.askPeek() }
            }
        }
        s.done.complete(Unit)
    }
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = if (s.inside) 0f else -vm.pageShift }.onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        fun snap(v: Float) = fxSnap(v, cell)
        val n = s.pics.size; val t = s.t; val port = Offset(size.width / 2f, size.height)
        // As big as fits when they're spread out.
        var cols = 1; var w = 0f
        for (c in 2..9) { val rows = ceil(n / c.toFloat()); val fit = minOf(size.width * 0.94f / c, size.height * 0.86f / rows / 0.9f); if (fit > w) { w = fit; cols = c } }
        val rows = ceil(n / cols.toFloat()).toInt(); val cw = minOf(w, size.width * 0.34f); val ch = cw * 0.9f
        fun tile(k: Int) = if (s.home) vm.frameSpots[s.ids[k]]?.takeIf { it.isAttached } else null
        val sz = s.ids.indices.firstNotNullOfOrNull(::tile)?.let { Size(snap(it.size.width.toFloat()), snap(it.size.height.toFloat())) } ?: Size(snap(cw - 3 * cell), snap((cw - 3 * cell) * s.pics[0].height / s.pics[0].width))
        fun spot(k: Int): Offset {
            // Its tile, or below the screen where the page goes on.
            if (s.home) return tile(k)?.let { it.positionInRoot() - origin + Offset(it.size.width / 2f, it.size.height / 2f) } ?: Offset(size.width / 2f, size.height + sz.height)
            val row = k / cols; val inRow = if (row == rows - 1) n - row * cols else cols
            return Offset(size.width / 2f + (k % cols - (inRow - 1) / 2f) * cw, size.height * 0.48f + (row - (rows - 1) / 2f) * ch)
        }
        if (t < n * FramesOut.STEP) crackle(port, shades, cell, t / 1100f)
        val end = n * FramesOut.STEP + FramesOut.FLY + FramesOut.HOLD
        val mid = Offset(size.width / 2f, size.height * 0.48f)
        val push = if (s.home) 0f else ((t - end) / FramesOut.STACK).coerceIn(0f, 1f).let { it * it }
        val off = if (s.home) 0f else ((t - end - FramesOut.STACK) / FramesOut.OFF).coerceIn(0f, 1f).let { it * it }
        val into = vm.libraryAt()?.takeIf { off > 0f && !s.inside }?.let { it - origin }
        for (k in 0 until n) {
            val lt = t - k * FramesOut.STEP; if (lt < 0f) continue
            val home = spot(k)
            if (lt >= FramesOut.FLY) {
                // On its tile the tile draws it.
                if (s.home) continue
                val hop = ((lt - FramesOut.FLY) / 130f).let { if (it < 1f) sin(PI.toFloat() * it) * 3 * cell else 0f }
                val pile = mid + Offset((k % 3 - 1) * 2 * cell, -(k % 4) * cell)
                val at = home + (pile - home) * push - Offset(0f, hop)
                if (into == null) drawPhoto(s.pics[k], at - Offset(0f, off * (mid.y + sz.height)), sz, cell, shades[3])
                else drawPhoto(s.pics[k], at + (into - at) * off, Size(snap(sz.width * (1f - 0.8f * off)), snap(sz.height * (1f - 0.8f * off))), cell, shades[3])
                continue
            }
            // Out like a shot, past its spot, and down onto it.
            val f = lt / FramesOut.FLY; val g = f * (2f - f); val over = Offset((port.x + home.x) / 2f, floor(minOf(home.y, port.y) - size.height * 0.22f))
            // Player: out of the port as a bare frame, its glass forming as it flies.
            drawPhoto(s.pics[k], port * ((1f - g) * (1f - g)) + over * (2f * g * (1f - g)) + home * (g * g), sz, cell, shades[3], grow = f * 2.5f)
        }
    })
}
