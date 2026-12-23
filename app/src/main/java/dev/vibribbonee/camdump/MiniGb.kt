package dev.vibribbonee.camdump

/**
 * Just enough of a Game Boy (with a Super Game Boy around it) to run the start of a game without picture or sound:
 * processor, timer, screen timing, bank switching and the packets a game sends to the Super Game Boy. [SgbBorder] uses it
 * to catch the border a game sends. [bank] hands over 16 KB ROM banks when the game first asks for them, so only
 * those are read from a cartridge. With [superGb] off it's a plain Game Boy (LSDj), or with [color] a Game Boy Color:
 * double speed, its extra memory, palettes and fast copies. The inner loop makes no objects:
 * it runs some million instructions a second, and clearing up after it would make the sound stutter on a phone.
 */
class MiniGb(private val bankCount: Int, private val type: Int, private val superGb: Boolean = true, private val color: Boolean = false, private val bank: (Int) -> ByteArray) {
    private val banks = arrayOfNulls<ByteArray>(bankCount)
    private fun rom(n: Int): ByteArray { val k = n % bankCount; return banks[k] ?: bank(k).also { require(it.size == 0x4000); banks[k] = it } }
    /** How many banks the game has asked for so far. */
    val banksUsed get() = banks.count { it != null }

    /** Hears each finished packet group to the Super Game Boy (its command in the top five bits of the first byte). */
    var onPacket: (ByteArray) -> Unit = {}
    /** Each time the screen has been drawn once. */
    var onFrame: () -> Unit = {}

    private var lo: ByteArray = rom(0)
    private var hi: ByteArray = rom(1 % bankCount)
    val vram = ByteArray(if (color) 0x4000 else 0x2000)
    private val sram = ByteArray(0x20000)
    private val wram = ByteArray(if (color) 0x8000 else 0x2000)
    // Color: which bank of each shows, always the first ones on a plain Game Boy.
    private var vbank = 0; private var wbank = 1
    private fun wramAt(a: Int) = if (a and 0x1000 == 0) a and 0xFFF else wbank * 0x1000 + (a and 0xFFF)
    private val oam = ByteArray(0xA0)
    private val hram = ByteArray(0x80)
    private val io = IntArray(0x80)
    private var ie = 0; private var iff = 0x01

    // ----- bank switching -----
    private var romLow = 1; private var romHigh = 0; private var ramBank = 0; private var ramOn = false; private var mode = 0
    private val mbc = when (type) { 0x01, 0x02, 0x03 -> 1; 0x05, 0x06 -> 2; in 0x0F..0x13 -> 3; in 0x19..0x1E -> 5; 0xFC -> 6; 0x22 -> 7; 0xFF -> 1; 0xFE -> 3; 0x0B, 0x0C, 0x0D -> 1; else -> 0 }
    private fun remap() {
        when (mbc) {
            1 -> { val b = (romLow and 0x1F).let { if (it == 0) 1 else it }; hi = rom(b or (romHigh shl 5)); lo = rom(if (mode == 1) romHigh shl 5 else 0) }
            2 -> hi = rom((romLow and 0x0F).coerceAtLeast(1))
            3, 7 -> hi = rom((romLow and 0xFF).coerceAtLeast(1))
            5 -> hi = rom(romLow or (romHigh shl 8))
            6 -> hi = rom(romLow and 0x3F)
        }
    }
    private fun mapper(a: Int, v: Int) {
        when (mbc) {
            0 -> return
            2 -> { if (a < 0x4000) { if (a and 0x100 != 0) { romLow = v and 0x0F; remap() } else ramOn = v and 0x0F == 0x0A }; return }
            5 -> when { a < 0x2000 -> ramOn = v and 0x0F == 0x0A; a < 0x3000 -> { romLow = v; remap() }; a < 0x4000 -> { romHigh = v and 1; remap() }; a < 0x6000 -> ramBank = v and 0x0F }
            1 -> when { a < 0x2000 -> ramOn = v and 0x0F == 0x0A; a < 0x4000 -> { romLow = v; remap() }; a < 0x6000 -> { romHigh = v and 3; ramBank = v and 3; remap() }; else -> { mode = v and 1; remap() } }
            else -> when { a < 0x2000 -> ramOn = v and 0x0F == 0x0A; a < 0x4000 -> { romLow = if (mbc == 3) v and 0x7F else v; remap() }; a < 0x6000 -> ramBank = v and 0x1F }
        }
    }
    private fun sramAt(a: Int) = ((if (mbc == 1 && mode == 0) 0 else ramBank and 0x0F) * 0x2000 + (a and 0x1FFF)) % sram.size

