package dev.vibribbonee.camdump

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.round

/** How long the hand-off from the intro to the app takes, and (Game Boy) how long the screen stays blank first. */
private const val EXIT_MS = 380L
private const val BLANK_MS = 90L

/** Super: when the pen starts, how long it writes, and when the second line starts to light up. */
private const val SGB_WRITE = 350L
private const val SGB_PEN = 1200L
private const val SGB_BLUE = SGB_WRITE + SGB_PEN + 100L

/** How high the intro's screen sits: a share of the room above it. */
enum class IntroPlace(val label: String, val share: Float) { MIDDLE("Middle", 0.5f), HIGHER("Higher", 0.25f), TOP("Top", 0.08f) }

/** One frame of the handhelds' 59.73 Hz screens, in ms. */
private const val FRAME = 1000.0 / 59.73
/** The Game Boy moves its logo one pixel per step; measured on a real one, a step is about 2.43 frames. */
private const val DMG_STEP = 2.43 * FRAME
/**
 * Steps the Game Boy name takes to come down from above the phone's top edge. On a tall phone that's further than
 * the console's 100 one-pixel steps, so each step moves as many whole pixels as it needs, at the real rhythm.
 */
private const val DMG_STEPS = 80

/**
 * Start-up animations in the style of the three handhelds' boot screens: their screen, layout, motion and timing
 * (from captures of the real ones and the boot ROM disassembly), with the app's own name where the console maker's
 * logo would be and GBCam's own chimes. [w]×[h] is the console's screen in pixels.
 */
enum class IntroStyle(val label: String, val w: Int, val h: Int, val ms: Long, val soundAt: Long, val sound: Sfx?) {
    OFF("Off", 160, 144, 0, 0, null),
    /** Down one pixel per step, black from the start, the ping two steps before it lands, then 32 steps' hold. */
    DMG("Game Boy", 160, 144, ((DMG_STEPS + 32) * DMG_STEP).toLong(), ((DMG_STEPS - 2) * DMG_STEP).toLong(), Sfx.BOOT_DMG),
    /** Revealed left to right, each part yellow, red, magenta, green, then blue; the notes halfway through; a hold; fade to white. */
    GBC("Color", 160, 144, 2400, 550, Sfx.BOOT_GBC),
    /** Small line fades in; letters fly in big and shrink into place through a rainbow to blue; magenta wash; fade. */
    GBA("Advance", 240, 160, 3700, 0, Sfx.BOOT_GBA),
    /** On a TV: black; the name is written in red with sparks at the pen's tip, the small line lights up blue under it; fade to black. */
    SGB("Super", 256, 224, 3900, SGB_WRITE, Sfx.BOOT_SGB),
}

/** Lit pixels of each letter of [text] in font units, with the letter's left edge. */
private class Letters(text: String) {
    val glyphs: List<Pair<Int, List<Pair<Int, Int>>>> = text.codePoints().toArray().mapIndexed { i, cp ->
        val pts = ArrayList<Pair<Int, Int>>()
        PixelFont.draw(String(Character.toChars(cp)), 0, 0, 1) { x, y -> pts += x to y }
        i * PixelFont.ADVANCE to pts
    }
    val width = PixelFont.width(text, 1).coerceAtLeast(1)
    val isEmpty = text.isBlank()
}

/** The console's screen, drawn as a grid of [cell]-sized pixels at ([ox], [oy]). A pixel is always in a cell. */
private class Screen(val ds: DrawScope, val ox: Float, val oy: Float, val cell: Float, val w: Int, val h: Int, val gap: Color, val shadow: Float) {
    private val g = (cell * 0.12f).coerceAtLeast(1f)

    /**
     * Fills cells [x0, x1) × [y0, y1) (snapped to the grid) as one rectangle; the grid drawn over everything after
     * splits it into pixels. Far cheaper than a rectangle per pixel when letters are drawn large.
     */
    fun block(x0: Float, y0: Float, x1: Float, y1: Float, c: Color) {
        val a = round(x0); val b = round(y0); val e = round(x1); val f = round(y1)
        if (e <= a || f <= b || c.alpha <= 0.004f) return
        val x = ox + a * cell; val y = oy + b * cell
        val sz = Size((e - a) * cell, (f - b) * cell)
        if (shadow > 0f) ds.drawRect(Color.Black.copy(alpha = c.alpha * shadow), Offset(x + cell * 0.35f, y + cell * 0.35f), sz)
        ds.drawRect(c, Offset(x, y), sz)
    }

