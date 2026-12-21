package dev.vibribbonee.camdump

/**
 * The frames inside Photo! (the homebrew camera ROM), read off the user's own cartridge or ROM file. They sit wherever
 * that build put them, but it keeps one table of 16-byte records: height in tiles, map, tiles and thumbnail (address and
 * bank each), the photo's row and column, then the name's and description's addresses. The table is found by its shape.
 */
object PhotoFrames {
    /** [shades]: 160 wide, [height] high, 0 lightest .. 3, -1 where the photo goes (from row [top]). */
    class Frame(val name: String, val height: Int, val top: Int, val shades: IntArray)
    private const val RECORD = 16

    fun find(banks: Int, bank: (Int) -> ByteArray): List<Frame> {
        val got = HashMap<Int, ByteArray>()
        fun rom(n: Int) = got.getOrPut(n) { bank(n) }
        fun word(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
        fun upper(a: Int) = a in 0x4000..0x7FFF
        for (n in 1 until banks) {
            val b = rom(n)
            fun text(a: Int): String? {
                if (!upper(a)) return null
                var e = a - 0x4000; while (e < b.size && b[e].toInt() in 32..126 && e < a - 0x4000 + 24) e++
                return if (e < b.size && b[e].toInt() == 0 && e > a - 0x4000 + 1) String(b, a - 0x4000, e - a + 0x4000, Charsets.US_ASCII) else null
            }
            /** The record at [at], when it reads like one. */
            fun ok(at: Int): Boolean = at + RECORD <= b.size && b[at].toInt() in 16..64 && b[at + 11].toInt() == 2 && b[at + 10] in 0..50 &&
                upper(word(b, at + 1)) && upper(word(b, at + 4)) && upper(word(b, at + 7)) &&
                b[at + 3] in 1 until banks && b[at + 6] in 1 until banks && b[at + 9] in 1 until banks && text(word(b, at + 12)) != null
            var at = 0
            while (at + 3 * RECORD <= b.size) {
                if (!(ok(at) && ok(at + RECORD) && ok(at + 2 * RECORD))) { at++; continue }
                return buildList { while (ok(at)) { frame(text(word(b, at + 12))!!, b, at, ::rom, ::word)?.let(::add); at += RECORD } }
            }
        }
        return emptyList()
    }

    private fun frame(name: String, b: ByteArray, at: Int, rom: (Int) -> ByteArray, word: (ByteArray, Int) -> Int): Frame? {
        val rows = b[at].toInt(); val top = b[at + 10].toInt()
        if (top + 14 > rows) return null
        val maps = rom(b[at + 3].toInt()); val map = word(b, at + 1) - 0x4000; val tiles = rom(b[at + 6].toInt()); val first = word(b, at + 4) - 0x4000
        if (map + rows * 20 > maps.size) return null
        val out = IntArray(160 * rows * 8) { -1 }
        for (r in 0 until rows) for (c in 0 until 20) {
            if (r in top until top + 14 && c in 2..17) continue
            val t = first + (maps[map + r * 20 + c].toInt() and 0xFF) * 16
            if (t + 16 > tiles.size) return null
            for (y in 0 until 8) for (x in 0 until 8) {
                val bit = 7 - x
                out[(r * 8 + y) * 160 + c * 8 + x] = ((tiles[t + y * 2].toInt() shr bit) and 1) or (((tiles[t + y * 2 + 1].toInt() shr bit) and 1) shl 1)
            }
        }
        return Frame(name, rows * 8, top * 8, out)
    }
}
