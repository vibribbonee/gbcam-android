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
enum class DeleteLook(val label: String, val ms: Long) { STAMP("Stamp", EXPLODE_MS), SHRED("Shredder", 1150), FALL("Falls off", 750), EXPLODE("Explode", EXPLODE_MS), OFF("Off", 0) }

/** Settings → Effects → Recovering. Stored by ordinal. */
enum class ReviveLook(val label: String, val ms: Long) { GLOW("Glow", REVIVE_MS), DEVELOP("Develop", 900), OFF("Off", 0) }

/** A wipe playing over the tiles [indices]: [swept] once the bar has passed the last one. */
class Wiping(val indices: Set<Int>) {
    /** How much of each photo is rubbed out, from the top; its tile draws that part blank ([rubbedOut]). It goes with the photo when the page scrolls. */
    val rubbed = androidx.compose.runtime.mutableStateMapOf<Int, Float>()
    val swept = CompletableDeferred<Unit>()
}

private const val WIPE_MS = 900f

/** The bar's height at [t] ms: from the first photo ([spots] are their middles) down to the last, or off the screen when there are [more]. */
private fun barAt(spots: List<Offset>, height: Float, more: Boolean, h: Float, cell: Float, roof: Float, t: Float): Float {
    val top = maxOf(roof, spots.minOf { it.y } - h / 2f); val bottom = if (more) height else minOf(height, spots.maxOf { it.y } + h / 2f)
    return floor((top + (bottom - top + 4 * cell) * (t / WIPE_MS).coerceIn(0f, 1f)) / cell) * cell
}

/** The part of photo [index] the wipe's bar has passed is blank. */
internal fun Modifier.rubbedOut(vm: CamViewModel, index: Int, paper: Color): Modifier = drawWithContent {
    drawContent()
    val k = vm.wiping?.rubbed?.get(index) ?: 0f
    if (k > 0f) drawRect(paper, Offset(-1f, -1f), Size(size.width + 2f, (size.height + 2f) * k))
}

/** A bar comes down over the grid and rubs the photos out as it passes, leaving bits of them falling behind. */
@Composable
fun WipeOverlay(vm: CamViewModel, centers: Map<Int, Offset>) {
    val wipe = vm.wiping ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = remember(pal) { List(4) { Color(pal.argb(it)) } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(wipe) { mutableFloatStateOf(0f) }
    // Under the top bar, not over it.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val roof = with(density) { androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(this) + 64.dp.toPx() }
    var full by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val area = remember(wipe) { wipe.indices.mapNotNull { centers[it] } }
    val more = area.size < wipe.indices.size
    LaunchedEffect(wipe) {
        if (area.isEmpty()) { wipe.swept.complete(Unit); return@LaunchedEffect }
        vm.sfx(Sfx.SWISH)
        val start = withFrameNanos { it }; var tick = 0f
        while (t < WIPE_MS) {
            t = (withFrameNanos { it } - start) / 1e6f
            // It rubs whatever comes under it, also what's scrolled there meanwhile.
            val h = TileSize.px * 112f / 128f; val y = barAt(area.map { it - origin }, full.height.toFloat(), more, h, cell, roof, t)
            for (id in wipe.indices) { val top = ((centers[id] ?: continue) - origin).y - h / 2f; val k = ((y - top) / h).coerceIn(0f, 1f); if (k > (wipe.rubbed[id] ?: 0f)) wipe.rubbed[id] = k }
            if (t >= tick) { vm.sendTick(0.8f - 0.6f * (t / WIPE_MS)); tick += 90f }
        }
        vm.sfx(Sfx.LAND); vm.sendTick(0.7f)
        // Stays covering the tiles until they're really gone ([CamViewModel.wiping] back to null).
        wipe.swept.complete(Unit)
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot(); full = it.size }.drawBehind {
        if (area.isEmpty()) return@drawBehind
        fun snap(v: Float) = floor(v / cell) * cell
        val w = TileSize.on(size); val h = w * 112f / 128f
        val spots = area.map { it - origin }
        val top = maxOf(roof, spots.minOf { it.y } - h / 2f); val bottom = if (more) size.height else minOf(size.height, spots.maxOf { it.y } + h / 2f)
        val left = spots.minOf { it.x } - w / 2f - 2 * cell; val right = spots.maxOf { it.x } + w / 2f + 2 * cell
        val f = (t / WIPE_MS).coerceIn(0f, 1f)
        val bar = barAt(spots, size.height, more, h, cell, roof, t)
        // Bits rubbed off: they start at the bar and fall a little slower than it goes.
        for (k in 0 until 48) {
            val born = (k * 37 % 48) / 48f
            val age = (f - born) * WIPE_MS / 260f
            if (age !in 0f..1f) continue
            val x = left + (right - left) * ((k * 61 % 97) / 97f)
            val y = top + (bottom - top) * born + (age - age * age * 0.4f) * 10 * cell - 6 * cell * age * (1 - age)
            val z = if (k % 3 == 0) 2 * cell else cell
            drawRect(shades[1 + k % 3].copy(alpha = 1f - age), Offset(snap(x), snap(y)), Size(z, z))
        }
        if (f < 1f) {
            drawRect(shades[3], Offset(snap(left), bar), Size(snap(right - left) + cell, 3 * cell))
            drawRect(shades[0], Offset(snap(left) + cell, bar + cell), Size(snap(right - left) - cell, cell))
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
        drawRect(dark, Offset(-3 * u, h - 5 * u + rattle), Size(size.width + 6 * u, tall))
        if (tall > 8 * u) drawRect(light, Offset(0f, h - 2 * u + rattle), Size(size.width, 2 * u))
    }
}
