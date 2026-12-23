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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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
import kotlinx.coroutines.flow.first

/** How photos look when they're sent between the cartridge and the library (GB mode only). */
/** Stored by ordinal: new ones go at the end; [shown] is the order in Settings. */
/** What the menu's Library item does when something lands on it (Look & sound → Landing). Stored by ordinal: add at the end. */
enum class LibraryHit(val label: String, val knock: Boolean, val poof: Boolean, val damping: Float) {
    WIGGLE("Wiggle", true, true, 0.28f), BOUNCE("Bounce", true, true, 0.55f), POOF("Poof", false, true, 1f), OFF("Off", false, false, 1f);
}

enum class SendLook(val label: String) {
    FULL("Full"), SHORT("Short"), OFF("Off"), BITS("Bits"), VACUUM("Vacuum");
    companion object {
        val shown = listOf(FULL, SHORT, BITS, VACUUM, OFF)
        /** In the Player look photos travel as glass blocks, never in a box: Blocks or Off. */
        fun shownIn(glass: Boolean) = if (glass) listOf(BITS, OFF) else shown
    }
    fun labelIn(glass: Boolean) = if (glass && this == BITS) "Blocks" else label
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
              val bits: Boolean = false,
              /** Loaded into a truck ([TruckOverlay]): moving everything. */
              val truck: Boolean = false,
              /** Sucked into a hose instead ([VacuumOverlay]). */
              val vacuum: Boolean = false,
              /** How many are really going: more than fly ([photos] can be a few of them). */
              val count: Int = photos.size,
              /** Upright, the photos jumping in from above ([BundleLook.HOP]). */
              val upright: Boolean = false,
              /** Several at once: the bundle swoops up and takes them in, instead of them hopping into it. */
              val scoop: Boolean = true,
              /** Into an opened backup: like to the library, but onto Cartridge in the menu. */
              val toFile: Boolean = false) {
    val indices = photos.map { it.index }.toSet()
    val done = CompletableDeferred<Unit>()
    /** The ones that have left their tile: it's empty from then on. The others are still just lying there. */
    val off = androidx.compose.runtime.mutableStateMapOf<Int, Boolean>()
    /** Everything's in: with a [move] no tile has its photo any more. */
    var packed by mutableStateOf(false)
    fun gone(index: Int) = index in indices && (index in off || (move && packed))
}

/**
 * Where photos leave from: their tiles ([ids]), as they are on the screen at that moment, wherever the page has been
 * scrolled to by then. Until it leaves, a photo is just its tile; then the tile is empty ([off]).
 */
internal class Homes(private val ids: List<Int>, private val centers: Map<Int, Offset>, private val off: MutableMap<Int, Boolean>) {
    private val seen = Array(ids.size) { centers[ids[it]] }
    private val left = arrayOfNulls<Offset>(ids.size)
    private val moved = Array(ids.size) { Offset.Zero }
    private val out = FloatArray(ids.size); private val setOff = BooleanArray(ids.size); private var last = 0f
    val onScreen = seen.none { it == null }
    /** Where they are now, on a page at [origin]; all of them on screen at the start. */
    fun plan(origin: Offset) = seen.map { (it ?: Offset.Zero) - origin }
    /** Every frame, before drawing: the ones that are [leaving] do, from where they are. */
    fun follow(size: Size, origin: Offset, leaving: (Int) -> Boolean) = follow(size, origin, 0f, Size.Zero, null, Offset.Zero, leaving)
    /**
     * The same with something solid at [solid] (now, or in a moment): nothing goes through it, so photos of [photo]'s size
     * lying there slip out from under it first, towards its open side ([open]), and wait there until it's their turn. When
     * it moves on before that, they drop back.
     */
    fun follow(size: Size, origin: Offset, t: Float, photo: Size, solid: Rect?, open: Offset, leaving: (Int) -> Boolean) { val dt = t - last; last = t; ids.forEachIndexed { i, id ->
        val now = centers[id]; if (now != null && left[i] == null) seen[i] = now
        val turn = leaving(i)
        val covered = solid != null && !setOff[i] && (left[i] ?: now?.minus(origin))?.let { c -> clearOf(c, photo, solid, open)?.also { moved[i] = it - c } } != null
        // Once it's on its way in it stays its course.
        if (!setOff[i]) { if (turn) setOff[i] = true else out[i] = (out[i] + (if (covered) dt else -dt) / 170f).coerceIn(0f, 1f) }
        if (left[i] != null || !turn && !covered) return@forEachIndexed
        val was = seen[i]?.let { it - origin }
        // Scrolled away meanwhile: in over the edge it went off; never there: up from below.
        left[i] = when { was == null -> Offset(size.width / 2f, size.height * 1.12f); now != null -> was
            else -> Offset(was.x, size.height * if (was.y < size.height / 2f) -0.12f else 1.12f) }
        off[id] = true
    } }
    /** Where photo [i] sets off from; null = it's still just its tile. */
    operator fun get(i: Int) = left[i]?.let { it + moved[i] * (out[i] * out[i] * (3f - 2f * out[i])) }
}

