package dev.vibribbonee.camdump

import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CompletableDeferred

/** How photos look when they're sent between the cartridge and the library (GB mode only). */
/** Stored by ordinal: new ones go at the end; [shown] is the order in Settings. */
/** What the menu's Library item does when something lands on it (Look & sound → Landing). Stored by ordinal: add at the end. */
enum class LibraryHit(val label: String, val knock: Boolean, val poof: Boolean, val damping: Float) {
    WIGGLE("Wiggle", true, true, 0.28f), BOUNCE("Bounce", true, true, 0.55f), POOF("Poof", false, true, 1f), OFF("Off", false, false, 1f);
}

enum class SendLook(val label: String) {
    FULL("Full"), SHORT("Short"), OFF("Off"), BITS("Bits");
    companion object { val shown = listOf(FULL, SHORT, BITS, OFF) }
}

/**
 * Photos on their way: [move] = the photos themselves leave their spots (QuickDump), otherwise a copy goes and the
 * photo stays (Keep, Put on cartridge). [toCart] = to the cartridge (down out the bottom, where the reader plugs
 * in), else to the library (out the menu's side, [right], at the Library item's height). [done] completes when
 * the animation has played.
 */
class Sending(val photos: List<CameraSave.Photo>, val move: Boolean, val full: Boolean, val toCart: Boolean, val right: Boolean,
              /** In the cable it hops and stomps to get through, instead of shoving. */
              val hop: Boolean = true,
              /** To the cartridge: whether the write worked. Until it's known the packet pushes into the cable. */
              val result: kotlinx.coroutines.Deferred<Boolean>? = null,
              /** Bits: the photo breaks into tiles that fly off one after another, no envelope. */
              val bits: Boolean = false) {
    val indices = photos.map { it.index }.toSet()
    val done = CompletableDeferred<Unit>()
}

/** One grid tile's side in pixels, from the last tile laid out (all tiles are the same size). */
internal object TileSize { var px = 0 }

private const val SHOWN = 6
private const val STAGGER = 90f
private const val RISE = 620f
private const val CHARGE = 1000f
private const val LAUNCH = 1700f
private const val FLY_FULL = 550f
private const val EXIT = 600f
private const val FLY_SHORT = 420f
/** One hop in the cable, landing to landing. */
private const val HOP = 560f

/**
 * The send: each photo lifts off its tile (a copy, or the photo itself for a move), gets wrapped in a paper packet
 * (sides fold in, the bottom comes up, the flap folds down and gets a seal). Short: it curves straight off to
 * where it's going. Full: it curves up to the top middle, gathers with the others, charges up (shaking harder,
 * rings going out, ticks and buzzes rising), then swoops off. To the library it arcs out the menu's side at the
 * Library item's height, squeezing smaller in whole cells as it goes in; to the cartridge it dives down into the
 * bottom edge, where the reader plugs in, and hits it with a buzz. Drawn in whole grid cells in the photo's
 * palette; the photo itself is never scaled.
 */
