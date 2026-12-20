package dev.vibribbonee.camdump

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * The Fly in load-in effect: each photo comes in as 8 × 7 pieces that shoot up out of the port at the bottom edge
 * (where the reader plugs in) and arc into their places, a few at a time. The tile draws the pieces that have
 * landed; [FlyInOverlay] draws the ones on their way, over everything. Pieces move in whole grid cells.
 */
internal object FlyIn {
    const val COLS = 8
    const val ROWS = 7
    const val N = COLS * ROWS
    const val MS = 1100L
    /** When piece k (in flying order) leaves and lands, as a fraction of the effect. */
    fun leave(k: Int) = k / N.toFloat() * 0.62f
    fun land(k: Int) = leave(k) + 0.38f
    /** The order the pieces fly in: bottom rows first, shuffled within a row, the same for a photo every time. */
    fun order(index: Int): IntArray {
        val r = java.util.Random(index * 7919L + 3)
        return (ROWS - 1 downTo 0).flatMap { row -> (0 until COLS).map { row * COLS + it }.shuffled(r) }.toIntArray()
    }
    class Flight(val img: ImageBitmap, val bounds: () -> Rect, val progress: () -> Float, val order: IntArray)
    val flights = mutableStateMapOf<Int, Flight>()
}

@Composable
fun FlyInOverlay() {
    if (FlyIn.flights.isEmpty()) return
    val cell = (LocalScreenGrid.current?.cellPx ?: 1).toFloat()
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        fun snap(v: Float) = kotlin.math.round(v / cell) * cell
        val port = Offset(size.width / 2f, size.height)
        for ((_, f) in FlyIn.flights) {
            val v = f.progress(); val r = f.bounds()
            if (r.width <= 0f || v >= 1f) continue
            val bw = r.width / FlyIn.COLS; val bh = r.height / FlyIn.ROWS
            val sw = f.img.width / FlyIn.COLS; val sh = f.img.height / FlyIn.ROWS
            for (k in 0 until FlyIn.N) {
                val q = ((v - FlyIn.leave(k)) / (FlyIn.land(k) - FlyIn.leave(k)))
                if (q <= 0f || q >= 1f) continue
                val b = f.order[k]; val tx = b % FlyIn.COLS; val ty = b / FlyIn.COLS
                val home = Offset(r.left - origin.x + tx * bw, r.top - origin.y + ty * bh)
                // Up out of the port and over in an arc, slowing as it drops into place.
                val e = 1f - (1f - q) * (1f - q)
                val ctrl = Offset((port.x + home.x) / 2f + (tx - FlyIn.COLS / 2f) * 6 * cell, minOf(home.y, port.y) - size.height * 0.18f)
                val u = 1f - e
                val at = Offset(u * u * port.x + 2 * u * e * ctrl.x + e * e * home.x, u * u * port.y + 2 * u * e * ctrl.y + e * e * home.y)
                val x0 = snap(at.x).roundToInt(); val y0 = snap(at.y).roundToInt()
                drawImage(f.img, IntOffset(tx * sw, ty * sh), IntSize(sw, sh), IntOffset(x0, y0),
                    IntSize(bw.roundToInt().coerceAtLeast(1), bh.roundToInt().coerceAtLeast(1)), filterQuality = FilterQuality.Low)
            }
        }
    })
}
