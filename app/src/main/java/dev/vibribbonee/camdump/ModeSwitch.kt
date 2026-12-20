package dev.vibribbonee.camdump

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Switching GB mode on or off: one diagonal wave sweeps from the bottom-left corner. As it passes, a block in the
 * new screen's colour for that spot grows out of each tile of the old screen, then sharpens into the new screen,
 * with rising ticks and a thunk when the last tile lands. The look changes at once under a still picture of the
 * old screen, so both are recorded before the wave starts. [layer] records the app's screen (see MainActivity).
 * Runs when [vm.modeSwitching] is set.
 */
@Composable
fun ModeSwitchOverlay(vm: CamViewModel, layer: GraphicsLayer) {
    var old by remember { mutableStateOf<List<ImageBitmap>?>(null) }
    var new by remember { mutableStateOf<List<ImageBitmap>?>(null) }
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(vm.modeSwitching) {
        if (!vm.modeSwitching) return@LaunchedEffect
        try {
            t = 0f; new = null
            old = levels(layer.toImageBitmap())
            vm.toggleGbMode(icon = false)
            // Let the new look draw (under the still picture) before recording it.
            repeat(3) { withFrameNanos { } }
            new = levels(layer.toImageBitmap())
            val start = withFrameNanos { it }
            var ticks = 0
            while (true) {
                val p = ((withFrameNanos { it } - start) / 1e6f / WAVE_MS).coerceAtMost(1f)
                t = p
                // A tick each time the wave front moves on another step, climbing in pitch.
                val step = (p * TICKS).toInt()
                if (step > ticks && step < TICKS) { ticks = step; vm.switchTick(step.toFloat() / TICKS) }
                if (p >= 1f) break
            }
            vm.switchLanded()
        } finally {
            old = null; new = null; vm.modeSwitching = false
        }
    }
    val before = old ?: return
    val after = new
    Canvas(Modifier.fillMaxSize().pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }) {
        val w = size.width; val h = size.height
        val sx = before[0].width / w; val sy = before[0].height / h
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                // 0 at the bottom-left corner, 1 at the top-right.
                val d = ((x + TILE / 2f) / w + (1f - (y + TILE / 2f) / h)) / 2f
                val local = if (after == null) 0f else ((t * (1f + SPREAD) - d) / SPREAD).coerceIn(0f, 1f)
                val tw = minOf(TILE, w.toInt() - x); val th = minOf(TILE, h.toInt() - y)
                if (local < GROW) {
                    // The old screen, with a block of the new screen's colour there growing out of the tile's middle
                    // in whole steps.
                    tile(before[0], x, y, tw, th, sx, sy, 1f)
                    val g = kotlin.math.ceil(local / GROW * GROW_STEPS).toInt() * (TILE / GROW_STEPS)
                    val solid = after?.last()
                    if (g > 0 && solid != null) {
                        val cx = minOf((x * sx / (before[0].width.toFloat() / solid.width)).toInt(), solid.width - 1)
                        val cy = minOf((y * sy / (before[0].height.toFloat() / solid.height)).toInt(), solid.height - 1)
                        drawImage(solid, IntOffset(cx, cy), IntSize(1, 1), IntOffset(x + (TILE - g) / 2, y + (TILE - g) / 2), IntSize(g, g),
                            filterQuality = FilterQuality.None)
                    }
                } else if (after != null) {
                    // The block takes the new screen's colour (one block per tile), then sharpens into it.
                    val amount = 1f - ((local - GROW) / (1f - GROW))
                    val i = (amount * (after.size - 1) + 0.5f).toInt().coerceIn(0, after.size - 1)
                    tile(after[i], x, y, tw, th, sx, sy, after[0].width.toFloat() / after[i].width)
                }
                x += TILE
            }
            y += TILE
        }
    }
}

/** Draws the [tw] × [th] tile at ([x], [y]) from [img] (the screen shrunk [k] times), blown up without smoothing. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.tile(img: ImageBitmap, x: Int, y: Int, tw: Int, th: Int, sx: Float, sy: Float, k: Float) {
    val srcX = (x * sx / k).toInt(); val srcY = (y * sy / k).toInt()
    if (srcX >= img.width || srcY >= img.height) return
    val srcW = maxOf(1, minOf(img.width - srcX, kotlin.math.ceil(tw * sx / k).toInt()))
    val srcH = maxOf(1, minOf(img.height - srcY, kotlin.math.ceil(th * sy / k).toInt()))
    drawImage(img, IntOffset(srcX, srcY), IntSize(srcW, srcH), IntOffset(x, y),
        IntSize((srcW * k / sx).toInt(), (srcH * k / sy).toInt()), filterQuality = FilterQuality.None)
}

/** Part of each tile's turn spent growing the white block; the rest is the new screen sharpening. */
private const val GROW = 0.4f
private const val GROW_STEPS = 6
private const val WAVE_MS = 1100f
private const val TICKS = 12
/** How much of the screen the wave's edge covers at once (0..1 of the diagonal). */
private const val SPREAD = 0.5f
/** Tiles the wave moves in; every block size divides it, so blocks never get cut. */
private const val TILE = 96
/** Block sizes in screen pixels, 1 = the screen itself. */
private val BLOCKS = intArrayOf(1, 4, 8, 16, 32, 48, 96)

/** The screen at each block size, as small pictures that get blown up without smoothing. */
private suspend fun levels(shot: ImageBitmap): List<ImageBitmap> = withContext(Dispatchers.Default) {
    // A recorded layer can come back as a hardware bitmap, which can't be scaled on the CPU.
    val src = shot.asAndroidBitmap().let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
    BLOCKS.map { k ->
        if (k == 1) src.asImageBitmap()
        else Bitmap.createScaledBitmap(src, maxOf(1, src.width / k), maxOf(1, src.height / k), true).asImageBitmap()
    }
}