/** Where a photo with its middle at [c] goes to get out from under [solid], on its [open] side; null = it isn't under it. */
internal fun clearOf(c: Offset, photo: Size, solid: Rect, open: Offset): Offset? {
    if (!Rect(c - Offset(photo.width / 2f, photo.height / 2f), photo).overlaps(solid)) return null
    return Offset(when { open.x < 0f -> solid.left - photo.width / 2f; open.x > 0f -> solid.right + photo.width / 2f; else -> c.x },
        when { open.y < 0f -> solid.top - photo.height / 2f; open.y > 0f -> solid.bottom + photo.height / 2f; else -> c.y })
}

/** One grid tile's side in pixels, from the last tile laid out (all tiles are the same size). */
internal object TileSize {
    var px = 0
    /** A tile's width on [screen]; none laid out yet: a third of its shorter side, so what's drawn from it fits sideways too. */
    fun on(screen: Size) = if (px > 0) px.toFloat() else minOf(screen.width, screen.height) / 3f
}

private const val SHOWN = 12
private const val RISE = 620f
private const val CHARGE = 1000f
private const val LAUNCH = 1700f
private const val FLY_FULL = 550f
private const val FLY_SHORT = 420f
/** One hop in the cable, landing to landing. */
private const val HOP = 560f
/** Together in a bundle: how many hop in for show (the rest are taken to be in it). */
internal const val HOPPING = 9
/** Picked up from the page: as many as a screen holds. */
internal const val PICKED_UP = 30

/**
 * The send: the photos (copies, or the photos themselves for a move) go into one [Bundle], an envelope for a few, a
 * package or a mailer for more, and it shuts. Short: it curves straight off to
 * where it's going. Full: it curves up to the top middle, gathers with the others, charges up (shaking harder,
 * rings going out, ticks and buzzes rising), then swoops off. To the library it arcs out the menu's side at the
 * Library item's height, squeezing smaller in whole cells as it goes in; to the cartridge it dives down into the
 * bottom edge, where the reader plugs in, and hits it with a buzz. Drawn in whole grid cells in the photo's
 * palette; the photo itself is never scaled.
 */