    fun px(cx: Float, cy: Float, c: Color) { val x = round(cx); val y = round(cy); block(x, y, x + 1, y + 1, c) }

    /** The gaps between pixels, over the whole phone screen: it all acts as the console's screen. */
    fun grid() {
        val fw = ds.size.width; val fh = ds.size.height
        var x = ox - floor(ox / cell) * cell
        while (x < fw) { ds.drawRect(gap, Offset(x, 0f), Size(g, fh)); x += cell }
        var y = oy - floor(oy / cell) * cell
        while (y < fh) { ds.drawRect(gap, Offset(0f, y), Size(fw, g)); y += cell }
    }

    /** [l] with each font pixel [k]×[k] screen pixels from ([x], [y]); [color] per letter and font pixel, null = off. */
    fun text(l: Letters, x: Float, y: Float, k: Int, color: (letter: Int, fx: Int, fy: Int) -> Color?) {
        l.glyphs.forEachIndexed { i, (x0, pts) ->
            for ((fx, fy) in pts) {
                val c = color(i, x0 + fx, fy) ?: continue
                val bx = round(x) + (x0 + fx) * k; val by = round(y) + fy * k
                block(bx, by, bx + k, by + k, c)
            }
        }
    }
}

/** Colours of one style's screen, light or dark. [ink] is the name's final colour, [dim] the small line's. */
private class Look(val bezel: Color, val lcd: Color, val gap: Color, val ink: Color, val dim: Color)

/**
 * With [palette] (lightest to darkest), the Game Boy screen is drawn in its shades. The Color and Advance intros
 * always use their own colours.
 */
private fun look(style: IntroStyle, dark: Boolean, palette: List<Color>?): Look {
    val base = look(style, dark)
    if (palette == null || palette.size < 4) return base
    return when (style) {
        IntroStyle.DMG -> if (!dark) Look(base.bezel, palette[0], lerp(palette[0], Color.White, 0.22f), palette[3], palette[3])
            else Look(base.bezel, palette[3], lerp(palette[3], Color.Black, 0.25f), palette[0], palette[0])
        // Color and Advance keep their own colours.
        else -> base
    }
}

private fun look(style: IntroStyle, dark: Boolean): Look = when (style) {
    // A TV in a dark room, light or dark mode.
    IntroStyle.SGB -> Look(Color.Black, Color(0xFF000000), Color(0xFF080808), Color(0xFFF02838), Color(0xFF4878F8))
    // Reflective green LCD: the gaps between pixels are lighter than the pixels; dark mode lights it the other way.
    IntroStyle.DMG -> if (!dark) Look(Color(0xFF55566A), Color(0xFFB9C48F), Color(0xFFC6D09E), Color(0xFF1E2A1A), Color(0xFF1E2A1A))
        else Look(Color(0xFF101014), Color(0xFF1C2418), Color(0xFF161D13), Color(0xFFB9C48F), Color(0xFFB9C48F))
    IntroStyle.GBC -> if (!dark) Look(Color(0xFF2A2A30), Color(0xFFF6F6F2), Color(0xFFFCFCFA), Color(0xFF1018F0), Color(0xFF181818))
        else Look(Color(0xFF0C0C0E), Color(0xFF141418), Color(0xFF0E0E11), Color(0xFF5A6BFF), Color(0xFFD8D8D8))
    else -> if (!dark) Look(Color(0xFF2A2A30), Color(0xFFFAF8FA), Color(0xFFFFFFFF), Color(0xFF1020D0), Color(0xFFE018C8))
        else Look(Color(0xFF0C0C0E), Color(0xFF141318), Color(0xFF0E0D11), Color(0xFF5068FF), Color(0xFFFF5AE6))
}

/**
 * Full screen, above everything, until it ends or is tapped. Timed from [startedAt] (uptime ms), so a screen that's
 * rebuilt mid-intro (unlocking, rotating) carries on. [sfx] gets the chime at its moment.
 */
