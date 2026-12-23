package dev.vibribbonee.camdump

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.round

/** A picture just taken, on its way out of the viewfinder ([from], root coordinates). */
class Shot(val photo: CameraSave.Photo, val from: Rect,
           /** One of a colour photo's shots: into its slot on the viewfinder, not the menu. */
           val slot: Int? = null,
           /** A picture added from the phone: onto its own tile in the library (an entry id), not the menu. */
           val onto: Long? = null)

private const val SHUT = 130f
private const val LIFT = 140f
private const val FLY = 420f

/**
 * A picture just taken (GB mode): once the shutter opens again it comes out of the viewfinder as a print with a white
 * edge, and flies into the MENU button, where the Library is. The page stays put, so the next picture can be taken
 * right away: several may be on their way.
 */
@Composable
fun ShotOverlay(vm: CamViewModel) {
    for (s in vm.shots) key(s) { ShotFlight(vm, s) }
}

@Composable
private fun ShotFlight(vm: CamViewModel, s: Shot) {
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val pic = remember(s, pal) { evenPixels(PhotoRenderer.render(s.photo, pal)).asImageBitmap() }
    val shades = vm.fxShades
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(s) {
        try {
            val start = withFrameNanos { it }; var gone = false
            while (t < SHUT + LIFT + FLY) {
                t = (withFrameNanos { it } - start) / 1e6f
                if (!gone && t >= SHUT + LIFT) { gone = true; vm.sfx(Sfx.SWISH) }
            }
            vm.shotLanded(s.slot, s.onto)
        } finally { vm.shots.remove(s) }
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        if (t < SHUT) return@drawBehind
        fun snap(v: Float) = fxSnap(v, cell)
        val slot = s.slot?.let { vm.slotSpots[it] }
        val tile = s.onto?.let { id -> vm.library.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { vm.tileAt(CameraSave.LIBRARY_BASE + it) } }
        val to = (slot?.center ?: tile ?: vm.dockAt(Page.LIBRARY) ?: vm.menuButton ?: Offset(if (vm.menuRight) origin.x + size.width - 8 * cell else origin.x + 8 * cell, origin.y + 12 * cell)) - origin
        val a = s.from.center - origin
        // Up off the glass a little, then away, smaller and smaller.
        val up = ((t - SHUT) / LIFT).coerceIn(0f, 1f).let { it * (2f - it) }
        val f = ((t - SHUT - LIFT) / FLY).coerceIn(0f, 1f).let { it * it }
        val c0 = a - Offset(0f, 3 * cell * up)
        val ctrl = Offset(c0.x + (to.x - c0.x) * 0.25f, minOf(c0.y, to.y) + (c0.y - to.y) * 0.15f); val v = 1f - f
        val at = Offset(v * v * c0.x + 2 * v * f * ctrl.x + f * f * to.x, v * v * c0.y + 2 * v * f * ctrl.y + f * f * to.y)
        val small = when { slot != null -> slot.width / s.from.width / 0.88f; tile != null && TileSize.px > 0 -> TileSize.px / s.from.width / 1.1f; else -> 0.06f }
        val w = snap(s.from.width * (1f - 0.12f * up) * (1f - (1f - small) * f)).coerceAtLeast(4 * cell); val h = snap(w * s.photo.height / s.photo.width).coerceAtLeast(3 * cell)
        val x = snap(at.x - w / 2f); val y = snap(at.y - h / 2f)
        if (FxLook.soft || FxLook.glass) { drawPrint(pic, Rect(Offset(x, y), Size(w, h)), cell, shades, turn = up * 0.2f + f * 0.9f, grow = up); return@drawBehind }
        val edge = if (w > 30 * cell) 3 * cell else cell
        drawRect(shades[3].copy(alpha = 0.25f), Offset(x - edge + 2 * cell, y - edge + 2 * cell), Size(w + 2 * edge, h + 2 * edge))
        drawRect(shades[3], Offset(x - edge - cell, y - edge - cell), Size(w + 2 * edge + 2 * cell, h + 2 * edge + 2 * cell))
        drawRect(shades[0], Offset(x - edge, y - edge), Size(w + 2 * edge, h + 2 * edge))
        drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(x.toInt(), y.toInt()), IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.Low)
    })
}
