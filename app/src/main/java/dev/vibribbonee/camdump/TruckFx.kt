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
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin

private const val T_IN = 850f
private const val T_OPEN = 1080f
private const val T_STEP = 90f
private const val T_HOP = 430f
private const val T_SLIDE = 150f
private const val T_SHUT = 200f
private const val T_WAIT = 160f
private const val T_GO = 620f
/** It keeps its speed until this share of the way in, then brakes hard. */
private const val T_BRAKE = 0.62f
private const val T_JOLT = 420f
private const val T_SPIN = 1500f
private const val T_BUMP = 750f
private const val T_READ = 650f
private const val T_SINK = 180f

/** Settings → Effects → Library sign: what the truck does with it. Stored by ordinal: add at the end. */
enum class TruckSign(val label: String) { BUMP("Bump"), SPIN("Spin") }

/**
 * Move all to the library: a truck drives in over the grid and stops near the edge, its tailgate comes down,
 * the photos fly into the back, the tailgate shuts and it drives off to the menu's side, past a Library sign that ends up
 * showing how many it brought.
 */
@Composable
internal fun TruckOverlay(vm: CamViewModel, s: Sending, centers: Map<Int, Offset>) {
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = vm.fxShades
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(s) { mutableFloatStateOf(0f) }
    var screen by remember { mutableStateOf(IntSize.Zero) }
    val shown = remember(s) { s.photos.filter { centers[it.index] != null }.take(PICKED_UP).ifEmpty { s.photos.take(4) } }
    val homes = remember(s) { Homes(shown.map { it.index }, centers, s.off) }
    val pics = remember(s, pal) { shown.map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    /** When each photo leaps: the ones nearest its back first. */
    val leaps = remember(s) {
        val out = FloatArray(shown.size)
        shown.indices.sortedWith(compareBy({ (centers[shown[it].index]?.x ?: 0f) * (if (s.right) 1f else -1f) }, { -(centers[shown[it].index]?.y ?: 0f) })).forEachIndexed { n, i -> out[i] = T_OPEN + n * T_STEP * minOf(1f, 9f / shown.size) }
        out
    }
    fun inAt(i: Int) = leaps[i] + T_HOP + T_SLIDE
    val shut = (shown.indices.maxOfOrNull { inAt(it) } ?: 0f) + 60f
    val go = shut + T_SHUT + T_WAIT
    val spins = vm.truckSign == TruckSign.SPIN
    // The sign is hit as it leaves; then it's read, and it sinks away.
    val hit = go + if (spins) T_GO * 0.42f else T_GO * 0.24f
    val still = hit + if (spins) T_SPIN else T_BUMP
    val end = still + T_READ + T_SINK
    val board = remember(s) { listOf("LIBRARY", "+${s.count}") }
    LaunchedEffect(s) {
        if (shown.isEmpty()) { s.done.complete(Unit); return@LaunchedEffect }
        val full = snapshotFlow { screen }.first { it != IntSize.Zero }.let { Size(it.width.toFloat(), it.height.toFloat()) }
        val start = withFrameNanos { it }
        val cues = ArrayList<Pair<Float, () -> Unit>>()
        var at = 60f; while (at < T_IN) { cues += at to { vm.sendTick(0.15f) }; at += 80f }
        cues += T_IN * T_BRAKE to { vm.sfx(Sfx.SWISH); vm.sendSwell((T_IN * (1f - T_BRAKE)).toLong()) }; cues += T_IN to { vm.sendHit(); vm.sfx(Sfx.STAMP); vm.thump = Offset(origin.x + full.width / 2f, origin.y + full.height * 0.86f) }; cues += T_OPEN - 40f to { vm.sfx(Sfx.LAND) }
        shown.indices.forEach { i -> cues += inAt(i) to { vm.sfx(Sfx.POP); vm.sendTick(0.3f + 0.6f * i / shown.size) } }
        cues += shut + T_SHUT to { vm.sendHit(); vm.sfx(Sfx.LAND) }
        cues += shut to { vm.sfx(Sfx.POP); s.packed = true }
        cues += go to { vm.sendLaunch() }; cues += hit to { vm.sendHit(); vm.sfx(if (spins) Sfx.SWISH else Sfx.STAMP) }
        if (spins) { var n = 1; while (n < SPINS * 2) { val k = n; cues += hit + spinAt(k / (SPINS * 2f)) * T_SPIN to { vm.sendTick(0.2f + 0.5f * (1f - k / (SPINS * 2f))) }; n++ } }
        cues += still to { vm.sfx(Sfx.SAVED) }
        at = go + 80f; while (at < go + T_GO) { cues += at to { vm.sendTick(0.25f) }; at += 60f }
        cues.sortBy { it.first }
        var next = 0
        while (t < end) {
            t = (withFrameNanos { it } - start) / 1e6f
            // It drives right over the grid: photos in its way jump up as it comes, and drop back behind it.
            val road = Road(full, cell, if (s.right) 1f else -1f); val mid = road.at(t, go); val ahead = road.w * 0.35f * (1f - t / T_IN).coerceIn(0f, 1f)
            homes.follow(full, origin, t, Size(road.w, road.h), Rect(mid - road.long / 2f - (if (s.right) 0f else ahead), road.ground - road.wheel - road.box.height, mid + road.long / 2f + (if (s.right) ahead else 0f), road.ground),
                Offset(0f, -1f)) { t >= leaps[it] }
            while (next < cues.size && cues[next].first <= t) cues[next++].second()
        }
        s.done.complete(Unit)
    }
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = -vm.pageShift }.onGloballyPositioned { origin = it.positionInRoot(); screen = it.size }.drawBehind {
        fun snap(v: Float) = fxSnap(v, cell)
        val dir = if (s.right) 1f else -1f
        val road = Road(size, cell, dir); val w = road.w; val h = road.h; val box = road.box; val cab = road.cab; val wheel = road.wheel; val long = road.long
        val inside = shown.indices.count { t >= inAt(it) }
        fun home(i: Int) = homes[i] ?: Offset(size.width / 2f, -h)
        val jolt = ((t - T_IN) / T_JOLT).let { if (it in 0f..1f) it else -1f }
        val o = ((t - go) / T_GO).coerceIn(0f, 1f)
        val x = road.at(t, go)
        val since = shown.indices.map { t - inAt(it) }.filter { it >= 0f }.minOrNull() ?: 999f
        val dip = (if (since < 120f) sin(PI.toFloat() * since / 120f) * 2 * cell else 0f) + 2 * cell * inside / shown.size
        // Stopping throws the body forward and down on its springs, then back.
        val spring = if (jolt >= 0f) sin(jolt * 2.5f * 2f * PI.toFloat()) * (1f - jolt) else if (t in T_IN * T_BRAKE..T_IN) 0.6f else 0f
        val lurch = snap(spring * 2.4f * cell); val nose = snap(spring.coerceAtLeast(0f) * 2 * cell)
        val rough = if (t < T_IN || o > 0f) (if ((x / (6 * cell)).toInt() % 2 == 0) cell else 0f) else 0f
        val ground = road.ground; val floor = ground - wheel - snap(dip) + 2 * cell
        // The truck's own space: u from its back forward, mirrored when it goes left.
        val back = snap(x - dir * long / 2f)
        fun rect(u: Float, y: Float, uw: Float, vh: Float, c: Color) = fxRect(c, Offset(if (dir > 0f) back + u else back - u - uw, y - rough), Size(uw, vh), cell)
        fun body(u: Float, y: Float, uw: Float, vh: Float, c: Color) = rect(u + lurch, y, uw, vh, c)
        val top = floor - box.height
        // The sign stands at the edge it leaves by: up when the tailgate shuts, down again once it's been read.
        val up = (((t - shut) / 160f).coerceIn(0f, 1f)).let { if (it < 1f) it * (2.2f - 1.2f * it) else 1f } * (1f - ((t - still - T_READ) / T_SINK).coerceIn(0f, 1f))
        if (up > 0f) clipRect(bottom = ground) { drawSign(board, spins, dir, if (t < hit) -1f else ((t - hit) / (still - hit)).coerceAtMost(1f), top - 6 * cell, ground, up, cell, shades) }
        // The back's open side, dark, and the photos going in behind the side wall.
        if (!FxLook.glass) body(0f, top, box.width, box.height, shades[3])
        val door = when { t < T_IN -> 1f; t < T_OPEN -> 1f - (t - T_IN) / (T_OPEN - T_IN); t < shut -> 0f; else -> ((t - shut) / T_SHUT).coerceIn(0f, 1f) }
        val behind = Offset(back - dir * (w / 2f + 2 * cell), floor - h / 2f - 3 * cell)
        shown.indices.forEach { i ->
            val lt = t - leaps[i] - T_HOP
            if (lt in 0f..T_SLIDE) clipRect(left = if (dir > 0f) 0f else back, right = if (dir > 0f) back else size.width) {
                drawPhoto(pics[i], behind + Offset(dir * (w + 4 * cell) * lt / T_SLIDE, 0f), Size(w, h), cell, shades[3])
            }
        }
        // The Player look: the truck is made of glass blocks, flying together where it stops (owner's idea, after the
        // GameCube's menus building things out of cubes).
        if (FxLook.glass) drawBlocks(truckBlocks(back, dir, top, floor, ground, box, cab, wheel, door, x, lurch), built = (t / T_IN).coerceIn(0f, 1f), seed = 77)
        else {
        // The side wall with a little picture on it.
        body(cell, top + cell, box.width - 2 * cell, box.height - 2 * cell, shades[0])
        body(cell, floor - 4 * cell, box.width - 2 * cell, cell, shades[2])
        val iw = snap(box.width * 0.4f); val ih = snap(iw * 0.8f); val iu = snap((box.width - iw) / 2f); val iy = snap(top + (box.height - ih) / 2f)
        body(iu, iy, iw, ih, shades[3]); body(iu + cell, iy + cell, iw - 2 * cell, ih - 2 * cell, shades[1])
        body(iu + 3 * cell, iy + 3 * cell, 3 * cell, 3 * cell, shades[0])
        val hills = ((iw - 2 * cell) / cell).toInt()
        for (k in 0 until hills) { val up = (3 + 3 * sin(k * 0.55f)).toInt().coerceAtLeast(1) * cell; body(iu + cell + k * cell, iy + ih - cell - up, cell, up, shades[2]) }
        // The cab: bonnet, window, light.
        val ch = snap(box.height * 0.74f)
        body(box.width, floor + nose - ch, cab - 4 * cell, ch, shades[3]); body(box.width, floor + nose - snap(ch * 0.5f), cab, snap(ch * 0.5f), shades[3])
        body(box.width + cell, floor + nose - ch + cell, cab - 6 * cell, ch - 2 * cell, shades[2]); body(box.width + cell, floor + nose - snap(ch * 0.5f) + cell, cab - 2 * cell, snap(ch * 0.5f) - 2 * cell, shades[2])
        body(box.width + snap(cab * 0.35f), floor + nose - ch + 3 * cell, cab - 6 * cell - snap(cab * 0.35f), snap(ch * 0.36f), shades[0])
        body(box.width + cab - 3 * cell, floor + nose - snap(ch * 0.34f), 2 * cell, 3 * cell, shades[0])
        rect(-cell, floor - cell, long + 2 * cell, 2 * cell, shades[3])
        // The tailgate: down as a ramp, up when it's shut.
        val reach = snap(box.height * 0.55f); val a = PI.toFloat() / 2f * door - 0.35f * (1f - door); val steps = (reach / cell).toInt()
        for (k in 0..steps) rect(snap(-cos(a) * k * cell) - 2 * cell, snap(floor - 2 * cell - sin(a) * k * cell), 2 * cell, 2 * cell, shades[3])
        // Wheels: a spoke going round.
        for (u in listOf(box.width * 0.24f, box.width + cab * 0.45f)) {
            val r = wheel; val cu = snap(u); val cy = ground - r
            if (FxLook.soft) { val c = Offset(if (dir > 0f) back + cu else back - cu, cy); drawCircle(Color(0xFF4A4F56), r, c); drawCircle(shades[1], r * 0.5f, c); val a = x / r
                drawCircle(shades[3], r * 0.13f, c + Offset(cos(a), sin(a)) * (r * 0.3f)); continue }
            for (row in 0 until (2 * r / cell).toInt()) {
                val dy = (row + 0.5f) * cell - r; val half = snap(kotlin.math.sqrt((r * r - dy * dy).coerceAtLeast(0f))); if (half <= 0f) continue
                drawRect(shades[3], Offset((if (dir > 0f) back + cu else back - cu) - half, cy + row * cell - r), Size(2 * half, cell))
            }
            val c = Offset(if (dir > 0f) back + cu else back - cu, cy); val turn = x / r
            drawRect(shades[1], c - Offset(2 * cell, 2 * cell), Size(4 * cell, 4 * cell))
            drawRect(shades[3], c + Offset(snap(cos(turn) * cell) - cell / 2f, snap(sin(turn) * cell) - cell / 2f), Size(cell, cell))
        }
        // The exhaust stands up behind the cab; smoke leaves its top, trailing back and up, growing as it thins.
        val pipe = top - 5 * cell
        rect(box.width + cell, pipe, 2 * cell, floor - ch - pipe, shades[3]); rect(box.width, pipe, 4 * cell, cell, shades[3])
        if (o > 0f || t < T_IN) for (k in 0 until 6) {
            val p = ((t / 520f + k / 6f) % 1f); val z = (3 + (p * 5).toInt()) * cell
            val px = back + dir * (box.width + 2 * cell - p * 26 * cell); val py = pipe - rough - 3 * cell - p * 24 * cell
            fxDot((if (FxLook.soft) shades[1] else shades[2]).copy(alpha = 0.75f * (1f - p)), Offset(snap(px - z / 2f), snap(py - z / 2f)), z)
        }
        // Tyres dragging and the stop: dust rolls out from under the wheels.
        val slam = t - T_IN * T_BRAKE
        if (slam in 0f..900f) for (k in 0 until 14) {
            val p = (slam - k * 32f) / 480f; if (p < 0f || p > 1f) continue
            val from = if (k % 2 == 0) box.width * 0.24f else box.width + cab * 0.45f; val z = (4 + (k * 5 % 4) + (p * 5).toInt()) * cell
            val px = back + dir * (from - wheel - (k * 7 % 5) * cell - p * 9 * cell * (if (k % 3 == 0) -1f else 1f)); val py = ground - z - p * (3 + k % 4) * 3 * cell
            fxDot((if (k % 2 == 0 || FxLook.soft) shades[1] else shades[2]).copy(alpha = 0.9f * (1f - p)), Offset(snap(px - z / 2f), snap(py)), z)
        }
        }
        // Leaping over the roof and down to behind the tailgate.
        shown.indices.sortedByDescending { leaps[it] }.forEach { i ->
            val g = (t - leaps[i]) / T_HOP; if (g >= 1f) return@forEach
            if (g < 0f) { homes[i]?.let { drawPhoto(pics[i], it, Size(w, h), cell, shades[3]) }; return@forEach }
            val at = home(i)
            val over = Offset((at.x + behind.x) / 2f, minOf(at.y, top) - h * 1.3f)
            drawPhoto(pics[i], at * ((1f - g) * (1f - g)) + over * (2f * g * (1f - g)) + behind * (g * g), Size(w, h), cell, shades[3])
        }
    })
}