    // ----- memory -----
    fun read(a: Int): Int = when {
        a < 0x4000 -> lo[a].toInt() and 0xFF
        a < 0x8000 -> hi[a - 0x4000].toInt() and 0xFF
        a < 0xA000 -> vram[a - 0x8000 + vbank].toInt() and 0xFF
        // The camera's sensor registers (bank 16 and up) say they're idle.
        a < 0xC000 -> if (mbc == 6 && ramBank and 0x10 != 0) 0 else if (ramOn || mbc == 6) sram[sramAt(a)].toInt() and 0xFF else 0xFF
        a < 0xFE00 -> wram[wramAt(a)].toInt() and 0xFF
        a < 0xFEA0 -> oam[a - 0xFE00].toInt() and 0xFF
        a < 0xFF00 -> 0xFF
        a < 0xFF80 -> readIo(a and 0x7F)
        a < 0xFFFF -> hram[a - 0xFF80].toInt() and 0xFF
        else -> ie
    }
    /** The sound chip, when wanted (LSDj songs to audio); without it sound registers just hold what's written. */
    var apu: GbApu? = null
        set(a) { hear(); field = a; a?.divCounter = div; a?.pc = { pc } }
    /** The cartridge's save RAM (128 KB), to put a save in before starting. */
    internal val saveRam get() = sram

    private fun readIo(r: Int): Int = when (r) {
        0x00 -> joypad()
        in 0x10..0x3F -> { hear(); apu?.read(r) ?: io[r] }
        0x04 -> (div shr 8) and 0xFF
        0x0F -> iff or 0xE0
        0x41 -> (io[0x41] and 0x78) or 0x80 or (if (line == io[0x45]) 4 else 0) or lcdMode()
        0x44 -> line
        in 0x4C..0x7F -> if (color) readColor(r) else 0xFF   // 1s: how a game sees this is no Color
        // The unused ones read as 1s.
        0x03, in 0x08..0x0E -> 0xFF
        else -> io[r]
    }
    fun write(a: Int, value: Int) {
        val v = value and 0xFF
        when {
            a < 0x8000 -> mapper(a, v)
            a < 0xA000 -> vram[a - 0x8000 + vbank] = v.toByte()
            a < 0xC000 -> if (ramOn && !(mbc == 6 && ramBank and 0x10 != 0)) sram[sramAt(a)] = v.toByte()
            a < 0xFE00 -> wram[wramAt(a)] = v.toByte()
            a < 0xFEA0 -> oam[a - 0xFE00] = v.toByte()
            a < 0xFF00 -> {}
            a < 0xFF80 -> writeIo(a and 0x7F, v)
            a < 0xFFFF -> hram[a - 0xFF80] = v.toByte()
            else -> ie = v
        }
    }
    private fun writeIo(r: Int, v: Int) {
        when (r) {
            0x00 -> lines(v)
            0x02 -> { io[2] = v; if (v and 0x81 == 0x81) serial = 4096 }
            0x04 -> { hear(); div = 0; apu?.divReset() }
            0x0F -> iff = v and 0x1F
            0x40 -> { val was = io[0x40]; io[0x40] = v; if (was and 0x80 != 0 && v and 0x80 == 0) { line = 0; dot = 0 } }
            0x44 -> {}
            in 0x10..0x3F -> { hear(); io[r] = v; apu?.write(r, v) }
            0x46 -> { io[0x46] = v; val from = v shl 8; for (i in 0 until 0xA0) oam[i] = read((from + i) and 0xFFFF).toByte() }
            else -> { io[r] = v; if (color && r >= 0x4C) writeColor(r, v) }
        }
    }

