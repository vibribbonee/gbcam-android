package dev.vibribbonee.camdump

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.round

/**
 * Start-up animations in the style of the three handhelds' boot screens (their motion, timing and screens), with the
 * app's own name where the console maker's logo would be, and CamDump's own chimes.
 */
enum class IntroStyle(val label: String, val ms: Long, val soundAt: Long, val sound: Sfx?) {
    OFF("Off", 0, 0, null),
    /** The name scrolls down one screen pixel at a time on the slow green LCD, stops, then the ping. */
    DMG("Game Boy", 3400, 2300, Sfx.BOOT_DMG),
    /** The name is already there; a wave of colours runs down it and ends in blue; two notes; fade to white. */
    GBC("Color", 3500, 1620, Sfx.BOOT_GBC),
    /** On the unlit screen the letters fly in, a shine sweeps across, and it settles in blue. */
    GBA("Advance", 3200, 1350, Sfx.BOOT_GBA),
}

/** Lit pixels of each letter of [text] in font units, with the letter's left edge. */
private class Letters(text: String) {
    val glyphs: List<Pair<Int, List<Pair<Int, Int>>>> = text.mapIndexed { i, ch ->
        val pts = ArrayList<Pair<Int, Int>>()
        PixelFont.draw(ch.toString(), 0, 0, 1) { x, y -> pts += x to y }
        i * PixelFont.ADVANCE to pts
    }
    val width = PixelFont.width(text, 1).coerceAtLeast(1)
    val isEmpty = text.isBlank()
}

/** A grid of [cell]-sized screen pixels from the top left. Whatever moves, a pixel is always drawn in a cell. */
private class Screen(val ds: DrawScope, val cell: Float, val gap: Color, val shadow: Float) {
    private val g = (cell * 0.12f).coerceAtLeast(1f)

    fun px(cx: Float, cy: Float, c: Color) {
        val x = round(cx) * cell; val y = round(cy) * cell
        if (shadow > 0f) ds.drawRect(Color.Black.copy(alpha = c.alpha * shadow), Offset(x + g + cell * 0.35f, y + g + cell * 0.35f), Size(cell - g, cell - g))
        ds.drawRect(c, Offset(x + g, y + g), Size(cell - g, cell - g))
    }

    /** The gaps between pixels. */
    fun grid() {
        var x = 0f
        while (x < ds.size.width) { ds.drawRect(gap, Offset(x, 0f), Size(g, ds.size.height)); x += cell }
        var y = 0f
        while (y < ds.size.height) { ds.drawRect(gap, Offset(0f, y), Size(ds.size.width, g)); y += cell }
    }

    /** [l] with each font pixel [k]×[k] screen pixels from grid ([gx], [gy]); [color] per letter and font pixel, null = off. */
    fun text(l: Letters, gx: Float, gy: Float, k: Int, color: (letter: Int, fx: Int, fy: Int) -> Color?) {
        l.glyphs.forEachIndexed { i, (x0, pts) ->
            for ((x, y) in pts) {
                val c = color(i, x0 + x, y) ?: continue
                for (dy in 0 until k) for (dx in 0 until k) px(gx + (x0 + x) * k + dx, gy + y * k + dy, c)
            }
        }
    }
}

/**
 * Full screen, above everything, until it ends or is tapped. Timed from [startedAt] (uptime ms), so a screen that's
 * rebuilt mid-intro (unlocking, rotating) carries on. [sfx] gets the chime at its moment.
 */
@Composable
fun IntroScreen(style: IntroStyle, text: String, subtitle: String, startedAt: Long, sfx: (Sfx) -> Unit, onDone: () -> Unit) {
    if (style == IntroStyle.OFF) { LaunchedEffect(Unit) { onDone() }; return }
    val done by rememberUpdatedState(onDone)
    val name = remember(text) { Letters(text.ifBlank { "CamDump" }.take(16)) }
    val sub = remember(subtitle) { Letters(subtitle.take(24)) }
    var t by remember { mutableLongStateOf(0L) }
    LaunchedEffect(style, startedAt) {
        var played = android.os.SystemClock.uptimeMillis() - startedAt > style.soundAt + 150
        while (true) {
            withFrameMillis { }
            val now = android.os.SystemClock.uptimeMillis() - startedAt
            t = now
            if (!played && now >= style.soundAt) { played = true; style.sound?.let(sfx) }
            if (now >= style.ms) break
        }
        done()
    }
    val (bg, gap) = when (style) {
        // Reflective green LCD: the gaps between pixels are lighter than the pixels themselves.
        IntroStyle.DMG -> Color(0xFFB9C48F) to Color(0xFFC6D09E)
        IntroStyle.GBC -> Color(0xFFF0F1EC) to Color(0xFFFAFAF7)
        // The first Advance had no light: a dim, greyish screen with less contrast.
        else -> Color(0xFFCDCFC6) to Color(0xFFD8DAD1)
    }
    Dialog(onDismissRequest = { done() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(bg).clickable(remember { MutableInteractionSource() }, null) { done() }) {
            Canvas(Modifier.fillMaxSize()) {
                // The name gets 2×2 screen pixels per font pixel and about 80% of the width.
                val cell = floor(min(size.width * 0.8f / (name.width * 2), size.height / 40f)).coerceAtLeast(2f)
                val s = Screen(this, cell, gap, if (style == IntroStyle.DMG) 0.10f else 0.06f)
                val cols = floor(size.width / cell); val rows = floor(size.height / cell)
                val f = Frame(name, sub, t,
                    gx = floor((cols - name.width * 2) / 2), gy = floor((rows - PixelFont.H * 2) / 2) - 2,
                    subX = floor((cols - sub.width) / 2), cols = cols, bg = bg)
                s.grid()
                when (style) {
                    IntroStyle.DMG -> s.dmg(f)
                    IntroStyle.GBC -> s.gbc(f)
                    IntroStyle.GBA -> s.gba(f, ((style.ms - t) / 300f).coerceIn(0f, 1f))
                    IntroStyle.OFF -> {}
                }
            }
        }
    }
}

