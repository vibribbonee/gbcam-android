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
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.round

/** How long the hand-off from the intro to the app takes, and (Game Boy) how long the screen stays blank first. */
private const val EXIT_MS = 380L
private const val BLANK_MS = 90L

/** Super: when the pen starts, how long it writes, and when the second line starts to light up. */
private const val SGB_WRITE = 350L
private const val SGB_PEN = 1300L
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
    DMG("Original", 160, 144, ((DMG_STEPS + 32) * DMG_STEP).toLong(), ((DMG_STEPS - 2) * DMG_STEP).toLong(), Sfx.BOOT_DMG),
    /** Revealed left to right, each part yellow, red, magenta, green, then blue; the notes halfway through; a hold; fade to white. */
    GBC("Color", 160, 144, 2400, 550, Sfx.BOOT_GBC),
    /** Small line fades in; letters fly in big and shrink into place through a rainbow to blue; magenta wash; fade. */
    GBA("Advance", 240, 160, 3700, 0, Sfx.BOOT_GBA),
    /** On a TV: black; the name is written in red with sparks at the pen's tip, the second line comes up blue under it; fade to black. */
    SGB("Super", 256, 224, 3900, SGB_WRITE, Sfx.BOOT_SGB),
    /** On a TV: a little cube drops in and rolls round a square, leaving its tiles; the name rises under it; fade. */
    GBP("Player", 256, 224, 6400, 0, Sfx.BOOT_GBP),
    /** Not pixels ([CtrIntro]): the name on a dark card that smears away, then rounded tiles drop onto a light page. */
    CTR("3DS", 400, 240, 3130, 250, Sfx.BOOT_CTR),
}

/** Lit pixels of each letter of [text] in font units, with the letter's left edge. */
private class Letters(val text: String) {
    val glyphs: List<Pair<Int, List<Pair<Int, Int>>>> = text.codePoints().toArray().mapIndexed { i, cp ->
        val pts = ArrayList<Pair<Int, Int>>()
        PixelFont.draw(String(Character.toChars(cp)), 0, 0, 1) { x, y -> pts += x to y }
        i * PixelFont.ADVANCE to pts
    }
    val width = PixelFont.width(text, 1).coerceAtLeast(1)
    val isEmpty = text.isBlank()
}

/** The console's screen, drawn as a grid of [cell]-sized pixels at ([ox], [oy]). A pixel is always in a cell. */
private class Screen(val ds: DrawScope, val ox: Float, val oy: Float, val cell: Float, val w: Int, val h: Int, val gap: Color, val shadow: Float, val tv: Boolean = false) {
    private val g = (cell * 0.12f).coerceAtLeast(1f)

    /**
     * Fills cells [x0, x1) × [y0, y1) (snapped to the grid) as one rectangle; the grid drawn over everything after
     * splits it into pixels. Far cheaper than a rectangle per pixel when letters are drawn large.
     */
    /** The whole phone screen in [c] (a flash). */
    fun fill(c: Color) { if (c.alpha > 0.004f) ds.drawRect(c) }

    fun block(x0: Float, y0: Float, x1: Float, y1: Float, c: Color) {
        val a = round(x0); val b = round(y0); val e = round(x1); val f = round(y1)
        if (e <= a || f <= b || c.alpha <= 0.004f) return
        val x = ox + a * cell; val y = oy + b * cell
        val sz = Size((e - a) * cell, (f - b) * cell)
        if (shadow > 0f) ds.drawRect(Color.Black.copy(alpha = c.alpha * shadow), Offset(x + cell * 0.35f, y + cell * 0.35f), sz)
        ds.drawRect(c, Offset(x, y), sz)
    }

    /** A filled convex shape (corners in order), row by row in whole cells. */
    fun poly(xs: FloatArray, ys: FloatArray, c: Color) {
        val top = floor(ys.min()).toInt(); val bot = kotlin.math.ceil(ys.max()).toInt()
        for (y in top until bot) {
            val sy = y + 0.5f; var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            for (i in xs.indices) { val j = (i + 1) % xs.size; val ya = ys[i]; val yb = ys[j]
                if ((sy >= ya && sy < yb) || (sy >= yb && sy < ya)) { val x = xs[i] + (sy - ya) / (yb - ya) * (xs[j] - xs[i]); lo = minOf(lo, x); hi = maxOf(hi, x) } }
            if (hi > lo) block(lo, y.toFloat(), hi, y + 1f, c)
        }
    }