    // ----- Game Boy Color -----
    /** Twice the processor speed; the screen and sound keep theirs. */
    private var fast = false
    private val bgColors = ByteArray(64) { -1 }; private val objColors = ByteArray(64) { -1 }
    /** The same as 15-bit colours: 8 palettes of 4 for the background, then 8 for sprites. */
    private val inks = IntArray(64) { 0x7FFF }
    private var copyFrom = 0; private var copyTo = 0; private var copyLeft = 0; private var stall = 0
    private fun readColor(r: Int): Int = when (r) {
        0x4D -> (if (fast) 0x80 else 0) or 0x7E or (io[0x4D] and 1)
        0x4F -> 0xFE or (vbank shr 13)
        0x55 -> if (copyLeft > 0) copyLeft - 1 else 0xFF
        0x68, 0x6A -> io[r] or 0x40
        0x69 -> bgColors[io[0x68] and 63].toInt() and 0xFF
        0x6B -> objColors[io[0x6A] and 63].toInt() and 0xFF
        0x70 -> 0xF8 or wbank
        0x76, 0x77 -> { hear(); apu?.pcm(r) ?: 0 }
        else -> 0xFF
    }
    private fun writeColor(r: Int, v: Int) {
        when (r) {
            0x4F -> vbank = (v and 1) shl 13
            0x55 -> {
                // A fast copy to picture memory: at once, or 16 bytes after each line.
                if (copyLeft > 0 && v and 0x80 == 0) { copyLeft = 0; return }
                copyFrom = (io[0x51] shl 8 or io[0x52]) and 0xFFF0; copyTo = (io[0x53] shl 8 or io[0x54]) and 0x1FF0; copyLeft = (v and 0x7F) + 1
                if (v and 0x80 == 0) while (copyLeft > 0) copyPart()
            }
            0x69, 0x6B -> {
                val at = io[r - 1]; val i = at and 63; val obj = r == 0x6B; val mem = if (obj) objColors else bgColors
                mem[i] = v.toByte(); if (at and 0x80 != 0) io[r - 1] = 0x80 or ((i + 1) and 63)
                val e = i and 62; inks[e / 2 + if (obj) 32 else 0] = ((mem[e].toInt() and 0xFF) or ((mem[e + 1].toInt() and 0x7F) shl 8))
            }
            0x70 -> wbank = (v and 7).coerceAtLeast(1)
        }
    }
    private fun copyPart() {
        for (i in 0 until 16) vram[vbank + ((copyTo + i) and 0x1FFF)] = read((copyFrom + i) and 0xFFFF).toByte()
        copyFrom += 16; copyTo += 16; copyLeft--; stall += if (fast) 64 else 32
    }

    val lcdc get() = io[0x40]
    val bgp get() = io[0x47]
    val scrollX get() = io[0x43]
    val scrollY get() = io[0x42]

    // ----- buttons and packets -----
    /** Held buttons: low four bits A B Select Start, high four the cross (Right Left Up Down). */
    var held = 0
    private var select = 0x30
    private var players = 1; private var player = 0
    private var collecting = false; private var ready = false
    private var bits = 0
    private val packet = ByteArray(16 * 7)
    private fun joypad(): Int {
        if (select == 0x30) return 0xF0 or (0x0F - player)
        var low = 0x0F
        if (select and 0x10 == 0) low = low and (held shr 4).inv()
        if (select and 0x20 == 0) low = low and (held and 0x0F).inv()
        return 0xC0 or select or (low and 0x0F)
    }
    private fun lines(v: Int) {
        val now = v and 0x30
        if (now and 0x20 != 0 && select and 0x20 == 0 && players > 1) player = (player + 1) % players
        select = now
        when (now) {
            0x00 -> { collecting = true; ready = false; if (bits % 129 != 0) bits = 0 }
            0x30 -> ready = true
            else -> if (collecting && ready) {
                ready = false
                val at = bits % 129
                if (at == 128) {
                    // The stop bit: this packet is whole. A command can take several.
                    collecting = false; bits++
                    val want = (packet[0].toInt() and 7).coerceAtLeast(1)
                    if (bits / 129 >= want) { bits = 0; command(packet.copyOf()) }
                } else {
                    val byte = (bits / 129) * 16 + at / 8
                    if (byte < packet.size) { if (at % 8 == 0) packet[byte] = 0; if (now == 0x10) packet[byte] = (packet[byte].toInt() or (1 shl (at % 8))).toByte() }
                    bits++
                }
            }
        }
    }
    private fun command(p: ByteArray) {
        // MLT_REQ: how games find out there's a Super Game Boy at all.
        if (superGb && (p[0].toInt() and 0xFF) shr 3 == 0x11) { players = intArrayOf(1, 2, 1, 4)[p[1].toInt() and 3]; player = 0 }
        onPacket(p)
    }

