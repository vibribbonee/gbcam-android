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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

/**
 * How Combine colors looks (GB mode only). Stored by ordinal: new ones go at the end.
 * Collide: the filter shots fly out of their tiles and smash together. Stack: they line up and slide onto each
 * other like coloured gels. Spin in: they circle each other, closing in, and merge.
 */
enum class CombineLook(val label: String) { COLLIDE("Collide"), STACK("Stack"), SPIN("Spin in"), OFF("Off") }

/** A combine playing: [shots] are the source photos (each drawn in its filter's colour), [result] the colour picture. */
class Combining(val shots: List<CameraSave.Photo>, val tints: List<Int>, val result: CameraSave.Photo, val look: CombineLook,
                val right: Boolean) {
    val done = CompletableDeferred<Unit>()
}

private const val GATHER = 700f
private const val MERGE = 260f
private const val SHOW = 420f
private const val AWAY = 520f
private const val STACK_STEP = 260f
private const val SPIN = 1100f

/** The merge point (top-left of a tile there) and the total time, per look. */
private fun meetAt(look: CombineLook, n: Int) = when (look) {
    CombineLook.STACK -> GATHER + STACK_STEP * n
    CombineLook.SPIN -> GATHER + SPIN
    else -> GATHER
}

/**
 * Plays [CamViewModel.combining]: the shots lift out of their tiles in their filter's colour (red, green, blue; the
 * brightness one in grey), come together the chosen way, flash into the colour picture, which shows a moment and
 * then flies off to the library (out the menu's side, shrinking in whole cells). Everything moves in whole grid
 * cells; the pictures are never rotated.
 */
