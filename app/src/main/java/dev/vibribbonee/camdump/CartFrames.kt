package dev.vibribbonee.camdump

/**
 * The 18 frames built into the Game Boy Camera's own ROM, read from the user's cartridge (never shipped with the
 * app). Layout from community ROM notes (gb-camera-frames, game-boy-camera-manager): ROM banks 0x34–0x35, frame n
 * at n × 0x688 (frames 10–18 from the next bank), 96 tiles of 2bpp data then a 136-byte map of the border cells:
 * rows 0–1, rows 16–17, then rows 2–15 at columns 0, 1, 18, 19. Not checked on a real cartridge yet.
 */
object CartFrames {
    const val COUNT = 18
    const val FIRST_BANK = 0x34
    const val BANKS = 2
    private const val STRIDE = 0x688
    private const val TILES = 96
    private const val MAP = 136

    /** Whether [title] (the cartridge header's) is a camera ROM with this layout. */
    fun knownTitle(title: String) = title.startsWith("GAMEBOYCAMERA") || (title.startsWith("POCKETCAMERA") && !title.startsWith("POCKETCAMERA_SN"))

    /** What its frames are called here. */
    fun name(title: String) = (if (title.startsWith("POCKET")) "Pocket Camera" else "Camera") + if (title.removePrefix("GAMEBOYCAMERA").trim(' ', '_').startsWith("G")) " Gold" else ""

    private fun start(n: Int) = if (n < 9) n * STRIDE else 0x4000 + (n - 9) * STRIDE

    /** The map's cells (column, row) in stored order. */
    private val cells: List<Pair<Int, Int>> = buildList {
        for (r in 0..1) for (c in 0 until 20) add(c to r)
        for (r in 16..17) for (c in 0 until 20) add(c to r)
        for (r in 2..15) for (c in intArrayOf(0, 1, 18, 19)) add(c to r)
    }

    /**
     * Frame [n] (0-based) from the two ROM banks [rom] as 160 × 144 shades (0 = lightest), -1 where the photo goes;
     * null when its map doesn't look like a frame (some other ROM, or a bad read).
     */
    fun decode(rom: ByteArray, n: Int): IntArray? {
        if (rom.size < BANKS * 0x4000 || n !in 0 until COUNT) return null
        val at = start(n)
        val map = IntArray(MAP) { rom[at + TILES * 16 + it].toInt() and 0xFF }
        if (map.any { it >= TILES }) return null
        val out = IntArray(160 * 144) { -1 }
        cells.forEachIndexed { k, (c, r) -> tile(rom, at + map[k] * 16, out, c, r) }
        return out
    }

    // ----- The eight tall ("wild") frames, 160 × 224, the photo from row 40: one after another from ROM bank 0x31 -----
    const val TALL = 8
    const val TALL_BANK = 0x31
    const val TALL_BANKS = 3
    const val TALL_H = 224
    const val TALL_TOP = 40
    private const val TALL_STRIDE = 0x1800
    /** Every cell has a tile of its own (no map): the 5 rows above the photo, the 9 below it, then its sides. */
    private val tallCells: List<Pair<Int, Int>> = buildList {
        for (r in 0 until 5) for (c in 0 until 20) add(c to r)
        for (r in 19 until 28) for (c in 0 until 20) add(c to r)
        for (r in 5 until 19) for (c in intArrayOf(0, 1, 18, 19)) add(c to r)
    }
    /** Tall frame [n] (0-based) from its three ROM banks [rom]; null when it can't be one: what's after each is empty, and a frame isn't. */
    fun decodeTall(rom: ByteArray, n: Int): IntArray? {
        if (rom.size < TALL_BANKS * 0x4000 || n !in 0 until TALL) return null
        val at = n * TALL_STRIDE; val end = at + tallCells.size * 16
        if ((end until at + TALL_STRIDE).any { rom[it].toInt() != 0 } || (at until end).all { rom[it] == rom[at] }) return null
        val out = IntArray(160 * TALL_H) { -1 }
        tallCells.forEachIndexed { k, (c, r) -> tile(rom, at + k * 16, out, c, r) }
        return out
    }
    /** All of them, each once: the English camera has one twice, a few pixels apart. */
    fun tall(rom: ByteArray): List<IntArray> = (0 until TALL).mapNotNull { decodeTall(rom, it) }.fold(emptyList()) { had, f ->
        if (had.any { h -> h.indices.count { h[it] != f[it] } < h.size / 100 }) had else had + f }
    private fun tile(rom: ByteArray, t: Int, out: IntArray, c: Int, r: Int) {
        for (y in 0 until 8) {
            val lo = rom[t + y * 2].toInt(); val hi = rom[t + y * 2 + 1].toInt()
            for (x in 0 until 8) {
                val bit = 0x80 shr x
                out[(r * 8 + y) * 160 + c * 8 + x] = (if (lo and bit != 0) 1 else 0) + (if (hi and bit != 0) 2 else 0)
            }
        }
    }

    /** How many of the frames in [rom] decode. */
    fun count(rom: ByteArray): Int = (0 until COUNT).count { decode(rom, it) != null }
}