@Composable
fun SendOverlay(vm: CamViewModel, centers: Map<Int, Offset>) {
    val s = vm.sending ?: return
    if (s.bits) { BitsOverlay(vm, s, centers); return }
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = remember(pal) { List(4) { Color(pal.argb(it)) } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(s) { mutableFloatStateOf(0f) }
    // Pushing into the cable: when the write's result is in (in ms after the last packet started), and how it went.
    var resultAt by remember(s) { mutableStateOf<Float?>(null) }
    var ok by remember(s) { mutableStateOf(true) }
    val shown = remember(s) { s.photos.filter { centers[it.index] != null }.take(SHOWN) }
    val pics = remember(s, pal) { shown.map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    val last = STAGGER * (shown.size - 1).coerceAtLeast(0)
    val total = last + (if (s.full) LAUNCH + FLY_FULL else EXIT + FLY_SHORT) + 50f
    LaunchedEffect(s) {
        if (shown.isEmpty()) { s.done.complete(Unit); return@LaunchedEffect }
        val start = withFrameNanos { it }
        val cues = sortedMapOf<Float, () -> Unit>()
        fun cue(at: Float, f: () -> Unit) { var k = at; while (cues.containsKey(k)) k += 0.01f; cues[k] = f }
        shown.indices.forEach { i ->
            val o = i * STAGGER
            cue(o) { vm.sendTick(0.15f) }
            cue(o + 260f) { vm.sendTick(0.25f) }; cue(o + 340f) { vm.sendTick(0.3f) }
            cue(o + 430f) { vm.sendTick(0.35f) }
            cue(o + 520f) { vm.sfx(Sfx.POP) }
        }
        val go = last + if (s.full) LAUNCH else EXIT
        val fly = if (s.full) FLY_FULL else FLY_SHORT
        if (s.full) {
            cue(last + RISE) { vm.sendSwell(380) }
            var at = last + CHARGE; var gap = 120f
            while (at < last + LAUNCH) { val lv = (at - last - CHARGE) / (LAUNCH - CHARGE); cue(at) { vm.sendTick(0.3f + 0.7f * lv) }; at += gap; gap = (gap * 0.82f).coerceAtLeast(34f) }
        }
        cue(go) { vm.sendLaunch() }
        // To the library: the menu slides open a little just before it flies, to catch it on the Library item.
        if (!s.toCart) cue((go - 220f).coerceAtLeast(0f)) { vm.askPeek() }
        // Arriving: a soft thunk into the library, or against the cable at the bottom.
        val arrive = go + fly
        cue(if (s.toCart) arrive else go + fly * 0.8f) { vm.sfx(Sfx.LAND) }
        val res = s.result
        var end = if (res == null) total else Float.MAX_VALUE
        var nextPush = arrive + if (s.hop) HOP else 150f
        while (t < end) {
            val now = withFrameNanos { it }
            t = (now - start) / 1_000_000f
            while (cues.isNotEmpty() && cues.firstKey() <= t) cues.remove(cues.firstKey())!!.invoke()
            if (res == null) continue
            if (resultAt == null && res.isCompleted && t >= arrive) {
                ok = runCatching { res.getCompleted() }.getOrDefault(false)
                // Now and then (1 in 1000) it gets stuck a moment before it gets through.
                // Hopping, it gets through on its next landing.
                val land = if (s.hop) arrive + kotlin.math.ceil((t - arrive) / HOP) * HOP else t
                val at = land + if (ok && kotlin.random.Random.nextInt(1000) == 0) 1600f else 0f
                resultAt = at - last
                // Through: a buzz as it squeezes past. Failed: it springs back out (the job's error sound plays).
                // Failed (full, no room, an error): bonked off the port and flung out of the screen.
                if (ok) { for (k in 0..3) cue(at + k * 45f) { vm.sendTick(1f) }; cue(at) { vm.sendHit() } }
                else { cue(at) { vm.sendBonk() }; cue(at + BONK_SQUASH) { vm.sfx(Sfx.SWISH) } }
                end = at + (if (ok) 320f else BONK_SQUASH + BONK_FLY)
            }
            // Pushing: a nudge each time it shoves against the cable.
            if (t >= nextPush && (resultAt == null || t < resultAt!! + last)) {
                if (s.hop) { vm.sendTick(0.75f); nextPush = t + HOP }
                else { vm.sendTick(0.4f + 0.25f * kotlin.math.abs(kotlin.math.sin(t / 300f))); nextPush = t + 170f }
            }
        }
        s.done.complete(Unit)
    }
    // Stays put on screen while the page slides aside for the menu.
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = -vm.pageShift }.onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        val side = TileSize.px.toFloat().takeIf { it > 0 } ?: (size.width / 3f)
        val w = snap(side, cell); val h = snap(side * 112f / 128f, cell)
        val hold = Offset(size.width / 2f - w / 2f, size.height * 0.04f)
        // To the cartridge it stops half into the bottom edge (the cable) and pushes there until the write is done;
        // to the library onto the menu's Library item (peeking open), else out the menu's side.
        val row = vm.libraryRowAt?.takeIf { vm.menuPeek }
        val exit = if (s.toCart) Offset(size.width / 2f - w / 2f, size.height - h * 0.45f)
            else if (row != null) Offset(row.x - origin.x - w / 2f, row.y - origin.y - h / 2f)
            else Offset(if (s.right) size.width + 2 * cell else -w - 2 * cell, size.height * 0.2f - h / 2f)
        val gt0 = t - last
        shown.forEachIndexed { i, p ->
            val c = centers[p.index] ?: return@forEachIndexed
            val from = Offset(c.x - origin.x - w / 2f, c.y - origin.y - h / 2f)
            val lt = t - i * STAGGER
            if (lt < 0f) return@forEachIndexed
            val path = SendPath(from, hold + Offset(i * 2 * cell, -i * 2 * cell), exit, w, h, cell, s.full, s.toCart, s.right, size.width,
                resultAt, ok, size.height, s.hop)
            drawPacket(pics[i], shades, lt, gt0, path)
        }
        // The bonk: a burst of blocks out of the port and a flash along the bottom edge.
        val r = resultAt
        if (r != null && !ok && gt0 > r) {
            val e = gt0 - r
            val port = Offset(size.width / 2f, size.height - h * 0.45f)
            if (e < 120f) drawRect(shades[0].copy(alpha = 0.7f * (1f - e / 120f)), Offset(0f, size.height - 4 * cell), Size(size.width, 4 * cell))
            val f = (e / 420f).coerceIn(0f, 1f)
            if (f < 1f) for (k in 0 until 12) {
                val a = Math.PI * (k + 0.5) / 12
                val d = (1f - (1f - f) * (1f - f)) * (w * 0.6f + 22 * cell)
                val p = Offset(snap(port.x + (d * kotlin.math.cos(a)).toFloat(), cell), snap(port.y - (d * kotlin.math.sin(a)).toFloat(), cell))
                val z = if (k % 2 == 0) 2 * cell else cell
                drawRect((if (k % 3 == 0) shades[3] else shades[2]).copy(alpha = 1f - f), p, Size(z, z))
            }
        }
    })
}