@Composable
fun SendOverlay(vm: CamViewModel, centers: Map<Int, Offset>) {
    val s = vm.sending ?: return
    if (s.truck) { TruckOverlay(vm, s, centers); return }
    // The Player look: always glass blocks, never a box.
    if (FxLook.glass) { GlassSendOverlay(vm, s, centers); return }
    if (s.bits) { BitsOverlay(vm, s, centers); return }
    if (s.vacuum) { VacuumOverlay(vm, s, centers); return }
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = vm.fxShades
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(s) { mutableFloatStateOf(0f) }
    // Pushing into the cable: when the write's result is in (in ms after the last packet started), and how it went.
    var resultAt by remember(s) { mutableStateOf<Float?>(null) }
    var ok by remember(s) { mutableStateOf(true) }
    val bundle = Bundle.of(s.count)
    // The ones on screen; if none is, a few come up from the bottom edge.
    val shown = remember(s) { s.photos.filter { centers[it.index] != null }.take(if (s.scoop) PICKED_UP else HOPPING).ifEmpty { s.photos.take(3) } }
    val homes = remember(s) { Homes(shown.map { it.index }, centers, s.off) }
    fun pictures(l: List<CameraSave.Photo>) = l.map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() }
    val pics = remember(s, pal) { pictures(shown) }
    // Scooped up from their spots; ones that aren't on screen (a backup's) hop in instead.
    val scooping = s.scoop && homes.onScreen
    // The page goes on past the screen: what's further down is in the bundle when it comes up, what's further up drops in at the top.
    val below = remember(s) { if (scooping) s.photos.filter { p -> p.index > shown.maxOf { it.index } } else emptyList() }
    val above = remember(s) { if (scooping) s.photos.filter { p -> p.index < shown.minOf { it.index } } else emptyList() }
    val riders = remember(s, pal) { pictures(below.take(3)) }
    val late = remember(s, pal) { pictures(above.takeLast(3)) }
    var scoop by remember(s) { mutableStateOf<Scoop?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val last = if (scooping) Scoop.TRAVEL - BundleTime.CLOSE + 40f + (if (late.isEmpty()) 0f else Scoop.late(late.size - 1) + Scoop.DROP - Scoop.TRAVEL + 40f) else BundleTime.STEP * (shown.size - 1).coerceAtLeast(0)
    val exit = BundleTime.READY + 60f
    val total = last + (if (s.full) LAUNCH + FLY_FULL else exit + FLY_SHORT) + 50f
    LaunchedEffect(s) {
        if (shown.isEmpty()) { s.done.complete(Unit); return@LaunchedEffect }
        val full = snapshotFlow { size }.first { it != IntSize.Zero }.let { Size(it.width.toFloat(), it.height.toFloat()) }
        if (scooping) {
            val (photo, w, h, hold) = sizes(full, cell, bundle)
            scoop = Scoop(homes.plan(origin), photo, w, h, full, hold)
        }
        val start = withFrameNanos { it }
        val cues = sortedMapOf<Float, () -> Unit>()
        fun cue(at: Float, f: () -> Unit) { var k = at; while (cues.containsKey(k)) k += 0.01f; cues[k] = f }
        val sc = scoop
        if (sc != null) {
            cue(0f) { vm.sendLaunch() }
            sc.inAt.sorted().forEachIndexed { i, at -> cue(at) { vm.sfx(Sfx.POP); vm.sendTick(0.3f + 0.5f * i / shown.size) } }
            late.indices.forEach { k -> cue(Scoop.late(k) + Scoop.DROP) { vm.sfx(Sfx.POP); vm.sendTick(0.8f) } }
            cue(last + BundleTime.CLOSE + BundleTime.SHUT) { vm.sendBonkSoft() }
        } else {
            cue(0f) { vm.sfx(Sfx.SWISH) }
            shown.indices.forEach { i ->
                cue(i * BundleTime.STEP) { vm.sendTick(0.15f) }
                // Gulp, a little more each time.
                cue(BundleTime.swallowed(i)) { vm.sfx(Sfx.POP); vm.sendTick(0.3f + 0.5f * i / shown.size) }
            }
            cue(last + BundleTime.CLOSE + BundleTime.SHUT) { vm.sendBonkSoft() }
        }
        cue(last + BundleTime.CLOSE) { s.packed = true }
        val go = last + if (s.full) LAUNCH else exit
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
        // A package or a mailer comes down hard.
        if (bundle != Bundle.ENVELOPE) cue(arrive + 40f) { vm.sendHit(); if (bundle == Bundle.MAILER) vm.sendBonkSoft() }
        val res = s.result
        var end = if (res == null) total else Float.MAX_VALUE
        var nextPush = arrive + if (s.hop) HOP else 150f
        while (t < end) {
            val now = withFrameNanos { it }
            t = (now - start) / 1_000_000f
            if (sc != null) homes.follow(full, origin) { i -> t >= sc.leaves(i) }
            else { val (photo, w, h, hold) = sizes(full, cell, bundle)
                homes.follow(full, origin, t, photo, Rect(if (s.upright) low(hold, h, 0f) else hold, Size(w, h)), Offset(0f, if (s.upright) -1f else 1f)) { i -> t >= i * BundleTime.STEP } }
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
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = -vm.pageShift }.onGloballyPositioned { origin = it.positionInRoot(); size = it.size }.drawBehind {
        val size = this.size
        val (photo, w, h, hold) = sizes(size, cell, bundle)
        // To the cartridge it stops half into the bottom edge (the cable) and pushes there until the write is done;
        // to the library onto the menu's Library item (peeking open), else out the menu's side.
        val row = vm.libraryAt()
        val out = if (s.toCart) Offset(size.width / 2f - w / 2f, size.height - h * 0.45f)
            else if (row != null) Offset(row.x - origin.x - w / 2f, row.y - origin.y - h / 2f)
            else Offset(if (s.right) size.width + 2 * cell else -w - 2 * cell, size.height * 0.2f - h / 2f)
        val gt0 = t - last
        val fat = Bundle.stuffed(s.count)
        val at = Offset(snap(hold.x, cell), snap(hold.y, cell))
        val sc = scoop
        if (scooping && gt0 < BundleTime.READY) { if (sc != null) drawScoop(bundle, sc, shades, pics, homes::get, riders, late, below.size, above.size, cell, t, gt0, fat) }
        else if (gt0 < BundleTime.READY) drawFilling(bundle, shades, pics, List(pics.size) { homes[it] },
            photo, if (s.upright && gt0 < BundleTime.READY) low(at, h, gt0) else at, w, h, cell, t, gt0, fat, s.upright)
        else drawPacket(bundle, shades, gt0, SendPath(at, out, w, h, cell, s.full, s.toCart, s.right, size.width, resultAt, ok, size.height, s.hop, exit), fat, front = !scooping && !s.upright)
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
                fxDot((if (k % 3 == 0) shades[3] else shades[2]).copy(alpha = 1f - f), p, z)
            }
        }
    })
}