@Composable
fun IntroScreen(
    style: IntroStyle, text: String, subtitle: String, startedAt: Long, sfx: (Sfx) -> Unit, palette: List<Color>? = null,
    /** Advance: called once as the first letter takes off, with how long the ladder should climb (until the last letter is in place). */
    ladder: (Long) -> Unit = { },
    place: IntroPlace = IntroPlace.MIDDLE,
    onDone: () -> Unit,
) {
    if (style == IntroStyle.OFF) { LaunchedEffect(Unit) { onDone() }; return }
    val done by rememberUpdatedState(onDone)
    val name = remember(text) { Letters(text.ifBlank { "GBCam" }.take(16)) }
    val sub = remember(subtitle) { Letters(subtitle.take(26)) }
    val colors = look(style, isSystemInDarkTheme(), palette)
    var t by remember { mutableLongStateOf(0L) }
    // The hand-off: from [exitAt] (the end, or a tap) the intro fades away over the app. Color and Advance have
    // gone white by then, so the app comes up out of the white; the Game Boy screen blanks first, like an LCD.
    var exitAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(style, startedAt) {
        var played: Boolean
        // Advance: the ladder climbs from the first letter's take-off until the last letter reaches its place, and the
        // chime lands right then (same timing as [gba]). A rebuilt screen doesn't replay them.
        val gbaIn = gbaLettersIn(name.glyphs.size)
        val chimeAt = if (style == IntroStyle.GBA) gbaWashAt(name.glyphs.size) else style.soundAt
        played = android.os.SystemClock.uptimeMillis() - startedAt > chimeAt + 150
        var climbed = style != IntroStyle.GBA || android.os.SystemClock.uptimeMillis() - startedAt > GBA_FIRST_LETTER + 150
        while (true) {
            withFrameMillis { }
            val now = android.os.SystemClock.uptimeMillis() - startedAt
            t = now
            if (!climbed && now >= GBA_FIRST_LETTER && exitAt == null) { climbed = true; ladder(gbaIn - GBA_FIRST_LETTER) }
            if (!played && now >= chimeAt && exitAt == null) { played = true; style.sound?.let(sfx) }
            if (exitAt == null && now >= style.ms) exitAt = style.ms
            val e = exitAt
            if (e != null && now >= e + EXIT_MS) break
        }
        done()
    }
    val skip = { if (exitAt == null) exitAt = t }
    // An overlay over the whole app (which draws edge to edge), so it covers the status and navigation bars too.
    androidx.activity.compose.BackHandler { skip() }
    val e = exitAt
    val fade = if (e == null) 1f else {
        val blank = if (style == IntroStyle.DMG) BLANK_MS else 0L
        1f - ((t - e - blank).toFloat() / (EXIT_MS - blank)).coerceIn(0f, 1f)
    }
    run {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade }.background(colors.lcd).clickable(remember { MutableInteractionSource() }, null) { skip() }) {
            Canvas(Modifier.fillMaxSize()) {
                // The console's screen fills the phone's width; the grid and background carry on past it.
                val cell = floor(min(size.width / style.w, size.height / style.h)).coerceAtLeast(2f)
                val ox = floor((size.width - style.w * cell) / 2); val oy = floor((size.height - style.h * cell) * place.share)
                val shown = if (e == null) t else e
                val blankNow = e != null && style == IntroStyle.DMG
                val s = Screen(this, ox, oy, cell, style.w, style.h, colors.gap, if (style == IntroStyle.DMG) 0.10f else 0.05f)
                if (!blankNow) when (style) {
                    IntroStyle.DMG -> s.dmg(name, sub, shown, colors)
                    IntroStyle.GBC -> s.gbc(name, sub, shown, colors)
                    IntroStyle.GBA -> s.gba(name, sub, shown, colors)
                    IntroStyle.SGB -> s.sgb(name, sub, shown, colors)
                    IntroStyle.OFF -> {}
                }
                s.grid()
            }
        }
    }
}

/** Font pixels per screen pixel so the name fits [room] screen pixels, as large as [most]. */
private fun scaleFor(l: Letters, room: Int, most: Int) = (room / l.width).coerceIn(1, most)

/**
 * Game Boy: the name (and the small line under it, scrolling with it like the ® does) starts above the top edge
 * and comes down one pixel per step until it sits on rows 64–79, already black. The slow LCD leaves a fading trail behind it.
 */
