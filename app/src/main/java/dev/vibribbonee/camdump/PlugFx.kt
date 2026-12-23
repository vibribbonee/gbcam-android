package dev.vibribbonee.camdump

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * What plugging the reader in looks like. Stored by ordinal, so new ones go at the end; [shown] is the order in
 * Settings. Sparkles took the place of the old light beam.
 */
enum class PlugLook(val label: String) {
    SPARKLES("Sparkles"), BUMP("Bump"), OFF("Off"), RING("Ring"), BLINK("Blink");
    /** Drawn over the screen (GB mode only); Bump and Off only move the card (or not). */
    val overlay get() = this == SPARKLES || this == RING || this == BLINK
    companion object { val shown = listOf(SPARKLES, RING, BLINK, BUMP, OFF) }
}

private const val SPARKLE_MS = 1300f
private const val RING_MS = 800f
private const val BLINK_MS = 520f

/**
 * The plug-in effect over the screen (GB mode), from the bottom edge where the cable goes in, in whole grid cells in
 * the palette's colours. Sparkles: little stars rising from the port and twinkling. Ring: rings of blocks bursting out
 * of the port. Blink: the screen powers on, a bright line opening to the whole screen and fading. Pulled out, each ends
 * its own way: sparks spat out of the port that fall and bounce ([sparksOut]), the ring breaking and dropping
 * ([ringOut]), the screen switching off.
 */
