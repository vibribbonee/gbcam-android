package dev.vibribbonee.camdump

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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot

/**
 * How fast a Player send moves its blocks: one leaves every [gap] ms. To the library it's quick (the copy is
 * instant), to the cartridge it follows the write: about [CART_MS_PER_PHOTO] per photo, spread over its blocks, and
 * quick again once the write is done.
 */
internal object BlockPace {
    const val SIDE = 4                    // blocks across and down: 16 per photo
    const val CART_MS_PER_PHOTO = 1200f   // a photo's write and read-back on the reader, roughly
    fun gap(blocks: Int, photos: Int, toCart: Boolean, written: Boolean): Float = when {
        blocks <= 0 -> 0f
        !toCart || written -> minOf(70f, 1800f / blocks).coerceAtLeast(18f)
        else -> (CART_MS_PER_PHOTO * photos / blocks).coerceIn(40f, 400f)
    }
}

private const val COPY_MS = 380f     // the copy sliding out beside the block
private const val CRACK_MS = 160f    // the copy splitting into blocks
private const val FLY_MS = 440f      // one block's trip
private const val STAGGER_MS = 120f  // between one photo's copy and the next one's
private const val SHOWN_MAX = 6

/**
 * Sending in the Player look: beside each photo's block a copy of it slides out (the photo itself, when it's moving
 * out), splits into 4 × 4 little glass blocks, and they travel one by one, at the pace of the real transfer, to the
 * dock's button (Library, or Cartridge for a write), which jolts at every hit. No box round them. A write that's
 * still going keeps the last block waiting at the button; a failed one bursts the blocks back out.
 */