/** The truck's sizes on a screen of [size], and where it drives. */
private class Road(val size: Size, val cell: Float, val dir: Float) {
    private fun snap(v: Float) = fxSnap(v, cell)
    val w = snap(TileSize.on(size)); val h = snap(TileSize.on(size) * 112f / 128f)
    val box = Size(snap(w * 1.35f), h + 8 * cell); val cab = snap(w * 0.55f); val wheel = snap(w * 0.14f).coerceAtLeast(4 * cell)
    val long = box.width + cab; val ground = snap(size.height * 0.86f)
    /** Its middle at [t], leaving at [go]. */
    /** Where it is at [t]: in the Player look it builds itself where it stops instead of driving in. */
    fun at(t: Float, go: Float): Float = x(if (FxLook.glass) maxOf(t, T_IN) else t, go)
    fun x(t: Float, go: Float): Float {
        // In from the side it's not going to, braking hard at the end; off with a little step back first.
        val f = (t / T_IN).coerceIn(0f, 1f).let { q -> val fast = 2f * T_BRAKE / (1f + T_BRAKE)
            if (q < T_BRAKE) fast * q / T_BRAKE else 1f - (1f - fast) * ((1f - q) / (1f - T_BRAKE)).pow(2) }
        val o = ((t - go) / T_GO).coerceIn(0f, 1f)
        // It stops with its nose just short of the edge it leaves by, so there's room behind it.
        val park = size.width / 2f + dir * ((size.width - long) / 2f - 4 * cell).coerceAtLeast(0f)
        val come = size.width + long; val leave = long + 12 * cell
        return park - dir * come * (1f - f) + dir * (if (o < 0.18f) -4 * cell * sin(PI.toFloat() * o / 0.36f) else leave * ((o - 0.18f) / 0.82f).let { it * it } - 4 * cell * (1f - (o - 0.18f) / 0.82f))
    }
}

