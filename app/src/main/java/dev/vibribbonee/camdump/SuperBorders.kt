package dev.vibribbonee.camdump

/**
 * The borders inside a Super Game Boy itself, from a file of it (SNES). They're pictures of 32 × 28 tiles with eight
 * palettes. The first model packs its tiles and maps ([unpack]); the second has them plain. Where they are is the same
 * in every version of a model.
 */
object SuperBorders {
    class Found(val name: String, val picture: IntArray)

    /** [tiles], [map] and [colors] are places in the file; [size] is how many bytes of plain tiles, 0 = packed. */
    private class Place(val name: String, val tiles: Int, val map: Int, val colors: Int, val size: Int = 0)
    private val first = listOf(
        Place("Super Game Boy", 0x1D868, 0x1E261, 0x26FF1),
        Place("Black", 0x10E50, 0x10E90, 0x10250, 0x40),
        Place("Windows", 0x18000, 0x1AEA5, 0x1B474),
        Place("Cork", 0x25335, 0x25F12, 0x2609C),
        Place("Country", 0x1B674, 0x1C660, 0x1D568),
        Place("Cinema", 0x2C6C8, 0x2DC3C, 0x2D83C),
        Place("Cats", 0x1F716, 0x20B27, 0x20D73),
        Place("Desk", 0x28000, 0x2997A, 0x29BA1),
        Place("Stairs", 0x1E90A, 0x1E3CD, 0x1E70A),
    )
    private val second = listOf(
        Place("Super Game Boy 2", 0x5C2C0, 0x51800, 0x58000, 0x1000),
        Place("Circuit board", 0x59100, 0x52000, 0x57000, 0x2000),
        Place("Mosaic", 0x4E000, 0x52800, 0x57400, 0x2000),
        Place("Jungle", 0x48000, 0x53000, 0x57A00, 0x2000),
        Place("Dolphins", 0x5CCC0, 0x53800, 0x57C00, 0x1800),
        Place("Temple", 0x50000, 0x54800, 0x57800, 0x1800),
        Place("Gears", 0x68000, 0x6D000, 0x67A00, 0x3000),
        Place("Palms", 0x63000, 0x67000, 0x67800, 0x2000),
    )

    /** Which model's file this is (1 or 2), 0 = none. */
    fun model(file: ByteArray): Int {
        val rom = plain(file); if (rom.size < 0x40000) return 0
        val name = String(rom, 0x7FC0, 21, Charsets.US_ASCII).trim()
        return when { name == "Super GAMEBOY" -> 1; name == "Super GAMEBOY2" && rom.size >= 0x80000 -> 2; else -> 0 }
    }

    fun find(file: ByteArray): List<Found> {
        val rom = plain(file)
        return (when (model(file)) { 1 -> first; 2 -> second; else -> emptyList() }).mapNotNull { p ->
            runCatching { Found(p.name, picture(tiles = if (p.size == 0) unpack(rom, p.tiles) else rom.copyOfRange(p.tiles, p.tiles + p.size),
                map = if (p.size == 0) unpack(rom, p.map) else rom.copyOfRange(p.map, p.map + 0x700), rom, p.colors)) }.getOrNull()?.takeIf { it.picture.distinct().size > 1 }
        }
    }

    /** Some copiers put 512 bytes of their own in front. */
    private fun plain(file: ByteArray) = if (file.size % 1024 == 512) file.copyOfRange(512, file.size) else file
    private fun word(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    /**
     * Words as they are, except the marker (the first word): then a place in what's been unpacked and how many words to
     * repeat from there, or 0 for the marker itself. Second word: how long it is; the fourth is the first of the data.
     */
    internal fun unpack(b: ByteArray, from: Int): ByteArray {
        val marker = word(b, from); val end = from + 8 + word(b, from + 2)
        val out = ByteArray(0x10000); var n = 0; var at = from + 8
        fun put(w: Int) { out[n++] = w.toByte(); out[n++] = (w shr 8).toByte() }
        put(word(b, from + 6))
        while (at < end) {
            val w = word(b, at)
            if (w != marker) { put(w); at += 2; continue }
            var s = word(b, at + 2); val count = b[at + 4].toInt() and 0xFF; at += 5
            if (count == 0) put(marker) else repeat(count) { put(word(out, s)); s += 2 }
        }
        return out.copyOf(n)
    }

    /** ARGB, 256 × 224, see-through where the Game Boy screen goes. */
    internal fun picture(tiles: ByteArray, map: ByteArray, rom: ByteArray, colors: Int): IntArray {
        val out = IntArray(SgbBorder.W * SgbBorder.H)
        for (my in 0 until 28) for (mx in 0 until 32) {
            val e = word(map, (my * 32 + mx) * 2); val t = (e and 0x3FF) * 32; val pal = (e shr 10) and 7
            for (y in 0 until 8) for (x in 0 until 8) {
                val sy = if (e and 0x8000 != 0) 7 - y else y; val bit = if (e and 0x4000 != 0) x else 7 - x
                fun plane(o: Int) = ((tiles.getOrNull(t + sy * 2 + o)?.toInt() ?: 0) shr bit) and 1
                val c = plane(0) or (plane(1) shl 1) or (plane(16) shl 2) or (plane(17) shl 3)
                if (c != 0) out[(my * 8 + y) * SgbBorder.W + mx * 8 + x] = (0xFF shl 24) or SgbBorder.rgb(word(rom, colors + (pal * 16 + c) * 2))
            }
        }
        return out
    }
}
