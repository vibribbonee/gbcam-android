package dev.vibribbonee.camdump

/**
 * The borders of a Game Boy Player start-up disc, read from the user's own disc image (a plain .iso or a .ciso;
 * never shipped with the app). On the disc a language archive (`binary_xx.arc`, Yaz0-packed RARC) holds them as
 * GameCube textures: each big design in four CMPR parts (top and bottom 608 × 112, left and right 112 × 224) that
 * go around the TV picture, and a few small ones that repeat. Here they're put together at 608 × 448 and halved to
 * [W] × [H], with the Game Boy Advance's 240 × 160 screen in the middle in black: a Game Boy picture sits in it
 * unstretched, or stretched to fill it.
 */
object PlayerBorders {
    const val W = 304
    const val H = 224
    const val SCREEN_W = 240
    const val SCREEN_H = 160

    /** Reads [n] bytes at [at]; fewer only past the end. */
    fun interface Reader { fun read(at: Long, n: Int): ByteArray }

    class Found(val name: String, val picture: IntArray)

    private fun u32(b: ByteArray, o: Int) = ((b[o].toInt() and 255) shl 24) or ((b[o + 1].toInt() and 255) shl 16) or ((b[o + 2].toInt() and 255) shl 8) or (b[o + 3].toInt() and 255)
    private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 255) shl 8) or (b[o + 1].toInt() and 255)
    private fun le32(b: ByteArray, o: Int) = (b[o].toInt() and 255) or ((b[o + 1].toInt() and 255) shl 8) or ((b[o + 2].toInt() and 255) shl 16) or ((b[o + 3].toInt() and 255) shl 24)

    /** Whether [head] (the file's first 0x40 bytes or more) is a GameCube disc image, plain or CISO. */
    fun isDisc(head: ByteArray): Boolean = head.size >= 0x20 && (String(head, 0, 4, Charsets.ISO_8859_1) == "CISO" || u32(head, 0x1C) == 0xC2339F3D.toInt())

    /** The disc itself, through a CISO's block map when it is one. */
    private fun disc(file: Reader): Reader {
        val head = file.read(0, 0x8000)
        if (String(head, 0, 4, Charsets.ISO_8859_1) != "CISO") return file
        val block = le32(head, 4).toLong()
        val at = LongArray(0x8000 - 8) { -1 }; var k = 0L
        for (i in at.indices) if (head[8 + i].toInt() != 0) at[i] = 0x8000 + k++ * block
        return Reader { o, n ->
            val out = ByteArray(n); var done = 0
            while (done < n) {
                val pos = o + done; val b = (pos / block).toInt(); val q = (pos % block).toInt(); val c = minOf(n - done, (block - q).toInt())
                val src = at.getOrNull(b) ?: -1L
                if (src >= 0) file.read(src + q, c).copyInto(out, done)
                done += c
            }
            out
        }
    }

    /** The disc's files by path, as (offset, size). */
    private fun files(d: Reader): Map<String, Pair<Long, Int>> {
        val h = d.read(0, 0x440)
        if (u32(h, 0x1C) != 0xC2339F3D.toInt()) return emptyMap()
        val fst = u32(h, 0x424).toLong() and 0xFFFFFFFFL; val size = u32(h, 0x428)
        if (size <= 12 || size > 4 shl 20) return emptyMap()
        val t = d.read(fst, size); val n = u32(t, 8); val names = n * 12
        if (n <= 0 || names > t.size) return emptyMap()
        val out = HashMap<String, Pair<Long, Int>>()
        val dirs = ArrayList<Pair<String, Int>>()
        for (i in 1 until n) {
            val a = u32(t, i * 12); val o = u32(t, i * 12 + 4); val l = u32(t, i * 12 + 8)
            val s = names + (a and 0xFFFFFF); var e = s; while (e < t.size && t[e].toInt() != 0) e++
            val name = String(t, s, e - s, Charsets.ISO_8859_1)
            while (dirs.isNotEmpty() && i >= dirs.last().second) dirs.removeAt(dirs.size - 1)
            val path = (dirs.map { it.first } + name).joinToString("/")
            if (a ushr 24 != 0) dirs += name to l else out[path] = (o.toLong() and 0xFFFFFFFFL) to l
        }
        return out
    }

    internal fun yaz0(d: ByteArray): ByteArray {
        if (String(d, 0, 4, Charsets.ISO_8859_1) != "Yaz0") return d
        val n = u32(d, 4); val o = ByteArray(n); var p = 16; var q = 0
        while (q < n) {
            val c = d[p++].toInt() and 255
            for (b in 0 until 8) {
                if (q >= n) break
                if (c and (0x80 shr b) != 0) o[q++] = d[p++]
                else {
                    val a = d[p].toInt() and 255; val e = d[p + 1].toInt() and 255; p += 2
                    val dist = ((a and 15) shl 8 or e) + 1
                    val l = if (a shr 4 == 0) (d[p++].toInt() and 255) + 18 else (a shr 4) + 2
                    repeat(l) { if (q < n) { o[q] = o[q - dist]; q++ } }
                }
            }
        }
        return o
    }

    /** The files in a RARC archive, by name (no folders). */
    internal fun rarc(d: ByteArray): Map<String, ByteArray> {
        if (String(d, 0, 4, Charsets.ISO_8859_1) != "RARC") return emptyMap()
        val data = u32(d, 0x0C) + 0x20; val files = u32(d, 0x2C) + 0x20; val fileCount = u32(d, 0x28); val strings = u32(d, 0x34) + 0x20
        val out = HashMap<String, ByteArray>()
        for (k in 0 until fileCount) {
            val e = files + k * 20
            if ((d[e + 4].toInt() and 2) != 0) continue
            val s = strings + u16(d, e + 6); var z = s; while (d[z].toInt() != 0) z++
            val off = data + u32(d, e + 8); val sz = u32(d, e + 12)
            if (off >= 0 && off + sz <= d.size) out[String(d, s, z - s, Charsets.ISO_8859_1)] = d.copyOfRange(off, off + sz)
        }
        return out
    }

    private fun c565(v: Int): Int { val r = v shr 11; val g = (v shr 5) and 63; val b = v and 31
        return (0xFF shl 24) or ((r shl 3 or (r shr 2)) shl 16) or ((g shl 2 or (g shr 4)) shl 8) or (b shl 3 or (b shr 2)) }
    private fun mix(a: Int, b: Int, wa: Int, wb: Int): Int {
        fun ch(s: Int) = (((a shr s) and 255) * wa + ((b shr s) and 255) * wb) / (wa + wb)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** A BTI texture as ARGB, when it's CMPR (the only kind the borders use); null otherwise. */
    internal fun bti(b: ByteArray): Triple<Int, Int, IntArray>? {
        if (b.size < 0x20 || b[0].toInt() != 0x0E) return null
        val w = u16(b, 2); val h = u16(b, 4); var p = u32(b, 0x1C).takeIf { it in 0x20 until b.size } ?: 0x20
        if (w <= 0 || h <= 0 || p + (w + 7) / 8 * ((h + 7) / 8) * 32 > b.size) return null
        val px = IntArray(w * h)
        for (by in 0 until h step 8) for (bx in 0 until w step 8) for (sub in 0 until 4) {
            val sy = by + sub / 2 * 4; val sx = bx + sub % 2 * 4
            val a = u16(b, p); val c = u16(b, p + 2); val bits = u32(b, p + 4); p += 8
            val ca = c565(a); val cc = c565(c)
            val t = if (a > c) intArrayOf(ca, cc, mix(ca, cc, 2, 1), mix(ca, cc, 1, 2)) else intArrayOf(ca, cc, mix(ca, cc, 1, 1), 0)
            for (i in 0 until 16) { val y = sy + i / 4; val x = sx + i % 4
                if (y < h && x < w) px[y * w + x] = t[(bits ushr (30 - 2 * i)) and 3] }
        }
        return Triple(w, h, px)
    }

    /** "back_planets" → "Planets". */
    private fun title(base: String) = base.removePrefix("back_").replace('_', ' ').replaceFirstChar { it.uppercase() }

    /** Every border on the disc, in its order. */
    fun find(file: Reader): List<Found> {
        val d = disc(file)
        val arc = files(d).entries.filter { it.key.substringAfterLast('/').let { n -> n.startsWith("binary_") && n.endsWith(".arc") } }
            .sortedBy { if (it.key.endsWith("_uk.arc") || it.key.endsWith("_us.arc")) 0 else 1 }.firstOrNull() ?: return emptyList()
        val tex = rarc(yaz0(d.read(arc.value.first, arc.value.second))).filterKeys { it.startsWith("back_") && it.endsWith(".bti") }
            .mapNotNull { (k, v) -> bti(v)?.let { k.removeSuffix(".bti") to it } }.toMap()
        val out = ArrayList<Found>()
        // The big ones: four parts each.
        tex.keys.filter { it.endsWith("_1") }.map { it.removeSuffix("_1") }.sorted().forEach { base ->
            val parts = (1..4).map { tex["${base}_$it"] ?: return@forEach }
            if (parts[0].first != 608 || parts[2].second != 224) return@forEach
            out += Found(title(base), half(assemble(parts)))
        }
        // The small ones repeat across the whole screen.
        tex.filterKeys { k -> !k.matches(Regex(".*_\\d$")) && !k.contains("logo") && !k.contains("agb") }.toSortedMap().forEach { (k, t) ->
            val (w, h, px) = t
            if (w < 32 || h < 32) return@forEach
            out += Found(title(k), half(IntArray(608 * 448) { i -> px[(i / 608 % h) * w + i % 608 % w] }))
        }
        return out
    }

    /**
     * Top, bottom, left and right around the picture. Some designs keep their sides (or top and bottom) the other
     * way round: the way their edges line up best wins.
     */
    private fun assemble(parts: List<Triple<Int, Int, IntArray>>): IntArray {
        fun diff(a: Int, b: Int) = kotlin.math.abs((a shr 16 and 255) - (b shr 16 and 255)) + kotlin.math.abs((a shr 8 and 255) - (b shr 8 and 255)) + kotlin.math.abs((a and 255) - (b and 255))
        fun score(top: IntArray, bottom: IntArray, left: IntArray, right: IntArray): Long {
            var s = 0L
            for (x in 0 until 112) {
                s += diff(top[111 * 608 + x], left[x]) + diff(top[111 * 608 + 496 + x], right[x])
                s += diff(bottom[x], left[223 * 112 + x]) + diff(bottom[496 + x], right[223 * 112 + x])
            }
            return s
        }
        val (t, b, l, r) = parts.map { it.third }
        val best = listOf(listOf(t, b, l, r), listOf(t, b, r, l), listOf(b, t, l, r), listOf(b, t, r, l)).minBy { score(it[0], it[1], it[2], it[3]) }
        val out = IntArray(608 * 448) { 0xFF000000.toInt() }
        best[0].copyInto(out, 0)
        best[1].copyInto(out, 336 * 608)
        for (y in 0 until 224) { best[2].copyInto(out, (112 + y) * 608, y * 112, y * 112 + 112); best[3].copyInto(out, (112 + y) * 608 + 496, y * 112, y * 112 + 112) }
        return out
    }

    /** 608 × 448 halved (each pixel the mean of four), the screen black in the middle. */
    private fun half(px: IntArray): IntArray = IntArray(W * H) { i ->
        val x = i % W; val y = i / W
        if (x in (W - SCREEN_W) / 2 until (W + SCREEN_W) / 2 && y in (H - SCREEN_H) / 2 until (H + SCREEN_H) / 2) return@IntArray 0xFF000000.toInt()
        val a = px[y * 2 * 608 + x * 2]; val b = px[y * 2 * 608 + x * 2 + 1]; val c = px[(y * 2 + 1) * 608 + x * 2]; val d = px[(y * 2 + 1) * 608 + x * 2 + 1]
        fun ch(s: Int) = ((a shr s and 255) + (b shr s and 255) + (c shr s and 255) + (d shr s and 255)) / 4
        (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
