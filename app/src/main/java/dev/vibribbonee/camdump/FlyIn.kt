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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * The Fly in load-in effect: each photo comes in as 8 × 7 pieces that shoot up out of the port at the bottom edge
 * (where the reader plugs in) and arc into their places, a few at a time. The tile draws the pieces that have
 * landed; [FlyInOverlay] draws the ones on their way, over everything. Pieces move in whole grid cells.
 * Data bits is the same, but they come as ones and zeros in reading order, along straight lines with square corners,
 * and the port crackles.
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
    fun order(index: Int, bits: Boolean = false): IntArray {
        if (bits) return IntArray(N) { it }
        val r = java.util.Random(index * 7919L + 3)
        return (ROWS - 1 downTo 0).flatMap { row -> (0 until COLS).map { row * COLS + it }.shuffled(r) }.toIntArray()
    }
    class Flight(val img: ImageBitmap, val bounds: () -> Rect, val progress: () -> Float, val order: IntArray, val bits: Boolean = false)
    val flights = mutableStateMapOf<Int, Flight>()
}

@Composable
fun FlyInOverlay(vm: CamViewModel) {
    if (FlyIn.flights.isEmpty()) return
    val cell = (LocalScreenGrid.current?.cellPx ?: 1).toFloat()
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        fun snap(v: Float) = fxSnap(v, cell)
        // The port, or the button an opened backup came out of.
        val port = vm.loadFrom?.minus(origin) ?: Offset(size.width / 2f, size.height)
        for ((_, f) in FlyIn.flights) {
            val v = f.progress(); val r = f.bounds()
            if (r.width <= 0f || v >= 1f) continue
            val bw = r.width / FlyIn.COLS; val bh = r.height / FlyIn.ROWS
            if (f.bits) {
                val inks = vm.palette.let { p -> List(4) { Color(p.argb(it)) } }
                if (v < 0.75f) crackle(port, inks, cell, v)
                for (k in 0 until FlyIn.N) {
                    val q = (v - FlyIn.leave(k)) / (FlyIn.land(k) - FlyIn.leave(k))
                    if (q <= 0f || q >= 1f) continue
                    val home = Offset(r.left - origin.x + (k % FlyIn.COLS + 0.5f) * bw, r.top - origin.y + (k / FlyIn.COLS + 0.5f) * bh)
                    // Up out of the port, along the gap under the photo, and up into its place.
                    val lane = port.x + (k % 5 - 2) * 5 * cell; val turn = minOf(r.bottom - origin.y + 4 * cell, port.y)
                    val a = port.y - turn; val b = kotlin.math.abs(home.x - lane); val far = (a + b + turn - home.y) * q
                    val at = when { far < a -> Offset(lane, port.y - far); far < a + b -> Offset(lane + (far - a) * if (home.x > lane) 1 else -1, turn); else -> Offset(home.x, turn - (far - a - b)) }
                    bit((k * 7 + f.order.size + r.left.toInt()) % 3 != 0, Offset(snap(at.x), snap(at.y)), inks, cell)
                }
                continue
            }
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
                if (FxLook.glass) drawGlassBit(f.img, tx * sw, ty * sh, sw, sh, Offset(x0.toFloat(), y0.toFloat()), bw, bh, 1f, (1f - e) * 4f) else
                fxPiece(f.img, tx * sw, ty * sh, sw, sh, Offset(x0.toFloat(), y0.toFloat()), bw.roundToInt().toFloat(), bh.roundToInt().toFloat())
            }
        }
    })
}

/** A one or a zero, 3 x 5 cells on a small dark chip, its middle at [c]. */
private fun DrawScope.bit(one: Boolean, c: Offset, inks: List<Color>, cell: Float) {
    val o = c - Offset(2 * cell, 3 * cell)
    if (FxLook.soft) { softPlate(o, Size(5 * cell, 7 * cell), 2 * cell); softText(if (one) "1" else "0", c + Offset(cell / 2f, cell / 2f), 6 * cell, 1f, FxLook.accent); return }
    drawRect(inks[3], o, Size(5 * cell, 7 * cell))
    if (one) drawRect(inks[0], o + Offset(2 * cell, cell), Size(cell, 5 * cell))
    else { drawRect(inks[1], o + Offset(cell, cell), Size(3 * cell, 5 * cell)); drawRect(inks[3], o + Offset(2 * cell, 2 * cell), Size(cell, 3 * cell)) }
}

/** Sparks jumping out of the port: jagged lines of blocks, new ones every few frames. */
internal fun DrawScope.crackle(port: Offset, inks: List<Color>, cell: Float, v: Float) {
    // The 3DS look: soft rings of light instead of sparks.
    if (FxLook.soft) { for (k in 0 until 3) { val f = (v * 2.2f + k / 3f) % 1f; drawCircle(FxLook.accent.copy(alpha = 0.45f * (1f - f)), size.width * (0.04f + 0.2f * f), port, style = androidx.compose.ui.graphics.drawscope.Stroke(cell * (2f - f))) }; return }
    val r = java.util.Random((v * 26).toLong() * 131 + 5)
    repeat(3) {
        var x = kotlin.math.round((port.x + (r.nextInt(17) - 8) * cell) / cell) * cell; var y = port.y; val lean = if (x < port.x) -1 else 1
        repeat(5 + r.nextInt(5)) {
            val up = (2 + r.nextInt(3)) * cell; val over = (r.nextInt(5) - 1) * lean
            y -= up; drawRect(inks[3], Offset(x - cell, y), Size(3 * cell, up)); drawRect(inks[0], Offset(x, y), Size(cell, up))
            val to = x + over * cell; drawRect(inks[3], Offset(minOf(x, to) - cell, y - cell), Size(kotlin.math.abs(over) * cell + 3 * cell, 2 * cell)); drawRect(inks[0], Offset(minOf(x, to), y), Size(kotlin.math.abs(over) * cell + cell, cell)); x = to
        }
    }
}