private data class Sizes(val photo: Size, val w: Float, val h: Float, val hold: Offset)
/** How big a photo and its [bundle] are on a screen of [size], and where it waits. */
private fun sizes(size: Size, cell: Float, bundle: Bundle): Sizes {
    val side = TileSize.on(size)
    val photo = Size(snap(side, cell), snap(side * 112f / 128f, cell))
    val w = snap(photo.width * bundle.wide, cell); val h = snap(photo.height * bundle.high, cell)
    // It stops low enough for its open flap (or lids) to stay on screen.
    return Sizes(photo, w, h, Offset(size.width / 2f - w / 2f, minOf(h * 0.72f, size.height * 0.24f)))
}

/** Room above for the photos to jump: it waits further down, and comes up to [at] once it's shut. */
private fun low(at: Offset, h: Float, gt: Float): Offset {
    val up = ((gt - BundleTime.TURN) / (BundleTime.READY - BundleTime.TURN)).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    return at + Offset(0f, h * 0.7f * (1f - up))
}

/** A stuffed bundle strains: it swells and gives, more the fuller it is. */
private fun strain(fat: Float, t: Float) = (fat * (1f + 0.22f * fat * kotlin.math.sin(t / 70f))).coerceAtLeast(0f)

private const val BONK_SQUASH = 110f
private const val BONK_FLY = 700f

private fun snap(v: Float, cell: Float) = fxSnap(v, cell)
private fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }
private fun quad(a: Offset, c: Offset, b: Offset, f: Float): Offset {
    val u = 1f - f
    return Offset(u * u * a.x + 2 * u * f * c.x + f * f * b.x, u * u * a.y + 2 * u * f * c.y + f * f * b.y)
}

