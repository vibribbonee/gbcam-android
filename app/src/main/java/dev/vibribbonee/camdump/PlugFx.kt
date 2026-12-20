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

/** What plugging the reader in looks like: light shining in from the port, just a bump, or nothing. */
enum class PlugLook(val label: String) { LIGHT("Light"), BUMP("Bump"), OFF("Off") }

private const val LIGHT_MS = 1300f

/**
 * Plug-in effect Light (GB mode): for a moment light shines in from the bottom edge, where the cable goes in, as if
 * a gate opened. A beam widening upward, brightest at the port, with rays flickering and sparkles rising, in whole
 * grid cells in the palette's colours; a chime and a swell.
 */
@Composable
fun PlugLight(vm: CamViewModel) {
    val n = vm.plugCount
    var seen by remember { mutableIntStateOf(n) }
    var t by remember { mutableFloatStateOf(-1f) }
    LaunchedEffect(n) {
        if (n == seen) return@LaunchedEffect
        seen = n
        if (!vm.gbMode || vm.plugLook != PlugLook.LIGHT) return@LaunchedEffect
        vm.plugChime()
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            t = (now - start) / 1_000_000f
            if (t > LIGHT_MS) break
        }
        t = -1f
    }
    if (t < 0f) return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val glow = remember(pal) { Color(pal.argb(1)) }
    val core = remember(pal) { Color(pal.argb(0)) }
    val spark = remember(pal) { Color(pal.argb(2)) }
    val rnd = remember(n) { java.util.Random(n * 31L + 7) }
    val sparks = remember(n) { List(16) { floatArrayOf(rnd.nextFloat() * 2f - 1f, 0.4f + rnd.nextFloat() * 0.6f, rnd.nextFloat() * 400f) } }
    Box(Modifier.fillMaxSize().drawBehind {
        fun snap(v: Float) = kotlin.math.round(v / cell) * cell
        val open = (t / 220f).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) }
        val fade = if (t < 750f) 1f else (1f - (t - 750f) / (LIGHT_MS - 750f)).coerceIn(0f, 1f)
        val cx = size.width / 2f
        val bottom = size.height
        val beamH = size.height * 0.75f
        val portW = 8 * cell * open
        val topW = size.width * 0.32f * open
        val rows = (beamH / cell).toInt()
        for (r in 0 until rows) {
            val up = r / rows.toFloat()
            val hw = snap(portW + (topW - portW) * up)
            if (hw <= 0f) continue
            val y = bottom - (r + 1) * cell
            val a = (1f - up).let { it * it } * fade
            drawRect(glow.copy(alpha = 0.8f * a), Offset(cx - hw, y), Size(2 * hw, cell))
            // Rays: brighter columns that flicker.
            val inner = snap(hw * 0.45f)
            if (inner > 0f) drawRect(core.copy(alpha = 0.5f * a), Offset(cx - inner, y), Size(2 * inner, cell))
            for (k in -3..3) {
                if ((k + (t / 90f).toInt()) % 2 == 0) continue
                val rx = snap(cx + k * hw / 3.5f)
                drawRect(spark.copy(alpha = 0.3f * a), Offset(rx, y), Size(cell, cell))
            }
        }
        // The port itself, glowing.
        drawRect(core.copy(alpha = fade), Offset(snap(cx - portW), bottom - 2 * cell), Size(snap(2 * portW), 2 * cell))
        // Sparkles rising through the beam, twinkling.
        sparks.forEach { (sx, speed, delay) ->
            val lt = t - delay
            if (lt < 0f) return@forEach
            val up = (lt / LIGHT_MS) * speed
            if (up > 1f) return@forEach
            val y = snap(bottom - up * beamH)
            val hw = portW + (topW - portW) * up
            val x = snap(cx + sx * hw * 0.8f)
            if (((lt / 110f).toInt() % 3) == 0) return@forEach
            val c = spark.copy(alpha = fade * (1f - up))
            drawRect(c, Offset(x, y), Size(cell, cell))
            drawRect(c, Offset(x - cell, y), Size(cell, cell)); drawRect(c, Offset(x + cell, y), Size(cell, cell))
            drawRect(c, Offset(x, y - cell), Size(cell, cell)); drawRect(c, Offset(x, y + cell), Size(cell, cell))
        }
    })
}