@Composable
fun CombineOverlay(vm: CamViewModel, centers: Map<Int, Offset>) {
    val c = vm.combining ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = remember(pal) { List(4) { Color(pal.argb(it)) } }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(c) { mutableFloatStateOf(0f) }
    val pics = remember(c) { c.shots.mapIndexed { i, p -> evenPixels(tinted(p, c.tints[i])).asImageBitmap() } }
    val merged = remember(c, pal) { evenPixels(PhotoRenderer.render(c.result, pal)).asImageBitmap() }
    val meet = meetAt(c.look, c.shots.size)
    val total = meet + MERGE + SHOW + AWAY
    LaunchedEffect(c) {
        val start = withFrameNanos { it }
        val cues = sortedMapOf<Float, () -> Unit>()
        fun cue(at: Float, f: () -> Unit) { var k = at; while (cues.containsKey(k)) k += 0.01f; cues[k] = f }
        c.shots.indices.forEach { i -> cue(i * 60f) { vm.sendTick(0.2f + 0.1f * i) } }
        when (c.look) {
            CombineLook.STACK -> c.shots.indices.forEach { i -> cue(GATHER + STACK_STEP * (i + 1) - 40f) { vm.sendHit() } }
            CombineLook.SPIN -> { var a = GATHER; var gap = 160f; while (a < meet) { val lv = (a - GATHER) / SPIN; cue(a) { vm.sendTick(0.3f + 0.7f * lv) }; a += gap; gap = (gap * 0.86f).coerceAtLeast(40f) } }
            else -> { cue(GATHER * 0.5f) { vm.sfx(Sfx.SWISH) }; cue(GATHER - 160f) { vm.sendSwell(160) } }
        }
        cue(meet) { vm.sendBonkSoft() }
        cue(meet + MERGE) { vm.sfx(Sfx.HEAVENLY) }
        // The same story as every trip to the library: the menu opens and it lands on Library.
        cue((meet + MERGE + SHOW - 220f).coerceAtLeast(0f)) { vm.askPeek() }
        cue(meet + MERGE + SHOW) { vm.sendLaunch() }
        cue(total - 80f) { vm.sfx(Sfx.LAND) }
        while (t < total) {
            val now = withFrameNanos { it }
            t = (now - start) / 1_000_000f
            while (cues.isNotEmpty() && cues.firstKey() <= t) cues.remove(cues.firstKey())!!.invoke()
        }
        c.done.complete(Unit)
    }
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = -vm.pageShift }.onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        fun snap(v: Float) = round(v / cell) * cell
        fun snapO(o: Offset) = Offset(snap(o.x), snap(o.y))
        val side = TileSize.px.toFloat().takeIf { it > 0 } ?: (size.width / 3f)
        val w = snap(side); val h = snap(side * 112f / 128f)
        val mid = Offset(size.width / 2f - w / 2f, size.height * 0.38f - h / 2f)
        val n = c.shots.size
        if (t < meet + MERGE * 0.4f) c.shots.forEachIndexed { i, p ->
            val from = centers[p.index]?.let { Offset(it.x - origin.x - w / 2f, it.y - origin.y - h / 2f) } ?: (mid + Offset(0f, size.height * 0.4f))
            val lt = (t - i * 60f).coerceAtLeast(0f)
            val at: Offset
            var alpha = 1f
            when (c.look) {
                CombineLook.STACK -> {
                    // A row above the middle, then one by one onto the middle, each a little see-through like a gel.
                    val slot = mid + Offset((i - (n - 1) / 2f) * (w + 4 * cell), -h - 10 * cell)
                    val g = ease(lt / GATHER)
                    val land = GATHER + STACK_STEP * (i + 1)
                    val s = ((t - (land - STACK_STEP)) / STACK_STEP).coerceIn(0f, 1f)
                    at = if (s <= 0f) lerp(from, slot, g) - Offset(0f, sin(PI.toFloat() * g) * 8 * cell)
                         else lerp(slot, mid, s * s) - Offset(0f, sin(PI.toFloat() * s) * 6 * cell)
                    if (s > 0f) alpha = 0.55f + 0.45f / (i + 1)
                }
                CombineLook.SPIN -> {
                    // Out to a ring round the middle, then round and round, closing in faster and faster.
                    val f = ((t - GATHER) / SPIN).coerceIn(0f, 1f)
                    val r = (w * 0.9f + 6 * cell) * (1f - f * f)
                    val a = 2 * PI.toFloat() * (i / n.toFloat() + 1.75f * f * f)
                    val ring = mid + Offset(r * cos(a), r * sin(a) * 0.8f)
                    at = if (t < GATHER) lerp(from, ring, ease(lt / GATHER)) else ring
                }
                else -> {
                    // Straight at each other, faster and faster, from all sides.
                    val g = (lt / GATHER).coerceIn(0f, 1f)
                    val ctrl = Offset((from.x + mid.x) / 2f, minOf(from.y, mid.y) - 12 * cell)
                    at = quadTo(from, ctrl, mid, g * g)
                }
            }
            drawShot(pics[i], snapO(at), w, h, alpha)
        }
        val e = t - meet
        if (e >= 0f) {
            // The flash, and blocks bursting out of the meeting point.
            val centre = mid + Offset(w / 2f, h / 2f)
            if (e < MERGE) drawRect(shades[0].copy(alpha = 0.9f * (1f - e / MERGE)), snapO(mid - Offset(4 * cell, 4 * cell)), Size(w + 8 * cell, h + 8 * cell))
            val f = (e / 520f).coerceIn(0f, 1f)
            if (f < 1f) for (k in 0 until 16) {
                val a = 2 * PI * k / 16
                val d = (1f - (1f - f) * (1f - f)) * (w * 0.75f + 18 * cell)
                val p = snapO(centre + Offset((d * cos(a)).toFloat(), (d * sin(a) * 0.85).toFloat()))
                val tint = when (k % 3) { 0 -> Color(0xFFE04040); 1 -> Color(0xFF40C040); else -> Color(0xFF4060E0) }
                drawRect(tint.copy(alpha = 1f - f), p, Size(if (k % 2 == 0) 2 * cell else cell, if (k % 2 == 0) 2 * cell else cell))
            }
            // The colour picture: pops in (a squash in whole cells), shows, then flies off to the library, shrinking.
            val show = e - MERGE * 0.4f
            if (show >= 0f) {
                val away = ((e - MERGE - SHOW) / AWAY).coerceIn(0f, 1f)
                val pop = if (show < 160f) sin(PI.toFloat() * show / 160f) else 0f
                val k = 1f - 0.55f * away
                val kx = k * (1f + 0.12f * pop); val ky = k * (1f - 0.12f * pop)
                val row = vm.libraryRowAt?.takeIf { vm.menuPeek }
                val exit = if (row != null) Offset(row.x - origin.x - w * 0.225f, row.y - origin.y - h * 0.225f)
                    else Offset(if (c.right) size.width + 2 * cell else -w - 2 * cell, size.height * 0.2f - h / 2f)
                val pos = if (away <= 0f) mid else quadTo(mid, Offset(mid.x, mid.y - 18 * cell), exit, away * away)
                val ww = snap(w * kx).coerceAtLeast(cell); val hh = snap(h * ky).coerceAtLeast(cell)
                val at = snapO(pos + Offset((w - ww) / 2f, (h - hh) / 2f))
                drawRect(shades[3].copy(alpha = 0.35f), at + Offset(2 * cell, 2 * cell), Size(ww, hh))
                drawImage(merged, IntOffset.Zero, IntSize(merged.width, merged.height), IntOffset(at.x.toInt(), at.y.toInt()),
                    IntSize(ww.toInt(), hh.toInt()), filterQuality = FilterQuality.Low)
            }
        }
    })
}

private fun DrawScope.drawShot(pic: ImageBitmap, at: Offset, w: Float, h: Float, alpha: Float) {
    drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(at.x.toInt(), at.y.toInt()), IntSize(w.toInt(), h.toInt()),
        alpha = alpha, filterQuality = FilterQuality.Low)
}

/** A grey shot as seen through its filter: white stays white, darker shades go towards the filter's colour then black. */
private fun tinted(p: CameraSave.Photo, rgb: Int): android.graphics.Bitmap {
    val r = (rgb shr 16) and 0xFF; val g = (rgb shr 8) and 0xFF; val b = rgb and 0xFF
    val px = IntArray(p.width * p.height) { i ->
        val v = p.pixels[i].toInt().coerceIn(0, 3)
        // 0 = lightest .. 3 = darkest.
        val (rr, gg, bb) = when (v) { 0 -> Triple(255, 255, 255); 1 -> Triple((r + 255) / 2, (g + 255) / 2, (b + 255) / 2); 2 -> Triple(r, g, b); else -> Triple(r / 4, g / 4, b / 4) }
        (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
    }
    return android.graphics.Bitmap.createBitmap(px, p.width, p.height, android.graphics.Bitmap.Config.ARGB_8888)
}

private fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }
private fun lerp(a: Offset, b: Offset, f: Float) = Offset(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
private fun quadTo(a: Offset, c: Offset, b: Offset, f: Float): Offset {
    val u = 1f - f
    return Offset(u * u * a.x + 2 * u * f * c.x + f * f * b.x, u * u * a.y + 2 * u * f * c.y + f * f * b.y)
}