/** Where the shut bundle is (top-left) and how big (of full size) at [gt] ms since the last photo set off. */
private class SendPath(val hold: Offset, val exit: Offset, val w: Float, val h: Float, val cell: Float,
                       val full: Boolean, val toCart: Boolean, val right: Boolean, val width: Float,
                       val resultAt: Float? = null, val ok: Boolean = true, val height: Float = 0f, val hop: Boolean = true,
                       val exitMs: Float) {
    class Place(val at: Offset, val kx: Float, val ky: Float, val flying: Boolean, val alpha: Float = 1f)
    fun at(gt: Float): Place {
        var k = 1f
        var pos = hold
        var flying = false
        val start = hold
        val g: Float
        if (full) {
            if (gt > CHARGE && gt < LAUNCH) {
                val lv = (gt - CHARGE) / (LAUNCH - CHARGE)
                pos += Offset(kotlin.math.sin(gt / (60f - 40f * lv)) * (1f + 2f * lv) * cell, 0f)
            }
            g = ((gt - LAUNCH) / FLY_FULL).coerceIn(0f, 1f)
        } else g = ((gt - exitMs) / FLY_SHORT).coerceIn(0f, 1f)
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
                    val tt = if (full) gt - LAUNCH - FLY_FULL else gt - exitMs - FLY_SHORT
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

/** The shut [bundle] at [gt] ms since the last photo set off: charging, flying, in the cable. */
private fun DrawScope.drawPacket(bundle: Bundle, shades: List<Color>, gt: Float, path: SendPath, fat: Float, front: Boolean) {
    val cell = path.cell
    val place = path.at(gt)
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
        val back = path.at(gt - n * 22f)
        if (!back.flying) break
        val c = back.at + Offset(path.w / 2f, path.h / 2f)
        fxDot(ink.copy(alpha = 1f - n / 7f), Offset(snap(c.x, cell) - cell, snap(c.y, cell) - cell), cell * 2)
    }
    drawBundle(bundle, listOf(paper, light, mid, ink), pos, w, h, cell, open = 0f, down = false, full = strain(fat, gt), front = front)
}

/**
 * The other side of a trip to the library, on the Library page: the photos that just came in ([CamViewModel.arrivals])
 * fly in from the menu's side in their [Bundle], which turns over, opens and is shaken until they've all fallen onto
 * their spots. Waits for the send
 * (or combine) on the other page to finish first; [onLibrary] = the Library page is showing.
 */
@Composable
fun ArrivalOverlay(vm: CamViewModel, centers: Map<Int, Offset>, onLibrary: Boolean) {
    if (!vm.gbMode || !onLibrary) return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val shades = vm.fxShades
    var origin by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var shown by remember { mutableStateOf(emptyList<Pair<Long, CameraSave.Photo>>()) }
    var pics by remember { mutableStateOf(emptyList<ImageBitmap>()) }
    var t by remember { mutableFloatStateOf(0f) }
    var bundle by remember { mutableStateOf<Bundle?>(null) }
    var fat by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        fun ready() = size != IntSize.Zero && vm.arrivals.isNotEmpty() && vm.sending == null && vm.combining == null && vm.splitting == null && !vm.menuPeek && vm.shots.none { it.onto != null }
        while (true) {
            snapshotFlow { ready() }.first { it }
            // The page has slid in and nothing else is flying.
            kotlinx.coroutines.delay(260)
            if (!ready()) continue
            // Only the ones on screen fly in (up to SHOWN); the rest are just there.
            val new = vm.library.withIndex().filter { (_, it) -> it.id in vm.arrivals }.map { (i, it) -> it.id to it.photo(i) }
            val batch = new.filter { (_, p) -> centers[p.index]?.let { c -> c.y in origin.y..(origin.y + size.height) } == true }.take(PICKED_UP)
            val ids = batch.map { it.first }
            vm.arrivals.keys.filter { it !in ids }.forEach { vm.arrivals.remove(it) }
            if (batch.isEmpty()) continue
            vm.arrivalPlaying += ids
            try {
                pics = batch.map { (_, p) -> evenPixels(PhotoRenderer.render(p, vm.palette)).asImageBitmap() }
                val b = Bundle.of(new.size); bundle = b; fat = Bundle.stuffed(new.size)
                t = 0f; shown = batch
                val start = withFrameNanos { it }
                var next = 0
                val cues = (listOf<Pair<Float, () -> Unit>>(0f to { vm.sendLaunch() }, UNPACK_FLY to { vm.sendHit(); if (b == Bundle.MAILER) vm.sendBonkSoft() }, UNPACK_OPEN to { vm.sfx(Sfx.POP) }) +
                    // A rattle back and forth with every shake.
                    (0 until shakes(batch.size)).flatMap { k -> (0 until 4).map { q -> SHAKE_FROM + SHAKE * k + q * 50f to { vm.sendTick(if (q % 2 == 0) 0.8f else 0.4f) } } } +
                    batch.indices.flatMap { k -> val at = unpackAt(k, batch.size); listOf<Pair<Float, () -> Unit>>(at + UNPACK_DROP to { vm.sfx(Sfx.LAND); vm.sendTick(0.6f) },
                        at + UNPACK_DROP + UNPACK_BOUNCE to { vm.arrivals.remove(ids[k]) }) }).sortedBy { it.first }
                while (t < unpackAt(batch.size - 1, batch.size) + UNPACK_DROP + UNPACK_BOUNCE + UNPACK_AWAY) {
                    t = (withFrameNanos { it } - start) / 1e6f
                    while (next < cues.size && cues[next].first <= t) cues[next++].second()
                }
            } finally {
                shown = emptyList(); ids.forEach { vm.arrivals.remove(it); vm.arrivalPlaying.remove(it) }
            }
        }
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot(); size = it.size }.drawBehind {
        val side = TileSize.on(this.size)
        val w = snap(side, cell); val h = snap(side * 112f / 128f, cell)
        val b = bundle
        if (b != null && shown.isNotEmpty())
            drawUnpacking(b, shades, pics, shown.map { (_, p) -> centers[p.index]?.let { it - origin } }, Size(w, h), vm.towardRight(), cell, t, fat)
    })
}

