package dev.vibribbonee.camdump

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

/**
 * The Package load-in effect: what's on the cartridge comes through the cable in a [Bundle] that pops out of the port at
 * the bottom edge, turns over at the top, opens, and is shaken: each photo falls onto its spot as soon as it's been read.
 * It stays for as long as the read takes. A tile hands its photo over in [drops]; [ParcelOverlay] draws the rest.
 */
internal object Parcel {
    class Drop(val img: ImageBitmap, val bounds: () -> Rect) {
        /** When it started to fall (ms into the overlay's run). */
        var go: Float? = null
        /** It's on its spot: the tile shows it from now on. */
        var down by mutableStateOf(false)
    }
    val drops = mutableStateMapOf<Int, Drop>()
    /** The ones this read has already dropped: scrolled off and back on, they're just there. */
    val landed = HashSet<Int>()
    /** This read's package has gone: whatever tile comes on screen now has its photo, no second package. */
    var over = false
    fun drop(index: Int, img: ImageBitmap, bounds: () -> Rect) = Drop(img, bounds).also { if (over || index in landed) it.down = true }
    /** Photos still on their way to tiles that are on screen. */
    val busy get() = drops.values.any { !it.down }
}

private const val IN = 520f
private const val TURNED = 700f
private const val OPEN = 960f
private const val GAP = 75f
private const val DROP = 330f
private const val BOUNCE = 130f
private const val AWAY = 260f

@Composable
fun ParcelOverlay(vm: CamViewModel) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember { mutableFloatStateOf(-1f) }
    var last by remember { mutableFloatStateOf(0f) }
    var gone by remember { mutableStateOf<Float?>(null) }
    var kind by remember { mutableStateOf(Bundle.PACKAGE) }
    var fat by remember { mutableFloatStateOf(0f) }
    var reading by remember { mutableStateOf<CamViewModel.LiveRead?>(null) }
    var from by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(vm.live == null) { if (vm.live == null) { Parcel.over = false; Parcel.landed.clear() } }
    LaunchedEffect(Unit) {
        while (true) {
            // One per read, and one for photos that turn up by themselves (the preview in Settings).
            snapshotFlow { Parcel.busy || vm.live.let { it != null && it !== reading && it.count > 0 && vm.parcelRead } }.first { it }
            val live = vm.live?.takeIf { vm.parcelRead }; reading = live
            val count = live?.count ?: Parcel.drops.values.count { !it.down }
            kind = Bundle.of(count); fat = Bundle.stuffed(count); gone = null; last = OPEN - GAP
            // An opened backup: out of the button that opened it, and quicker (it's all there at once).
            from = vm.loadFrom; val speed = if (from != null) 1.6f else 1f
            var cue = 0; val start = withFrameNanos { it }
            vm.loadSound(Sfx.SWISH)
            try {
                while (true) {
                    t = (withFrameNanos { it } - start) / 1e6f * speed
                    if (cue == 0 && t >= IN) { cue = 1; vm.loadSound(Sfx.LAND) }
                    if (cue == 1 && t >= TURNED) { cue = 2; vm.loadSound(Sfx.POP) }
                    val away = gone
                    if (away != null) { if (t > away + AWAY) break else continue }
                    if (t < OPEN) continue
                    val waiting = Parcel.drops.toSortedMap().values.filter { !it.down }
                    waiting.firstOrNull { it.go == null }?.takeIf { t - last >= GAP }?.let { it.go = t; last = t; vm.loadSound(null, 0.4f) }
                    waiting.forEach { d -> if (d.go.let { it != null && t >= it + DROP + BOUNCE }) { d.down = true; if (live != null) Parcel.drops.entries.firstOrNull { it.value === d }?.let { Parcel.landed += it.key }; vm.loadSound(Sfx.LAND) } }
                    val more = live != null && vm.live === live && live.photos.size < live.count
                    if (!Parcel.busy && !more && t - last > DROP + BOUNCE + 120f) { gone = t; Parcel.over = live != null && vm.live === live; vm.loadSound(Sfx.SWISH) }
                }
            } finally { t = -1f; Parcel.drops.values.forEach { it.down = true } }
        }
    }
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = remember(pal) { List(4) { Color(pal.argb(it)) } }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        if (t < 0f) return@drawBehind
        val left = reading?.let { 1f - it.photos.size / it.count.toFloat() } ?: 0.3f
        drawParcel(kind, shades, cell, origin, t, last, gone, fat * left, from?.minus(origin))
    })
}

