package dev.vibribbonee.camdump

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Not a real test: renders the Game Boy screen look to PNGs for eyeballing.
 * Runs only when LCD_PREVIEW_IN (an uncompressed .bmp screenshot) and LCD_PREVIEW_OUT (a folder) are set.
 */
class LcdPreviewTest {
    @Test fun preview() {
        val inPath = System.getenv("LCD_PREVIEW_IN"); val outDir = System.getenv("LCD_PREVIEW_OUT")
        assumeTrue(inPath != null && outDir != null)
        val img = readBmp(File(inPath!!))
        val crop = System.getenv("LCD_PREVIEW_CROP")?.split(",")?.map { it.toInt() } ?: listOf(0, 0, img.w, img.h)
        val w = 160; val h = 144
        val pal = Palettes.builtIn[1].colors
        // Downsample + quantise to the four shades by brightness.
        val lum = DoubleArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val sx = crop[0] + ((x + 0.5) * crop[2] / w).toInt(); val sy = crop[1] + ((y + 0.5) * crop[3] / h).toInt()
            val c = img.px[sy * img.w + sx]
            lum[y * w + x] = 0.299 * ((c shr 16) and 255) + 0.587 * ((c shr 8) and 255) + 0.114 * (c and 255)
        }
        val sorted = lum.sorted()
        val t = listOf(0.25, 0.5, 0.75).map { sorted[(it * sorted.size).toInt()] }
        val src = IntArray(w * h) {
            val v = lum[it]; val shade = when { v > t[2] -> 0; v > t[1] -> 1; v > t[0] -> 2; else -> 3 }
            0xFF000000.toInt() or pal[shade]
        }
        val variants = mapOf(
            "soft" to LcdSpec(true, 1, false, true, true),
            "strong" to LcdSpec(true, 2, false, true, true),
            "noshadow" to LcdSpec(true, 0, false, false, false),
            "bold" to LcdSpec(true, 1, true, true, true),
        )
        for ((name, spec) in variants) for (scale in listOf(6, 10)) {
            val px = LcdRenderer.renderPixels(src, w, h, pal[0], spec, scale)
            writePng(File(outDir, "lcd_${name}_$scale.png"), px, w * scale, h * scale)
        }
        writePng(File(outDir, "lcd_src.png"), src, w, h)
    }

    private class Img(val w: Int, val h: Int, val px: IntArray)

    private fun readBmp(f: File): Img {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val off = b.getInt(10); val w = b.getInt(18); val hRaw = b.getInt(22); val bpp = b.getShort(28).toInt()
        val h = kotlin.math.abs(hRaw); val bytes = bpp / 8; val stride = (w * bytes + 3) / 4 * 4
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val row = if (hRaw > 0) h - 1 - y else y
            for (x in 0 until w) {
                val i = off + row * stride + x * bytes
                val bl = b.get(i).toInt() and 255; val g = b.get(i + 1).toInt() and 255; val r = b.get(i + 2).toInt() and 255
                px[y * w + x] = (r shl 16) or (g shl 8) or bl
            }
        }
        return Img(w, h, px)
    }

    private fun writePng(f: File, px: IntArray, w: Int, h: Int) {
        val raw = ByteArrayOutputStream()
        for (y in 0 until h) {
            raw.write(0)
            for (x in 0 until w) { val c = px[y * w + x]; raw.write(c shr 16 and 255); raw.write(c shr 8 and 255); raw.write(c and 255) }
        }
        val def = Deflater(6); def.setInput(raw.toByteArray()); def.finish()
        val z = ByteArrayOutputStream(); val buf = ByteArray(65536)
        while (!def.finished()) z.write(buf, 0, def.deflate(buf))
        val out = DataOutputStream(f.outputStream())
        out.write(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
        fun chunk(type: String, data: ByteArray) {
            out.writeInt(data.size); val t = type.toByteArray(); out.write(t); out.write(data)
            val crc = CRC32(); crc.update(t); crc.update(data); out.writeInt(crc.value.toInt())
        }
        chunk("IHDR", ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(2).put(0).put(0).put(0).array())
        chunk("IDAT", z.toByteArray()); chunk("IEND", ByteArray(0)); out.close()
    }
}