/** Unpacking on the Library page: it flies in, turns over, opens, gets shaken (the first time nothing falls out), and folds away. */
private const val UNPACK_FLY = 420f
private const val UNPACK_OPEN = 640f
private const val UNPACK_DROP = 330f
private const val UNPACK_BOUNCE = 130f
private const val SHAKE = 260f
/** How long the flap takes to come open. */
private const val UNPACK_FLAP = 260f
private const val SHAKE_FROM = UNPACK_OPEN + UNPACK_FLAP + 60f
private const val UNPACK_AWAY = 260f
/** [n] photos come out over three shakes; more than 15, five a shake. */
private fun perShake(n: Int) = ((n + 2) / 3).coerceAtMost(5)
private fun shakes(n: Int) = 1 + (n + perShake(n) - 1) / perShake(n)
private fun unpackAt(k: Int, n: Int) = SHAKE_FROM + SHAKE * (1 + k / perShake(n)) + 100f + (k % perShake(n)) * 45f

private fun DrawScope.drawUnpacking(kind: Bundle, shades: List<Color>, pics: List<ImageBitmap>, homes: List<Offset?>, photo: Size, right: Boolean, cell: Float, t: Float, fat: Float) {
    val n = pics.size
    val w = snap(photo.width * kind.wide, cell); val h = snap(photo.height * kind.high, cell)
    val hold = Offset(size.width / 2f - w / 2f, size.height * 0.04f)
    val f = ease(t / UNPACK_FLY)
    var at = quad(Offset(if (right) size.width + cell else -w - cell, size.height * 0.2f), Offset(size.width / 2f - w / 2f, -h * 0.4f), hold, f)
    // A squash as it stops, a turn, the shaking, and folding away at the end.
    val stop = ((t - UNPACK_FLY) / 110f).let { if (it in 0f..1f) kotlin.math.sin(Math.PI.toFloat() * it) else 0f }
    val turn = ((t - UNPACK_FLY - 110f) / (UNPACK_OPEN - UNPACK_FLY - 110f)).coerceIn(0f, 1f)
    val gone = (0 until n).count { t >= unpackAt(it, n) }
    val st = t - SHAKE_FROM
    val u = if (st >= 0f && st < SHAKE * shakes(n)) (st % SHAKE) / 200f else 1f
    // Side to side and a jab down, dying out within each shake.
    val shakeX = if (u < 1f) kotlin.math.sin(u * 4f * Math.PI.toFloat()) * (1f - u * 0.6f) * 4f * cell else 0f
    val shakeY = if (u < 1f) kotlin.math.sin(u * Math.PI.toFloat()) * 5f * cell else 0f
    val away = ((t - unpackAt(n - 1, n) - 120f) / 240f).coerceIn(0f, 1f)
    val ww = snap(w * (1f + 0.12f * stop) * (1f - 0.8f * away), cell)
    val hh = snap(h * (1f - 0.14f * stop) * kotlin.math.abs(kotlin.math.cos(Math.PI.toFloat() * turn)) * (1f - 0.8f * away), cell).coerceAtLeast(3 * cell)
    val still = Offset(size.width / 2f, hold.y + h)
    at = Offset(snap(at.x + (w - ww) / 2f + shakeX, cell), snap(at.y + (h - hh) / 2f + shakeY - away * (h * 1.3f), cell))
    fun photos(out: Boolean) { for (k in n - 1 downTo 0) {
        val lt = t - unpackAt(k, n); val home = homes[k] ?: continue
        // Stays a moment after landing, until its tile has drawn.
        if (lt > UNPACK_DROP + UNPACK_BOUNCE + 50f) continue
        // Once it's open their edges stick out of the mouth and rattle along, until they fall.
        val from0 = UNPACK_OPEN + UNPACK_FLAP * if (kind != Bundle.PACKAGE) 0.6f else 0.95f
        val sticks = peek(k, n, photo.height) * ((t - from0) / 160f).coerceIn(0f, 1f); val side = fan(k, n, photo.width)
        if (lt < 0f) {
            if (!out && t > if (kind != Bundle.PACKAGE) UNPACK_OPEN else from0) drawPhoto(pics[k], Offset(at.x + ww / 2f + side, at.y + hh - photo.height / 2f + sticks), photo, cell, shades[3])
            continue
        }
        // Falls: slow out of the mouth, faster and faster, then one small bounce.
        val g = (lt / UNPACK_DROP).coerceIn(0f, 1f); val fall = g * g
        val from = still + Offset(side, sticks - photo.height / 2f)
        val hop = ((lt - UNPACK_DROP) / UNPACK_BOUNCE).let { if (it in 0f..1f) kotlin.math.sin(Math.PI.toFloat() * it) * 4f * cell else 0f }
        // Straight down until it's out of the mouth, then over to its spot.
        val y = from.y + (home.y - from.y) * fall; val free = still.y + photo.height * 0.1f
        val aside = if (home.y > free + cell) ((y - free) / (home.y - free)).coerceIn(0f, 1f).let { it * (2f - it) } else g
        val c = Offset(from.x + (home.x - from.x) * aside, y - hop)
        if (out != c.y - photo.height / 2f > still.y) continue
        drawPhoto(pics[k], c, photo, cell, shades[3])
    } }
    if (away < 1f) drawBundle(kind, shades, at, ww, hh, cell, open = ((t - UNPACK_OPEN) / UNPACK_FLAP).coerceIn(0f, 1f), down = turn >= 0.5f, full = fat * (1f - gone / n.toFloat()), front = turn < 0.5f, apart = if (FxLook.glass) away else 0f) { photos(false) }
    else photos(false)
    photos(true)
}