private const val BONK_SQUASH = 110f
private const val BONK_FLY = 700f

private fun snap(v: Float, cell: Float) = kotlin.math.round(v / cell) * cell
private fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }
private fun quad(a: Offset, c: Offset, b: Offset, f: Float): Offset {
    val u = 1f - f
    return Offset(u * u * a.x + 2 * u * f * c.x + f * f * b.x, u * u * a.y + 2 * u * f * c.y + f * f * b.y)
}

/** Where a packet is (top-left) and how big ([Place.k] of full size) at [lt] ms into its run, [gt] since the last one started. */
private class SendPath(val from: Offset, val hold: Offset, val exit: Offset, val w: Float, val h: Float, val cell: Float,
                       val full: Boolean, val toCart: Boolean, val right: Boolean, val width: Float,
                       val resultAt: Float? = null, val ok: Boolean = true, val height: Float = 0f, val hop: Boolean = true) {
    class Place(val at: Offset, val kx: Float, val ky: Float, val flying: Boolean, val alpha: Float = 1f)
    fun lift(lt: Float) = ease(lt / 200f) * 2 * cell
    fun at(lt: Float, gt: Float): Place {
        val p0 = from - Offset(0f, lift(lt))
        var k = 1f
        var pos = p0
        var flying = false
        val start: Offset
        val g: Float
        if (full) {
            if (lt > RISE) pos = quad(p0, Offset(p0.x, hold.y), hold, ease((lt - RISE) / (CHARGE - RISE)))
            if (gt > CHARGE && gt < LAUNCH) {
                val lv = (gt - CHARGE) / (LAUNCH - CHARGE)
                pos += Offset(kotlin.math.sin(gt / (60f - 40f * lv)) * (1f + 2f * lv) * cell, 0f)
            }
            start = hold; g = ((gt - LAUNCH) / FLY_FULL).coerceIn(0f, 1f)
        } else { start = p0; g = ((lt - EXIT) / FLY_SHORT).coerceIn(0f, 1f) }
        if (g > 0f) {
            flying = true
            val f = g * g
            // Curving: to the cartridge it swings out to the side away from the menu and dives into the bottom;
            // to the library it rises over and comes in level with the Library item.
            val ctrl = if (toCart) Offset(if (right) width * 0.05f else width * 0.95f - w, start.y + (exit.y - start.y) * 0.25f)
                else Offset(start.x + (exit.x - start.x) * 0.45f, minOf(start.y, exit.y) - 8 * cell)
            pos = quad(start, ctrl, exit, f)
            if (!toCart) k = 1f - 0.8f * g
            else if (g < 1f && hop) {
                // A little jump up first, then it falls into the port.
                val up = 6 * cell
                pos = if (g < 0.2f) start - Offset(0f, ease(g / 0.2f) * up)
                    else quad(start - Offset(0f, up), Offset(ctrl.x, start.y - up), exit, ((g - 0.2f) / 0.8f).let { it * it })
                if (g < 0.2f) flying = false
            } else if (g >= 1f) {
                // In the cable: shoving down and squeezing narrower, again and again, until the write's done.
                flying = false
                val shove = kotlin.math.abs(kotlin.math.sin(gt / 85f))
                var kx = 1f - 0.22f * kotlin.math.abs(kotlin.math.sin(gt / 130f))
                var ky = 1f
                var at = exit + Offset(0f, shove * 2 * cell)
                if (hop) {
                    // Hopping on the cable: squash on landing (pushing a little deeper), stretch on take-off, up in an arc.
                    val tt = if (full) gt - LAUNCH - FLY_FULL else lt - EXIT - FLY_SHORT
                    val u = ((tt % HOP) + HOP) % HOP / HOP
                    when {
                        u < 0.15f -> { val q = kotlin.math.sin(Math.PI.toFloat() * u / 0.15f); kx = 1f + 0.22f * q; ky = 1f - 0.28f * q; at = exit + Offset(0f, q * 2 * cell) }
                        u > 0.85f -> { val q = (u - 0.85f) / 0.15f; kx = 1f - 0.12f * q; ky = 1f + 0.15f * q; at = exit }
                        else -> { val q = kotlin.math.sin(Math.PI.toFloat() * (u - 0.15f) / 0.7f); kx = 0.9f; ky = 1.1f; at = exit - Offset(0f, q * 12 * cell) }
                    }
                }
                var alpha = 1f
                val r = resultAt
                if (r != null && gt > r) {
                    val e = gt - r
                    if (ok) {
                        // Through: squeezes thin and shoots down out of sight.
                        val f2 = (e / 300f).coerceIn(0f, 1f)
                        at = exit + Offset(0f, f2 * f2 * (h + 6 * cell)); kx = 0.78f - 0.4f * f2; ky = 1f + 0.2f * f2
                    } else {
                        // Bonked: slams flat against the port, then is flung up and off the side of the screen,
                        // wobbling (squash and stretch, never rotated) as it goes.
                        if (e < BONK_SQUASH) { val q = kotlin.math.sin(Math.PI.toFloat() * e / BONK_SQUASH); kx = 1f + 0.4f * q; ky = 1f - 0.45f * q; at = exit + Offset(0f, q * 3 * cell) }
                        else {
                            val f2 = ((e - BONK_SQUASH) / BONK_FLY).coerceIn(0f, 1f)
                            val dir = if (right) -1f else 1f
                            at = exit + Offset(dir * f2 * (width * 0.5f + w * 1.5f), -height * (1.5f * f2 - 0.8f * f2 * f2))
                            val wob = kotlin.math.sin(f2 * 26f); kx = 1f + 0.18f * wob; ky = 1f - 0.18f * wob
                        }
                    }
                }
                return Place(at, kx, ky, false, alpha)
            }
        }
        return Place(pos, k, k, flying)
    }
}

