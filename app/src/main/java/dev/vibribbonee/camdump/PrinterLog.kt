package dev.vibribbonee.camdump

/**
 * Pictures from Game Boy Printer emulators: microcontrollers (for example the Arduino Game Boy Printer Emulator)
 * that the Game Boy "prints" to over the link cable and that pass what they get on as text over USB serial, 115200
 * baud. Two kinds of text are understood, line by line:
 *
 * - Raw packets (the default): the printer protocol as hex bytes, `88 33` sync, command (1 init, 2 print, 4 data,
 *   0x0F inquiry), compression flag, 2-byte length (low first), the data, a 2-byte checksum, then the printer's two
 *   reply bytes. Data packets carry 2bpp tiles, 20 to a row, optionally run-length compressed; a print packet ends
 *   the picture and gives its palette.
 * - Tiles: one 8×8 tile per line as 16 hex bytes. The picture ends at a comment line, or when [flush] is called.
 *
 * Comment lines (`//`, `#`) and anything else are skipped. Each finished picture goes to [onPicture] as shades
 * 0 (white) .. 3 (black), the same as camera photos, 160 pixels wide.
 */
class PrinterLog(private val onPicture: (width: Int, height: Int, pixels: ByteArray) -> Unit) {
    private val bytes = ArrayList<Int>()
    private val tiles = ArrayList<ByteArray>()
    private var tileMode = false

    fun line(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (t.startsWith("//") || t.startsWith("#") || t.startsWith("!") || t.startsWith("{")) {
            // In tile mode the emulator writes a comment between pictures.
            if (tileMode) flush()
            return
        }
        val parts = t.split(Regex("\\s+"))
        val values = parts.map { it.toIntOrNull(16) ?: return }
        if (values.any { it !in 0..255 }) return
        if (values.size == 16 && !(values[0] == 0x88 && values[1] == 0x33) && bytes.isEmpty()) {
            tileMode = true
            tiles += ByteArray(16) { values[it].toByte() }
            return
        }
        bytes += values
        packets()
    }

    /** End of the text: whatever tile-mode picture is still open is finished. */
    fun flush() {
        if (tiles.isNotEmpty()) { picture(tiles.toList(), 0xE4); tiles.clear() }
    }

    private fun packets() {
        while (true) {
            // Find the sync bytes; anything before them (reply bytes, noise) is dropped.
            var s = 0
            while (s + 1 < bytes.size && !(bytes[s] == 0x88 && bytes[s + 1] == 0x33)) s++
            if (s > 0) bytes.subList(0, s).clear()
            if (bytes.size < 6) return
            val cmd = bytes[2]; val compressed = bytes[3] == 1
            val len = bytes[4] or (bytes[5] shl 8)
            if (bytes.size < 6 + len + 2) return
            val payload = bytes.subList(6, 6 + len).toList()
            val sum = (bytes[6 + len] or (bytes[7 + len] shl 8))
            val ok = ((cmd + bytes[3] + bytes[4] + bytes[5] + payload.sum()) and 0xFFFF) == sum
            if (!ok) { bytes.subList(0, 2).clear(); continue }
            bytes.subList(0, 8 + len).clear()
            when (cmd) {
                0x01 -> tiles.clear()
                0x04 -> {
                    val data = if (compressed) unRle(payload) else payload
                    for (k in 0 until data.size / 16) tiles += ByteArray(16) { data[k * 16 + it].toByte() }
                }
                0x02 -> if (tiles.isNotEmpty() && payload.size >= 3) {
                    picture(tiles.toList(), payload[2])
                    tiles.clear()
                }
            }
        }
    }

    /** Game Boy Printer compression: a control byte, then n+1 bytes as they are, or (with bit 7) one byte n+2 times. */
    private fun unRle(src: List<Int>): List<Int> {
        val out = ArrayList<Int>(src.size * 2)
        var i = 0
        while (i < src.size) {
            val c = src[i++]
            if (c and 0x80 != 0) { val n = (c and 0x7F) + 2; if (i < src.size) { val v = src[i++]; repeat(n) { out += v } } }
            else { val n = c + 1; for (k in 0 until n) if (i < src.size) out += src[i++] }
        }
        return out
    }

    /**
     * Tiles, 20 to a row, into shades through the print's palette (two bits per colour: colour 0 in the lowest; 0
     * means the usual 0xE4). Pictures taller than the library takes are cut into pieces.
     */
    private fun picture(list: List<ByteArray>, palette: Int) {
        val pal = if (palette == 0) 0xE4 else palette
        val rows = (list.size + 19) / 20
        val w = 160; val h = rows * 8
        val px = ByteArray(w * h)
        list.forEachIndexed { t, tile ->
            val tx = t % 20; val ty = t / 20
            for (y in 0 until 8) {
                val lo = tile[y * 2].toInt(); val hi = tile[y * 2 + 1].toInt()
                for (x in 0 until 8) {
                    val bit = 7 - x
                    val v = ((hi shr bit) and 1 shl 1) or ((lo shr bit) and 1)
                    px[(ty * 8 + y) * w + tx * 8 + x] = ((pal shr (v * 2)) and 3).toByte()
                }
            }
        }
        var top = 0
        while (top < h) {
            val ph = minOf(MAX_H, h - top)
            onPicture(w, ph, px.copyOfRange(top * w, (top + ph) * w))
            top += ph
        }
    }

    companion object {
        const val BAUD = 115200
        /** The library keeps pictures up to 256 pixels tall. */
        private const val MAX_H = 256
    }
}