    // ----- time -----
    private var div = 0xABCC; private var line = 0; private var dot = 0; private var serial = 0; private var statLine = false
    /** Clock ticks so far (4194304 a second). */
    var clock = 0L; private set
    private fun lcdMode() = if (io[0x40] and 0x80 == 0) 0 else if (line >= 144) 1 else if (dot < 80) 2 else if (dot < 252) 3 else 0
    private var unheard = 0
    /** The sound chip steps once per processor M-cycle (4 of [div]'s ticks), with the divider, as SameBoy's timers drive it. */
    private fun hear() { val a = apu ?: return; while (unheard >= 4) { unheard -= 4; a.mCycle(fast) } }
    /** How long nothing can happen while the processor sleeps: to the next change of the screen, timer or serial line. */
    private fun quiet(): Int {
        var n = if (io[0x40] and 0x80 == 0) 64 else ((if (dot < 80) 80 else if (dot < 252) 252 else 456) - dot) * (if (fast) 2 else 1)
        if (io[7] and 4 != 0) { val size = when (io[7] and 3) { 0 -> 1024; 1 -> 16; 2 -> 64; else -> 256 }; n = minOf(n, size - (div and (size - 1))) }
        if (serial > 0) n = minOf(n, serial)
        return maxOf(4, n and 3.inv())
    }
    /** [cpu]: in the processor's own clock ticks, which are half as long at double speed. */
    private fun tick(cpu: Int) {
        val cycles = if (fast) cpu shr 1 else cpu
        clock += cycles
        // The sound chip catches up a line at a time, or as soon as it's touched.
        if (apu != null) { unheard += cpu; if (unheard >= 456) hear() }
        val was = div; div = (div + cpu) and 0xFFFF
        if (io[7] and 4 != 0) {
            val shift = when (io[7] and 3) { 0 -> 10; 1 -> 4; 2 -> 6; else -> 8 }
            var n = ((was + cpu) shr shift) - (was shr shift)
            while (n-- > 0) { if (io[5] == 0xFF) { io[5] = io[6]; iff = iff or 4 } else io[5]++ }
        }
        if (serial > 0) { serial -= cpu; if (serial <= 0) { io[1] = 0xFF; io[2] = io[2] and 0x7F; iff = iff or 8 } }
        if (io[0x40] and 0x80 == 0) { statLine = false; return }
        val from = dot; dot += cycles
        // Drawn as the line's picture part ends, before its interrupt: what a game changes then is for the next line.
        if (from < 252 && dot >= 252 && line < 144) { if (draws) { if (color) drawColorLine(line) else drawLine(line) }; if (copyLeft > 0) copyPart() }
        if (dot >= 456) {
            dot -= 456; line++
            if (line == 144) { iff = iff or 1; winLine = 0; onFrame() }
            if (line > 153) line = 0
        }
        val s = io[0x41]; val m = lcdMode()
        val on = (s and 0x40 != 0 && line == io[0x45]) || (s and 0x20 != 0 && m == 2) || (s and 0x10 != 0 && m == 1) || (s and 0x08 != 0 && m == 0)
        if (on && !statLine) iff = iff or 2
        statLine = on
    }

    // ----- picture (only when asked for: a game run for its sound or border needs none) -----
    /** Draw the picture into [screen] as it goes. */
    var draws = false
    /** 160 × 144 shades, 0 (lightest) to 3, after the game's palettes. */
    val screen = ByteArray(160 * 144)
    /** The same in colour, 15 bits (red lowest), on a Game Boy Color. */
    val colors = IntArray(if (color) 160 * 144 else 0)
    private var winLine = 0
    private val bgIndex = IntArray(160)
    private val seen = IntArray(10)

    private fun tilePixel(tile: Int, x: Int, y: Int, low: Boolean): Int {
        // Tile data at 0x8000 by number (sprites, or LCDC bit 4), else 0x9000 signed.
        val base = if (low) tile * 16 else 0x1000 + (tile.toByte().toInt()) * 16
        val l = vram[base + y * 2].toInt(); val h = vram[base + y * 2 + 1].toInt()
        val b = 7 - x
        return ((l shr b) and 1) or (((h shr b) and 1) shl 1)
    }