@Composable
internal fun GlassSendOverlay(vm: CamViewModel, s: Sending, centers: Map<Int, Offset>) {
    val pal = vm.palette
    var origin by remember { mutableStateOf(Offset.Zero) }
    var t by remember(s) { mutableFloatStateOf(0f) }
    var failedAt by remember(s) { mutableStateOf<Float?>(null) }
    val shown = remember(s) { s.photos.filter { centers[it.index] != null }.take(SHOWN_MAX).ifEmpty { s.photos.take(3) } }
    val pics = remember(s, pal) { shown.map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    val per = BlockPace.SIDE * BlockPace.SIDE
    val total = shown.size * per
    // Each block's order (shuffled per photo, the same every time) and when it left (-1 = not yet).
    val orders = remember(s) { shown.map { p -> (0 until per).shuffled(java.util.Random(p.index * 7919L + 13)) } }
    val leftAt = remember(s) { FloatArray(total) { -1f } }
    // Where each block was last seen, for one scrolled off the screen while its pieces are still leaving.
    val seen = remember(s) { HashMap<Int, Offset>() }
    val target = if (s.toCart) Page.ALBUM else Page.LIBRARY
    val broken = COPY_MS + STAGGER_MS * (shown.size - 1) + CRACK_MS
    LaunchedEffect(s) {
        if (shown.isEmpty()) { s.done.complete(Unit); return@LaunchedEffect }
        if (s.move) shown.forEach { s.off[it.index] = true }
        val start = withFrameNanos { it }
        var last = 0f; var launched = 0f; var landed = 0
        var end = Float.MAX_VALUE
        while (t < end) {
            val now = withFrameNanos { it }
            t = (now - start) / 1_000_000f
            val dt = t - last; last = t
            val res = s.result
            val written = res == null || res.isCompleted
            if (t >= broken && launched < total) {
                launched += dt / BlockPace.gap(total, shown.size, s.toCart, written)
                for (j in 0 until minOf(total, launched.toInt())) if (leftAt[j] < 0f) leftAt[j] = t
                if (launched >= total) s.packed = true
            }
            // Each hit jolts the button with a tick, rising as the transfer goes on; the last one waits for the write.
            while (landed < total && leftAt[landed] >= 0f && t >= leftAt[landed] + FLY_MS && (landed < total - 1 || written)) {
                landed++; vm.knockDock(target); vm.sendTick(0.2f + 0.8f * landed / total)
            }
            if (landed >= total && end == Float.MAX_VALUE) {
                val ok = res == null || runCatching { res.getCompleted() }.getOrDefault(false)
                if (ok) { vm.sendHit(); end = t } else { vm.sendBonk(); failedAt = t; end = t + 600f }
            }
        }
        s.done.complete(Unit)
    }
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = -vm.pageShift }.onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
        val w = TileSize.on(size) * PlayerLook.CUBE_K; val h = w * 112f / 128f
        val bw = w / BlockPace.SIDE; val bh = h / BlockPace.SIDE
        val to = (if (s.toCart) vm.dockAt(Page.ALBUM) ?: vm.libraryAt() else vm.libraryAt())?.let { it - origin }
            ?: if (s.toCart) Offset(size.width / 2f, size.height) else Offset(if (s.right) size.width + bw else -bw, size.height * 0.2f)
        shown.forEachIndexed { i, p ->
            val c = centers[p.index]?.let { it - origin }?.also { seen[p.index] = it }
                ?: seen[p.index]?.let { Offset(it.x, if (it.y < size.height / 2f) -h else size.height + h) } ?: Offset(size.width / 2f, size.height + h)
            // Out toward the side with room, so the copy stays on screen.
            val side = if (c.x < size.width / 2f) 1f else -1f
            val pic = pics[i]
            // The copy slides out beside the block toward where it's going (the photo itself just lifts a little).
            val ct = ((t - i * STAGGER_MS) / COPY_MS).coerceIn(0f, 1f); val ce = ct * ct * (3f - 2f * ct)
            if (t < i * STAGGER_MS) return@forEachIndexed
            val slide = if (s.move) Offset(0f, -h * 0.08f) else Offset(side * w * 0.62f, -h * 0.12f)
            val copy = c + slide * ce
            val crack = ((t - i * STAGGER_MS - COPY_MS) / CRACK_MS).coerceIn(0f, 1f)
            if (crack <= 0f) {
                // Whole: a glass block, turning a little as it comes out.
                drawGlassCube(pic, 0, 0, pic.width, pic.height, copy, w, h, 0.15f * kotlin.math.sin(ce * 3.14f), -side * 0.35f * kotlin.math.sin(ce * 3.14f), 1f)
                return@forEachIndexed
            }
            val tw = pic.width / BlockPace.SIDE; val th = pic.height / BlockPace.SIDE
            orders[i].forEachIndexed { order, b ->
                val bx = b % BlockPace.SIDE; val by = b / BlockPace.SIDE
                // Split apart a little, so it's plain they're blocks now.
                val spread = 1f + 0.12f * crack
                val home = copy + Offset((bx - (BlockPace.SIDE - 1) / 2f) * bw * spread, (by - (BlockPace.SIDE - 1) / 2f) * bh * spread)
                val j = i * per + order
                val lt = leftAt[j]
                if (lt < 0f) { drawGlassCube(pic, bx * tw, by * th, tw, th, home, bw * 0.96f, bh * 0.96f, 0f, 0f, 1f); return@forEachIndexed }
                val f = ((t - lt) / FLY_MS).coerceIn(0f, 1f)
                // The last one waits at the button, bobbing, until the write is done.
                val waiting = j == total - 1 && f >= 1f && failedAt == null && s.result?.isCompleted == false
                if (f >= 1f && !waiting) return@forEachIndexed
                val e = f * f * (3f - 2f * f)
                val ctrl = Offset((home.x + to.x) / 2f, minOf(home.y, to.y) - h * 0.9f)
                val at = if (waiting) to + Offset(0f, -bh * (0.6f + 0.3f * kotlin.math.sin(t / 90f))) else quadAt(home, ctrl, to, e)
                // It turns a little as it goes, mostly near the end, so its picture shows most of the way.
                val k = 1f - 0.3f * e
                val spin = e * e * 1.4f * (if (b % 2 == 0) 1f else -1f)
                drawGlassCube(pic, bx * tw, by * th, tw, th, at, bw * k, bh * k, spin * 0.6f, spin, 1f)
            }
        }
        // Failed: the blocks burst back out of the button.
        val fa = failedAt
        if (fa != null) {
            val f = ((t - fa) / 560f).coerceIn(0f, 1f)
            val pic = pics.first(); val tw = pic.width / BlockPace.SIDE; val th = pic.height / BlockPace.SIDE
            for (k in 0 until 12) {
                val a = Math.PI * (k + 0.5) / 12
                val d = (1f - (1f - f) * (1f - f)) * w * 1.1f
                val q = to + Offset((d * kotlin.math.cos(a)).toFloat(), -(d * kotlin.math.sin(a)).toFloat() + f * f * h)
                drawGlassCube(pic, (k % 4) * tw, (k / 4) * th, tw, th, q, bw * 0.7f, bh * 0.7f, f * 4f, f * 5f, 1f - f)
            }
        }
    })
}

private fun quadAt(a: Offset, c: Offset, b: Offset, f: Float): Offset {
    val u = 1f - f
    return a * (u * u) + c * (2f * u * f) + b * (f * f)
}
