package dev.vibribbonee.camdump

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect

/** Four colors, lightest first, as 0xRRGGBB. */
data class Palette(val name: String, val colors: List<Int>) {
    init { require(colors.size == 4) }
    fun argb(i: Int): Int = 0xFF000000.toInt() or colors[i]
}

object Palettes {
    // Same values as FlashGBX's PocketCamera.PALETTES.
    val builtIn = listOf(
        Palette("Grayscale", listOf(0xFFFFFF, 0xB0B0B0, 0x686868, 0x000000)),
        Palette("Original Game Boy", listOf(0xD0D93C, 0x78A46A, 0x545854, 0x244624)),
        Palette("Super Game Boy", listOf(0xFFFFFF, 0xB5B3BD, 0x545367, 0x090713)),
        Palette("Game Boy Color (JPN)", listOf(0xF0F0F0, 0xDAC46A, 0x705834, 0x1E1E1E)),
        Palette("Game Boy Color (USA Gold)", listOf(0xF0F0F0, 0xDCA0A0, 0x884E4E, 0x1E1E1E)),
        Palette("Game Boy Color (USA/EUR)", listOf(0xF0F0F0, 0x86C864, 0x3A6084, 0x1E1E1E)),
    )
    val defaultCustom = Palette("Custom", listOf(0xF0F0F0, 0x85B2F5, 0x514AB3, 0x1E1E1E))
    const val DEFAULT_INDEX = 3
}

enum class FrameMode(val label: String) { NONE("No frame"), PLAIN("Plain border"), CUSTOM("My frame image") }

object PhotoRenderer {

    /** Photo at 1×, in the palette's colors. */
    fun render(photo: CameraSave.Photo, palette: Palette): Bitmap {
        val px = IntArray(photo.width * photo.height) { palette.argb(photo.pixels[it].toInt()) }
        return Bitmap.createBitmap(px, photo.width, photo.height, Bitmap.Config.ARGB_8888)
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
    ): Bitmap {
        var pic = render(photo, palette)
        if (photo.index != CameraSave.LAST_SEEN) {
            val base: Bitmap? = when (frame) {
                FrameMode.NONE -> null
                FrameMode.PLAIN -> Bitmap.createBitmap(160, 144, Bitmap.Config.ARGB_8888).apply { eraseColor(palette.argb(0)) }
                FrameMode.CUSTOM -> customFrame?.takeIf { it.width >= 160 && it.height >= 144 }
                    ?.copy(Bitmap.Config.ARGB_8888, true)
            }
            if (base != null) {
                val canvas = Canvas(base)
                val left = base.width / 2 - 64
                val top = base.height / 2 - 56
                if (frame == FrameMode.PLAIN) {
                    // Thin dark outline around the picture.
                    canvas.drawRect(
                        Rect(left - 1, top - 1, left + 129, top + 113),
                        Paint().apply { color = palette.argb(3) },
                    )
                }
                canvas.drawBitmap(pic, left.toFloat(), top.toFloat(), null)
                pic = base
            }
        }
        val s = scale.coerceIn(1, 10)
        return if (s == 1) pic else Bitmap.createScaledBitmap(pic, pic.width * s, pic.height * s, false)
    }
}