private const val SPINS = 6
/** When (0..1 of the spin) the board has done share [k] of its turns: fast first, slower and slower. */
private fun spinAt(k: Float) = 1f - (1f - k).coerceAtLeast(0f).pow(0.5f)

/**
 * The Library sign: a board on a pole at the edge the truck leaves by. [f] = how far along the hit is (-1 = not yet):
 * spinning, the board whirls round its pole, slowing down, and stops with its other side in front; bumped, pole and all
 * is knocked aside, swings back and the number is up.
 */
internal fun DrawScope.drawSign(texts: List<String>, spins: Boolean, dir: Float, f: Float, bottom: Float, ground: Float, up: Float, cell: Float, shades: List<Color>) {
    fun snap(v: Float) = fxSnap(v, cell)
    val k = if (size.width / cell > 150) 2 else 1
    val bw = (texts.maxOf { PixelFont.width(it, k) } + 9) * cell; val bh = (PixelFont.H * k + 8) * cell
    val pole = snap(size.width / 2f + dir * (size.width / 2f - (if (spins) bw / 2f + 2 * cell else 3 * cell)))
    val sink = snap((ground - bottom + bh) * (1f - up))
    val turns = if (!spins || f < 0f) 0f else 1f - (1f - f).pow(2)
    // Half turns so far: an odd number shows the other side.
    val half = turns * (SPINS * 2 - 1); val face = if (spins) cos(half * PI.toFloat()) else 1f
    val text = if (f < 0f) texts[0] else if (spins) texts[if (face >= 0f) 0 else 1] else if (f > 0.12f) texts[1] else texts[0]
    val swing = if (spins || f < 0f) 0f else cos(f * 3.5f * PI.toFloat()).let { if (f < 0.06f) f / 0.06f else it } * (1f - f) * 8 * cell * dir
    // The pole bends: each cell higher leans further.
    val height = ground - bottom + bh / 2f; var y = 0f
    while (y < height) { drawRect(shades[3], Offset(snap(pole + swing * (y / height).pow(2)) - cell, ground - y - cell + sink), Size(2 * cell, cell)); y += cell }
    val width = snap(bw * abs(face)).coerceAtLeast(2 * cell); val at = snap(pole + swing)
    val left = if (spins) snap(at - width / 2f) else if (dir > 0f) at + cell - width else at - cell
    val top = snap(bottom - bh) + sink
    fxRect(shades[3], Offset(left, top), Size(width, bh), cell)
    if (width <= 4 * cell) return
    if (FxLook.soft) { softPlate(Offset(left, top), Size(width, bh), bh * 0.25f); softText(text, Offset(left + width / 2f, top + bh / 2f), bh * 0.52f, abs(face), if (text == texts[1]) shades[2] else Color(0xFF4A4F56)); return }
    drawRect(if (text == texts[1]) shades[1] else shades[0], Offset(left + cell, top + cell), Size(width - 2 * cell, bh - 2 * cell))
    val tw = PixelFont.width(text, k); val squeeze = abs(face); val mid = left + width / 2f
    PixelFont.draw(text, 0, 0, k) { x, py -> drawRect(shades[3], Offset(snap(mid + (x - tw / 2f) * cell * squeeze), top + (4 + py) * cell), Size(cell, cell)) }
}