    private fun drawLine(y: Int) {
        val c = io[0x40]; val row = y * 160
        val bgOn = c and 1 != 0; val low = c and 0x10 != 0
        val wx = io[0x4B] - 7; val wy = io[0x4A]; val winOn = bgOn && c and 0x20 != 0 && y >= wy && wx < 160
        val bgp = io[0x47]
        if (!bgOn) for (x in 0 until 160) { bgIndex[x] = 0; screen[row + x] = 0 }
        else {
            // A tile (8 pixels) at a time.
            fun stretch(from: Int, to: Int, map: Int, x0: Int, py: Int) {
                var x = from
                while (x < to) {
                    val sx = (x + x0) and 0xFF; val t = vram[map + (py shr 3) * 32 + (sx shr 3)].toInt() and 0xFF
                    val base = (if (low) t * 16 else 0x1000 + t.toByte() * 16) + (py and 7) * 2
                    val l = vram[base].toInt(); val h = vram[base + 1].toInt()
                    var b = 7 - (sx and 7)
                    while (b >= 0 && x < to) { val ci = ((l shr b) and 1) or (((h shr b) and 1) shl 1); bgIndex[x] = ci; screen[row + x] = ((bgp shr (ci * 2)) and 3).toByte(); b--; x++ }
                }
            }
            val edge = if (winOn) maxOf(0, wx) else 160
            stretch(0, edge, if (c and 0x08 != 0) 0x1C00 else 0x1800, io[0x43], (y + io[0x42]) and 0xFF)
            if (winOn) stretch(edge, 160, if (c and 0x40 != 0) 0x1C00 else 0x1800, -wx, winLine)
        }
        if (winOn) winLine++
        if (c and 2 == 0) return
        // Sprites: ten a line at most, the leftmost (then the first) on top.
        val tall = c and 4 != 0; val h = if (tall) 16 else 8
        var n = 0
        for (i in 0 until 40) { val sy = (oam[i * 4].toInt() and 0xFF) - 16; if (y >= sy && y < sy + h) {
            // Kept in drawing order: the rightmost first, of equals the later one first.
            val px = oam[i * 4 + 1].toInt() and 0xFF; var k = n
            while (k > 0 && (oam[seen[k - 1] * 4 + 1].toInt() and 0xFF) <= px) { seen[k] = seen[k - 1]; k-- }
            seen[k] = i; if (++n == 10) break } }
        for (o in 0 until n) { val i = seen[o]
            val sy = (oam[i * 4].toInt() and 0xFF) - 16; val sx = (oam[i * 4 + 1].toInt() and 0xFF) - 8
            var t = oam[i * 4 + 2].toInt() and 0xFF; val f = oam[i * 4 + 3].toInt()
            var ty = y - sy; if (f and 0x40 != 0) ty = h - 1 - ty
            if (tall) { t = t and 0xFE; if (ty >= 8) { t++; ty -= 8 } }
            val pal = io[if (f and 0x10 != 0) 0x49 else 0x48]
            for (k in 0 until 8) {
                val x = sx + k; if (x !in 0 until 160) continue
                val ci = tilePixel(t, if (f and 0x20 != 0) 7 - k else k, ty, true)
                if (ci == 0 || (f and 0x80 != 0 && bgIndex[x] != 0)) continue
                screen[row + x] = ((pal shr (ci * 2)) and 3).toByte()
            }
        }
    }

    /** A line on a Game Boy Color: every tile has its own palette, bank and flips, and sprites go by their number. */
    private fun drawColorLine(y: Int) {
        val c = io[0x40]; val row = y * 160; val low = c and 0x10 != 0
        val wx = io[0x4B] - 7; val winOn = c and 0x20 != 0 && y >= io[0x4A] && wx < 160
        fun stretch(from: Int, to: Int, map: Int, x0: Int, py: Int) {
            var x = from
            while (x < to) {
                val sx = (x + x0) and 0xFF; val at = map + (py shr 3) * 32 + (sx shr 3)
                val t = vram[at].toInt() and 0xFF; val f = vram[at + 0x2000].toInt() and 0xFF
                val ty = if (f and 0x40 != 0) 7 - (py and 7) else py and 7
                val base = (if (low) t * 16 else 0x1000 + t.toByte() * 16) + ty * 2 + (if (f and 8 != 0) 0x2000 else 0)
                val l = vram[base].toInt(); val h = vram[base + 1].toInt(); val pal = (f and 7) * 4
                var k = sx and 7
                while (k < 8 && x < to) { val b = if (f and 0x20 != 0) k else 7 - k; val ci = ((l shr b) and 1) or (((h shr b) and 1) shl 1)
                    bgIndex[x] = ci or (f and 0x80); colors[row + x] = inks[pal + ci]; k++; x++ }
            }
        }
        val edge = if (winOn) maxOf(0, wx) else 160
        stretch(0, edge, if (c and 0x08 != 0) 0x1C00 else 0x1800, io[0x43], (y + io[0x42]) and 0xFF)
        if (winOn) { stretch(edge, 160, if (c and 0x40 != 0) 0x1C00 else 0x1800, -wx, winLine); winLine++ }
        if (c and 2 == 0) return
        val tall = c and 4 != 0; val h = if (tall) 16 else 8
        var n = 0
        for (i in 0 until 40) { val sy = (oam[i * 4].toInt() and 0xFF) - 16; if (y >= sy && y < sy + h) { seen[n] = i; if (++n == 10) break } }
        // Bit 0 off: sprites always on top.
        val master = c and 1 != 0
        for (o in n - 1 downTo 0) { val i = seen[o]
            val sy = (oam[i * 4].toInt() and 0xFF) - 16; val sx = (oam[i * 4 + 1].toInt() and 0xFF) - 8
            var t = oam[i * 4 + 2].toInt() and 0xFF; val f = oam[i * 4 + 3].toInt()
            var ty = y - sy; if (f and 0x40 != 0) ty = h - 1 - ty
            if (tall) { t = t and 0xFE; if (ty >= 8) { t++; ty -= 8 } }
            val base = t * 16 + ty * 2 + (if (f and 8 != 0) 0x2000 else 0); val l = vram[base].toInt(); val hb = vram[base + 1].toInt()
            for (k in 0 until 8) {
                val x = sx + k; if (x < 0 || x >= 160) continue
                val b = if (f and 0x20 != 0) k else 7 - k; val ci = ((l shr b) and 1) or (((hb shr b) and 1) shl 1)
                if (ci == 0 || master && bgIndex[x] and 3 != 0 && (f and 0x80 != 0 || bgIndex[x] and 0x80 != 0)) continue
                colors[row + x] = inks[32 + (f and 7) * 4 + ci]
            }
        }
    }