/** [out]: where it comes out of (the port, bottom middle, when null). */
private fun DrawScope.drawParcel(kind: Bundle, shades: List<Color>, cell: Float, origin: Offset, t: Float, last: Float, gone: Float?, full: Float, out: Offset? = null) {
    fun snap(v: Float) = round(v / cell) * cell
    val side = TileSize.on(size)
    val w = snap(side * kind.wide); val h = snap(side * 112f / 128f * kind.high)
    val hold = Offset(size.width / 2f - w / 2f, size.height * 0.04f)
    // Out of the cable thin and stretched, then it fills out on its way up.
    val f = (t / IN).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) }
    val thin = (1f - t / (IN * 0.6f)).coerceIn(0f, 1f)
    val stop = ((t - IN) / 100f).let { if (it in 0f..1f) sin(PI.toFloat() * it) else 0f }
    val turn = ((t - IN - 40f) / (TURNED - IN - 40f)).coerceIn(0f, 1f)
    val away = if (gone == null) 0f else ((t - gone) / AWAY).coerceIn(0f, 1f)
    val drops = Parcel.drops.toSortedMap().values.filter { d -> !d.down || d.go.let { it != null && t < it + DROP + BOUNCE + 50f } }
    // Shaken while photos fall; a small nudge now and then while the next one is still being read.
    val since = t - last
    val hard = when { t < OPEN - 60f || gone != null -> 0f; since < 260f || drops.any { it.go == null } -> 1f; since % 900f < 160f -> 0.4f; else -> 0f }
    val sx = sin(t / 22f) * 3f * cell * hard; val sy = abs(sin(t / 45f)) * 3f * cell * hard
    val ww = snap(w * (1f - 0.55f * thin) * (1f + 0.12f * stop) * (1f - 0.8f * away)).coerceAtLeast(6 * cell)
    val hh = snap(h * (1f + 0.15f * thin) * (1f - 0.14f * stop) * abs(cos(PI.toFloat() * turn)) * (1f - 0.8f * away)).coerceAtLeast(3 * cell)
    val port = out ?: Offset(size.width / 2f, size.height)
    val y = port.y + (hold.y - port.y) * f; val x = port.x - w / 2f + (hold.x - port.x + w / 2f) * f
    val at = Offset(snap(x + (w - ww) / 2f + sx), snap(y + (if (t < IN) 0f else (h - hh) / 2f) + sy - away * h * 1.3f))
    // Dust where it came out.
    val e = t / 380f
    if (e < 1f) for (k in 0 until 12) {
        val a = PI * (k + 0.5) / 12; val d = (3f + 22f * (1f - (1f - e) * (1f - e))) * cell
        drawRect(shades[if (k % 2 == 0) 3 else 2].copy(alpha = 1f - e), Offset(snap(port.x + (cos(a) * d * 1.5).toFloat()), snap(port.y - (sin(a) * d).toFloat())), Size(2 * cell, 2 * cell))
    }
    val mouth = Offset(size.width / 2f, hold.y + h)
    val stick = ((t - TURNED - 120f) / 160f).coerceIn(0f, 1f)
    fun photos(out: Boolean) = drops.asReversed().forEachIndexed { n, d ->
        val r = d.bounds(); if (r.width <= 0f) return@forEachIndexed
        val sz = Size(snap(r.width), snap(r.height)); val go = d.go
        if (go == null) {
            // The next few already stick out.
            if (!out && n >= drops.size - 4 && t > TURNED + 120f) drawPhoto(d.img, Offset(at.x + ww / 2f + fan(n, 5, sz.width), at.y + hh - sz.height / 2f + peek(n % 5, 5, sz.height) * stick), sz, cell, shades[3])
            return@forEachIndexed
        }
        val home = r.center - origin; val lt = t - go
        val g = (lt / DROP).coerceIn(0f, 1f); val fall = g * g
        val from = Offset(mouth.x, mouth.y - sz.height * 0.3f)
        val hop = ((lt - DROP) / BOUNCE).let { if (it in 0f..1f) sin(PI.toFloat() * it) * 4f * cell else 0f }
        // Straight down until it's out of the opening, then off to its spot.
        val cy = from.y + (home.y - from.y) * fall - hop; val clear = mouth.y + sz.height * 0.5f
        val aside = if (home.y <= clear) g else ((cy + hop - clear) / (home.y - clear)).coerceIn(0f, 1f).let { it * (2f - it) }
        if (out == (cy + hop >= clear || g >= 1f)) drawPhoto(d.img, Offset(from.x + (home.x - from.x) * aside, cy), sz, cell, shades[3])
    }
    if (away < 1f) drawBundle(kind, shades, at, ww, hh, cell, open = ((t - TURNED) / (OPEN - TURNED - 40f)).coerceIn(0f, 1f) * (1f - away), down = turn >= 0.5f, full = full, front = turn < 0.5f) { photos(false) }
    photos(true)
}
