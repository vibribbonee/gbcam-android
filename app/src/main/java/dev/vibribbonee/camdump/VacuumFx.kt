package dev.vibribbonee.camdump

import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.IntSize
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

private const val V_OUT = 300f
private const val V_STEP = 170f
private const val V_TUG = 130f
private const val V_FLY = 330f
private const val V_IN = 130f
private const val V_HOSE = 260f
private const val V_AWAY = 240f
private const val V_COUGH = 900f

/**
 * The Vacuum way of sending: a nozzle on a hose comes out of the port (or, to the library, out of the menu's side) and
 * the photos are sucked in, a lump running down the hose for each. To the cartridge it keeps running until the write
 * is done; if that fails it coughs them back out.
 */
@Composable
internal fun VacuumOverlay(vm: CamViewModel, s: Sending, centers: Map<Int, Offset>) {
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = vm.fxShades
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(s) { mutableFloatStateOf(0f) }
    var away by remember(s) { mutableStateOf<Float?>(null) }
    var failed by remember(s) { mutableStateOf(false) }
    val shown = remember(s) { s.photos.filter { centers[it.index] != null }.take(PICKED_UP).ifEmpty { s.photos.take(3) } }
    val homes = remember(s) { Homes(shown.map { it.index }, centers, s.off) }
    val step = V_STEP * minOf(1f, 6f / shown.size.coerceAtLeast(1))
    var screen by remember { mutableStateOf(IntSize.Zero) }
    val pics = remember(s, pal) { shown.map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    fun swallowed(i: Int) = V_OUT + i * step + V_TUG + V_FLY + V_IN
    LaunchedEffect(s) {
        if (shown.isEmpty()) { s.done.complete(Unit); return@LaunchedEffect }
        val full = snapshotFlow { screen }.first { it != IntSize.Zero }.let { Size(it.width.toFloat(), it.height.toFloat()) }
        val start = withFrameNanos { it }
        vm.sfx(Sfx.POP); vm.sendSwell((swallowed(shown.size - 1)).toLong())
        val all = swallowed(shown.size - 1) + V_HOSE
        var gone = 0; var end = Float.MAX_VALUE; var hum = V_OUT
        while (t < end) {
            t = (withFrameNanos { it } - start) / 1e6f
            homes.follow(full, origin, t, Size(TileSize.on(full), TileSize.on(full) * 112f / 128f), nozzleAt(full, s, cell), if (s.toCart) Offset(0f, -1f) else Offset(if (s.right) -1f else 1f, 0f)) { t >= V_OUT + it * step }
            if (gone == shown.size) s.packed = true
            while (gone < shown.size && t >= swallowed(gone)) { vm.sfx(Sfx.POP); vm.sendTick(0.4f + 0.6f * gone / shown.size); gone++ }
            if (away == null && t >= hum) { vm.sendTick(0.1f); hum = t + 90f }
            if (away == null && t >= all && s.result?.isCompleted != false) {
                failed = s.result != null && !runCatching { s.result.getCompleted() }.getOrDefault(false)
                away = t; end = t + if (failed) V_COUGH else V_AWAY + if (s.toCart) 0f else 160f
                if (failed) { vm.sendBonk(); vm.sfx(Sfx.SWISH) } else if (s.toCart) vm.sendHit() else { vm.sfx(Sfx.LAND); vm.askPeek() }
            }
        }
        s.done.complete(Unit)
    }
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = -vm.pageShift }.onGloballyPositioned { origin = it.positionInRoot(); screen = it.size }.drawBehind {
        fun snap(v: Float) = fxSnap(v, cell)
        val w = snap(TileSize.on(size)); val h = snap(TileSize.on(size) * 112f / 128f)
        // Its own space: u along the mouth, v from the lip into the hose; d points into it.
        val d = if (s.toCart) Offset(0f, 1f) else Offset(if (s.right) 1f else -1f, 0f)
        val wide = if (s.toCart) w else h; val long = if (s.toCart) h else w
        val hw = snap(wide / 2f) + 3 * cell; val hose = snap(hw * 0.3f); val funnel = snap(hw * 0.62f); val reach = funnel + 13 * cell
        val gone = away
        val out = (t / V_OUT).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) } * (1f - ((t - (gone ?: t) - (if (failed) V_COUGH - V_AWAY else 0f)) / V_AWAY).coerceIn(0f, 1f).let { it * it })
        val shake = if (gone == null && t > V_OUT) sin(t / 28f).let { if (it > 0.4f) cell else if (it < -0.4f) -cell else 0f } else 0f
        val edge = when { s.toCart -> Offset(snap(size.width / 2f), size.height); s.right -> Offset(size.width, snap(size.height * 0.3f)); else -> Offset(0f, snap(size.height * 0.3f)) }
        val lip = edge - d * snap(reach * out)
        fun box(u: Float, v: Float, uw: Float, vh: Float, c: Color) {
            val a = lip + d * v + Offset(d.y, abs(d.x)) * (u + shake)
            val sz = if (s.toCart) Size(uw, vh) else Size(vh, uw)
            drawRect(c, if (d.x < 0f) a - Offset(vh, 0f) else a, sz)
        }
        // Air rushing in.
        if (gone == null && t > V_OUT * 0.6f) for (k in 0 until 18) {
            val seed = (k * 37 % 18) / 18f; val f = (t / 420f + seed) % 1f; val a = PI * (0.12 + 0.76 * ((k * 7 % 18) / 17.0))
            val r = (1f - f * f) * long * 1.5f
            val u = (cos(a) * (r + hw * 0.5f)).toFloat(); val v = -(sin(a) * r).toFloat()
            box(snap(u), snap(v), cell, (if (k % 3 == 0) 3 else 2) * cell, shades[if (k % 2 == 0) 2 else 3].copy(alpha = 0.3f + 0.6f * f))
        }
        val before = lip - d * (long / 2f); val inside = lip + d * (long / 2f + 2 * cell)
        fun stage(i: Int) = t - V_OUT - i * step
        // Going in: only what's still outside the lip shows.
        clipRect(left = if (d.x < 0f) lip.x else 0f, right = if (d.x > 0f) lip.x else size.width, bottom = if (d.y > 0f) lip.y else size.height) {
            shown.indices.forEach { i -> val g = (stage(i) - V_TUG - V_FLY) / V_IN; if (g in 0f..1f) drawPhoto(pics[i], before + (inside - before) * g, Size(w, h), cell, shades[3]) }
        }
        nozzle(::box, shades, cell, hw, hose, funnel, reach) { v ->
            // A lump for each photo on its way down the hose.
            var fat = 0f
            for (i in shown.indices) { val g = (t - swallowed(i)) / V_HOSE; if (g in 0f..1f) fat = maxOf(fat, 1f - abs(v - funnel * 0.4f - g * (reach - funnel * 0.4f)) / (6 * cell)) }
            snap(fat.coerceAtLeast(0f) * 4 * cell)
        }
        // Tugged off their spots one by one, faster and faster to just before the lip.
        shown.indices.reversed().forEach { i ->
            val at = homes[i] ?: return@forEach; val e = stage(i)
            if (e < 0f) { drawPhoto(pics[i], at, Size(w, h), cell, shades[3]); return@forEach }
            if (e < V_TUG) { drawPhoto(pics[i], at + Offset(if ((e / 32f).toInt() % 2 == 0) cell else -cell, 0f), Size(w, h), cell, shades[3]); return@forEach }
            val f = (e - V_TUG) / V_FLY; if (f >= 1f) return@forEach
            val g = f * f; val bend = before - d * (long * 0.9f)
            drawPhoto(pics[i], at * ((1f - g) * (1f - g)) + bend * (2f * g * (1f - g)) + before * (g * g), Size(w, h), cell, shades[3])
        }
        // Coughed back out: up, apart, and down off the screen.
        if (failed && gone != null) shown.indices.forEach { i ->
            val e = (t - gone - i * 50f) / 1000f; if (e < 0f) return@forEach
            val side = (i - (shown.size - 1) / 2f) * 0.55f + if (shown.size == 1) 0.5f else 0f
            drawPhoto(pics[i], Offset(lip.x + side * size.width * e, lip.y - long / 2f - size.height * (1.9f * e - 3.4f * e * e)), Size(w, h), cell, shades[3])
        }
    })
}

