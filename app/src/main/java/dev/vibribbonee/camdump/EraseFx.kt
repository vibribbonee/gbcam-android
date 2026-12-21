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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.floor

/** Settings → Effects → Erasing everything. Stored by ordinal: add at the end. */
enum class EraseLook(val label: String) { EXPLODE("Explode"), WIPE("Wipe"), OFF("Off") }

/** A wipe playing over the tiles [indices]: [swept] once the bar has passed the last one. */
class Wiping(val indices: Set<Int>) { val swept = CompletableDeferred<Unit>() }

private const val WIPE_MS = 900f

/** A bar comes down over the grid and rubs the photos out as it passes, leaving bits of them falling behind. */
@Composable
fun WipeOverlay(vm: CamViewModel, centers: Map<Int, Offset>) {
    val wipe = vm.wiping ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val paper = MaterialTheme.colorScheme.background
    val pal = vm.palette
    val shades = remember(pal) { List(4) { Color(pal.argb(it)) } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(wipe) { mutableFloatStateOf(0f) }
    val tiles = remember(wipe) { wipe.indices.mapNotNull { centers[it] } }
    LaunchedEffect(wipe) {
        if (tiles.isEmpty()) { wipe.swept.complete(Unit); return@LaunchedEffect }
        vm.sfx(Sfx.SWISH)
        val start = withFrameNanos { it }; var tick = 0f
        while (t < WIPE_MS) {
            t = (withFrameNanos { it } - start) / 1e6f
            if (t >= tick) { vm.sendTick(0.8f - 0.6f * (t / WIPE_MS)); tick += 90f }
        }
        vm.sfx(Sfx.LAND); vm.sendTick(0.7f)
        // Stays covering the tiles until they're really gone ([CamViewModel.wiping] back to null).
        wipe.swept.complete(Unit)
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        if (tiles.isEmpty()) return@drawBehind
        fun snap(v: Float) = floor(v / cell) * cell
        val w = TileSize.on(size); val h = w * 112f / 128f
        val spots = tiles.map { it - origin }
        val top = spots.minOf { it.y } - h / 2f; val bottom = minOf(size.height, spots.maxOf { it.y } + h / 2f)
        val left = spots.minOf { it.x } - w / 2f - 2 * cell; val right = spots.maxOf { it.x } + w / 2f + 2 * cell
        val f = (t / WIPE_MS).coerceIn(0f, 1f)
        val bar = snap(top - 4 * cell + (bottom - top + 8 * cell) * f)
        for (c in spots) {
            val y0 = c.y - h / 2f - 1f; val y1 = minOf(bar, c.y + h / 2f + 1f)
            if (y1 > y0) drawRect(paper, Offset(c.x - w / 2f - 1f, y0), Size(w + 2f, y1 - y0))
        }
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
