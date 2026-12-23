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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.floor

/** Settings → Effects → Deleting forever (one photo, several, or the whole cartridge). Stored by ordinal: add at the end. */
enum class EraseLook(val label: String) { EXPLODE("Explode"), WIPE("Wipe"), OFF("Off"), SHRED("Shredder");
    companion object { val shown = listOf(EXPLODE, WIPE, SHRED, OFF) } }

/** Settings → Effects → Deleting photos (they can still be recovered). [ms]: how long one takes. Stored by ordinal. */
enum class DeleteLook(val label: String, val ms: Long) { STAMP("Stamp", EXPLODE_MS), SHRED("Shredder", 1150), FALL("Falls off", 750), EXPLODE("Explode", EXPLODE_MS), OFF("Off", 0),
    /** Squashed flat, then a cartoon puff of smoke and stars ([drawPoof]). Pixel looks only. */
    POOF("Poof", 850);
    companion object { fun shownIn(pixels: Boolean) = listOf(STAMP, SHRED, FALL, EXPLODE) + (if (pixels) listOf(POOF) else emptyList()) + OFF }
}

/** Settings → Effects → Recovering. Stored by ordinal. */
enum class ReviveLook(val label: String, val ms: Long) { GLOW("Glow", REVIVE_MS), DEVELOP("Develop", 900), OFF("Off", 0) }

/** A wipe playing over the tiles [indices]: [swept] once the bar has passed the last one. */
class Wiping(val indices: Set<Int>) {
    /** How much of each photo is rubbed out, from the top; its tile leaves that part out ([rubbedOut]). It goes with the photo when the page scrolls. */
    val rubbed = androidx.compose.runtime.mutableStateMapOf<Int, Float>()
    /** The last photo rubbed out completely: ones before it that scroll into view are blank already. */
    var upTo by androidx.compose.runtime.mutableIntStateOf(-1)
    val swept = CompletableDeferred<Unit>()
}

private const val WIPE_MS = 900f
private const val BITS = 48
/** When (0..1 of the wipe) bit [k] comes off. */
private fun born(k: Int) = (k * 37 % BITS) / BITS.toFloat()

/** The part of photo [index] the wipe's bar has passed is blank. */
internal fun Modifier.rubbedOut(vm: CamViewModel, index: Int): Modifier = drawWithContent {
    val k = vm.wiping?.let { it.rubbed[index] ?: if (index < it.upTo && index in it.indices) 1f else 0f } ?: 0f
    // Cut off, not painted over: a glass block, its glow and a print's frame go too, and the page shows behind.
    if (k <= 0f) drawContent() else if (k < 1f) clipRect(-size.width, size.height * k, size.width * 2f, size.height * 2f) { this@drawWithContent.drawContent() }
}

/**
 * A bar comes down over the grid and rubs the photos out as it passes, leaving bits of them falling behind. It lies on the
 * page: when that scrolls, the bar goes along with the photos and carries on from there.
 */