/** One packet at [lt] ms into its own run ([gt] = time since the last packet started, for the shared charge). */
private fun DrawScope.drawPacket(pic: ImageBitmap, shades: List<Color>, lt: Float, gt: Float, path: SendPath) {
    val cell = path.cell
    val place = path.at(lt, gt)
    val a = place.alpha
    val paper = shades[0].copy(alpha = a); val light = shades[1].copy(alpha = a); val mid = shades[2].copy(alpha = a); val ink = shades[3].copy(alpha = a)
    // Squeezing in: redrawn smaller in whole cells (it's all blocks by then), kept centred on its path.
    val w = maxOf(snap(path.w * place.kx, cell), 6 * cell); val h = maxOf(snap(path.h * place.ky, cell), 5 * cell)
    // Kept centred on its path; in the cable its bottom stays put, so a squash pushes down on it.
    val pos = Offset(snap(place.at.x + (path.w - w) / 2f, cell), snap(place.at.y + if (path.toCart) path.h - h else (path.h - h) / 2f, cell))
    // Charge rings: outlines stepping out from the packet.
    if (path.full && gt > CHARGE && gt < LAUNCH + 50f) for (r in 0 until 3) {
        val ph = ((gt - CHARGE - r * 180f) / 450f)
        if (ph in 0f..1f) {
            val grow = snap(ph * 10 * cell, cell)
            drawOutline(Offset(pos.x - grow, pos.y - grow), w + 2 * grow, h + 2 * grow, cell, if (r % 2 == 0) ink else mid)
        }
    }
    // Trail while flying: blocks where it just was, fading out.
    if (place.flying) for (n in 1..6) {
        val back = path.at(lt - n * 22f, gt - n * 22f)
        if (!back.flying) break
        val c = back.at + Offset(path.w / 2f, path.h / 2f)
        drawRect(ink.copy(alpha = 1f - n / 7f), Offset(snap(c.x, cell) - cell, snap(c.y, cell) - cell), Size(cell * 2, cell * 2))
    }
    val lift = path.lift(lt)
    if (lift > 0f && lt < RISE) drawRect(Color.Black.copy(alpha = 0.18f), Offset(snap(path.from.x, cell) + cell, snap(path.from.y, cell) + cell), Size(w, h))
    // Wrap, 220..620 ms: photo inside, then the sides, the bottom and the flap close over it.
    val wrap = ((lt - 220f) / 400f).coerceIn(0f, 1f)
    if (wrap < 1f) drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(pos.x.toInt(), pos.y.toInt()), IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.Low)
    val cols = (w / cell).toInt(); val rows = (h / cell).toInt()
    fun block(x: Int, y: Int, c: Color) = drawRect(c, Offset(pos.x + x * cell, pos.y + y * cell), Size(cell, cell))
    if (wrap > 0f) {
        // Sides fold in from left and right (to the middle), stepping a column at a time.
        val side = (ease(wrap / 0.35f) * cols / 2f).toInt()
        for (y in 0 until rows) for (x in 0 until side) { block(x, y, paper); block(cols - 1 - x, y, paper) }
        // Bottom comes up.
        val up = (ease((wrap - 0.3f) / 0.3f) * rows).toInt()
        for (y in rows - up until rows) for (x in 0 until cols) block(x, y, paper)
        // Flap folds down from the top: a stepped V in the palette's light shade with dark edges, reaching the middle.
        val flap = ease((wrap - 0.6f) / 0.3f)
        val deep = rows * 0.55f
        val fr = (flap * deep).toInt()
        for (y in 0 until fr) {
            val half = ((cols / 2f) * (1f - y / deep)).toInt().coerceAtLeast(1)
            for (x in cols / 2 - half until cols / 2 + half) block(x, y, light)
            block(cols / 2 - half, y, ink); block(cols / 2 + half - 1, y, ink)
        }
        // A seal on the flap's tip.
        if (wrap >= 0.95f) { val sy = deep.toInt() - 2; for (dy in -1..1) for (dx in -2..1) block(cols / 2 + dx, sy + dy, mid) }
        drawOutline(pos, w, h, cell, ink)
    }
}