private fun Screen.dmg(name: Letters, sub: Letters, t: Long, c: Look) {
    val k = scaleFor(name, 112, 2)
    val hName = PixelFont.H * k
    val x = floor((w - name.width * k) / 2f)
    val endY = 64f + (16 - hName) / 2f
    val tall = hName + if (sub.isEmpty) 0 else 6 + PixelFont.H
    // From just above the phone's top edge (the grid carries on above the console's screen).
    val travel = endY + kotlin.math.ceil(oy / cell) + tall
    val per = kotlin.math.ceil(travel / DMG_STEPS)
    val step = (t / DMG_STEP).toInt().coerceAtMost(DMG_STEPS)
    val y = endY - (DMG_STEPS - step) * per
    val subY = y + hName + 6
    fun draw(dy: Float, col: Color) {
        text(name, x, y - dy, k) { _, _, _ -> col }
        if (!sub.isEmpty) text(sub, floor((w - sub.width) / 2f), subY - dy, 1) { _, _, _ -> col }
    }
    // The DMG's slow LCD: pixels the name just left take a few steps to fade, so it drags a trail behind it.
    if (step < DMG_STEPS) for ((back, a) in listOf(4 to 0.08f, 3 to 0.16f, 2 to 0.28f, 1 to 0.45f)) draw(back * per, c.ink.copy(alpha = a))
    else {
        // Once it stops, the trail catches up over a few steps.
        val since = ((t - DMG_STEPS * DMG_STEP) / DMG_STEP).toFloat()
        for ((back, a) in listOf(3 to 0.16f, 2 to 0.28f, 1 to 0.45f)) { val left = a * (1f - since / 3f); if (left > 0f) draw(back * per, c.ink.copy(alpha = left)) }
    }
    draw(0f, c.ink)
}

/** Each part of the Color name is yellow, red, magenta, green, then blue, 100 ms each. */
private val GBC_WAVE = listOf(0xFFF8E800, 0xFFF00000, 0xFFF000F0, 0xFF00D800).map { Color(it) }

/**
 * Color: the name (where the 128×24 logo sits) is revealed from left to right over about half a second; each part
 * runs through the colours as it appears and settles blue. The small line is there from the start. A hold, then
 * everything fades to white.
 */
private fun Screen.gbc(name: Letters, sub: Letters, t: Long, c: Look) {
    val k = scaleFor(name, 128, 3)
    val x = floor((w - name.width * k) / 2f)
    val y = 48f + floor((24 - PixelFont.H * k) / 2f)
    val toWhite = ((t - 1700) / 600f).coerceIn(0f, 1f)
    text(name, x, y, k) { _, fx, _ ->
        val age = t - 550L * fx / name.width
        if (age < 0) null else {
            val stage = (age / 100).toInt()
            lerp(if (stage < GBC_WAVE.size) GBC_WAVE[stage] else c.ink, c.lcd, toWhite)
        }
    }
    if (!sub.isEmpty) text(sub, floor((w - sub.width) / 2f), 104f, 1) { _, _, _ -> lerp(c.dim, c.lcd, toWhite) }
}

/** When the first Advance letter takes off, and how long each one flies (curl in, then bouncy landing), in ms. */
private const val GBA_FIRST_LETTER = 450L
private const val GBA_FLY_MS = 1100L
/** The beat between Advance letters taking off. */
private fun gbaGap(n: Int) = min(90L, 700L / n.coerceAtLeast(1))
/** When the last of [n] Advance letters reaches its place (the end of its curl, before the bounce). */
/** When the sparkle starts across the name (and the bling plays): right after the last letter's landing wobble. */
private fun gbaWashAt(n: Int) = gbaLettersIn(n) + 250
private fun gbaLettersIn(n: Int) = GBA_FIRST_LETTER + (n - 1).coerceAtLeast(0) * gbaGap(n) + (GBA_FLY_MS * FLY_SHARE).toLong()

/** What an Advance letter goes through while it flies in, pale pink first and blue once it lands. */
private val GBA_RAINBOW = listOf(0xFFFFC4F0, 0xFFFF70DC, 0xFFFF30B0, 0xFFF02040, 0xFFF88020, 0xFFE8D820, 0xFF40E040, 0xFF20D0E8).map { Color(it) }

private fun ramp(v: Float) = v.coerceIn(0f, 1f)
/** Share of an Advance letter's flight spent curling in; the rest is its bouncy landing. */
private const val FLY_SHARE = 0.36f
private fun easeOut(v: Float) = ramp(v).let { 1f - (1f - it) * (1f - it) }

