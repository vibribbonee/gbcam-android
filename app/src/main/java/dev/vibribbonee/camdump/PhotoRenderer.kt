package dev.vibribbonee.camdump

import android.graphics.Bitmap
import kotlin.math.roundToInt
import android.graphics.Canvas

/** Four colors, lightest first, as 0xRRGGBB. */
/**
 * A photo blown up [k] times with hard edges. Drawn at its on-screen size with smoothing (FilterQuality.Low), every
 * photo pixel then comes out the same width: plain nearest-neighbour at an uneven scale makes some pixels a screen
 * pixel wider than others. Only the outermost screen pixel of each photo pixel is blended.
 */
fun evenPixels(b: android.graphics.Bitmap, k: Int = 3): android.graphics.Bitmap =
    android.graphics.Bitmap.createScaledBitmap(b, b.width * k, b.height * k, false)

data class Palette(val name: String, val colors: List<Int>, val short: String = name) {
    init { require(colors.size == 4) }
    fun argb(i: Int): Int = 0xFF000000.toInt() or colors[i]
}

object Palettes {
    // Same values as FlashGBX's PocketCamera.PALETTES.
    val builtIn = listOf(
        Palette("Grayscale", listOf(0xFFFFFF, 0xB0B0B0, 0x686868, 0x000000), "Gray"),
        Palette("Original Game Boy", listOf(0xD0D93C, 0x78A46A, 0x545854, 0x244624), "DMG"),
        Palette("Super Game Boy", listOf(0xFFFFFF, 0xB5B3BD, 0x545367, 0x090713), "SGB"),
        Palette("Game Boy Color (JPN)", listOf(0xF0F0F0, 0xDAC46A, 0x705834, 0x1E1E1E), "GBC JP"),
        Palette("Game Boy Color (USA Gold)", listOf(0xF0F0F0, 0xDCA0A0, 0x884E4E, 0x1E1E1E), "GBC Gold"),
        Palette("Game Boy Color (USA/EUR)", listOf(0xF0F0F0, 0x86C864, 0x3A6084, 0x1E1E1E), "GBC US"),
        // Other Game Boy screens.
        Palette("Game Boy Pocket", listOf(0xC4CFA1, 0x8B956D, 0x4D533C, 0x1F1F1F), "Pocket"),
        Palette("Game Boy Light (backlight)", listOf(0x00B581, 0x009A71, 0x00694A, 0x004F3B), "Light"),
        // More of the palettes a Game Boy Color picks for original games (button combo at start-up).
        Palette("Game Boy Color: blue", listOf(0xFFFFFF, 0x63A5FF, 0x0000FF, 0x000000), "GBC Blue"),
        Palette("Game Boy Color: dark blue", listOf(0xFFFFFF, 0x8C8CDE, 0x52528C, 0x000000), "GBC Navy"),
        Palette("Game Boy Color: sepia", listOf(0xFFE6C5, 0xCE9C84, 0x846B29, 0x5A3108), "Sepia"),
        Palette("Game Boy Color: yellow", listOf(0xFFFFFF, 0xFFFF00, 0x7B4A00, 0x000000), "GBC Yellow"),
        Palette("Game Boy Color: inverted", listOf(0x000000, 0x008484, 0xFFDE00, 0xFFFFFF), "Inverted"),
        // Palettes by pixel artists, as published on Lospec.
        Palette("Kirokaze Gameboy (Kirokaze)", listOf(0xE2F3E4, 0x94E344, 0x46878F, 0x332C50), "Kirokaze"),
        Palette("Ice Cream GB (Kerrie Lake)", listOf(0xFFF6D3, 0xF9A875, 0xEB6B6F, 0x7C3F58), "Ice Cream"),
        Palette("Mist GB (Kerrie Lake)", listOf(0xC4F0C2, 0x5AB9A8, 0x1E606E, 0x2D1B00), "Mist"),
        Palette("Rustic GB (Kerrie Lake)", listOf(0xEDB4A1, 0xA96868, 0x764462, 0x2C2137), "Rustic"),
        Palette("2-bit Demichrome (Space Sandwich)", listOf(0xE9EFEC, 0xA0A08B, 0x555568, 0x211E20), "Demichrome"),
        Palette("AYY4 (Polyducks)", listOf(0xF1F2DA, 0xFFCE96, 0xFF7777, 0x00303B), "AYY4"),
        Palette("Nostalgia (WildLeoKnight)", listOf(0xD0D058, 0xA0A840, 0x708028, 0x405010), "Nostalgia"),
    )
    val defaultCustom = Palette("Custom", listOf(0xF0F0F0, 0x85B2F5, 0x514AB3, 0x1E1E1E))
    const val DEFAULT_INDEX = 3
}

