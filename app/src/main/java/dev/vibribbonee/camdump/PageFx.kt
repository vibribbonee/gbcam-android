package dev.vibribbonee.camdump

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.round
import kotlin.math.sqrt

/** Settings → Effects → Switching pages. Stored by ordinal: add at the end. */
enum class PageLook(val label: String, val ms: Float) { SLIDE("Slide", 260f), WIPE("Wipe", 340f), IRIS("Iris", 460f), OFF("Off", 0f) }

/** Going to another page: [swap] changes it, once, under a picture of the old one. [forward] = further down the menu. */
class PageTurn(val look: PageLook, val forward: Boolean,
               val preview: Boolean = false,
               /** New colours: they run down the screen. */
               val down: Boolean = false,
               /** The Player look: the old page turns away like a face of a glass cube and the new one comes round. */
               val cube: Boolean = false, private var change: (() -> Unit)?) {
    fun swap() { val f = change; change = null; f?.invoke() }
}

/**
 * The old page, as a still picture, is taken off the new one. Whatever happens (another page is picked meanwhile, the
 * picture can't be taken), the page does change. [layer] records the app's screen (see MainActivity). A preview has no
 * other page: a blank one comes and goes. Picked in the menu, Slide is the menu's own (GbNav): the page beside it is
 * pushed off the edge and the new one comes in.
 */
@Composable
fun PageTurnOverlay(vm: CamViewModel, layer: GraphicsLayer) {
    var old by remember { mutableStateOf<ImageBitmap?>(null) }
    var blank by remember { mutableStateOf(false) }
    var fresh by remember { mutableStateOf<ImageBitmap?>(null) }
    var t by remember { mutableFloatStateOf(0f) }
    val turn = vm.pageTurn
    LaunchedEffect(turn) {
        if (turn == null) return@LaunchedEffect
        try {
            t = 0f; blank = false
            old = kotlinx.coroutines.withTimeoutOrNull(300) { runCatching { layer.toImageBitmap() }.getOrNull() }
            turn.swap()
            if (old == null) return@LaunchedEffect
            vm.sfx(Sfx.SWISH)
            suspend fun play() { val start = withFrameNanos { it }; while (t < 1f) t = ((withFrameNanos { it } - start) / 1e6f / turn.look.ms).coerceAtMost(1f) }
            // The new page draws once under the picture first.
            withFrameNanos { }
            if (turn.cube) { withFrameNanos { }; fresh = kotlinx.coroutines.withTimeoutOrNull(300) { runCatching { layer.toImageBitmap() }.getOrNull() } }
            if (turn.cube) { val start = withFrameNanos { it }; while (t < 1f) t = ((withFrameNanos { it } - start) / 1e6f / CUBE_MS).coerceAtMost(1f) }
            else play()
            if (turn.preview) { blank = true; t = 0f; play() }
        } finally {
            turn.swap(); old = null; fresh = null; blank = false
            if (vm.pageTurn === turn) vm.pageTurn = null
        }
    }
    val pic = old ?: return
    if (turn == null) return
    if (turn.cube) { CubeTurn(pic, fresh, turn.forward, t); return }
    val paper = MaterialTheme.colorScheme.background
    val pal = vm.palette
    val ink = Color(pal.argb(3)); val light = if (paper == Color(pal.argb(0))) Color(pal.argb(1)) else Color(pal.argb(0))
    Box(Modifier.fillMaxSize().drawBehind {
        val cell = vm.gridCell.coerceAtLeast(1).toFloat()
        // Previewing: first the blank page appears from under this one, then this one from under the blank page.
        if (turn.preview && !blank) drawRect(light)
        drawTurn(turn, if (blank) null else pic, light, ink, cell, t)
    })
}

