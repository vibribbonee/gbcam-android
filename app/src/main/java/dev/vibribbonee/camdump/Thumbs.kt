package dev.vibribbonee.camdump

import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/** The grids' pictures, kept while there's room, so scrolling back (or a reloaded library) draws nothing twice. */
internal object Thumbs {
    private class Entry(val pixels: ByteArray, val color: ColorCombine.Layers?, val pic: ImageBitmap)
    private data class Key(val hash: Int, val w: Int, val h: Int, val color: Int, val palette: List<Int>)
    private val cache = object : android.util.LruCache<Key, Entry>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt().coerceAtLeast(1)) {
        override fun sizeOf(key: Key, value: Entry) = value.pic.width * value.pic.height * 4 / 1024 + 1
    }

    fun of(p: CameraSave.Photo, palette: Palette): ImageBitmap {
        val key = Key(p.pixels.contentHashCode(), p.width, p.height, System.identityHashCode(p.color), if (p.color != null) emptyList() else palette.colors)
        cache.get(key)?.let { if (it.color === p.color && it.pixels.contentEquals(p.pixels)) return it.pic }
        return evenPixels(PhotoRenderer.render(p, palette)).asImageBitmap().also { cache.put(key, Entry(p.pixels, p.color, it)) }
    }
}

/** Draws the pictures just above and below what's on screen ahead of time, off the main thread. */
@Composable
internal fun KeepReady(grid: LazyGridState, photos: List<CameraSave.Photo>, palette: Palette) {
    LaunchedEffect(grid, photos, palette) {
        // Steps of a few rows, so it isn't started again for every one that scrolls by. Headers count too: close enough.
        snapshotFlow { grid.firstVisibleItemIndex / 9 }.collectLatest { step ->
            withContext(Dispatchers.Default) {
                for (i in (step * 9 until step * 9 + 45) + (step * 9 - 1 downTo step * 9 - 18)) { photos.getOrNull(i)?.let { p -> p.stills.forEach { Thumbs.of(it, palette) } }; yield() }
            }
        }
    }
}

/**
 * The one grid of tiles every page uses (cartridge, library, 3D photos, SD card, frames): the same columns and gaps,
 * and holding a tile and sliding on picks everything on the way ([dragPick]).
 */
@Composable
internal fun <K : Any> TileGrid(vm: CamViewModel, grid: LazyGridState, held: MutableState<K?>, order: List<Pair<Any, K>>, picked: Set<K>, onPick: (Set<K>) -> Unit,
                                top: Dp, bottom: Dp, modifier: Modifier = Modifier, content: LazyGridScope.() -> Unit) =
    LazyVerticalGrid(GridCells.Adaptive(104.dp), modifier.dragPick(grid, held, order, picked) { if (it != picked) { vm.sfx(Sfx.CLICK); onPick(it) } }, grid,
        PaddingValues(16.dp, top + 8.dp, 16.dp, bottom + 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

/** What [dragPick] gives for a drag from [from] to [to]: what was picked before, and everything between. */
internal fun <K> pickedBetween(order: List<K>, before: Set<K>, from: K, to: K): Set<K> {
    val a = order.indexOf(from); val b = order.indexOf(to)
    return if (a < 0 || b < 0) before else before + order.subList(minOf(a, b), maxOf(a, b) + 1)
}

/**
 * Hold a photo and slide on: every photo from there to the finger is picked, and sliding back lets go of them again.
 * Near the top or bottom the grid scrolls along. [held] is the photo being held (its tile sets it on a long press),
 * [order] the photos that can be picked: their key in the grid and what [picked] calls them.
 */
@Composable
internal fun <K : Any> Modifier.dragPick(grid: LazyGridState, held: MutableState<K?>, order: List<Pair<Any, K>>, picked: Set<K>, onPick: (Set<K>) -> Unit): Modifier {
    val list by rememberUpdatedState(order); val now by rememberUpdatedState(picked); val pick by rememberUpdatedState(onPick)
    return pointerInput(grid) {
        val side = 16.dp.toPx(); val zone = 56.dp.toPx(); val fast = 900.dp.toPx()
        coroutineScope {
            val scope = this
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                held.value = null
                var before: Set<K>? = null; var last: K? = null; var at = Offset.Zero; var along: Job? = null
                fun reach() {
                    val from = held.value ?: return; val had = before ?: return
                    val y = at.y + grid.layoutInfo.viewportStartOffset; val x = at.x - side
                    val on = grid.layoutInfo.visibleItemsInfo.firstOrNull { x >= it.offset.x && x < it.offset.x + it.size.width && y >= it.offset.y && y < it.offset.y + it.size.height } ?: return
                    val k = list.firstOrNull { it.first == on.key }?.second ?: return
                    if (k == last) return
                    last = k; pick(pickedBetween(list.map { it.second }, had, from, k))
                }
                try {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.changes.none { it.pressed }) break
                        val from = held.value ?: continue
                        at = e.changes.first().position
                        if (before == null) {
                            before = now + from; last = from
                            along = scope.launch {
                                var t = withFrameNanos { it }
                                while (true) {
                                    val n = withFrameNanos { it }; val dt = ((n - t) / 1e9f).coerceAtMost(0.05f); t = n
                                    val i = grid.layoutInfo
                                    val top = i.beforeContentPadding + zone; val bottom = i.viewportSize.height - i.afterContentPadding - zone
                                    // Faster the closer to the edge.
                                    val push = if (at.y < top) -((top - at.y) / zone) else if (at.y > bottom) (at.y - bottom) / zone else 0f
                                    if (push != 0f) { grid.scrollBy(push.coerceIn(-1f, 1f) * fast * dt); reach() }
                                }
                            }
                        }
                        reach()
                        // The page itself stays put.
                        e.changes.forEach { it.consume() }
                    }
                } finally { along?.cancel(); held.value = null }
            }
        }
    }
}