/** What the nozzle covers on a screen of [size]. */
private fun nozzleAt(size: Size, s: Sending, cell: Float): Rect {
    val side = TileSize.on(size); val half = (if (s.toCart) side else side * 112f / 128f) / 2f + 3 * cell; val reach = half * 0.62f + 13 * cell; val y = size.height * 0.3f
    return when { s.toCart -> Rect(size.width / 2f - half, size.height - reach, size.width / 2f + half, size.height)
        s.right -> Rect(size.width - reach, y - half, size.width, y + half); else -> Rect(0f, y - half, reach, y + half) }
}

/** The nozzle and its ribbed hose, in rows from the lip in. */
private fun DrawScope.nozzle(box: (Float, Float, Float, Float, Color) -> Unit, shades: List<Color>, cell: Float, hw: Float, hose: Float, funnel: Float, reach: Float, lump: (Float) -> Float) {
    var v = 0f
    // Smooth in the 3DS look: rows of a pixel.
    val row = if (FxLook.soft) 1f else cell
    while (v < reach + 2 * cell) {
        val half = if (v < 4 * cell) hw else if (v < funnel) hose + fxSnap((hw - hose) * (1f - (v - 4 * cell) / (funnel - 4 * cell)), cell) else hose
        val b = half + if (v >= 4 * cell) lump(v) else 0f
        box(-b, v, 2 * b, row, shades[3])
        if (v >= cell && (v < 3 * cell || v >= 4 * cell)) {
            val rib = v >= funnel && ((v - funnel) / cell).toInt() % 4 == 0
            if (!rib) { box(-b + cell, v, 2 * b - 2 * cell, row, shades[if (v < 3 * cell) 2 else 1]); if (v > 3 * cell) box(-b + 2 * cell, v, 2 * cell, row, shades[0]) }
        }
        v += row
    }
}
