package dev.vibribbonee.camdump

import android.graphics.Bitmap
import android.graphics.Canvas

/** Four colors, lightest first, as 0xRRGGBB. */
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
    )
    val defaultCustom = Palette("Custom", listOf(0xF0F0F0, 0x85B2F5, 0x514AB3, 0x1E1E1E))
    const val DEFAULT_INDEX = 3
}

enum class FrameMode(val label: String) { NONE("No frame"), FLASHGBX("FlashGBX frame"), MADE("My border"), CUSTOM("My frame image") }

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
) {
    fun encode(): String = listOf(border, pattern.name, patternColor, outline, outlineColor, textColor, bigText).joinToString(",") +
        "\n" + top + "\n" + bottom

    companion object {
        /** Characters per line at each text size. */
        fun maxChars(big: Boolean) = if (big) 13 else 26

        fun decode(s: String?): FrameSpec {
            if (s == null) return FrameSpec()
            return runCatching {
                val (head, top, bottom) = s.split("\n", limit = 3).let { Triple(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "" }) }
                val f = head.split(",")
                FrameSpec(f[0].toInt(), FramePattern.valueOf(f[1]), f[2].toInt(), f[3].toBoolean(), f[4].toInt(), top, bottom, f[5].toInt(), f[6].toBoolean())
            }.getOrDefault(FrameSpec())
        }
    }
}

object PhotoRenderer {

    /** Photo at 1×, in the palette's colors. */
    fun render(photo: CameraSave.Photo, palette: Palette): Bitmap {
        val px = IntArray(photo.width * photo.height) { palette.argb(photo.pixels[it].toInt()) }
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
        fun line(text: String, bandTop: Int) {
            val t = text.take(FrameSpec.maxChars(spec.bigText))
            val x = (w - PixelFont.width(t, size)) / 2
            PixelFont.draw(t, x, bandTop + (15 - textH + 1) / 2, size) { a, b -> set(a, b, tc) }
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
    ): Bitmap {
        var pic = render(photo, palette)
        if (photo.index != CameraSave.LAST_SEEN) {
            val base: Bitmap? = when (frame) {
                FrameMode.NONE -> null
                FrameMode.FLASHGBX -> flashgbxFrame?.copy(Bitmap.Config.ARGB_8888, true)
                FrameMode.MADE -> madeFrame(spec, palette)
                FrameMode.CUSTOM -> customFrame?.takeIf { it.width >= 160 && it.height >= 144 }
                    ?.copy(Bitmap.Config.ARGB_8888, true)
            }
            if (base != null) {
                val left = base.width / 2 - 64
                val top = base.height / 2 - 56
                Canvas(base).drawBitmap(pic, left.toFloat(), top.toFloat(), null)
                pic = base
            }
        }
        if (lcd.enabled) return LcdRenderer.render(pic, palette.colors[0], lcd, maxOf(scale, LcdSpec.MIN_SCALE))
        val s = scale.coerceIn(1, 10)
        return if (s == 1) pic else Bitmap.createScaledBitmap(pic, pic.width * s, pic.height * s, false)
    }
}
