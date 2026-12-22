package dev.vibribbonee.camdump

/**
 * The border a game shows around itself on a Super Game Boy. It has no fixed place in the ROM: the game sends it while
 * it starts, by putting tiles, map and colours on the screen and telling the Super Game Boy to copy them. So the start of
 * the game is run ([MiniGb]) and those copies are caught. Pictures come out as 256 × 224, see-through where the
 * 160 × 144 Game Boy screen goes.
 */
object SgbBorder {
    const val W = 256
    const val H = 224
    /** Where the Game Boy's own screen sits in it. */
    const val HOLE_X = 48
    const val HOLE_Y = 40
    private const val SECOND = 4194304L

    class Header(rom0: ByteArray) {
        val title: String = rom0.copyOfRange(0x134, 0x143).takeWhile { it in 32..126 }.toByteArray().toString(Charsets.US_ASCII).trim()
        val type = rom0[0x147].toInt() and 0xFF
        val banks = 2 shl (rom0[0x148].toInt() and 0xFF).coerceIn(0, 8)
        /** The header's own checksum: wrong means a bad read, or no cartridge. */
        val valid = run { var c = 0; for (i in 0x134..0x14C) c = c - rom0[i] - 1; (c and 0xFF) == (rom0[0x14D].toInt() and 0xFF) } && (rom0[0x148].toInt() and 0xFF) <= 8
        /** Really a Game Boy game: the start-up picture every cartridge carries is there too. */
        val game = valid && java.util.zip.CRC32().apply { update(rom0, 0x104, 48) }.value == 0x46195417L
        /** The game says it knows the Super Game Boy (without this the real one ignores it). */
        val sgb = rom0[0x146].toInt() == 0x03 && rom0[0x14B].toInt() == 0x33
        /** A Color game (or one that also runs in colour). */
        val color = rom0[0x143].toInt() and 0x80 != 0
    }

    /** What a game sent: its [borders] as ARGB, and the [palettes] it colours its own screen with that suit a photo (lightest first). */
    class Found(val borders: List<IntArray>, val palettes: List<List<Int>>)