    fun px(cx: Float, cy: Float, c: Color) { val x = round(cx); val y = round(cy); block(x, y, x + 1, y + 1, c) }

    /**
     * The gaps between pixels, over the whole phone screen: it all acts as the console's screen. A console on a TV
     * ([tv]) gets a CRT's scan lines instead: a dark band under every line, no columns.
     */
    fun grid() {
        val fw = ds.size.width; val fh = ds.size.height
        if (tv) {
            var y = oy - floor(oy / cell) * cell
            while (y < fh) { ds.drawRect(Color.Black.copy(alpha = 0.38f), Offset(0f, y + cell * 0.62f), Size(fw, cell * 0.38f)); y += cell }
            return
        }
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
    // A TV, deep indigo.
    IntroStyle.GBP -> Look(Color.Black, Color(0xFF1A1040), Color(0xFF150D36), Color(0xFFECE6FF), Color(0xFFA898E8))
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
    /** Tapped, also while it was already fading away on its own. */
    onSkip: () -> Unit = {},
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
    val skip = { if (exitAt == null) exitAt = t; onSkip() }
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
                val s = Screen(this, ox, oy, cell, style.w, style.h, colors.gap, if (style == IntroStyle.DMG) 0.10f else 0.05f, tv = style == IntroStyle.SGB || style == IntroStyle.GBP)
                if (!blankNow) when (style) {
                    IntroStyle.DMG -> s.dmg(name, sub, shown, colors)
                    IntroStyle.GBC -> s.gbc(name, sub, shown, colors)
                    IntroStyle.GBA -> s.gba(name, sub, shown, colors)
                    IntroStyle.SGB -> s.sgb(name, sub, shown, colors)
                    IntroStyle.GBP -> s.gbp(name, sub, shown, colors)
                    IntroStyle.OFF, IntroStyle.CTR -> {}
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
private fun easeInOut(v: Float) = ramp(v).let { it * it * (3f - 2f * it) }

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
 * Super: a slanted name in red, written stroke by stroke as if by a pen with a few sparks at its tip, a line running
 * on from its foot and off the screen. The second line comes up big and blue under it, a hold, then everything goes dark.
 */
private fun Screen.sgb(name: Letters, sub: Letters, t: Long, c: Look) {
    val p = penned(name.text, w)
    val dark = 1f - ramp((t - 3450) / 400f)
    fun lit(col: Color, a: Float) = lerp(Color.Black, col, (a * dark).coerceIn(0f, 1f))
    /** How far the pen has come; past the end of the line only the sparks go on. */
    val at = ((t - SGB_WRITE) / SGB_PEN.toFloat()).coerceAtLeast(0f) * p.long
    // Just written it's dark red still. A blue shadow under it.
    fun glow(r: Penned.Run) = ramp((at - r.s) / (p.long * 0.08f))
    val shade = Color(0xFF2828B0)
    if (at > 0f) {
        for (r in p.runs) if (r.s < at) block(r.x + 1f, r.y + 1f, r.x + r.n + 1f, r.y + 2f, lit(shade, glow(r)))
        for (r in p.runs) if (r.s < at) block(r.x.toFloat(), r.y.toFloat(), r.x + r.n.toFloat(), r.y + 1f, lit(c.ink, 0.25f + 0.75f * glow(r)))
        // Sparks: at the tip, and a few straggling along what's just been written.
        val tick = (t / 50).toInt()
        for (i in 0 until 6) {
            val o = p.at(at - i * i * p.long * 0.008f - (tick * (i + 3) * 7 % 5)) ?: continue
            val z = if (i > 0 && (tick + i) % 3 == 0) 1f else 2f; val x = round(o.x) + (tick * (i + 1) % 3 - 1) * minOf(i, 1); val y = round(o.y) + ((tick + i) % 3 - 1) * minOf(i, 1)
            block(x, y, x + z, y + z, lit(if ((tick + i) % 2 == 0) Color(0xFFFFE878) else Color(0xFFFF9048), 1f))
        }
    }
    if (!sub.isEmpty) {
        val a = ramp((t - SGB_BLUE) / 700f); val ks = scaleFor(sub, 216, 3); val x = floor((w - (sub.width - (PixelFont.ADVANCE - PixelFont.W)) * ks - 1f) / 2f)
        // Twice, a pixel apart: bold.
        for (d in 0..1) text(sub, x + d, 102f, ks) { _, _, _ -> lit(c.dim, a) }
    }
}

/** The Player intro's beats (ms): the cube lands, each roll, the hesitation, the jump into the middle, the snapshot, the name. */
internal const val GBP_LAND = 520L
internal const val GBP_ROLL = 190L
internal const val GBP_ROLLS = 14
internal const val GBP_HOP = GBP_LAND + GBP_ROLLS * GBP_ROLL
/** It rocks towards climbing on and back, twice, balancing on its edge the second time, before it jumps instead. */
internal const val GBP_WIG = 0L
/** The last turn, slow and heavy (owner), before the drop. */
internal const val GBP_TIP = 560L
internal const val GBP_SNAP = GBP_HOP + GBP_WIG + GBP_TIP + 240
internal const val GBP_GLOW = GBP_SNAP + 380
/** When the rocking tips back down (for the taps). */
internal val GBP_ROCKS = emptyList<Long>()

/**
 * How far it leans while it hesitates (degrees), [u] = 0..1 of [GBP_WIG]: up onto its edge, hanging there a moment
 * with a little wobble, then falling back flat (faster and faster) with a small bounce. The second lean goes almost
 * to 45°, where it balances right on the edge, before it drops back.
 */
private fun gbpRock(u: Float): Float {
    fun lean(u: Float, from: Float, top: Float, hang: Float, down: Float, peak: Float): Float {
        val pi = PI.toFloat()
        return when {
            u < from -> 0f
            u < top -> peak * (1f - (1f - (u - from) / (top - from)).let { it * it })                                   // up, slowing
            u < hang -> peak + 1.5f * kotlin.math.sin(2f * pi * (u - top) / (hang - top) * 1.5f) * (peak / 43f)       // balancing
            u < down -> peak * (1f - ((u - hang) / (down - hang)).let { it * it })                                       // falls back
            u < down + 0.05f -> -3f * kotlin.math.sin(pi * (u - down) / 0.05f) * (peak / 43f)                            // bounce
            else -> 0f
        }
    }
    return if (u < 0.41f) lean(u, 0f, 0.18f, 0.26f, 0.36f, 30f) else lean(u, 0.41f, 0.6f, 0.78f, 0.9f, 43f)
}

/**
 * Where the cube sits on its way round the outline of an unseen 3 × 3 × 3 cube, seen corner-on: x, y, z of its
 * corner (in cubes) and the face it's on (0 = x, 1 = y (top), 2 = z, all facing outwards). Along the top's edge, over
 * onto the left face and down it, along the bottom, up the right face and back along the top: the whole outline.
 */
private val GBP_PATH = listOf(intArrayOf(0, 3, 0, 1), intArrayOf(0, 3, 1, 1), intArrayOf(0, 3, 2, 1),
    intArrayOf(0, 2, 3, 2), intArrayOf(0, 1, 3, 2), intArrayOf(0, 0, 3, 2), intArrayOf(1, 0, 3, 2), intArrayOf(2, 0, 3, 2),
    intArrayOf(3, 0, 2, 0), intArrayOf(3, 0, 1, 0), intArrayOf(3, 0, 0, 0),
    intArrayOf(3, 1, 0, 0), intArrayOf(3, 2, 0, 0), intArrayOf(2, 3, 0, 1), intArrayOf(1, 3, 0, 1))
/** Where it goes at the end: to our left, onto the middle of the top, then down into the middle (it leans that way twice first). */
private val GBP_LEFT = intArrayOf(1, 3, 1, 1)

/**
 * Player: on a TV, seen corner-on. A cube drops in as a glass cube flashes round it and fades, then tumbles over its
 * edges across the faces of that unseen cube, over its edges too, leaving a flat tile wherever it was: it draws the
 * cube's whole outline. Back where it began it hesitates, leaning left over the drop and back twice, then
 * tips left and drops into the middle, where it lands with a thud and it all goes white, like a flash going off, blowing
 * the tiles away from the middle, and they spring back; it settles as a small lens, and the name rises
 * underneath. A ring with a lens: our own picture, not anyone's logo.
 */
private fun Screen.gbp(name: Letters, sub: Letters, t: Long, c: Look) {
    val dark = 1f - ramp((t - 5950) / 400f)
    fun lit(col: Color) = lerp(c.lcd, col, dark)
    val q = 20f
    val shot = if (t < GBP_SNAP + 180) 0f else 1f - 0.5f * ramp((t - GBP_SNAP - 180) / 700f)
    val top = Color(0xFFC8B8FF); val face = Color(0xFF8068F0); val side = Color(0xFF4430A8); val lens = Color(0xFFF0ECFF)
    val tTop = Color(0xFF9C88F0); val tFace = Color(0xFF5C44C8); val tSide = Color(0xFF2E1E80)
    fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    fun norm(a: FloatArray): FloatArray { val l = kotlin.math.sqrt(dot(a, a)); return floatArrayOf(a[0] / l, a[1] / l, a[2] / l) }
    // Corner-on: x goes down to the right, z down to the left, y up (d = towards the camera).
    val d = norm(floatArrayOf(1f, 1f, 1f)); val r = norm(floatArrayOf(1f, 0f, -1f))
    val u = floatArrayOf(d[1] * r[2] - d[2] * r[1], d[2] * r[0] - d[0] * r[2], d[0] * r[1] - d[1] * r[0])
    val centre = floatArrayOf(1.5f * q, 1.5f * q, 1.5f * q)
    val ox = w / 2f - dot(centre, r); val oy = 34f + 2.45f * q + dot(centre, u)
    fun sx(v: FloatArray) = ox + dot(v, r)
    fun sy(v: FloatArray) = oy - dot(v, u)
    fun box(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float) =
        Array(8) { i -> floatArrayOf(if (i and 1 == 0) x0 else x1, if (i shr 1 and 1 == 0) y0 else y1, if (i shr 2 and 1 == 0) z0 else z1) }
    fun cellBox(a: IntArray) = box(a[0] * q, a[1] * q, a[2] * q, a[0] * q + q, a[1] * q + q, a[2] * q + q)
    val p = cellBox(GBP_PATH[0])
    /** Turns it [deg] (of its full turn) about the edge it tips over going from [a] to [b]: 90° on a face, 180° over an edge of the unseen cube. */
    fun roll(a: IntArray, b: IntArray, frac: Float) {
        val n = a[3]; val lo = FloatArray(3); val len = FloatArray(3)
        for (i in 0..2) { val l = maxOf(a[i], b[i]) * q; val h = minOf(a[i], b[i]) * q + q; lo[i] = l; len[i] = h - l }
        lo[n] = a[n] * q; len[n] = 0f
        val ax = (0..2).first { len[it] > q / 2f }; val j = (ax + 1) % 3; val k = (ax + 2) % 3
        val full = if (b[3] != n) 180f else 90f
        fun turned(v: FloatArray, deg: Float): FloatArray { val an = deg * PI.toFloat() / 180f; val cs = kotlin.math.cos(an); val sn = kotlin.math.sin(an)
            val o = v.copyOf(); val vj = v[j] - lo[j]; val vk = v[k] - lo[k]; o[j] = lo[j] + vj * cs - vk * sn; o[k] = lo[k] + vj * sn + vk * cs; return o }
        // Which way round: the one that ends on [b].
        val ca = FloatArray(3) { a[it] * q + q / 2f }; val cb = FloatArray(3) { b[it] * q + q / 2f }
        val e = turned(ca, full); val sign = if ((0..2).sumOf { ((e[it] - cb[it]) * (e[it] - cb[it])).toDouble() } < 1.0) 1f else -1f
        for (i in p.indices) p[i] = turned(p[i], sign * full * frac)
    }

    val rolled = ((t - GBP_LAND) / GBP_ROLL).toInt().coerceIn(0, GBP_ROLLS)
    var squash = 0f; var bright = 0f
    val last = GBP_PATH.last()
    when {
        t < GBP_LAND -> {
            // Falling in from above, then a squash as it lands.
            val f = ramp(t / (GBP_LAND - 140f)); val drop = 7f * q * (1f - f * f); for (v in p) v[1] += drop
            if (t > GBP_LAND - 140) squash = 0.3f * kotlin.math.sin(PI.toFloat() * ramp((t - GBP_LAND + 140) / 140f))
        }
        t < GBP_HOP -> {
            // Each tumble: slow off the edge, faster as it goes over, flat at the end.
            for (k in 0 until rolled) roll(GBP_PATH[k], GBP_PATH[k + 1], 1f)
            val f = ((t - GBP_LAND) % GBP_ROLL) / GBP_ROLL.toFloat()
            roll(GBP_PATH[rolled], GBP_PATH[rolled + 1], ramp(f / 0.85f).let { it * it })
        }
        else -> {
            for (k in 0 until GBP_ROLLS) roll(GBP_PATH[k], GBP_PATH[k + 1], 1f)
            if (t < GBP_HOP + GBP_WIG) roll(last, GBP_LEFT, gbpRock((t - GBP_HOP) / GBP_WIG.toFloat()) / 90f)
            else {
                // It turns left instead, onto the middle of the top, and drops into the middle, faster and faster.
                val lt = t - GBP_HOP - GBP_WIG
                if (lt < GBP_TIP) roll(last, GBP_LEFT, ramp(lt / GBP_TIP.toFloat()).let { 0.6f * it + 0.4f * it * it })
                else { roll(last, GBP_LEFT, 1f)
                    val v = ramp((lt - GBP_TIP) / (GBP_SNAP - GBP_HOP - GBP_WIG - GBP_TIP - 20f)); val ev = v * v
                    for (o in p) { o[0] += 2f * q * ev; o[2] += 2f * q * ev } }
                if (t in GBP_SNAP - 40 until GBP_SNAP + 60) squash = 0.25f * kotlin.math.sin(PI.toFloat() * ramp((t - GBP_SNAP + 40) / 100f))
                bright = if (t < GBP_SNAP) 0f else 1f - 0.6f * ramp((t - GBP_SNAP - 180) / 700f)
            }
        }
    }
    // Squashed down onto where it landed; after the flash it shrinks into a lens.
    val lensIn = if (t < GBP_SNAP + 200) 1f else 1f - 0.55f * easeInOut((t - GBP_SNAP - 200) / 420f)
    val cx = (p.minOf { it[0] } + p.maxOf { it[0] }) / 2f; val cz = (p.minOf { it[2] } + p.maxOf { it[2] }) / 2f
    val cy = (p.minOf { it[1] } + p.maxOf { it[1] }) / 2f; val by = p.minOf { it[1] }
    for (v in p) { v[0] = cx + (v[0] - cx) * (1f + squash * 0.5f) * lensIn; v[2] = cz + (v[2] - cz) * (1f + squash * 0.5f) * lensIn
        v[1] = if (lensIn < 1f) cy + (v[1] - cy) * lensIn else by + (v[1] - by) * (1f - squash) }

    // The glass cube: flashes round it as it lands, then fades.
    if (t in 120L..700L) { val a = 0.4f * (1f - ramp((t - 120) / 580f)) * ramp((t - 120) / 80f)
        val g = box(0f, 0f, 0f, 3 * q, 3 * q, 3 * q)
        listOf(intArrayOf(2, 6, 7, 3), intArrayOf(1, 3, 7, 5), intArrayOf(4, 5, 7, 6)).forEachIndexed { i, f ->
            poly(FloatArray(4) { sx(g[f[it]]) }, FloatArray(4) { sy(g[f[it]]) }, lit(listOf(top, side, face)[i]).copy(alpha = a)) } }

    // Tiles left behind, flat on the unseen cube's faces.
    // A tile is there the moment the cube lifts off it (and under it while it sits).
    val left = if (t < GBP_LAND) 0 else minOf(rolled + 1, GBP_PATH.size)
    val th = 1.5f
    // The blast: out fast, back with a wobble.
    val bu = (t - GBP_SNAP) / 900f
    val blast = if (bu <= 0f || bu >= 1f) 0f else kotlin.math.exp(-4.5f * bu) * kotlin.math.sin(PI.toFloat() * 2.6f * bu) / 0.62f
    val tiles = (0 until left).map { k -> val a = GBP_PATH[k]; val n = a[3]
        // Each tile melts into the band once the cube has rolled on from it; the last one as the loop closes.
        val seam = 1.5f * (1f - easeOut((t - minOf(GBP_LAND + (k + 2) * GBP_ROLL, GBP_HOP)) / 240f))
        val lo = FloatArray(3) { a[it] * q + seam }; val hi = FloatArray(3) { a[it] * q + q - seam }
        lo[n] = a[n] * q - th; hi[n] = a[n] * q
        // The flash blows them away from the middle and they spring back.
        val ce = FloatArray(3) { (lo[it] + hi[it]) / 2f - 1.5f * q }; val cl = kotlin.math.sqrt(dot(ce, ce))
        val pu = blast * q * 1.1f / cl
        box(lo[0] + ce[0] * pu, lo[1] + ce[1] * pu, lo[2] + ce[2] * pu, hi[0] + ce[0] * pu, hi[1] + ce[1] * pu, hi[2] + ce[2] * pu) }
    val faces = listOf(intArrayOf(0, 4, 6, 2), intArrayOf(1, 3, 7, 5), intArrayOf(0, 1, 5, 4), intArrayOf(2, 6, 7, 3), intArrayOf(0, 2, 3, 1), intArrayOf(4, 5, 7, 6))
    /** One cube: the faces turned towards you; up = light, right = dark, left = in between. */
    fun draw(v: Array<FloatArray>, hi: Color, mid: Color, lo: Color, whiten: Float) {
        val m = FloatArray(3) { i -> v.sumOf { it[i].toDouble() }.toFloat() / 8f }
        faces.forEach { f ->
            val n = FloatArray(3) { i -> f.sumOf { v[it][i].toDouble() }.toFloat() / 4f - m[i] }
            if (dot(n, d) <= 0.01f) return@forEach
            val nn = norm(n)
            val fx = FloatArray(4) { sx(v[f[it]]) }; val fy = FloatArray(4) { sy(v[f[it]]) }
            poly(fx, fy, lit(lerp(if (dot(nn, u) > 0.55f) hi else if (dot(nn, r) > 0.45f) lo else mid, Color.White, whiten)))
        }
    }
    // Back to front, as the eye sees them.
    fun depth(v: Array<FloatArray>) = v.sumOf { dot(it, d).toDouble() }
    (tiles.map { it to false } + (p to true)).sortedBy { depth(it.first) }.forEach { (v, rolling) ->
        if (rolling) draw(v, top, face, side, bright)
        else draw(v, lerp(tTop, Color.White, shot * 0.6f), lerp(tFace, face, shot), lerp(tSide, side, shot), 0f)
    }
    // The flash: out of the lens a white disc fills the screen in a blink, then fades, and a ring of light runs out after it.
    if (t >= GBP_SNAP) {
        val lx = sx(floatArrayOf(cx, cy, cz)); val ly = sy(floatArrayOf(cx, cy, cz)); val far = maxOf(w, h).toFloat()
        fun ring(r0: Float, r1: Float, col: Color) { val n = 40
            for (i in 0 until n) { val a0 = 2 * PI.toFloat() * i / n; val a1 = 2 * PI.toFloat() * (i + 1) / n
                val c0 = kotlin.math.cos(a0); val s0 = kotlin.math.sin(a0); val c1 = kotlin.math.cos(a1); val s1 = kotlin.math.sin(a1)
                poly(floatArrayOf(lx + c0 * r0, lx + c1 * r0, lx + c1 * r1, lx + c0 * r1), floatArrayOf(ly + s0 * r0, ly + s1 * r0, ly + s1 * r1, ly + s0 * r1), col) } }
        val grow = easeOut((t - GBP_SNAP) / 110f)
        val a = 1f - ramp((t - GBP_SNAP - 110) / 260f)
        if (grow < 1f) ring(0f, far * grow, Color.White) else fill(Color.White.copy(alpha = a * a))
        val ru = (t - GBP_SNAP - 60) / 520f
        if (ru in 0f..1f) { val rr = 6f + far * 0.8f * easeOut(ru); ring(rr, rr + 6f + 6f * (1f - ru), lit(lerp(lens, Color.White, 0.5f)).copy(alpha = 1f - ru)) }
    }
    // Where the cube's outline is on screen.
    val g = box(0f, 0f, 0f, 3 * q, 3 * q, 3 * q).toList()
    val wallB = g.maxOf { sy(it) }; val wallT = g.minOf { sy(it) }; val wallL = g.minOf { sx(it) }; val wallR = g.maxOf { sx(it) }
    // The name rises into place under it, then the small line.
    if (t > GBP_GLOW) {
        val k = scaleFor(name, 224, 2); val f = easeOut((t - GBP_GLOW) / 420f)
        text(name, floor((w - name.width * k) / 2f), wallB + 16f + round((1f - f) * 8f), k) { _, _, _ -> lit(lerp(c.lcd, c.ink, f)) }
        if (!sub.isEmpty) { val gg = ramp((t - GBP_GLOW - 450) / 400f)
            text(sub, floor((w - sub.width) / 2f), wallB + 16f + 7 * k + 8f, 1) { _, _, _ -> lit(lerp(c.lcd, c.dim, gg)) } }
    }
}

/** How a letter is written: its strokes in order, each through points on a 5 × 7 grid (x then y). A point given twice is a corner. */
private val STROKES = mapOf('A' to "06 06 20 20 46 46/14 34", 'B' to "00 00 06 06/00 00 20 30 41 32 23 03 03 23 33 44 45 36 26 06", 'C' to "41 30 10 01 05 16 36 45",
    'D' to "00 00 06 06/00 00 20 31 42 44 35 26 06", 'E' to "40 40 00 00 06 06 46/03 33", 'F' to "40 40 00 00 06/03 33", 'G' to "41 30 10 01 05 16 36 45 43 43 23",
    'H' to "00 06/40 46/03 43", 'I' to "00 06", 'J' to "40 40 44 36 16 05", 'K' to "00 06/40 03 03 46", 'L' to "00 00 06 06 46", 'M' to "06 06 00 00 24 24 40 40 46",
    'N' to "06 06 00 00 46 46 40", 'O' to "20 10 01 05 16 36 45 41 30 20", 'P' to "06 06 00 00 30 41 42 33 03", 'Q' to "20 10 01 05 16 36 45 41 30 20/34 46",
    'R' to "06 06 00 00 30 41 42 33 03/23 46", 'S' to "41 30 10 01 02 13 33 44 45 36 16 05", 'T' to "00 40/20 26", 'U' to "00 00 04 16 36 44 40", 'V' to "00 00 26 26 40",
    'W' to "00 00 16 16 22 22 36 36 40", 'X' to "00 46/40 06", 'Y' to "00 23 23 40/23 26", 'Z' to "00 00 40 40 06 06 46",
    '0' to "20 10 01 05 16 36 45 41 30 20", '1' to "01 20 20 26", '2' to "01 10 30 41 42 06 06 46", '3' to "01 10 30 41 42 33 23 23 33 44 45 36 16 05", '4' to "36 36 30 30 04 04 44",
    '5' to "40 40 00 00 03 13 33 44 45 36 16 05", '6' to "30 10 02 05 16 36 45 44 33 13 04", '7' to "00 00 40 40 16", '8' to "23 12 11 20 30 41 32 13 04 05 16 36 45 44 33 23",
    '9' to "43 33 13 02 01 10 30 41 44 36 16", '-' to "13 33", '.' to "05 06", '!' to "00 04/06 06", '\'' to "00 01")

/** A name as the pen writes it: [runs] of pixels, each with how far along ([long] in all, in pixels) it's written. */
private class Penned(val runs: List<Run>, private val path: List<Pair<Float, Offset>>, val long: Float) {
    class Run(val x: Int, val y: Int, val n: Int, val s: Float)
    /** Where the pen is at [s]; null before it starts and once it's off the screen. */
    fun at(s: Float): Offset? { if (s < 0f || s > path.last().first) return null
        val i = path.binarySearchBy(s) { it.first }; return path[if (i >= 0) i else (-i - 1).coerceAtMost(path.size - 1)].second }
}
private var lastPenned: Pair<String, Penned>? = null
private fun penned(text: String, w: Int): Penned {
    lastPenned?.let { if (it.first == text) return it.second }
    // Every letter's strokes, as wide as the letter is; one there's no strokes for goes dot by dot, nearest first.
    var pen = 0f; val strokes = ArrayList<List<Offset>>()
    for (cp in text.uppercase().codePoints().toArray()) {
        if (Character.isWhitespace(cp)) { pen += 3f; continue }
        val l: List<List<Offset>> = STROKES[cp.toChar().takeIf { cp < 0x10000 }]?.split('/')?.map { st -> st.split(' ').map { Offset((it[0] - '0').toFloat(), (it[1] - '0').toFloat()) } } ?: run {
            val left = ArrayList<Offset>(); PixelFont.draw(String(Character.toChars(cp)), 0, 0, 1) { x, y -> left += Offset(x.toFloat(), y.toFloat()) }
            val out = ArrayList<List<Offset>>(); var tip = Offset.Zero
            while (left.isNotEmpty()) { val next = left.minBy { (it - tip).getDistanceSquared() }; left -= next; out += listOf(if ((next - tip).getDistanceSquared() < 2.5f) tip else next, next); tip = next }
            out
        }
        if (l.isEmpty()) continue
        val x0 = l.minOf { s -> s.minOf { it.x } }; val x1 = l.maxOf { s -> s.maxOf { it.x } }
        l.forEach { s -> strokes += s.map { it + Offset(pen - x0, 0f) } }; pen += x1 - x0 + 1.6f
    }
    val wide = (pen - 1.6f).coerceAtLeast(1f); val k = minOf(180f / wide, 6f); val base = 90f
    val left = (w - wide * k - 6 * k * 0.3f) / 2f
    fun on(u: Offset) = Offset(left + u.x * k + (6 - u.y) * k * 0.3f, base + (u.y - 6) * k)
    val path = ArrayList<Pair<Float, Offset>>(); var s = 0f; val born = HashMap<Int, Float>()
    fun dab(o: Offset, ink: Boolean) { path += s to o
        if (ink) for (dy in -1..1) for (dx in -1..1) { val x = round(o.x).toInt() + dx; val y = round(o.y).toInt() + dy; if (x in 0 until w && y >= 0) born.putIfAbsent(y * 1024 + x, s) } }
    fun line(a: Offset, b: Offset, ink: Boolean = true) { val n = ((b - a).getDistance() / 0.8f).toInt().coerceAtLeast(1); for (q in 0..n) { dab(a + (b - a) * (q / n.toFloat()), ink); s += if (q == n) 0f else (b - a).getDistance() / n } }
    fun stroke(p: List<Offset>) { for (j in 0 until p.size - 1) {
        val b = p[j]; val c = p[j + 1]; if (b == c) continue
        val a = p.getOrElse(j - 1) { b }; val d = p.getOrElse(j + 2) { c }; var was = b
        // Curved through its points.
        for (q in 1..8) { val u = q / 8f; val u2 = u * u; val u3 = u2 * u
            val now = (b * 2f + (c - a) * u + (a * 2f - b * 5f + c * 4f - d) * u2 + (b * 3f - a - c * 3f + d) * u3) * 0.5f
            line(on(was), on(now)); was = now }
    }; if (p.size == 1 || p.distinct().size == 1) dab(on(p[0]), true) }
    // The line at its feet sticks out as far on both sides, so it all sits in the middle.
    val from = (left - 16f).coerceAtLeast(6f); val feet = strokes.flatten().filter { it.y >= 5.9f }.map { on(it).x }
    line(Offset(from, base), Offset(feet.minOrNull() ?: left, base))
    strokes.forEach(::stroke)
    line(Offset(feet.maxOrNull() ?: (w - left), base), Offset(w - from, base))
    val long = s
    line(Offset(w - from, base), Offset(w + 4f, base), ink = false)
    // Neighbours written at about the same moment are drawn as one.
    val runs = ArrayList<Penned.Run>(); val step = long / 60f
    for ((y, row) in born.entries.groupBy { it.key / 1024 }) { val r = row.sortedBy { it.key }; var i = 0
        while (i < r.size) { var j = i + 1; while (j < r.size && r[j].key == r[j - 1].key + 1 && (r[j].value / step).toInt() == (r[i].value / step).toInt()) j++
            runs += Penned.Run(r[i].key % 1024, y, j - i, r[i].value); i = j } }
    return Penned(runs, path, long).also { lastPenned = text to it }
}