enum class FrameMode(val label: String) { NONE("No frame"), FLASHGBX("FlashGBX"), MADE("My border"), CUSTOM("My frame image") }

enum class FramePattern(val label: String) { NONE("Solid"), DOTS("Dots"), STRIPES("Stripes"), CHECKER("Checker"), GRID("Grid") }

/** A border made in the app. Colors are palette slots (0 = lightest … 3 = darkest), so it follows the palette. */
data class FrameSpec(
    val border: Int = 0,
    val pattern: FramePattern = FramePattern.NONE,
    val patternColor: Int = 1,
    val outline: Boolean = true,
    val outlineColor: Int = 3,
    val top: String = "",
    val bottom: String = "",
    val textColor: Int = 3,
    val bigText: Boolean = false,
    /** A font by name from [LetterFonts] (the camera's, Photo!'s); empty = GBCam's 5×7. */
    val font: String = "",
) {
    fun encode(): String = listOf(border, pattern.name, patternColor, outline, outlineColor, textColor, bigText, font.replace(",", "")).joinToString(",") +
        "\n" + top + "\n" + bottom

    companion object {
        /** Characters per line at each text size. */
        fun maxChars(big: Boolean) = if (big) 13 else 26

        fun decode(s: String?): FrameSpec {
            if (s == null) return FrameSpec()
            return runCatching {
                val (head, top, bottom) = s.split("\n", limit = 3).let { Triple(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "" }) }
                val f = head.split(",")
                FrameSpec(f[0].toInt(), FramePattern.valueOf(f[1]), f[2].toInt(), f[3].toBoolean(), f[4].toInt(), top, bottom, f[5].toInt(), f[6].toBoolean(), f.getOrElse(7) { "" })
            }.getOrDefault(FrameSpec())
        }
    }
}

object PhotoRenderer {

    /** Photo at 1×, in the palette's colors. */
    fun render(photo: CameraSave.Photo, palette: Palette): Bitmap {
        // A colour picture keeps its own colours; the palette still colours its frame.
        val px = photo.color?.takeIf { it.complete }?.argb() ?: IntArray(photo.width * photo.height) { palette.argb(photo.pixels[it].toInt()) }
        return Bitmap.createBitmap(px, photo.width, photo.height, Bitmap.Config.ARGB_8888)
    }