private fun DrawScope.drawOutline(at: Offset, w: Float, h: Float, cell: Float, c: Color) {
    if (FxLook.soft) { drawRoundRect(c, at, Size(w, h), androidx.compose.ui.geometry.CornerRadius(w * 0.09f), style = androidx.compose.ui.graphics.drawscope.Stroke(cell * 0.8f)); return }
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
    val shades = vm.fxShades
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(s) { mutableFloatStateOf(0f) }
    var failedAt by remember(s) { mutableStateOf<Float?>(null) }
    // The ones on screen; if none is, a few come up from the bottom edge.
    val shown = remember(s) { s.photos.filter { centers[it.index] != null }.take(SHOWN).ifEmpty { s.photos.take(3) } }
    val pics = remember(s, pal) { shown.map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    val n = BIT_COLS * BIT_ROWS
    // The order the bits leave in: shuffled, but the same every time for a photo.
    val orders = remember(s) { shown.map { p -> (0 until n).shuffled(java.util.Random(p.index * 7919L + 13)) } }
    val left = remember(s) { arrayOfNulls<Offset>(shown.size * n) }
    val gap = BIT_PHOTO * minOf(1f, 6f / shown.size.coerceAtLeast(1))
    val flyEnd = gap * (shown.size - 1).coerceAtLeast(0) + BIT_GAP * (n - 1) + BIT_FLY
    LaunchedEffect(s) {
        if (shown.isEmpty()) { s.done.complete(Unit); return@LaunchedEffect }
        val start = withFrameNanos { it }
        if (!s.toCart) vm.askPeek()
        var nextTick = 0f; var k = 0; var knocked = 0
        var end = flyEnd + 60f
        while (t < end) {
            val now = withFrameNanos { it }
            t = (now - start) / 1_000_000f
            shown.forEachIndexed { i, p -> if (t >= i * gap) s.off[p.index] = true }
            if (t >= flyEnd - BIT_FLY) s.packed = true
            // A tick every other bit, rising as they go.
            while (t >= nextTick && nextTick < flyEnd - BIT_FLY) { vm.sendTick(0.2f + 0.8f * nextTick / (flyEnd - BIT_FLY)); k++; nextTick += BIT_GAP * 2 }
            // Each couple of bits arriving knocks what they land on, so it rattles while they pour in.
            val arrived = shown.indices.sumOf { i -> (((t - i * gap - BIT_FLY) / BIT_GAP).toInt() + 1).coerceIn(0, n) }
            if (arrived >= knocked + 2) { knocked = arrived; vm.knockLanding(s.toCart) }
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
        val side = TileSize.on(size)
        val w = snap(side, cell); val h = snap(side * 112f / 128f, cell)
        val bw = snap(w / BIT_COLS, cell).coerceAtLeast(cell); val bh = snap(h / BIT_ROWS, cell).coerceAtLeast(cell)
        val port = Offset(size.width / 2f - bw / 2f, size.height - bh)
        val row = vm.libraryAt()
        val exit = if (s.toCart) port else if (row != null) Offset(row.x - origin.x - bw / 2f, row.y - origin.y - bh / 2f)
            else Offset(if (s.right) size.width + 2 * cell else -bw - 2 * cell, size.height * 0.2f)
        shown.forEachIndexed { i, p ->
            val c = centers[p.index] ?: Offset(origin.x + size.width / 2f, origin.y + size.height + h)
            val from = Offset(c.x - origin.x - w / 2f, c.y - origin.y - h / 2f)
            val pic = pics[i]
            val sw = pic.width / BIT_COLS; val sh = pic.height / BIT_ROWS
            orders[i].forEachIndexed { order, b ->
                val bx = b % BIT_COLS; val by = b / BIT_COLS
                val lt = t - (i * gap + order * BIT_GAP)
                // From where the tile was when it left: the page may still be sliding aside.
                val home = left[i * n + b] ?: (from + Offset(bx * bw, by * bh)).also { if (lt >= 0f) left[i * n + b] = it }
                val f = (lt / BIT_FLY).coerceIn(0f, 1f)
                // The bits not yet gone stay where they were.
                if (lt < 0f) { if (t >= i * gap) drawBit(pic, bx * sw, by * sh, sw, sh, home, bw, bh, 1f, loose = false); return@forEachIndexed }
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
                fxRect(shades[if (k % 2 == 0) 3 else 2].copy(alpha = 1f - f), q, Size(bw, bh), cell)
            }
        }
    })
}

private fun DrawScope.drawBit(pic: ImageBitmap, sx: Int, sy: Int, sw: Int, sh: Int, at: Offset, w: Float, h: Float, alpha: Float, loose: Boolean = true) {
    // The Player look: each piece a little glass block, tumbling as it goes.
    if (FxLook.glass) { drawGlassBit(pic, sx, sy, sw, sh, at, w, h, alpha, (at.x + at.y) / (w * 12f)); return }
    fxPiece(pic, sx, sy, sw, sh, at, w, h, alpha, loose)
}