/**
 * Advance, as in captures of the real one: the small line fades in first. Then the letters come in one after
 * another, about 70 ms apart, each one later drawn in front: a letter appears huge and faint below its place,
 * spirals up its side and over the top into it while it shrinks, and lands with a bouncy squash, going from pale
 * pink through red, orange, yellow, green and cyan to blue on the way. Bold italic. Once all are in, a
 * magenta wash runs across the name and a glint across the small line; a hold, then a fade to white.
 */
private fun Screen.gba(name: Letters, sub: Letters, t: Long, c: Look) {
    val k = scaleFor(name, 180, 4)
    val hs = PixelFont.H * k
    val x0 = floor((w - name.width * k) / 2f)
    val y0 = 64f - hs / 2f
    val toWhite = ramp((t - 3400) / 300f)
    val washAt = gbaWashAt(name.glyphs.size)
    val n = name.glyphs.size
    val gapMs = gbaGap(n)
    val flyMs = GBA_FLY_MS.toFloat()
    // Italic: each font row leans right the higher it is.
    fun lean(fy: Float, scale: Float) = (PixelFont.H - 1 - fy) * scale * 0.22f
    fun wash(fx: Int): Float {
        val u = fx.toFloat() / name.width
        val front = (t - washAt) / 450f; val back = (t - washAt - 350) / 650f
        return ramp((front - u) * 4f) * ramp((u - back) * 4f)
    }
    if (!sub.isEmpty) {
        val a = ramp(t / 450f)
        val glint = (t - washAt - 500) / 450f
        text(sub, floor((w - sub.width) / 2f), 116f, 1) { _, fx, fy ->
            val g = ramp(1f - abs(fx.toFloat() / sub.width - fy * 0.04f - glint) * 7f)
            lerp(lerp(lerp(c.lcd, c.dim, a), Color.White, g * 0.85f), c.lcd, toWhite)
        }
    }
    name.glyphs.forEachIndexed { i, (gx, pts) ->
        val lt = t - GBA_FIRST_LETTER - i * gapMs
        if (lt < 0) return@forEachIndexed
        val p = ramp(lt / flyMs)
        // A chain: every letter takes the same path a beat behind the one before, so each seems to pull the next
        // one in. The path: it starts huge and faint (as if right in front of the lens) below and right of its place,
        // curls up and over the top in one smooth arc while it shrinks, and comes down onto its place. Then it lands:
        // a deep squash, a clear hop back up and a wobble that takes its time to settle.
        val u = easeOut(p / FLY_SHARE)
        val sc = k * (1f + 8f * (1f - easeOut(p / FLY_SHARE)))
        val alpha = ramp(p / 0.2f)
        val psi = Math.toRadians((60.0 - 165.0 * u)).toFloat()
        val r = hs * 2.6f * (1f - u).let { if (it <= 0f) 0f else Math.pow(it.toDouble(), 0.75).toFloat() }
        val q = ramp((p - FLY_SHARE) / (1f - FLY_SHARE))
        val live = if (p < FLY_SHARE || q >= 1f) 0f else kotlin.math.exp(-3.2f * q)
        val hop = live * kotlin.math.sin(2.6f * Math.PI.toFloat() * q) * hs * 0.42f
        val squash = (hop / hs) * 0.55f
        val dx = kotlin.math.cos(psi) * r
        val dy = kotlin.math.sin(psi) * r + hop
        val sx = sc * (1f + squash * 0.7f); val sy = sc * (1f - squash)
        val f = ramp(p / 0.6f) * (GBA_RAINBOW.size - 1)
        val fly = lerp(GBA_RAINBOW[f.toInt()], GBA_RAINBOW[min(f.toInt() + 1, GBA_RAINBOW.size - 1)], f - f.toInt())
        val base = lerp(fly, c.ink, ramp((p - 0.6f) / 0.25f))
        val cx = x0 + (gx + PixelFont.W / 2f) * k + dx
        val cy = y0 + hs / 2f + dy
        // Squashed and stretched about its baseline, so the landing reads as a hit.
        val left = cx - PixelFont.W * sx / 2f; val top = cy + PixelFont.H * sc / 2f - PixelFont.H * sy
        for ((fx, fy) in pts) {
            val col = if (p >= 1f) lerp(c.ink, Color(0xFFE020E0), wash(gx + fx)) else base.copy(alpha = alpha)
            val bx = left + fx * sx + lean(fy.toFloat(), sx); val by = top + fy * sy
            block(bx, by, bx + sx, by + sy, lerp(col, c.lcd.copy(alpha = col.alpha), toWhite))
        }
    }
}