    // ----- processor -----
    // As a Super Game Boy, or a plain one, hands over to the game.
    private val g = if (color) intArrayOf(0x00, 0x00, 0xFF, 0x56, 0x00, 0x0D, 0, 0x11) else if (superGb) intArrayOf(0x00, 0x14, 0x00, 0x00, 0xC0, 0x60, 0, 0x01) else intArrayOf(0x00, 0x13, 0x00, 0xD8, 0x01, 0x4D, 0, 0x01)  // B C D E H L - A
    // F as each hands over (Pan Docs): plain Z H C (H and C as the header checksum is never 0 in a game), Color Z, Super
    // Game Boy none. LSDj reads it: with none it thinks it's on a Super Game Boy and plays 2.4 % low and slow for its clock.
    private var fz = !superGb || color; private var fn = false; private var fh = !superGb && !color; private var fc = !superGb && !color
    private var pc = 0x100; private var sp = 0xFFFE
    private var ime = false; private var imeNext = false; private var halted = false
    /** It ran into an instruction that doesn't exist: a bad read, or not a game. */
    var stuck = false; private set
    init { io[0x40] = 0x91; io[0x47] = 0xFC; io[0x41] = 0x00; remap() }

    internal val a get() = g[7]
    internal val flags get() = (if (fz) 0x80 else 0) or (if (fn) 0x40 else 0) or (if (fh) 0x20 else 0) or (if (fc) 0x10 else 0)
    private fun pair(n: Int) = (g[n * 2] shl 8) or g[n * 2 + 1]
    private fun pair(n: Int, v: Int) { g[n * 2] = (v shr 8) and 0xFF; g[n * 2 + 1] = v and 0xFF }
    private fun hl() = pair(2)
    private fun next(): Int { val v = read(pc); pc = (pc + 1) and 0xFFFF; return v }
    private fun next16(): Int { val l = next(); return l or (next() shl 8) }
    private fun r8(n: Int) = if (n == 6) read(hl()) else g[n]
    private fun r8(n: Int, v: Int) { if (n == 6) write(hl(), v) else g[n] = v and 0xFF }
    private fun push(v: Int) { sp = (sp - 1) and 0xFFFF; write(sp, v shr 8); sp = (sp - 1) and 0xFFFF; write(sp, v and 0xFF) }
    private fun pop(): Int { val l = read(sp); sp = (sp + 1) and 0xFFFF; val h = read(sp); sp = (sp + 1) and 0xFFFF; return l or (h shl 8) }
    private fun cond(n: Int) = when (n) { 0 -> !fz; 1 -> fz; 2 -> !fc; else -> fc }