private fun DrawScope.drawTurn(turn: PageTurn, pic: ImageBitmap?, fill: Color, ink: Color, cell: Float, t: Float) {
    fun snap(v: Float) = round(v / cell) * cell
    /** The part of the old page at [x], [y], shown [dx] further. */
    fun old(x: Float, y: Float, w: Float, h: Float, dx: Float = 0f) {
        val x0 = x.coerceIn(0f, size.width); val x1 = (x + w).coerceIn(0f, size.width); val y1 = (y + h).coerceAtMost(size.height)
        if (x1 <= x0 || y1 <= y) return
        if (pic == null) { drawRect(fill, Offset(x0 + dx, y), Size(x1 - x0, y1 - y)); return }
        val a = IntOffset(x0.toInt(), y.toInt()); val s = IntSize((x1 - x0).toInt(), (y1 - y).toInt().coerceAtMost(pic.height - y.toInt()))
        if (s.width > 0 && s.height > 0) drawImage(pic, a, s, IntOffset((x0 + dx).toInt(), y.toInt()), s, filterQuality = FilterQuality.None)
    }
    val w = size.width; val h = size.height
    if (turn.down) { val y = snap(h * t); old(0f, y, w, h - y); drawRect(ink, Offset(0f, y), Size(w, 2 * cell)); return }
    when (turn.look) {
        PageLook.WIPE -> {
            // Blocks of ink eat their way across; the page is gone behind them.
            val b = 8 * cell; val rag = 5
            val f = t * t * (3f - 2f * t)
            var y = 0f; var row = 0
            while (y < h) {
                val gone = snap((w + rag * b) * f / b * b) - (row * 7 % 5) * b
                val g = (kotlin.math.floor(gone / b) * b).coerceIn(0f, w)
                if (turn.forward) { old(0f, y, w - g, b); if (g > 0f && g < w) drawRect(ink, Offset(w - g, y), Size(minOf(b, g), b)) }
                else { old(g, y, w - g, b); if (g > 0f && g < w) drawRect(ink, Offset((g - b).coerceAtLeast(0f), y), Size(b, b)) }
                y += b; row++
            }
        }
        PageLook.SLIDE -> {
            // Lifted off like the top photo of a pile.
            val d = snap(w * t * t * (3f - 2f * t)) * if (turn.forward) -1f else 1f
            old(0f, 0f, w, h, d)
            if (d != 0f) drawRect(ink, Offset(if (d < 0) w + d else d - cell, 0f), Size(cell, h))
        }
        else -> {
            // An opening closes on the old page, then opens on the new one: the outside is dark.
            val r = sqrt(w * w + h * h) / 2f * if (t < 0.5f) 1f - (t * 2f).let { it * it } else ((t - 0.5f) * 2f).let { it * it }
            if (t < 0.5f) old(0f, 0f, w, h)
            val b = 4 * cell; var y = 0f
            while (y < h) {
                val dy = y + b / 2f - h / 2f
                val half = if (r * r > dy * dy) kotlin.math.floor(sqrt(r * r - dy * dy) / b) * b else 0f
                drawRect(ink, Offset(0f, y), Size((w / 2f - half).coerceAtLeast(0f), b))
                drawRect(ink, Offset(w / 2f + half, y), Size((w / 2f - half).coerceAtLeast(0f), b))
                y += b
            }
        }
    }
}

private const val CUBE_MS = 560f

/**
 * Two faces of a cube turning round its middle, on black: the old page leaves to one side as the new one comes in
 * from the other, the cube a little further away halfway. Until the new page's picture is there, the old one waits.
 */
@Composable
private fun CubeTurn(old: ImageBitmap, new: ImageBitmap?, forward: Boolean, t: Float) {
    val e = t * t * (3f - 2f * t)
    val dir = if (forward) 1f else -1f
    val far = 1f - 0.14f * kotlin.math.sin(Math.PI.toFloat() * e)
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black) }) {
        @Composable fun face(pic: ImageBitmap, angle: Float, shift: Float, pivot: Float) = androidx.compose.foundation.Image(pic, null,
            Modifier.fillMaxSize().graphicsLayer {
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(pivot, 0.5f)
                cameraDistance = 14f * density
                rotationY = angle; translationX = shift * size.width; scaleX = far; scaleY = far
            }, contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
        face(old, -90f * e * dir, -e * dir, if (forward) 1f else 0f)
        if (new != null) face(new, 90f * (1f - e) * dir, (1f - e) * dir, if (forward) 0f else 1f)
    }
}