    /**
     * Plays the game and gives every different border it sends. Most send one in the first seconds, some more
     * later on, so once there is one it goes on for up to [seconds] of game time or [more] ms on the clock.
     */
    fun find(header: Header, seconds: Int = 240, more: Long = 8000, cancelled: () -> Boolean = { false }, bank: (Int) -> ByteArray): Found {
        val gb = MiniGb(header.banks, header.type, bank = bank)
        val found = ArrayList<IntArray>()
        val tiles = ByteArray(8192)
        // The four palettes in use, the 512 it can pick from, and for how long each was the screen's main one.
        val now = Array(4) { IntArray(4) { 0xFFFFFF } }; var table: ByteArray? = null; var set = false; val shown = LinkedHashMap<List<Int>, Int>()
        fun word(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
        // Colour 0 is the same in all four.
        fun shared(c: Int) { for (p in now) p[0] = c }
        var due = 0; var what = 0; var second = false
        var until = Long.MAX_VALUE; var frames = 0
        gb.onPacket = { p -> when ((p[0].toInt() and 0xFF) shr 3) {
            0x13 -> { what = 0x13; second = p[1].toInt() and 1 != 0; due = 3 }
            0x14 -> { what = 0x14; due = 3 }
            in 0..3 -> {
                val (a, b) = listOf(0 to 1, 2 to 3, 0 to 3, 1 to 2)[(p[0].toInt() and 0xFF) shr 3]
                shared(rgb(word(p, 1))); for (k in 0 until 3) { now[a][k + 1] = rgb(word(p, 3 + k * 2)); now[b][k + 1] = rgb(word(p, 9 + k * 2)) }; set = true
            }
            0x0A -> table?.let { t ->
                for (k in 0 until 4) { val at = (word(p, 1 + k * 2) and 511) * 8; for (c in 0 until 4) now[k][c] = rgb(word(t, at + c * 2)) }
                shared(now[0][0]); set = true
            }
            0x0B -> { what = 0x0B; due = 3 }
        } }
        gb.onFrame = {
            frames++
            if (due > 0 && --due == 0) {
                val data = screen(gb)
                if (what == 0x0B) table = data
                else if (what == 0x13) data.copyInto(tiles, if (second) 4096 else 0)
                else picture(tiles, data)?.let { pic -> if (found.none { it.contentEquals(pic) }) found += pic; if (until == Long.MAX_VALUE) until = System.nanoTime() + more * 1_000_000 }
            }
            if (set) shown.merge(now[0].toList(), 1, Int::plus)
            // Gets past the title and first menus: Start and A in turn, now and then down.
            gb.held = if (frames > 300) when (frames % 180) { in 0..5 -> 0x08; in 45..50, in 90..95 -> 0x01; in 135..140 -> if (frames % 540 < 180) 0x80 else 0x01; else -> 0 } else 0
        }
        while (gb.clock < seconds * SECOND && !gb.stuck) {
            repeat(20000) { gb.step() }
            if (cancelled()) break
            if (found.isEmpty() && gb.clock > 60 * SECOND) break
            if (System.nanoTime() > until) break
        }
        return Found(found, shown.entries.sortedByDescending { it.value }.map { it.key }.filter(::suitsPhotos).take(4))
    }

    /** Four colours that get darker step by step, far enough apart to show a photo. */
    internal fun suitsPhotos(p: List<Int>): Boolean {
        val l = p.map { (299 * (it shr 16 and 255) + 587 * (it shr 8 and 255) + 114 * (it and 255)) / 1000 }
        return l[0] - l[3] >= 80 && l.zipWithNext().all { (a, b) -> a - b >= 8 }
    }
    private fun five(v: Int) = ((v and 31) shl 3) or ((v and 31) shr 2)
    internal fun rgb(c: Int) = (five(c) shl 16) or (five(c shr 5) shl 8) or five(c shr 10)

    /** What the Super Game Boy copies: the first 256 tiles on the screen, left to right and down, as they're drawn. */
    private fun screen(gb: MiniGb): ByteArray {
        val out = ByteArray(4096)
        val map = if (gb.lcdc and 8 != 0) 0x1C00 else 0x1800
        val same = gb.bgp == 0xE4
        for (i in 0 until 256) {
            val x = (i % 20 + gb.scrollX / 8) and 31; val y = (i / 20 + gb.scrollY / 8) and 31
            val n = gb.vram[map + y * 32 + x].toInt()
            val at = if (gb.lcdc and 0x10 != 0) (n and 0xFF) * 16 else 0x1000 + n * 16
            for (r in 0 until 8) {
                val l = gb.vram[at + r * 2].toInt() and 0xFF; val h = gb.vram[at + r * 2 + 1].toInt() and 0xFF
                if (same) { out[i * 16 + r * 2] = l.toByte(); out[i * 16 + r * 2 + 1] = h.toByte(); continue }
                var a = 0; var b = 0
                for (k in 0 until 8) { val c = ((l shr k) and 1) or (((h shr k) and 1) shl 1); val s = (gb.bgp shr (2 * c)) and 3; a = a or ((s and 1) shl k); b = b or ((s shr 1) shl k) }
                out[i * 16 + r * 2] = a.toByte(); out[i * 16 + r * 2 + 1] = b.toByte()
            }
        }
        return out
    }

    /** Tiles (4 bits a pixel), then [data]: a 32 × 28 map and four palettes of 16. Null when there's nothing in it. */
    internal fun picture(tiles: ByteArray, data: ByteArray): IntArray? {
        fun word(at: Int) = (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)
        val colors = IntArray(64) { (0xFF shl 24) or rgb(word(0x800 + it * 2)) }
        val out = IntArray(W * H)
        for (my in 0 until 28) for (mx in 0 until 32) {
            val e = word((my * 32 + mx) * 2); val t = (e and 0xFF) * 32; val pal = (e shr 10) and 3
            for (y in 0 until 8) for (x in 0 until 8) {
                val sy = if (e and 0x8000 != 0) 7 - y else y; val bit = if (e and 0x4000 != 0) x else 7 - x
                fun plane(o: Int) = (tiles[t + sy * 2 + o].toInt() shr bit) and 1
                val c = plane(0) or (plane(1) shl 1) or (plane(16) shl 2) or (plane(17) shl 3)
                if (c != 0) out[(my * 8 + y) * W + mx * 8 + x] = colors[pal * 16 + c]
            }
        }
        val drawn = out.count { it != 0 }
        return out.takeIf { drawn > W * H / 20 && out.filter { it != 0 }.distinct().size > 1 }
    }
}