private fun DrawScope.drawOutline(at: Offset, w: Float, h: Float, cell: Float, c: Color) {
    drawRect(c, at, Size(w, cell)); drawRect(c, Offset(at.x, at.y + h - cell), Size(w, cell))
    drawRect(c, at, Size(cell, h)); drawRect(c, Offset(at.x + w - cell, at.y), Size(cell, h))
}

private const val BIT_COLS = 8
private const val BIT_ROWS = 7
private const val BIT_GAP = 26f
private const val BIT_FLY = 460f
private const val BIT_PHOTO = 260f

/**
 * Bits: each photo breaks into 8 × 7 tiles that fly off one after another (a tick each, rising), curving to the
 * library (out the menu's side, shrinking) or down into the port at the bottom edge. To the cartridge the last
 * bits wait at the port until the write is done; if it failed they burst back out (the bonk).
 */
@Composable
private fun BitsOverlay(vm: CamViewModel, s: Sending, centers: Map<Int, Offset>) {
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = remember(pal) { List(4) { Color(pal.argb(it)) } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(s) { mutableFloatStateOf(0f) }
    var failedAt by remember(s) { mutableStateOf<Float?>(null) }
    val shown = remember(s) { s.photos.filter { centers[it.index] != null }.take(SHOWN) }
    val pics = remember(s, pal) { shown.map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    val n = BIT_COLS * BIT_ROWS
    // The order the bits leave in: shuffled, but the same every time for a photo.
    val orders = remember(s) { shown.map { p -> (0 until n).shuffled(java.util.Random(p.index * 7919L + 13)) } }
    val flyEnd = BIT_PHOTO * (shown.size - 1).coerceAtLeast(0) + BIT_GAP * (n - 1) + BIT_FLY
    LaunchedEffect(s) {
        if (shown.isEmpty()) { s.done.complete(Unit); return@LaunchedEffect }
        val start = withFrameNanos { it }
        if (!s.toCart) vm.askPeek()
        var nextTick = 0f; var k = 0
        var end = flyEnd + 60f
        while (t < end) {
            val now = withFrameNanos { it }
            t = (now - start) / 1_000_000f
            // A tick every other bit, rising as they go.
            while (t >= nextTick && nextTick < flyEnd - BIT_FLY) { vm.sendTick(0.2f + 0.8f * nextTick / (flyEnd - BIT_FLY)); k++; nextTick += BIT_GAP * 2 }
            if (t >= flyEnd && end <= flyEnd + 60f) {
                val res = s.result
                if (res == null) { vm.sfx(Sfx.LAND); end = t }
                else if (res.isCompleted) {
                    val ok = runCatching { res.getCompleted() }.getOrDefault(false)
                    if (ok) vm.sendHit() else { vm.sendBonk(); failedAt = t }
                    end = t + if (ok) 0f else 600f
                } else end = t + 1000f  // keep waiting at the port
            }
        }
        s.done.complete(Unit)
    }
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = -vm.pageShift }.onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        val side = TileSize.px.toFloat().takeIf { it > 0 } ?: (size.width / 3f)
        val w = snap(side, cell); val h = snap(side * 112f / 128f, cell)
        val bw = snap(w / BIT_COLS, cell).coerceAtLeast(cell); val bh = snap(h / BIT_ROWS, cell).coerceAtLeast(cell)
        val port = Offset(size.width / 2f - bw / 2f, size.height - bh)
        val row = vm.libraryRowAt?.takeIf { vm.menuPeek }
        val exit = if (s.toCart) port else if (row != null) Offset(row.x - origin.x - bw / 2f, row.y - origin.y - bh / 2f)
            else Offset(if (s.right) size.width + 2 * cell else -bw - 2 * cell, size.height * 0.2f)
        shown.forEachIndexed { i, p ->
            val c = centers[p.index] ?: return@forEachIndexed
            val from = Offset(c.x - origin.x - w / 2f, c.y - origin.y - h / 2f)
            val pic = pics[i]
            val sw = pic.width / BIT_COLS; val sh = pic.height / BIT_ROWS
            orders[i].forEachIndexed { order, b ->
                val bx = b % BIT_COLS; val by = b / BIT_COLS
                val home = from + Offset(bx * bw, by * bh)
                val lt = t - (i * BIT_PHOTO + order * BIT_GAP)
                val f = (lt / BIT_FLY).coerceIn(0f, 1f)
                // A move leaves the tile empty: the bits not yet gone stay where they were.
                if (lt < 0f) { if (s.move) drawBit(pic, bx * sw, by * sh, sw, sh, home, bw, bh, 1f); return@forEachIndexed }
                if (f >= 1f) return@forEachIndexed
                // Up a little first, then curving off: to the cartridge they arc up and drop into the port.
                val ctrl = if (s.toCart) Offset((home.x + port.x) / 2f, minOf(home.y, port.y) - 24 * cell - by * cell)
                           else Offset((home.x + exit.x) / 2f, home.y - 16 * cell)
                val e = f * f * (3f - 2f * f)
                val at = quad(home, ctrl, exit, e)
                val k = if (s.toCart) 1f - 0.3f * e else 1f - 0.5f * e
                drawBit(pic, bx * sw, by * sh, sw, sh, Offset(snap(at.x, cell), snap(at.y, cell)), snap(bw * k, cell).coerceAtLeast(cell), snap(bh * k, cell).coerceAtLeast(cell), 1f)
            }
        }
        // Failed: the bits burst back out of the port.
        val fa = failedAt
        if (fa != null) {
            val f = ((t - fa) / 560f).coerceIn(0f, 1f)
            for (k in 0 until 14) {
                val a = Math.PI * (k + 0.5) / 14
                val d = (1f - (1f - f) * (1f - f)) * (w * 0.7f + 20 * cell)
                val q = Offset(snap(port.x + (d * kotlin.math.cos(a)).toFloat(), cell), snap(port.y - (d * kotlin.math.sin(a)).toFloat(), cell))
                drawRect(shades[if (k % 2 == 0) 3 else 2].copy(alpha = 1f - f), q, Size(bw, bh))
            }
        }
    })
}

private fun DrawScope.drawBit(pic: ImageBitmap, sx: Int, sy: Int, sw: Int, sh: Int, at: Offset, w: Float, h: Float, alpha: Float) {
    drawImage(pic, IntOffset(sx, sy), IntSize(sw, sh), IntOffset(at.x.toInt(), at.y.toInt()), IntSize(w.toInt(), h.toInt()),
        alpha = alpha, filterQuality = FilterQuality.Low)
}