    /** 160×144 border from a [FrameSpec], with the photo window (16,16)–(144,128) left for the picture. */
    fun madeFrame(spec: FrameSpec, palette: Palette): Bitmap {
        val w = 160; val h = 144
        val px = IntArray(w * h)
        val bg = palette.argb(spec.border)
        // A pattern in the border's own color would be invisible; use the next shade instead.
        val fg = palette.argb(if (spec.patternColor != spec.border) spec.patternColor else if (spec.border < 3) spec.border + 1 else 2)
        for (y in 0 until h) for (x in 0 until w) {
            val on = when (spec.pattern) {
                FramePattern.NONE -> false
                FramePattern.DOTS -> x % 4 == 1 && y % 4 == 1
                FramePattern.STRIPES -> (x + y) % 6 == 0
                FramePattern.CHECKER -> ((x / 4) + (y / 4)) % 2 == 0
                FramePattern.GRID -> x % 8 == 0 || y % 8 == 0
            }
            px[y * w + x] = if (on) fg else bg
        }
        fun set(x: Int, y: Int, c: Int) { if (x in 0 until w && y in 0 until h) px[y * w + x] = c }
        if (spec.outline) {
            val c = palette.argb(spec.outlineColor)
            for (x in 15..144) { set(x, 15, c); set(x, 128, c) }
            for (y in 15..128) { set(15, y, c); set(144, y, c) }
        }
        val size = if (spec.bigText) 2 else 1
        val textH = PixelFont.H * size
        val tc = palette.argb(spec.textColor)
        val letters = spec.font.takeIf { it.isNotEmpty() }?.let { LetterFonts.byName[it] }
        fun line(text: String, bandTop: Int) {
            val t = text.take(FrameSpec.maxChars(spec.bigText))
            // Another font: Draw's text stamp, in the middle of the 15-row band (what's past it is cut).
            if (letters != null) {
                val st = Draw.textStamp(t, spec.textColor, false, letters, emojiMax = 13) ?: return
                val x0 = (w - st.w) / 2; val y0 = bandTop + (15 - st.h) / 2
                for (i in st.px.indices) { val y = y0 + i / st.w
                    if (st.px[i] >= 0 && y in bandTop until bandTop + 15) set(x0 + i % st.w, y, palette.argb(st.px[i])) }
                return
            }
            // Emoji with no drawing of ours come from the phone's emoji font as four-shade pixel art, as tall as the band allows.
            val parts = EmojiPixels.graphemes(t)
            val eh = 13
            fun ours(g: String) = g.codePointCount(0, g.length) == 1 && PixelFont.glyphs.containsKey(Character.toUpperCase(g.codePointAt(0)))
            fun wide(g: String) = if (!ours(g) && EmojiPixels.isEmoji(g)) eh + size else PixelFont.ADVANCE * size
            var x = (w - (parts.sumOf { wide(it) } - size)) / 2
            parts.forEach { g ->
                val e = if (ours(g) || !EmojiPixels.isEmoji(g)) null else EmojiPixels.render(g, eh)
                if (e != null) { val top = bandTop + 1; for (i in e.indices) if (e[i] >= 0) set(x + i % eh, top + i / eh, palette.argb(e[i])) }
                else PixelFont.draw(g, x, bandTop + (15 - textH + 1) / 2, size) { a, b -> set(a, b, tc) }
                x += wide(g)
            }
        }
        line(spec.top, 0)
        line(spec.bottom, 129)
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true)
    }

    /**
     * What gets saved: optional frame, then nearest-neighbour scaling by [scale] (1..10), like FlashGBX's export.
     */
    fun export(
        photo: CameraSave.Photo,
        palette: Palette,
        scale: Int,
        frame: FrameMode,
        customFrame: Bitmap?,
        flashgbxFrame: Bitmap? = null,
        spec: FrameSpec = FrameSpec(),
        lcd: LcdSpec = LcdSpec(),
        /** The frame's own palette; null: a made one follows [palette], a picture keeps its colours. */
        frameInk: Palette? = null,
        /** A Super Game Boy border ([SgbBorder]) that goes around the framed picture. */
        around: Bitmap? = null,
        /** The border redrawn in this palette; null keeps its own colours. */
        aroundInk: Palette? = null,
        /** The row the photo starts at in your own frame picture (null = in the middle). */
        frameTop: Int? = null,
        /** A Game Boy Player border: the picture stretched over its whole screen, like L or R on the real one. */
        stretch: Boolean = false,
    ): Bitmap {
        // Around a photo that doesn't fill the screen: the palette's lightest, or plain white for a colour picture.
        val paper = if (photo.color != null) 0xFFFFFFFF.toInt() else palette.argb(0)
        var pic = render(photo, palette)
        if (photo.index != CameraSave.LAST_SEEN) {
            val base: Bitmap? = when (frame) {
                FrameMode.NONE -> null
                FrameMode.FLASHGBX -> flashgbxFrame?.let { f -> frameInk?.let { toPalette(f, it) } ?: f.copy(Bitmap.Config.ARGB_8888, true) }
                FrameMode.MADE -> madeFrame(spec, frameInk ?: palette)
                FrameMode.CUSTOM -> customFrame?.takeIf { it.width >= 160 && it.height >= 144 }
                    ?.let { f -> frameInk?.let { toPalette(f, it) } ?: f.copy(Bitmap.Config.ARGB_8888, true) }
            }
            if (base != null) {
                val left = base.width / 2 - 64
                val top = frameTop?.takeIf { frame == FrameMode.CUSTOM } ?: (base.height / 2 - 56)
                pic = if (frame == FrameMode.CUSTOM && hasWindow(base, left, top)) {
                    // A see-through window: the photo goes underneath, so the frame's own art can overlap its edges.
                    Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888).also { out ->
                        Canvas(out).apply { drawColor(paper); drawBitmap(pic, left.toFloat(), top.toFloat(), null); drawBitmap(base, 0f, 0f, null) }
                    }
                } else {
                    // Opaque where the photo goes (or a built-in frame): the photo sits on top, as if a hole was cut.
                    Canvas(base).drawBitmap(pic, left.toFloat(), top.toFloat(), null); base
                }
            }
        }
        if (around != null && pic.width <= 160 && pic.height <= 144) pic = wrap(pic, aroundInk?.let { toPalette(around, it) } ?: around, paper, stretch)
        if (lcd.enabled && lcd.crt) return CrtRenderer.render(pic, maxOf(scale, LcdSpec.MIN_SCALE), lcd)
        if (lcd.enabled) return ConsoleScreens.render(pic, palette.colors[0], lcd, maxOf(scale, LcdSpec.MIN_SCALE))
        val s = scale.coerceIn(1, 10)
        return if (s == 1) pic else Bitmap.createScaledBitmap(pic, pic.width * s, pic.height * s, false)
    }

    /** A frame kept in four greys (lightest first: 255, 170, 85, 0), in [palette]; see-through stays see-through. */
    fun recolor(greys: Bitmap, palette: Palette): Bitmap {
        val px = IntArray(greys.width * greys.height).also { greys.getPixels(it, 0, greys.width, 0, 0, greys.width, greys.height) }
        for (i in px.indices) px[i] = if (px[i] ushr 24 < 128) 0 else palette.argb(3 - ((px[i] and 0xFF) + 42) / 85)
        return Bitmap.createBitmap(px, greys.width, greys.height, Bitmap.Config.ARGB_8888)
    }

    /**
     * [pic] in the middle of the Game Boy's screen ([paper] around it), inside [border]. A Game Boy
     * Player border has the Advance's screen in black in its middle: the Game Boy's sits in it, or is stretched over it.
     */
    internal fun wrap(pic: Bitmap, border: Bitmap, paper: Int, stretch: Boolean = false): Bitmap = Bitmap.createBitmap(border.width, border.height, Bitmap.Config.ARGB_8888).also { out ->
        val screen = Bitmap.createBitmap(160, 144, Bitmap.Config.ARGB_8888).also { s -> Canvas(s).apply { drawColor(paper); drawBitmap(pic, (160 - pic.width) / 2f, (144 - pic.height) / 2f, null) } }
        Canvas(out).apply {
            if (border.width == PlayerBorders.W) {
                drawBitmap(border, 0f, 0f, null)
                val shown = if (stretch) Bitmap.createScaledBitmap(screen, PlayerBorders.SCREEN_W, PlayerBorders.SCREEN_H, false) else screen
                drawBitmap(shown, (border.width - shown.width) / 2f, (border.height - shown.height) / 2f, null)
            } else {
                drawBitmap(screen, (border.width - 160) / 2f, (border.height - 144) / 2f, null)
                drawBitmap(border, 0f, 0f, null)
            }
        }
    }

    /**
     * A picture in the palette's four shades by brightness (lightest to the palette's first colour), with a fine 4×4
     * ordered dither so gradients keep their shape. See-through pixels stay see-through.
     */
    fun toPalette(src: Bitmap, palette: Palette): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        val bayer = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
        for (i in px.indices) {
            val c = px[i]; val a = c ushr 24
            if (a < 128) { px[i] = 0; continue }
            val lum = (0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)) / 255.0
            val t = (bayer[(i / w % 4) * 4 + i % w % 4] + 0.5) / 16.0 - 0.5
            val shade = ((1.0 - lum) * 3.0 + t).roundToInt().coerceIn(0, 3)
            px[i] = (0xFF shl 24) or palette.colors[shade]
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true)
    }

    /** Whether a frame image is mostly see-through where the photo goes (at least a quarter of that area). */
    private fun hasWindow(frame: Bitmap, left: Int, top: Int): Boolean {
        val px = IntArray(128 * 112)
        frame.getPixels(px, 0, 128, left, top, 128, 112)
        return windowShare(px) >= 0.25
    }

    /** Share of pixels that are mostly transparent. Visible for tests. */
    internal fun windowShare(argb: IntArray): Double = argb.count { (it ushr 24) < 128 }.toDouble() / argb.size.coerceAtLeast(1)

    /**
     * Any picture as a Game Boy frame: scaled to cover 160×144 (the size of a framed Game Boy Camera picture) and
     * centred, cropping what sticks out. Big pictures are smoothed down; small ones are blown up in whole pixels.
     * [zoom] above 1 blows it up further; [x] and [y] move it (frame pixels), its edge carrying on where it runs out.
     */
    fun fitFrame(src: Bitmap, zoom: Float = 1f, x: Int = 0, y: Int = 0): Bitmap {
        if (src.width == 160 && src.height == 144 && zoom <= 1f && x == 0 && y == 0) return src
        return Bitmap.createBitmap(fit(src, zoom, x, y, 160, 144), 160, 144, Bitmap.Config.ARGB_8888)
    }

    /** [src] covering [tw] × [th], [zoom] on top of that, moved by [x], [y]. */
    private fun fit(src: Bitmap, zoom: Float, x: Int, y: Int, tw: Int, th: Int): IntArray {
        val k = maxOf(tw.toDouble() / src.width, th.toDouble() / src.height) * zoom.coerceIn(1f, 4f)
        val w = kotlin.math.ceil(src.width * k).toInt().coerceAtLeast(tw)
        val h = kotlin.math.ceil(src.height * k).toInt().coerceAtLeast(th)
        val scaled = Bitmap.createScaledBitmap(src, w, h, k < 1.0)
        val px = IntArray(w * h).also { scaled.getPixels(it, 0, w, 0, 0, w, h) }
        val left = (w - tw) / 2 - x; val top = (h - th) / 2 - y
        return IntArray(tw * th) { i -> px[(top + i / tw).coerceIn(0, h - 1) * w + (left + i % tw).coerceIn(0, w - 1)] }
    }

    /**
     * Your own picture as a border, Super Game Boy size or [player] size: covering it like a frame, or [tiled]
     * (repeated at its own size × [zoom], so a small pattern goes all the way round). Where the screen goes it's
     * see-through (the screen is drawn under a Super Game Boy border) or black (a Player shows it on black).
     */
    fun fitBorder(src: Bitmap, zoom: Float, x: Int, y: Int, player: Boolean, tiled: Boolean): Bitmap {
        val tw = if (player) PlayerBorders.W else SgbBorder.W; val th = if (player) PlayerBorders.H else SgbBorder.H
        val out = if (!tiled) fit(src, zoom, x, y, tw, th) else {
            val k = zoom.coerceIn(1f, 4f)
            val sw = (src.width * k).toInt().coerceAtLeast(1); val sh = (src.height * k).toInt().coerceAtLeast(1)
            val px = IntArray(sw * sh).also { Bitmap.createScaledBitmap(src, sw, sh, false).getPixels(it, 0, sw, 0, 0, sw, sh) }
            IntArray(tw * th) { i -> px[(i / tw - y).mod(sh) * sw + (i % tw - x).mod(sw)] }
        }
        val ww = if (player) PlayerBorders.SCREEN_W else 160; val wh = if (player) PlayerBorders.SCREEN_H else 144
        for (j in 0 until wh) for (i in 0 until ww) out[((th - wh) / 2 + j) * tw + (tw - ww) / 2 + i] = if (player) 0xFF000000.toInt() else 0
        return Bitmap.createBitmap(out, tw, th, Bitmap.Config.ARGB_8888)
    }
}