private class Frame(val name: Letters, val sub: Letters, val t: Long, val gx: Float, val gy: Float, val subX: Float, val cols: Float, val bg: Color) {
    val subY get() = gy + PixelFont.H * 2 + 4
}

/**
 * Game Boy: from above the top edge down to the middle in whole screen-pixel steps. The slow LCD leaves a fading
 * smear of the last positions while it moves (ghosting). When it stops the second line shows and the ping plays.
 */
private fun Screen.dmg(f: Frame) {
    val ink = Color(0xFF253421)
    val travel = f.gy + PixelFont.H * 2
    val p = (f.t / 2300f).coerceIn(0f, 1f)
    val y = floor(p * travel) - PixelFont.H * 2
    if (p < 1f) for ((back, a) in listOf(3 to 0.12f, 2 to 0.22f, 1 to 0.38f)) text(f.name, f.gx, y - back, 2) { _, _, _ -> ink.copy(alpha = a) }
    text(f.name, f.gx, y, 2) { _, _, _ -> ink }
    if (p >= 1f && !f.sub.isEmpty) {
        // Pixels on this LCD darken over a few frames rather than at once.
        val a = ((f.t - 2300) / 180f).coerceIn(0f, 1f)
        text(f.sub, f.subX, f.subY, 1) { _, _, _ -> ink.copy(alpha = a) }
    }
}

private val WAVE = listOf(0xFFFFFFFF, 0xFF3CC8D8, 0xFF48B848, 0xFFE8D020, 0xFFF08A20, 0xFFE03030, 0xFF8A3CC0, 0xFF2840C8).map { Color(it) }

/**
 * Color: the name is there from the start; a wave of colours runs down it row by row (two frames a step), ending in
 * blue. The second line sits below in grey. After the notes, everything fades to white.
 */
private fun Screen.gbc(f: Frame) {
    val step = (f.t / 33).toInt()
    val toWhite = ((f.t - 2450) / 1050f).coerceIn(0f, 1f)
    text(f.name, f.gx, f.gy, 2) { _, _, fy -> lerp(WAVE[(step - fy * 3).coerceIn(0, WAVE.size - 1)].let { if (it == Color.White) Color(0xFFDDDDDD) else it }, f.bg, toWhite) }
    if (!f.sub.isEmpty) text(f.sub, f.subX, f.subY, 1) { _, _, _ -> lerp(Color(0xFF6B6B70), f.bg, toWhite) }
}

/**
 * Advance: each letter flies in from the right edge, one after another, moving in screen-pixel steps with a short
 * trail; a shine sweeps across once they're all in; the second line fades in below; then a soft fade.
 */
private fun Screen.gba(f: Frame, fade: Float) {
    val blue = Color(0xFF2B378C); val light = Color(0xFF7480C8)
    val n = f.name.glyphs.size
    val lands = 120 + n * 70 + 520
    f.name.glyphs.indices.forEach { i ->
        val lt = f.t - 120 - i * 70
        if (lt < 0) return@forEach
        val k = (lt / 520f).coerceIn(0f, 1f)
        val ease = 1f - (1f - k) * (1f - k) * (1f - k)
        val off = round((1f - ease) * f.cols)
        if (k < 1f) for (tr in 3 downTo 1) {
            val back = off + tr * 3 * (1f - ease)
            text(f.name, f.gx + back, f.gy, 2) { li, _, _ -> if (li == i) light.copy(alpha = fade * 0.2f / tr) else null }
        }
        text(f.name, f.gx + off, f.gy, 2) { li, _, _ -> if (li == i) (if (k < 1f) light else blue).copy(alpha = fade) else null }
    }
    val sweep = f.t - lands
    if (sweep in 0..700) {
        val band = -6 + (sweep / 700f) * (f.name.width + 12)
        text(f.name, f.gx, f.gy, 2) { _, fx, fy ->
            val d = abs(fx + fy * 0.5f - band)
            if (d < 2.5f) lerp(blue, Color.White, (1f - d / 2.5f) * 0.85f).copy(alpha = fade) else null
        }
    }
    if (!f.sub.isEmpty && f.t > lands) {
        val a = ((f.t - lands) / 400f).coerceIn(0f, 1f) * fade
        text(f.sub, f.subX, f.subY, 1) { _, _, _ -> Color(0xFF4A4E66).copy(alpha = a) }
    }
}