@Composable
fun PlugLight(vm: CamViewModel) {
    val inN = vm.plugCount; val outN = vm.unplugCount
    val n = inN + outN
    var seenIn by remember { mutableIntStateOf(inN) }
    var seenOut by remember { mutableIntStateOf(outN) }
    var t by remember { mutableFloatStateOf(-1f) }
    var look by remember { androidx.compose.runtime.mutableStateOf(PlugLook.SPARKLES) }
    // Pulled out: each look's ending.
    var out by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(inN, outN) {
        if (inN == seenIn && outN == seenOut) return@LaunchedEffect
        out = outN != seenOut
        seenIn = inN; seenOut = outN
        if (!vm.gbMode || !vm.plugLook.overlay) return@LaunchedEffect
        look = vm.plugLook
        if (out) vm.sfx(Sfx.CLOSE) else vm.plugChime(look)
        val dur = when (look) { PlugLook.RING -> RING_MS; PlugLook.BLINK -> BLINK_MS; else -> SPARKLE_MS }
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val e = (now - start) / 1_000_000f
            if (e > dur) break
            t = e
        }
        t = -1f
    }
    if (t < 0f) return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val shades = vm.fxShades
    val rnd = remember(n) { java.util.Random(n * 31L + 7) }
    val sparks = remember(n) { List(22) { floatArrayOf(rnd.nextFloat() * 2f - 1f, 0.45f + rnd.nextFloat() * 0.55f, rnd.nextFloat() * 450f, rnd.nextFloat()) } }
    Box(Modifier.fillMaxSize().drawBehind {
        fun snap(v: Float) = fxSnap(v, cell)
        val cx = size.width / 2f
        val bottom = size.height
        if (out && look == PlugLook.RING) { ringOut(t, cell, shades); return@drawBehind }
        if (out && look != PlugLook.BLINK) { sparksOut(t, cell, shades, sparks); return@drawBehind }
        when (look) {
            PlugLook.RING -> for (r in 0 until 3) {
                // Rings of blocks out of the port, one after another, thinning out as they go.
                val f = ((t - r * 140f) / (RING_MS - 280f)).coerceIn(0f, 1f)
                if (f <= 0f || f >= 1f) continue
                val radius = (1f - (1f - f) * (1f - f)) * size.width * 0.75f
                val c = (if (r == 1) shades[1] else shades[2]).copy(alpha = 1f - f)
                if (FxLook.soft) { drawCircle(c, radius, Offset(cx, bottom), style = androidx.compose.ui.graphics.drawscope.Stroke(cell * 2)); continue }
                // The Player look: an arc of glass cubes bursting out of the port, turning as they go.
                if (FxLook.glass) {
                    val cube = size.width * 0.045f; val n = (radius * Math.PI / (cube * 1.6f)).toInt().coerceIn(6, 28)
                    for (k in 0..n) { val a = Math.PI * k / n
                        drawGlassCube(null, 0, 0, 0, 0, Offset(cx + (radius * kotlin.math.cos(a)).toFloat(), bottom - (radius * kotlin.math.sin(a)).toFloat()),
                            cube, cube, 0.3f + f * 2f, (a.toFloat() - 1.57f) * 0.8f + f * 1.5f, 1f - f, glass = 0.8f) }
                    continue
                }
                val steps = (radius * Math.PI / (cell * 2.5f)).toInt().coerceAtLeast(6)
                for (k in 0..steps) {
                    val a = Math.PI * k / steps
                    val x = snap(cx + (radius * kotlin.math.cos(a)).toFloat())
                    val y = snap(bottom - (radius * kotlin.math.sin(a)).toFloat())
                    drawRect(c, Offset(x, y), Size(cell * 2, cell * 2))
                }
            }
            PlugLook.BLINK -> if (out) {
                // Pulled out: the screen switches off as a screen does, not a fade backwards: a flash, the picture
                // squeezed to a bright line across the middle, the line drawn in to a dot, the dot gone.
                val e = t; val mid = Offset(cx, size.height / 2f)
                val squeeze = (e / 180f).coerceIn(0f, 1f); val shrink = ((e - 180f) / 200f).coerceIn(0f, 1f); val gone = ((e - 380f) / 140f).coerceIn(0f, 1f)
                val h = maxOf(cell, size.height * (1f - squeeze) * (1f - squeeze))
                val w = maxOf(cell * 2, size.width * (1f - shrink * shrink))
                val a = (if (squeeze < 1f) 0.55f + 0.4f * squeeze else 0.95f) * (1f - gone)
                if (FxLook.soft) { drawRoundRect(shades[0].copy(alpha = a), Offset(mid.x - w / 2f, mid.y - h / 2f), Size(w, h), androidx.compose.ui.geometry.CornerRadius(h / 2f)); return@drawBehind }
                drawRect(shades[0].copy(alpha = a), Offset(snap(mid.x - w / 2f), snap(mid.y - h / 2f)), Size(snap(w).coerceAtLeast(cell), snap(h).coerceAtLeast(cell)))
                if (squeeze >= 1f && gone < 1f) drawRect(shades[1].copy(alpha = 1f - gone), Offset(snap(mid.x - w / 2f), snap(mid.y) - cell), Size(snap(w).coerceAtLeast(cell), cell * 2))
            } else {
                // Power-on: a line across the middle opens to the whole screen, then fades.
                val open = (t / 140f).coerceIn(0f, 1f)
                val fade = if (t < 140f) 0.85f else (0.85f * (1f - (t - 140f) / (BLINK_MS - 140f))).coerceAtLeast(0f)
                val h = snap(maxOf(cell, size.height * open * open))
                drawRect(shades[0].copy(alpha = fade), Offset(0f, snap(size.height / 2f - h / 2f)), Size(size.width, h))
                if (t < 140f) drawRect(shades[1].copy(alpha = 0.9f), Offset(0f, snap(size.height / 2f - cell)), Size(size.width, cell * 2))
            }
            else -> {
                val beamH = size.height * 0.8f
                // The port glowing, briefly.
                val glow = (1f - t / 500f).coerceIn(0f, 1f)
                if (glow > 0f) drawRect(shades[1].copy(alpha = glow), Offset(snap(cx - 8 * cell), bottom - 2 * cell), Size(16 * cell, 2 * cell))
                // Little stars rising from the port, spreading and twinkling.
                sparks.forEach { (sx, speed, delay, kind) ->
                    val lt = t - delay
                    if (lt < 0f) return@forEach
                    val up = (lt / SPARKLE_MS) * speed * 1.4f
                    if (up > 1f) return@forEach
                    val y = snap(bottom - up * beamH)
                    val x = snap(cx + sx * (8 * cell + size.width * 0.35f * up))
                    // The 3DS look: they swell and shrink instead of blinking.
                    if (FxLook.soft) { softStar(Offset(x, y), cell * (1.5f + 3f * kind) * (0.75f + 0.25f * kotlin.math.sin(lt / 70f + kind * 6f)), (if (kind > 0.5f) shades[2] else androidx.compose.ui.graphics.lerp(shades[2], shades[0], 0.5f)).copy(alpha = 1f - up * up)); return@forEach }
                    // The Player look: little glass cubes tumbling up out of the port.
                    if (FxLook.glass) { val sz = size.width * (0.025f + 0.03f * kind)
                        drawGlassCube(null, 0, 0, 0, 0, Offset(x, y), sz, sz, lt / 260f + kind * 6f, lt / 340f - kind * 4f, 1f - up * up, glass = 0.8f); return@forEach }
                    if (((lt / 110f).toInt() + (kind * 3).toInt()) % 3 == 0) return@forEach
                    val c = (if (kind > 0.5f) shades[2] else shades[1]).copy(alpha = 1f - up * up)
                    drawRect(c, Offset(x, y), Size(cell, cell))
                    if (kind > 0.3f) {
                        drawRect(c, Offset(x - cell, y), Size(cell, cell)); drawRect(c, Offset(x + cell, y), Size(cell, cell))
                        drawRect(c, Offset(x, y - cell), Size(cell, cell)); drawRect(c, Offset(x, y + cell), Size(cell, cell))
                    }
                }
            }
        }
    })
}

