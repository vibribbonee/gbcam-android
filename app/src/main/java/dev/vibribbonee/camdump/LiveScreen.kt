package dev.vibribbonee.camdump

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import java.nio.ByteBuffer

/**
 * A running Game Boy's picture on a real screen, sixty times a second: the photo viewer's own screen looks
 * ([ConsoleScreens], [CrtRenderer]) and borders, not copies of them. Those take far too long for every picture, so each of
 * the four shades is worked out once as a whole screen of just that shade, and a picture is cut together from them. In
 * colour, the look of a white screen lies over the picture instead. Pixels of the first two Game Boys fade a little
 * slowly, as theirs do.
 */
internal class LiveScreen private constructor(private val spec: LcdSpec, private val color: Boolean, private val shades: IntArray, private val k: Int,
                                              /** All of it, with the border, in Game Boy pixels. */
                                              val width: Int, val height: Int, private val flatScale: Int, private val base: Bitmap, private val flats: List<Bitmap>) {
    private val left = (width - 160) / 2; private val top = (height - 144) / 2
    private val lcd = spec.enabled && !spec.crt
    private val slow = if (lcd && !color) when (spec.screen) { ScreenKind.DMG -> 0.5f; ScreenKind.POCKET -> 0.7f; else -> 1f } else 1f
    private val shadow = if (lcd && !color && (spec.screen == ScreenKind.DMG || spec.screen == ScreenKind.POCKET)) floatArrayOf(0f, 0.38f, 0.58f)[spec.shadow.coerceIn(0, 2)] else 0f
    private val blend = spec.enabled && (spec.crt || spec.screen == ScreenKind.SOFT || spec.screen == ScreenKind.SMOOTH)
    private var last = -1

    // In shades: how much of each pixel is at least shade 1, 2 and 3.
    private val level = List(3) { FloatArray(160 * 144) }
    private val cover = List(4) { ByteArray(160 * 144) }
    private val cuts = List(4) { Bitmap.createBitmap(160, 144, Bitmap.Config.ALPHA_8) }
    private val inks = flats.map { f -> Paint().apply { isFilterBitmap = blend; shader = BitmapShader(f, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setLocalMatrix(Matrix().apply { setScale(k.toFloat() / flatScale, k.toFloat() / flatScale); postTranslate(-left * k.toFloat(), -top * k.toFloat()) }) } } }
    private val dark = Paint().apply { isFilterBitmap = true; setColor(0xFF000000.toInt()); alpha = (shadow * 255).toInt() }

    // In colours.
    private val smooth = spec.enabled && !spec.crt && spec.screen == ScreenKind.SMOOTH
    private val px = IntArray(160 * 144)
    private val picture = if (smooth) Bitmap.createBitmap(480, 432, Bitmap.Config.ARGB_8888) else Bitmap.createBitmap(160, 144, Bitmap.Config.ARGB_8888)
    private val paint = Paint().apply { isFilterBitmap = blend }
    private val plain = Paint().apply { isFilterBitmap = false }
    private val glass = Paint().apply { isFilterBitmap = false; xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY) }
    /** Every 15-bit colour as this screen shows it. */
    private val seen = if (color) IntArray(0x8000) { c -> val full = 0xFF shl 24 or ((c and 31) * 255 / 31 shl 16) or ((c shr 5 and 31) * 255 / 31 shl 8) or ((c shr 10 and 31) * 255 / 31)
        if (!lcd) full else when (spec.screen) { ScreenKind.COLOR -> ConsoleScreens.colorLcd(full); ScreenKind.ADVANCE -> ConsoleScreens.advanceLcd(full, dim = true); ScreenKind.SP -> ConsoleScreens.advanceLcd(full, dim = false); else -> full } } else null

    /** Takes picture number [n] over from [m], once. */
    fun take(m: LsdjMachine, n: Int) {
        // The console was just changed: this screen is for the other one, and stays as it was until the new one is made.
        if (m.color != color || n == last) return
        last = n
        if (flats.isNotEmpty()) {
            synchronized(m.picture) { for (i in px.indices) px[i] = m.picture[i].toInt() }
            for (i in px.indices) { var sum = 0f
                for (s in 0..2) { val l = level[s]; val want = if (px[i] > s) 1f else 0f; val v = l[i] + (want - l[i]) * slow; l[i] = if (kotlin.math.abs(v - want) < 0.02f) want else v; cover[s][i] = (l[i] * 255f).toInt().toByte(); sum += l[i] }
                cover[3][i] = (sum * 85f).toInt().toByte() }
            cuts.forEachIndexed { s, b -> if (s < 3 || shadow > 0f) b.copyPixelsFromBuffer(ByteBuffer.wrap(cover[s])) }
        } else {
            synchronized(m.picture) { if (seen != null) for (i in px.indices) px[i] = seen[m.colors[i] and 0x7FFF] else for (i in px.indices) px[i] = shades[m.picture[i].toInt() and 3] }
            if (smooth) picture.setPixels(ConsoleScreens.scale3x(px, 160, 144), 0, 480, 0, 0, 480, 432) else picture.setPixels(px, 0, 160, 0, 0, 160, 144)
        }
    }

    private val all = Rect(0, 0, width * k, height * k); private val window = Rect(0, 0, 160 * k, 144 * k)
    private val inBase = Rect(left * flatScale, top * flatScale, (left + 160) * flatScale, (top + 144) * flatScale)
    /** The latest picture with its top left at 0, 0; [k] screen pixels a Game Boy pixel. */
    fun draw(c: Canvas) {
        c.drawBitmap(base, null, all, plain)
        c.save(); c.translate(left * k.toFloat(), top * k.toFloat()); c.clipRect(window)
        if (flats.isNotEmpty()) {
            if (shadow > 0f) { val by = (if (spec.shadow > 1) 0.9f else 0.45f) * k; c.save(); c.translate(by, by); c.drawBitmap(cuts[3], null, window, dark); c.restore() }
            for (s in 0..2) c.drawBitmap(cuts[s], null, window, inks[s])
        } else {
            c.drawBitmap(picture, null, window, paint)
            if (seen != null && spec.enabled && flatScale > 1) c.drawBitmap(base, inBase, window, glass)
        }
        c.restore()
    }

    companion object {
        /** Slow (a second or so on a phone): off the main thread. [colors] lightest first. */
        fun make(spec: LcdSpec, border: Bitmap?, colors: List<Int>, color: Boolean, k: Int): LiveScreen {
            val shades = IntArray(4) { (colors.getOrElse(it) { 0 }) or 0xFF000000.toInt() }
            // These two only need the picture itself.
            val worked = spec.enabled && (spec.crt || spec.screen != ScreenKind.SOFT && spec.screen != ScreenKind.SMOOTH) && k >= 3
            fun flat(c: Int): Bitmap {
                val one = Bitmap.createBitmap(160, 144, Bitmap.Config.ARGB_8888).apply { eraseColor(c) }
                val pic = border?.let { PhotoRenderer.wrap(one, it, c) } ?: one
                return if (!worked) pic else if (spec.crt) CrtRenderer.render(pic, k, spec) else ConsoleScreens.render(pic, if (color) 0xFFFFFFFF.toInt() else shades[0], spec, k)
            }
            val cs = if (color) listOf(0xFFFFFFFF.toInt()) else if (worked) shades.toList() else listOf(shades[0])
            val made = java.util.stream.IntStream.range(0, cs.size).parallel().mapToObj { flat(cs[it]) }.toArray().map { it as Bitmap }
            return LiveScreen(spec, color, shades, k, border?.width ?: 160, border?.height ?: 144, if (worked) k else 1, made[0], made.drop(1))
        }
    }
}