@Composable
fun WipeOverlay(vm: CamViewModel, centers: Map<Int, Offset>) {
    val wipe = vm.wiping ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val shades = vm.fxShades
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(wipe) { mutableFloatStateOf(0f) }
    // Under the top bar, not over it.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val roof = with(density) { androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(this) + 64.dp.toPx() }
    var full by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val area = remember(wipe) { wipe.indices.mapNotNull { centers[it] } }
    val more = area.size < wipe.indices.size
    /** How far the page has scrolled since the start; the bar's place and where each bit came off are on the page itself. */
    var slid by remember(wipe) { mutableFloatStateOf(0f) }
    var bar by remember(wipe) { mutableFloatStateOf(0f) }
    val off = remember(wipe) { FloatArray(BITS) { Float.NaN } }
    LaunchedEffect(wipe) {
        if (area.isEmpty()) { wipe.swept.complete(Unit); return@LaunchedEffect }
        vm.sfx(Sfx.SWISH)
        val h = TileSize.px * 112f / 128f
        val last = area.maxOf { it.y - origin.y } + h / 2f
        bar = maxOf(roof, area.minOf { it.y - origin.y } - h / 2f)
        var was = wipe.indices.mapNotNull { id -> centers[id]?.let { id to it.y } }.toMap()
        val start = withFrameNanos { it }; var tick = 0f
        while (t < WIPE_MS) {
            val before = t; t = (withFrameNanos { it } - start) / 1e6f
            val now = wipe.indices.mapNotNull { id -> centers[id]?.let { id to it.y } }.toMap()
            now.entries.firstOrNull { it.key in was }?.let { slid += it.value - was.getValue(it.key) }; was = now
            // Down to the last photo, or the bottom of what's on the screen by now; never back up.
            val end = (if (more) full.height - slid else minOf(full.height - slid, last)) + 4 * cell
            bar = maxOf(bar, bar + (end - bar) * ((t - before) / (WIPE_MS - before)).coerceIn(0f, 1f))
            for (k in 0 until BITS) if (off[k].isNaN() && t >= born(k) * WIPE_MS) off[k] = bar
            for ((id, y) in now) { val top = y - origin.y - h / 2f; val k = ((bar + slid - top) / h).coerceIn(0f, 1f); if (k > (wipe.rubbed[id] ?: 0f)) wipe.rubbed[id] = k; if (k >= 1f && id > wipe.upTo) wipe.upTo = id }
            if (t >= tick) { vm.sendTick(0.8f - 0.6f * (t / WIPE_MS)); tick += 90f }
        }
        vm.sfx(Sfx.LAND); vm.sendTick(0.7f)
        // Stays covering the tiles until they're really gone ([CamViewModel.wiping] back to null).
        wipe.swept.complete(Unit)
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot(); full = it.size }.drawBehind {
        if (area.isEmpty()) return@drawBehind
        fun snap(v: Float) = fxSnap(v, cell)
        val w = TileSize.on(size)
        val left = area.minOf { it.x } - origin.x - w / 2f - 2 * cell; val right = area.maxOf { it.x } - origin.x + w / 2f + 2 * cell
        val f = (t / WIPE_MS).coerceIn(0f, 1f); val at = snap(bar + slid)
        // Bits rubbed off: they start at the bar and fall a little slower than it goes.
        for (k in 0 until BITS) {
            val age = (f - born(k)) * WIPE_MS / 260f
            if (age !in 0f..1f || off[k].isNaN()) continue
            val x = left + (right - left) * ((k * 61 % 97) / 97f)
            val y = off[k] + slid + (age - age * age * 0.4f) * 10 * cell - 6 * cell * age * (1 - age)
            if (y < roof) continue
            val z = if (k % 3 == 0) 2 * cell else cell
            // Player: little glass cubes tumbling off the beam.
            if (FxLook.glass) { drawGlassCube(null, 0, 0, 0, 0, Offset(x, y), z * 2.4f, z * 2.4f, age * 4f + k, age * 3f - k, 1f - age, glass = 0.9f); continue }
            fxDot(shades[1 + k % 3].copy(alpha = 1f - age), Offset(snap(x), snap(y)), z)
        }
        if (f < 1f && at >= roof && FxLook.glass) {
            // Player: a beam of light sweeping down, glowing above and below its bright core.
            val bw = right - left; val glow = 9 * cell
            drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF4878FF).copy(alpha = 0.55f), Color.Transparent), at - glow, at + glow), Offset(left, at - glow), Size(bw, glow * 2))
            drawRect(Color(0xFFD8E6FF), Offset(left, at - cell / 2f), Size(bw, cell * 1.5f))
        } else if (f < 1f && at >= roof) {
            fxRect(shades[3], Offset(snap(left), at), Size(snap(right - left) + cell, 3 * cell), cell)
            fxRect(shades[0], Offset(snap(left) + cell, at + cell), Size(snap(right - left) - cell, cell), cell)
        }
    })
}

private const val STRIPS = 8

/** A shredder at the photo's bottom edge pulls it in; it comes out underneath as strips, which drop. [t] runs 0 to 1. */
internal fun Modifier.shredded(t: Float, dark: Color, light: Color): Modifier = if (t <= 0f) this else drawWithContent {
    // Whole photo pixels.
    val u = size.width / 128f; val h = size.height
    fun snap(v: Float) = kotlin.math.round(v / u) * u
    val fed = snap(((t - 0.12f) / 0.55f).coerceIn(0f, 1f) * h)
    clipRect(0f, 0f, size.width, h) { translate(0f, fed) { this@drawWithContent.drawContent() } }
    val w = size.width / STRIPS
    for (k in 0 until STRIPS) {
        // The strips hang while they're fed, a little uneven, and let go one after another.
        val loose = ((t - 0.66f - 0.02f * (k * 5 % STRIPS)) / 0.2f).coerceAtLeast(0f)
        val y = fed - (if (loose > 0f) 0f else snap(u * (k * 3 % 4))) + snap(loose * loose * h * 2.5f)
        val left = snap(k * w); val right = snap((k + 1) * w) - 2 * u
        clipRect(left, h, right, h * 6f) { translate(0f, y) { this@drawWithContent.drawContent() } }
    }
    // The machine: up from below at the start, gone again at the end.
    val shown = minOf(t / 0.1f, (1f - t) / 0.08f).coerceIn(0f, 1f)
    if (shown > 0f) {
        val rattle = if (t in 0.12f..0.67f && (t * 60).toInt() % 2 == 0) u else 0f; val tall = snap(14 * u * shown)
        if (FxLook.soft) { softPlate(Offset(-3 * u, h - 5 * u + rattle), Size(size.width + 6 * u, tall), 5 * u, Color(0xFFA9B0B8), CtrLook.fxShades[3], CtrLook.fxShades[3]); if (tall > 8 * u) fxRect(Color.White, Offset(0f, h - 2 * u + rattle), Size(size.width, 2 * u), u); return@drawWithContent }
        drawRect(dark, Offset(-3 * u, h - 5 * u + rattle), Size(size.width + 6 * u, tall))
        if (tall > 8 * u) drawRect(light, Offset(0f, h - 2 * u + rattle), Size(size.width, 2 * u))
    }
}