/** One piece of an ending: a pixel star or block, a glass cube (Player) or a soft bead (3DS). */
private fun DrawScope.plugBit(at: Offset, cell: Float, c: Color, alpha: Float, spin: Float, star: Boolean, big: Float) {
    if (alpha <= 0f) return
    when {
        FxLook.glass -> { val sz = size.width * 0.045f * big; drawGlassCube(null, 0, 0, 0, 0, at, sz, sz, spin, spin * 0.8f, alpha, glass = 0.8f) }
        FxLook.soft -> if (star) softStar(at, cell * 4f * big, c.copy(alpha = alpha)) else drawCircle(c.copy(alpha = alpha), cell * 1.6f * big, at)
        else -> { val x = fxSnap(at.x, cell); val y = fxSnap(at.y, cell); val k = c.copy(alpha = alpha)
            val u = cell * 2
            if (!star) drawRect(k, Offset(x, y), Size(cell * 3, cell * 3))
            else { drawRect(k, Offset(x, y), Size(u, u)); if (big > 0.8f) for ((dx, dy) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) drawRect(k, Offset(x + dx * u, y + dy * u), Size(u, u)) } }
    }
}

/** Sparkles, pulled out: the plug spits sparks that fly up in an arc, fall, bounce once on the edge and go out. */
private fun DrawScope.sparksOut(t: Float, cell: Float, shades: List<Color>, sparks: List<FloatArray>) {
    val cx = size.width / 2f; val g = size.height * 2.2f
    // The contact flickers for a moment.
    if (t < 160f && (t / 32f).toInt() % 2 == 0) drawRect(shades[1], Offset(fxSnap(cx - 6 * cell, cell), size.height - 2 * cell), Size(12 * cell, 2 * cell))
    sparks.forEachIndexed { i, (sx, speed, delay, kind) ->
        val s = (t - delay * 0.25f) / 1000f
        if (s < 0f) return@forEachIndexed
        val v = kotlin.math.sqrt(2f * g * size.height * 0.3f * speed * speed); val lands = 2f * v / g
        val up = if (s < lands) v * s - g * s * s / 2f else { val b = s - lands; (v * 0.35f * b - g * b * b / 2f).coerceAtLeast(0f) }
        val x = cx + sx * size.width * 0.55f * minOf(s, lands + (s - lands) * 0.4f)
        val life = (t / SPARKLE_MS).coerceIn(0f, 1f)
        plugBit(Offset(x, size.height - cell * 2 - up), cell, if (kind > 0.5f) shades[2] else shades[1], 1f - life * life * life, s * 7f + i, star = true, big = 0.55f + 0.6f * kind)
    }
}

/** Ring, pulled out: it hangs there for a moment without power, shivering, then breaks from the top and its pieces drop. */
private fun DrawScope.ringOut(t: Float, cell: Float, shades: List<Color>) {
    val cx = size.width / 2f; val r = size.width * 0.42f * (0.6f + 0.4f * (t / 110f).coerceIn(0f, 1f)); val g = size.height * 2.4f
    val n = if (FxLook.glass) 14 else if (FxLook.soft) 30 else 34
    for (k in 0..n) {
        val a = (Math.PI * k / n).toFloat(); val side = kotlin.math.cos(a)
        val s = ((t - 150f - 160f * kotlin.math.abs(side) - 50f * ((k * 7) % 5) / 5f) / 1000f).coerceAtLeast(0f)
        val shiver = if (s == 0f && t > 90f) (if ((t / 24f).toInt() % 2 == 0) 1f else -1f) * cell * 0.5f else 0f
        val y = size.height - r * kotlin.math.sin(a) + g * s * s / 2f
        if (y > size.height + 4 * cell) continue
        plugBit(Offset(cx + r * side + side * size.width * 0.25f * s + shiver, y), cell, if (k % 3 == 0) shades[1] else shades[2],
            (t / 70f).coerceIn(0f, 1f), s * 9f * (if (side < 0) -1f else 1f), star = false, big = 1f)
    }
}