/**
 * The truck as glass blocks ([drawBlocks]), in its own space as [TruckOverlay] draws it ([back] its back, [dir] the way
 * it faces): wheels (cubes that tumble as it rolls), the box (a brighter picture on its side), the cab (its window
 * clear glass) and the tailgate, a column of blocks that lies down as a ramp while [door] is 0.
 */
private fun truckBlocks(back: Float, dir: Float, top: Float, floor: Float, ground: Float, box: Size, cab: Float, wheel: Float, door: Float, x: Float, lurch: Float): List<Block> {
    val out = ArrayList<Block>()
    fun sx(u: Float) = if (dir > 0f) back + u else back - u
    val ry = if (dir > 0f) 0f else -0.44f
    val bh = box.height / 4f; val cols = (box.width / bh).let { kotlin.math.round(it).toInt() }.coerceAtLeast(3); val bw = box.width / cols
    for (u in listOf(box.width * 0.24f, box.width + cab * 0.45f)) out += Block(Offset(sx(u), ground - wheel), wheel * 1.7f, wheel * 1.7f, 0.9f, rx = -dir * x / wheel, ry = ry)
    for (r in 3 downTo 0) for (c in 0 until cols) {
        val picture = r in 1..2 && c in cols / 3 until cols - cols / 3
        out += Block(Offset(sx((c + 0.5f) * bw + lurch), top + (r + 0.5f) * bh), bw * 0.96f, bh * 0.96f, if (picture) 1f else 0.85f, ry = ry)
    }
    val cabCols = (cab / bw).let { kotlin.math.round(it).toInt() }.coerceAtLeast(2)
    for (r in 0 until 3) for (c in 0 until (if (r == 2) cabCols - 1 else cabCols)) {
        // Its window is clear glass; a bright light at the front.
        val g = when { r == 0 && c == cabCols - 1 -> 1f; r == 2 || (r == 1 && c >= 1) -> 0.3f; else -> 0.85f }
        out += Block(Offset(sx(box.width + (c + 0.5f) * bw + lurch), floor - (r + 0.5f) * bh), bw * 0.96f, bh * 0.96f, g, ry = ry)
    }
    // The tailgate turns about the floor at its back: up when shut, a ramp when open.
    val a = (PI / 2).toFloat() * door - 0.35f * (1f - door)
    for (k in 0 until 3) out += Block(Offset(sx(-bw * 0.5f - cos(a) * (k + 0.5f) * bh * 0.2f - (if (door < 1f) cos(a) * k * bh * 0.8f else 0f)), floor - bh * 0.5f - sin(a) * (k + 0.5f) * bh), bw * 0.9f, bh * 0.9f, 0.8f, ry = ry)
    return out
}