/**
 * Super: a slanted name written from left to right as if by a pen, white-hot at the tip and red once it's down, throwing
 * sparks that fall and go out. Its line sweeps off under it to the right. The small line comes up in blue, a hold,
 * then everything goes dark.
 */
private fun Screen.sgb(name: Letters, sub: Letters, t: Long, c: Look) {
    val k = scaleFor(name, 200, 5)
    val hs = PixelFont.H * k; val slant = hs * 0.3f; val long = name.width * k
    val x0 = floor((w - long - slant) / 2f); val y0 = 92f - hs
    val dark = 1f - ramp((t - 3450) / 400f)
    fun lit(col: Color, a: Float = 1f) = lerp(Color.Black, col, (a * dark).coerceIn(0f, 1f))
    val pen = (t - SGB_WRITE) / SGB_PEN.toFloat()
    // Slower at the start, then it gets going.
    val at = ramp(pen).let { it * (0.7f + 0.3f * it) } * long
    name.glyphs.forEach { (gx, pts) -> for ((fx, fy) in pts) {
        val x = (gx + fx) * k; if (x > at) continue
        val lean = (PixelFont.H - 1 - fy) * k * 0.3f
        // Hot when it's just written.
        val hot = (1f - (at - x) / (k * 7f)).coerceIn(0f, 1f).let { if (pen >= 1f) it * (1f - ramp((pen - 1f) * 4f)) else it }
        // Lighter on top, like something round.
        val col = lerp(lerp(c.ink, Color(0xFFFF9088), if (fy < 3) 0.45f else 0f), Color.White, hot)
        block(x0 + x + lean, y0 + fy * k, x0 + x + lean + k, y0 + fy * k + k, lit(col))
    } }
    // The line under it: from the first letter on, thicker in the middle, and out to the right past the name.
    val sweep = ramp((pen - 0.75f) / 0.45f).let { it * it }; val from = x0 + long * 0.1f; val to = x0 + long + slant + 22f
    if (sweep > 0f) { val end = from + (to - from) * sweep; var x = from
        while (x < end) { val u = (x - from) / (to - from); val thick = 1 + round(3 * kotlin.math.sin(Math.PI.toFloat() * u.coerceIn(0f, 1f)) * k / 5f)
            val y = y0 + hs + 6 + round(5f * (1f - u) * (1f - u)); block(x, y, x + 1, y + thick, lit(if (end - x < 10 && sweep < 1f) Color.White else c.ink)); x += 1f } }
    // Sparks: each leaves the tip at its own moment, goes up a little and falls.
    for (i in 0 until 70) {
        val born = SGB_WRITE + i * (SGB_PEN * 1.2f) / 70f; val age = (t - born) / 520f
        if (age !in 0f..1f) continue
        val r1 = ((i * 73) % 101) / 101f; val r2 = ((i * 37) % 89) / 89f
        val p = ramp((born - SGB_WRITE) / SGB_PEN); val tipX = x0 + p * (0.7f + 0.3f * p) * long + slant * r2
        val sx = tipX + (r1 - 0.35f) * 46f * age; val sy = y0 + hs * r2 - 16f * age * (0.4f + r1) + 46f * age * age
        block(sx, sy, sx + if (i % 5 == 0) 2f else 1f, sy + if (i % 5 == 0) 2f else 1f, lit(if (age < 0.3f) Color.White else if (i % 3 == 0) Color(0xFFFFE070) else Color(0xFFFF6048), 1f - age * age))
    }
    if (!sub.isEmpty) {
        val a = ramp((t - SGB_BLUE) / 700f); val ks = scaleFor(sub, 200, 2); val x = floor((w - sub.width * ks) / 2f)
        // Twice, a pixel apart: bold.
        for (d in 0..1) text(sub, x + d, 112f, ks) { _, _, fy -> lit(lerp(c.dim, Color.White, if (fy < 2) 0.35f else 0f), a) }
    }
}
