package dev.vibribbonee.camdump

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.round

/** The picture in the open photo's window: where it is on the screen, and exactly what it shows. */
class Shown(val at: Rect, val pic: ImageBitmap)

/** Kept from the open photo: a copy comes off the picture there ([KeepOverlay]). */
class Keeping(val from: Shown) { val done = CompletableDeferred<Unit>() }

private const val LIFT = 220f
private const val FLY = 380f
private const val HIT = LIFT + FLY
private const val HOLD = 620f
private const val SINK = 180f

/**
 * A copy of the open photo on its way to [to]: it lifts off the picture and gets as small as [w] × [h] in steps
 * (0..1 in [shrink]), staying where it was. Gives its rectangle.
 */
internal fun lifted(from: Rect, w: Float, h: Float, shrink: Float, cell: Float): Rect {
    fun snap(v: Float) = fxSnap(v, cell)
    val f = round(shrink.coerceIn(0f, 1f) * 6f) / 6f
    val iw = snap(from.width + (w - from.width) * f); val ih = snap(from.height + (h - from.height) * f)
    return Rect(Offset(snap(from.center.x - iw / 2f), snap(from.center.y - ih / 2f)), Size(iw, ih))
}

/** Keep, with a photo open (GB mode): the copy flies past the Library sign at the menu's side, which swings and counts it. */
@Composable
fun KeepOverlay(vm: CamViewModel) {
    val s = vm.keeping ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: vm.gridCell).toFloat()
    val shades = vm.fxShades
    var t by remember(s) { mutableFloatStateOf(0f) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val dir = if (vm.towardRight()) 1f else -1f
    val spins = vm.truckSign == TruckSign.SPIN
    LaunchedEffect(s) {
        val start = withFrameNanos { it }; var cue = 0
        while (t < HIT + HOLD + SINK) {
            t = (withFrameNanos { it } - start) / 1e6f
            if (cue == 0 && t >= LIFT) { cue = 1; vm.sendLaunch() }
            if (cue == 1 && t >= HIT - 60f) { cue = 2; vm.sendHit() }
        }
        s.done.complete(Unit)
    }
    DisposableEffect(s) { onDispose { s.done.complete(Unit) } }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionOnScreen() }.drawBehind {
        fun snap(v: Float) = fxSnap(v, cell)
        val from = s.from.at.translate(-origin)
        val w = snap(size.width * 0.26f); val h = snap(w * s.from.pic.height / s.from.pic.width)
        val ground = snap(size.height * 0.62f)
        val up = when { t < LIFT -> (t / LIFT).let { it * (2f - it) }; t < HIT + HOLD -> 1f; else -> 1f - (t - HIT - HOLD) / SINK }.coerceIn(0f, 1f)
        // The sign stands on a bit of ground of its own at the edge.
        val bump = ((t - HIT + 60f) / HOLD).let { if (it < 0f) -1f else it.coerceAtMost(1f) }
        val bottom = ground - h - 6 * cell
        if (up > 0f) clipRect(bottom = ground) { drawSign(listOf("LIBRARY", "+1"), spins, dir, bump, bottom, ground, up, cell, shades) }
        if (t >= HIT) return@drawBehind
        val small = lifted(from, w, h, t / LIFT, cell)
        val f = ((t - LIFT) / FLY).coerceIn(0f, 1f).let { it * it }
        val to = Offset(if (dir > 0f) size.width + w else -w, ground - h / 2f - 2 * cell)
        val c = small.center; val ctrl = Offset((c.x + to.x) / 2f, minOf(c.y, to.y) - h * 0.4f); val v = 1f - f
        val at = Offset(v * v * c.x + 2 * v * f * ctrl.x + f * f * to.x, v * v * c.y + 2 * v * f * ctrl.y + f * f * to.y)
        drawPrint(s.from.pic, Rect(Offset(snap(at.x - small.width / 2f), snap(at.y - small.height / 2f)), small.size), cell, shades, turn = f * 1.4f, grow = t / LIFT)
    })
}

/**
 * The Player look's photo on the move, in its glass block, [turn] tipping the block: the photo as big as [r], or with
 * [fit] the whole block inside [r] (where photos have their spots worked out, side by side or in a pile).
 * [grow]: a copy coming off a photo isn't a block yet: 0 is the bare picture, flat, and its glass forms round it by 1.
 */
internal fun DrawScope.glassPrint(pic: ImageBitmap, r: Rect, turn: Float = 0f, fit: Boolean = false, grow: Float = 1f) {
    val k = if (fit) 1f else 1f / PlayerLook.PHOTO_SHOWN
    val g = grow.coerceIn(0f, 1f)
    drawGlassCube(pic, 0, 0, pic.width, pic.height, r.center, r.width * k, r.height * k, (0.1f + 0.4f * turn) * g, (-0.2f + turn) * g, 1f, glass = g)
}

/**
 * A picture on its way somewhere, drawn the look's way: a print with a light edge and a dark line (Game Boy), a soft
 * print (3DS), or the photo in its glass block (Player), [turn] tipping the block as it travels.
 */
internal fun DrawScope.drawPrint(pic: ImageBitmap, r: Rect, cell: Float, shades: List<Color>, turn: Float = 0f, grow: Float = 1f) {
    if (FxLook.soft) { softPrint(pic, r.topLeft, r.size); return }
    if (FxLook.glass) { glassPrint(pic, r, turn, grow = grow); return }
    drawRect(shades[3], r.topLeft - Offset(2 * cell, 2 * cell), Size(r.width + 4 * cell, r.height + 4 * cell))
    drawRect(shades[0], r.topLeft - Offset(cell, cell), Size(r.width + 2 * cell, r.height + 2 * cell))
    drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(r.left.toInt(), r.top.toInt()), IntSize(r.width.toInt(), r.height.toInt()), filterQuality = FilterQuality.Low)
}
