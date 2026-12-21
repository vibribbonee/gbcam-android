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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

private const val T_IN = 650f
private const val T_OPEN = 850f
private const val T_STEP = 140f
private const val T_HOP = 330f
private const val T_SLIDE = 150f
private const val T_SHUT = 200f
private const val T_WAIT = 160f
private const val T_GO = 620f

/** Move all to the library: a truck pulls up, the photos hop in at the back, the tailgate shuts and it drives off to the menu's side. */
@Composable
internal fun TruckOverlay(vm: CamViewModel, s: Sending, centers: Map<Int, Offset>) {
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = remember(pal) { List(4) { Color(pal.argb(it)) } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(s) { mutableFloatStateOf(0f) }
    val shown = remember(s) { s.photos.filter { centers[it.index] != null }.take(HOPPING).ifEmpty { s.photos.take(4) } }
    val homes = remember(s) { shown.map { centers[it.index] } }
    val pics = remember(s, pal) { shown.map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    fun inAt(i: Int) = T_OPEN + i * T_STEP + T_HOP + T_SLIDE
    val shut = inAt(shown.size - 1) + 60f
    val go = shut + T_SHUT + T_WAIT
    LaunchedEffect(s) {
        if (shown.isEmpty()) { s.done.complete(Unit); return@LaunchedEffect }
        val start = withFrameNanos { it }
        val cues = ArrayList<Pair<Float, () -> Unit>>()
        var at = 60f; while (at < T_IN) { cues += at to { vm.sendTick(0.15f) }; at += 80f }
        cues += T_IN to { vm.sfx(Sfx.SWISH) }; cues += T_OPEN to { vm.sfx(Sfx.LAND) }
        shown.indices.forEach { i -> cues += inAt(i) to { vm.sfx(Sfx.POP); vm.sendTick(0.3f + 0.6f * i / shown.size) } }
        cues += shut + T_SHUT to { vm.sendHit(); vm.sfx(Sfx.LAND) }
        cues += go to { vm.sendLaunch() }; cues += go + 180f to { vm.askPeek() }
        at = go + 80f; while (at < go + T_GO) { cues += at to { vm.sendTick(0.25f) }; at += 60f }
        cues.sortBy { it.first }
        var next = 0
        while (t < go + T_GO) {
            t = (withFrameNanos { it } - start) / 1e6f
            while (next < cues.size && cues[next].first <= t) cues[next++].second()
        }
        s.done.complete(Unit)
    }
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = -vm.pageShift }.onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        fun snap(v: Float) = round(v / cell) * cell
        val w = snap(TileSize.on(size)); val h = snap(TileSize.on(size) * 112f / 128f)
        val box = Size(snap(w * 1.35f), h + 8 * cell); val cab = snap(w * 0.55f); val wheel = snap(w * 0.14f).coerceAtLeast(4 * cell)
        val long = box.width + cab; val dir = if (s.right) 1f else -1f
        val inside = shown.indices.count { t >= inAt(it) }
        // In from the side it's not going to, braking; off with a little step back first.
        val f = (t / T_IN).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) }
        val o = ((t - go) / T_GO).coerceIn(0f, 1f)
        val mid = size.width / 2f
        val far = size.width / 2f + long
        val x = mid - dir * far * (1f - f) + dir * (if (o < 0.18f) -4 * cell * sin(PI.toFloat() * o / 0.36f) else far * ((o - 0.18f) / 0.82f).let { it * it } - 4 * cell * (1f - (o - 0.18f) / 0.82f))
        val since = shown.indices.map { t - inAt(it) }.filter { it >= 0f }.minOrNull() ?: 999f
        val dip = (if (since < 120f) sin(PI.toFloat() * since / 120f) * 2 * cell else 0f) + 2 * cell * inside / shown.size
        val rough = if (t < T_IN || o > 0f) (if ((x / (6 * cell)).toInt() % 2 == 0) cell else 0f) else 0f
        val ground = snap(size.height * 0.86f); val floor = ground - wheel - snap(dip) + 2 * cell
        // The truck's own space: u from its back forward, mirrored when it goes left.
        val back = snap(x - dir * long / 2f)
        fun rect(u: Float, y: Float, uw: Float, vh: Float, c: Color) = drawRect(c, Offset(if (dir > 0f) back + u else back - u - uw, y - rough), Size(uw, vh))
        val top = floor - box.height
        // The back's open side, dark, and the photos going in behind the side wall.
        rect(0f, top, box.width, box.height, shades[3])
        val door = when { t < T_IN -> 1f; t < T_OPEN -> 1f - (t - T_IN) / (T_OPEN - T_IN); t < shut -> 0f; else -> ((t - shut) / T_SHUT).coerceIn(0f, 1f) }
        val behind = Offset(back - dir * (w / 2f + 2 * cell), floor - h / 2f - 3 * cell)
        shown.indices.forEach { i ->
            val lt = t - T_OPEN - i * T_STEP - T_HOP
            if (lt in 0f..T_SLIDE) clipRect(left = if (dir > 0f) 0f else back, right = if (dir > 0f) back else size.width) {
                drawPhoto(pics[i], behind + Offset(dir * (w + 4 * cell) * lt / T_SLIDE, 0f), Size(w, h), cell, shades[3])
            }
        }
        // The side wall with a little picture on it.
        rect(cell, top + cell, box.width - 2 * cell, box.height - 2 * cell, shades[0])
        rect(cell, floor - 4 * cell, box.width - 2 * cell, cell, shades[2])
        val iw = snap(box.width * 0.4f); val ih = snap(iw * 0.8f); val iu = snap((box.width - iw) / 2f); val iy = snap(top + (box.height - ih) / 2f)
        rect(iu, iy, iw, ih, shades[3]); rect(iu + cell, iy + cell, iw - 2 * cell, ih - 2 * cell, shades[1])
        rect(iu + 3 * cell, iy + 3 * cell, 3 * cell, 3 * cell, shades[0])
        val hills = ((iw - 2 * cell) / cell).toInt()
        for (k in 0 until hills) { val up = (3 + 3 * sin(k * 0.55f)).toInt().coerceAtLeast(1) * cell; rect(iu + cell + k * cell, iy + ih - cell - up, cell, up, shades[2]) }
        // The cab: bonnet, window, light.
        val ch = snap(box.height * 0.74f)
        rect(box.width, floor - ch, cab - 4 * cell, ch, shades[3]); rect(box.width, floor - snap(ch * 0.5f), cab, snap(ch * 0.5f), shades[3])
        rect(box.width + cell, floor - ch + cell, cab - 6 * cell, ch - 2 * cell, shades[2]); rect(box.width + cell, floor - snap(ch * 0.5f) + cell, cab - 2 * cell, snap(ch * 0.5f) - 2 * cell, shades[2])
        rect(box.width + snap(cab * 0.35f), floor - ch + 3 * cell, cab - 6 * cell - snap(cab * 0.35f), snap(ch * 0.36f), shades[0])
        rect(box.width + cab - 3 * cell, floor - snap(ch * 0.34f), 2 * cell, 3 * cell, shades[0])
        rect(-cell, floor - cell, long + 2 * cell, 2 * cell, shades[3])
        // The tailgate: down as a ramp, up when it's shut.
        val reach = snap(box.height * 0.55f); val a = PI.toFloat() / 2f * door - 0.35f * (1f - door); val steps = (reach / cell).toInt()
        for (k in 0..steps) rect(snap(-cos(a) * k * cell) - 2 * cell, snap(floor - 2 * cell - sin(a) * k * cell), 2 * cell, 2 * cell, shades[3])
        // Wheels: a spoke going round.
        for (u in listOf(box.width * 0.24f, box.width + cab * 0.45f)) {
            val r = wheel; val cu = snap(u); val cy = ground - r
            for (row in 0 until (2 * r / cell).toInt()) {
                val dy = (row + 0.5f) * cell - r; val half = snap(kotlin.math.sqrt((r * r - dy * dy).coerceAtLeast(0f))); if (half <= 0f) continue
                drawRect(shades[3], Offset((if (dir > 0f) back + cu else back - cu) - half, cy + row * cell - r), Size(2 * half, cell))
            }
            val c = Offset(if (dir > 0f) back + cu else back - cu, cy); val turn = x / r
            drawRect(shades[1], c - Offset(2 * cell, 2 * cell), Size(4 * cell, 4 * cell))
            drawRect(shades[3], c + Offset(snap(cos(turn) * cell) - cell / 2f, snap(sin(turn) * cell) - cell / 2f), Size(cell, cell))
        }
        // Puffs out of the exhaust.
        if (o > 0f || t < T_IN) for (k in 0 until 5) {
            val p = ((t / 380f + k / 5f) % 1f); val z = (2 + (p * 4).toInt()) * cell
            drawRect(shades[2].copy(alpha = 0.6f * (1f - p)), Offset(snap(back - dir * (4 * cell + p * 22 * cell) - z / 2f), snap(ground - 3 * cell - p * 12 * cell)), Size(z, z))
        }
        // Still on their spots, then a hop to behind the truck.
        shown.indices.reversed().forEach { i ->
            val at = homes[i]?.let { it - origin } ?: Offset(mid - dir * size.width, -h); val lt = t - T_OPEN - i * T_STEP
            if (lt < 0f) { drawPhoto(pics[i], at, Size(w, h), cell, shades[3]); return@forEach }
            val g = lt / T_HOP; if (g >= 1f) return@forEach
            val over = Offset((at.x + behind.x) / 2f, minOf(at.y, behind.y) - 26 * cell)
            drawPhoto(pics[i], at * ((1f - g) * (1f - g)) + over * (2f * g * (1f - g)) + behind * (g * g), Size(w, h), cell, shades[3])
        }
    })
}