    private fun alu(op: Int, v: Int) {
        val x = g[7]
        when (op) {
            0, 1 -> { val c = if (op == 1 && fc) 1 else 0; val r = x + v + c; fh = (x and 15) + (v and 15) + c > 15; fc = r > 255; g[7] = r and 255; fz = g[7] == 0; fn = false }
            2, 3, 7 -> { val c = if (op == 3 && fc) 1 else 0; val r = x - v - c; fh = (x and 15) - (v and 15) - c < 0; fc = r < 0; fz = r and 255 == 0; fn = true; if (op != 7) g[7] = r and 255 }
            4 -> { g[7] = x and v; fz = g[7] == 0; fn = false; fh = true; fc = false }
            5 -> { g[7] = x xor v; fz = g[7] == 0; fn = false; fh = false; fc = false }
            6 -> { g[7] = x or v; fz = g[7] == 0; fn = false; fh = false; fc = false }
        }
    }
    private fun spPlus(): Int { val v = next(); fz = false; fn = false; fh = (sp and 15) + (v and 15) > 15; fc = (sp and 255) + v > 255; return (sp + v.toByte()) and 0xFFFF }

    /** One instruction (or an interrupt, or a wait for one). */
    fun step() {
        val asked = ie and iff and 0x1F
        if (asked != 0) {
            halted = false
            if (ime) {
                val n = Integer.numberOfTrailingZeros(asked)
                iff = iff and (1 shl n).inv(); ime = false; push(pc); pc = 0x40 + n * 8; tick(20); return
            }
        }
        if (halted) { tick(quiet()); return }
        if (imeNext) { ime = true; imeNext = false }
        val n = run(next()) + stall; stall = 0; tick(n)
    }

    private fun run(op: Int): Int {
        when (op shr 6) {
            1 -> { if (op == 0x76) { halted = true; return 4 }; r8((op shr 3) and 7, r8(op and 7)); return if (op and 7 == 6 || (op shr 3) and 7 == 6) 8 else 4 }
            2 -> { alu((op shr 3) and 7, r8(op and 7)); return if (op and 7 == 6) 8 else 4 }
        }
        val y = (op shr 3) and 7
        if (op < 0x40) when (op and 7) {
            0 -> return when (y) {
                0 -> 4
                1 -> { val a = next16(); write(a, sp and 0xFF); write((a + 1) and 0xFFFF, sp shr 8); 20 }
                // STOP: on a Color it changes speed when that was asked for.
                2 -> { next(); if (color && io[0x4D] and 1 != 0) { hear(); fast = !fast; io[0x4D] = 0; div = 0; apu?.divReset() }; 4 }
                3 -> { val d = next().toByte(); pc = (pc + d) and 0xFFFF; 12 }
                else -> { val d = next().toByte(); if (cond(y - 4)) { pc = (pc + d) and 0xFFFF; 12 } else 8 }
            }
            1 -> {
                val p = y shr 1
                if (y and 1 == 0) { val v = next16(); if (p == 3) sp = v else pair(p, v); return 12 }
                val x = hl(); val v = if (p == 3) sp else pair(p)
                fn = false; fh = (x and 0xFFF) + (v and 0xFFF) > 0xFFF; fc = x + v > 0xFFFF; pair(2, (x + v) and 0xFFFF); return 8
            }
            2 -> {
                val at = when (y shr 1) { 0 -> pair(0); 1 -> pair(1); 2 -> hl().also { pair(2, (it + 1) and 0xFFFF) }; else -> hl().also { pair(2, (it - 1) and 0xFFFF) } }
                if (y and 1 == 0) write(at, g[7]) else g[7] = read(at); return 8
            }
            3 -> { val p = y shr 1; val d = if (y and 1 == 0) 1 else -1; if (p == 3) sp = (sp + d) and 0xFFFF else pair(p, (pair(p) + d) and 0xFFFF); return 8 }
            4 -> { val v = (r8(y) + 1) and 255; r8(y, v); fz = v == 0; fn = false; fh = v and 15 == 0; return if (y == 6) 12 else 4 }
            5 -> { val v = (r8(y) - 1) and 255; r8(y, v); fz = v == 0; fn = true; fh = v and 15 == 15; return if (y == 6) 12 else 4 }
            6 -> { r8(y, next()); return if (y == 6) 12 else 8 }
            else -> {
                val x = g[7]
                when (y) {
                    0 -> { fc = x and 0x80 != 0; g[7] = ((x shl 1) or (x shr 7)) and 255; fz = false; fn = false; fh = false }
                    1 -> { fc = x and 1 != 0; g[7] = ((x shr 1) or (x shl 7)) and 255; fz = false; fn = false; fh = false }
                    2 -> { val c = if (fc) 1 else 0; fc = x and 0x80 != 0; g[7] = ((x shl 1) or c) and 255; fz = false; fn = false; fh = false }
                    3 -> { val c = if (fc) 0x80 else 0; fc = x and 1 != 0; g[7] = (x shr 1) or c; fz = false; fn = false; fh = false }
                    4 -> {
                        var v = x
                        if (!fn) { if (fh || v and 15 > 9) v += 6; if (fc || x > 0x99) { v += 0x60; fc = true } } else { if (fh) v -= 6; if (fc) v -= 0x60 }
                        g[7] = v and 255; fz = g[7] == 0; fh = false
                    }
                    5 -> { g[7] = x.inv() and 255; fn = true; fh = true }
                    6 -> { fc = true; fn = false; fh = false }
                    else -> { fc = !fc; fn = false; fh = false }
                }
                return 4
            }
        }
        when (op) {
            0xC0, 0xC8, 0xD0, 0xD8 -> { if (cond(y)) { pc = pop(); return 20 }; return 8 }
            0xE0 -> { write(0xFF00 + next(), g[7]); return 12 }
            0xF0 -> { g[7] = read(0xFF00 + next()); return 12 }
            0xE8 -> { sp = spPlus(); return 16 }
            0xF8 -> { pair(2, spPlus()); return 12 }
            0xC1, 0xD1, 0xE1 -> { pair(y shr 1, pop()); return 12 }
            0xF1 -> { val v = pop(); g[7] = v shr 8; fz = v and 0x80 != 0; fn = v and 0x40 != 0; fh = v and 0x20 != 0; fc = v and 0x10 != 0; return 12 }
            0xC9 -> { pc = pop(); return 16 }
            0xD9 -> { pc = pop(); ime = true; return 16 }
            0xE9 -> { pc = hl(); return 4 }
            0xF9 -> { sp = hl(); return 8 }
            0xC2, 0xCA, 0xD2, 0xDA -> { val a = next16(); if (cond(y)) { pc = a; return 16 }; return 12 }
            0xE2 -> { write(0xFF00 + g[1], g[7]); return 8 }
            0xF2 -> { g[7] = read(0xFF00 + g[1]); return 8 }
            0xEA -> { write(next16(), g[7]); return 16 }
            0xFA -> { g[7] = read(next16()); return 16 }
            0xC3 -> { pc = next16(); return 16 }
            0xCB -> return bitOp(next())
            0xF3 -> { ime = false; imeNext = false; return 4 }
            0xFB -> { imeNext = true; return 4 }
            0xC4, 0xCC, 0xD4, 0xDC -> { val a = next16(); if (cond(y)) { push(pc); pc = a; return 24 }; return 12 }
            0xCD -> { val a = next16(); push(pc); pc = a; return 24 }
            0xC5, 0xD5, 0xE5 -> { push(pair(y shr 1)); return 16 }
            0xF5 -> { push((g[7] shl 8) or flags); return 16 }
            0xC6, 0xCE, 0xD6, 0xDE, 0xE6, 0xEE, 0xF6, 0xFE -> { alu(y, next()); return 8 }
            0xC7, 0xCF, 0xD7, 0xDF, 0xE7, 0xEF, 0xF7, 0xFF -> { push(pc); pc = op and 0x38; return 16 }
        }
        stuck = true; return 4
    }

    private fun bitOp(op: Int): Int {
        val n = op and 7; val y = (op shr 3) and 7; val x = r8(n)
        when (op shr 6) {
            1 -> { fz = x and (1 shl y) == 0; fn = false; fh = true; return if (n == 6) 12 else 8 }
            2 -> { r8(n, x and (1 shl y).inv()); return if (n == 6) 16 else 8 }
            3 -> { r8(n, x or (1 shl y)); return if (n == 6) 16 else 8 }
        }
        val c = if (fc) 1 else 0
        val v = when (y) {
            0 -> { fc = x and 0x80 != 0; (x shl 1) or (x shr 7) }
            1 -> { fc = x and 1 != 0; (x shr 1) or (x shl 7) }
            2 -> { fc = x and 0x80 != 0; (x shl 1) or c }
            3 -> { fc = x and 1 != 0; (x shr 1) or (c shl 7) }
            4 -> { fc = x and 0x80 != 0; x shl 1 }
            5 -> { fc = x and 1 != 0; (x shr 1) or (x and 0x80) }
            6 -> { fc = false; (x shl 4) or (x shr 4) }
            else -> { fc = x and 1 != 0; x shr 1 }
        } and 255
        r8(n, v); fz = v == 0; fn = false; fh = false
        return if (n == 6) 16 else 8
    }
}
