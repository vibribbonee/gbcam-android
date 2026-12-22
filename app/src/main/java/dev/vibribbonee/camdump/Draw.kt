package dev.vibribbonee.camdump

/**
 * Drawing on a photo in its four shades (0 = lightest … 3 = darkest), like the camera's own Paint: a pen in three
 * sizes, a fill, stamps, and mirror tricks. Works on a copy of the photo's pixels; [DrawDialog] keeps the result.
 */
object Draw {
    enum class Tool(val label: String) { PEN("Pen"), FILL("Fill"), STAMP("Stamp"), TEXT("Text") }

    /**
     * [text] in GBCam's own 5 × 7 letters as a stamp in [shade] (letters it hasn't got are left as a gap), with a
     * one-pixel edge in the opposite shade when [outline], so it reads on any part of a photo.
     */
    fun textStamp(text: String, shade: Int, outline: Boolean, font: Map<Int, PxGlyph>? = null, emojiMax: Int = Int.MAX_VALUE): Stamp? {
        // Our 5×7 unless another font (the camera's own lettering, [CartFont.glyphs]) is given.
        val glyphs = font ?: PixelFont.glyphs.mapValues { (_, b) -> PxGlyph(PixelFont.W, PixelFont.H, b, PixelFont.ADVANCE) }
        val lineH = glyphs.values.maxOf { it.h }
        // Emoji with no drawing of ours are drawn from the phone's emoji font ([EmojiPixels]), a little taller than
        // the letters (twice the 5×7), letters sitting on the same bottom line.
        val emojiH = minOf(emojiMax, if (lineH < 12) 2 * lineH else lineH)
        class Piece(val g: PxGlyph?, val shades: IntArray?, val w: Int, val adv: Int)
        val pieces = EmojiPixels.graphemes(text).map { gr ->
            val c = gr.codePointAt(0); val one = gr.codePointCount(0, gr.length) == 1
            val key = if (glyphs.containsKey(c)) c else Character.toUpperCase(c)
            when {
                one && glyphs.containsKey(key) -> glyphs.getValue(key).let { Piece(it, null, it.w, it.adv) }
                EmojiPixels.isEmoji(gr) -> EmojiPixels.render(gr, emojiH)?.let { Piece(null, it, emojiH, emojiH + 1) }
                else -> null
            } ?: Piece(null, null, 0, glyphs[' '.code]?.adv ?: PixelFont.ADVANCE)
        }
        if (pieces.isEmpty()) return null
        val m = if (outline) 1 else 0
        val tall = if (pieces.any { it.shades != null }) maxOf(lineH, emojiH) else lineH
        val w = maxOf(1, pieces.sumOf { it.adv } - (pieces.last().adv - pieces.last().w)) + 2 * m; val h = tall + 2 * m
        val out = IntArray(w * h) { -1 }; var at = m
        pieces.forEach { p ->
            // Letters on one line, its middle on the emoji's.
            p.g?.let { g -> val top = m + (tall - lineH) / 2 + lineH - g.h; for (y in 0 until g.h) for (x in 0 until g.w) if (g[x, y] && at + x < w) out[(top + y) * w + at + x] = shade }
            p.shades?.let { e -> val top = m + tall - emojiH; for (i in e.indices) if (e[i] >= 0 && at + i % emojiH < w) out[(top + i / emojiH) * w + at + i % emojiH] = e[i] }
            at += p.adv
        }
        val edge = if (shade >= 2) 0 else 3
        return Stamp(w, h, IntArray(w * h) { i -> val x = i % w; val y = i / w
            when {
                out[i] >= 0 -> out[i]
                outline && (-1..1).any { dy -> (-1..1).any { dx -> val a = x + dx; val b = y + dy; a in 0 until w && b in 0 until h && out[b * w + a] >= 0 } } -> edge
                else -> -1
            } })
    }

    /**
     * What's being drawn: a photo's pixels, or a border's with the screen's place ([hole]) kept clear, where a photo
     * shows. [keep] takes the result.
     */
    class Job(val w: Int, val h: Int, val px: ByteArray, val title: String, val keepLabel: String, val hole: android.graphics.Rect? = null, val keep: (ByteArray) -> Unit)

    /** [hole] back to the lightest shade (nothing is drawn where the screen goes). */
    fun clear(px: ByteArray, w: Int, hole: android.graphics.Rect?): ByteArray = if (hole == null) px else clear(px, w, hole.left, hole.top, hole.right, hole.bottom)
    fun clear(px: ByteArray, w: Int, left: Int, top: Int, right: Int, bottom: Int): ByteArray {
        for (y in top until bottom) for (x in left until right) px[y * w + x] = 0
        return px
    }

    /** A stamp's shades, -1 where the photo shows through. */
    class Stamp(val w: Int, val h: Int, val px: IntArray)

    /** A square of [size] around (x, y). */
    fun dot(px: ByteArray, w: Int, h: Int, x: Int, y: Int, size: Int, shade: Int) {
        val o = (size - 1) / 2
        for (dy in 0 until size) for (dx in 0 until size) {
            val a = x - o + dx; val b = y - o + dy
            if (a in 0 until w && b in 0 until h) px[b * w + a] = shade.toByte()
        }
    }

    /** A pen stroke from (x0, y0) to (x1, y1), no gaps however fast the finger moved. */
    fun line(px: ByteArray, w: Int, h: Int, x0: Int, y0: Int, x1: Int, y1: Int, size: Int, shade: Int): ByteArray {
        var x = x0; var y = y0
        val dx = kotlin.math.abs(x1 - x0); val dy = -kotlin.math.abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1; val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            dot(px, w, h, x, y, size, shade)
            if (x == x1 && y == y1) break
            val e2 = 2 * err
            if (e2 >= dy) { err += dy; x += sx }
            if (e2 <= dx) { err += dx; y += sy }
        }
        return px
    }

    /** Everything of the same shade joined to (x, y) side by side becomes [shade]. */
    fun fill(px: ByteArray, w: Int, h: Int, x: Int, y: Int, shade: Int): ByteArray {
        if (x !in 0 until w || y !in 0 until h) return px
        val from = px[y * w + x]; val to = shade.toByte()
        if (from == to) return px
        val stack = IntArray(w * h); var n = 0
        stack[n++] = y * w + x; px[y * w + x] = to
        while (n > 0) {
            val i = stack[--n]; val a = i % w; val b = i / w
            fun go(j: Int) { if (px[j] == from) { px[j] = to; stack[n++] = j } }
            if (a > 0) go(i - 1); if (a < w - 1) go(i + 1); if (b > 0) go(i - w); if (b < h - 1) go(i + w)
        }
        return px
    }

    /** [s] centred on (x, y), each of its pixels [scale] × [scale]. */
    fun stamp(px: ByteArray, w: Int, h: Int, s: Stamp, x: Int, y: Int, scale: Int = 1): ByteArray {
        val l = x - s.w * scale / 2; val t = y - s.h * scale / 2
        for (j in 0 until s.h * scale) for (i in 0 until s.w * scale) {
            val v = s.px[j / scale * s.w + i / scale]; val a = l + i; val b = t + j
            if (v >= 0 && a in 0 until w && b in 0 until h) px[b * w + a] = v.toByte()
        }
        return px
    }

    /** The left half mirrored onto the right ([across]), or the top half onto the bottom. */
    fun mirror(px: ByteArray, w: Int, h: Int, across: Boolean): ByteArray {
        if (across) for (y in 0 until h) for (x in 0 until w / 2) px[y * w + w - 1 - x] = px[y * w + x]
        else for (y in 0 until h / 2) for (x in 0 until w) px[(h - 1 - y) * w + x] = px[y * w + x]
        return px
    }

    /** The lightest shade reachable from the edge shows the photo through; enclosed light parts (eye whites) stay. */
    fun seeThrough(w: Int, h: Int, shades: IntArray): IntArray {
        val out = shades.copyOf(); val stack = IntArray(w * h); var n = 0
        fun go(i: Int) { if (out[i] == 0) { out[i] = -1; stack[n++] = i } }
        for (x in 0 until w) { go(x); go((h - 1) * w + x) }
        for (y in 0 until h) { go(y * w); go(y * w + w - 1) }
        while (n > 0) {
            val i = stack[--n]; val a = i % w; val b = i / w
            if (a > 0) go(i - 1); if (a < w - 1) go(i + 1); if (b > 0) go(i - w); if (b < h - 1) go(i + w)
        }
        return out
    }

    /** Rows of '.' (see-through) and '0'…'3'. */
    private fun parse(vararg rows: String) = Stamp(rows[0].length, rows.size, IntArray(rows.size * rows[0].length) { i ->
        rows[i / rows[0].length][i % rows[0].length].let { if (it == '.') -1 else it - '0' } })

    /** GBCam's own stamps, always there; the camera's own come first once read off a cartridge ([CartStamps]). */
    val OWN: List<Stamp> = listOf(
        parse(".33...33.", "3223.3223", "322232223", "322222223", ".3222223.", "..32223..", "...323...", "....3....", "........."),
        parse("....3....", "...313...", "..31113..", "333111333", ".3111113.", "..31113..", ".311.113.", ".31...13.", ".3.....3."),
        parse("..33333..", ".3000003.", "303000303", "303000303", "300000003", "303000303", "300333003", ".3000003.", "..33333.."),
        parse("3...3...3", ".3..3..3.", "...333...", "..31113..", "333111333", "..31113..", "...333...", ".3..3..3.", "3...3...3"),
        parse("....3333.", "....3..3.", "....3..3.", "....3..3.", "....3..3.", "..333333.", ".3333.333", "..33...33", "........."),
        parse("..33.33..", ".3113113.", "..32223..", ".3122213.", ".3112113.", "..33.33..", "....3....", "...33....", "....3...."),
        parse(".....33..", "....33...", "...33....", "..333333.", ".....33..", "....33...", "...33....", "..3......", "........."),
        parse("3.......3", "33.....33", "313333313", "300000003", "303000303", "300030003", "300303003", ".3000003.", "..33333.."),
    )
}

/**
 * The Game Boy Camera's own stamps, out of the user's own cartridge or ROM file (never shipped): bank 0x2C holds
 * them as one picture 32 tiles wide, eight 32-pixel columns of face parts. Each column is cut where it has an
 * empty row. Kept in the app's files only.
 */
object CartStamps {
    const val BANK = 0x2C
    private const val ROWS = 128
    private const val FILE = "stamps.bin"

    fun find(bank: ByteArray): List<Draw.Stamp> {
        if (bank.size < 0x4000) return emptyList()
        val w = 256
        val px = IntArray(w * ROWS)
        for (t in 0 until 32 * ROWS / 8) for (r in 0 until 8) {
            val lo = bank[t * 16 + r * 2].toInt(); val hi = bank[t * 16 + r * 2 + 1].toInt()
            for (c in 0 until 8) px[(t / 32 * 8 + r) * w + t % 32 * 8 + c] = ((lo shr (7 - c)) and 1) or (((hi shr (7 - c)) and 1) shl 1)
        }
        val out = ArrayList<Draw.Stamp>()
        for (col in 0 until 8) {
            val x0 = col * 32
            fun empty(y: Int) = (x0 until x0 + 32).all { px[y * w + it] == 0 }
            var y = 0
            while (y < ROWS) {
                if (empty(y)) { y++; continue }
                val top = y; while (y < ROWS && !empty(y)) y++
                val l = (x0 until x0 + 32).first { x -> (top until y).any { px[it * w + x] != 0 } }
                val r = (x0 until x0 + 32).last { x -> (top until y).any { px[it * w + x] != 0 } }
                val sw = r - l + 1; val sh = y - top
                val shades = IntArray(sw * sh) { i -> px[(top + i / sw) * w + l + i % sw] }
                if (sw >= 5 && sh >= 4 && shades.count { it != 0 } >= 20) out += Draw.Stamp(sw, sh, Draw.seeThrough(sw, sh, shades))
            }
        }
        // Not the sheet we know (another ROM's layout): nothing rather than garbage.
        return if (out.size >= 16) out else emptyList()
    }

    fun encode(l: List<Draw.Stamp>): ByteArray {
        val o = java.io.ByteArrayOutputStream(); o.write(l.size shr 8); o.write(l.size and 255)
        l.forEach { s -> o.write(s.w); o.write(s.h); s.px.forEach { o.write(it + 1) } }
        return o.toByteArray()
    }
    fun decode(b: ByteArray): List<Draw.Stamp> = runCatching {
        val n = (b[0].toInt() and 255 shl 8) or (b[1].toInt() and 255); var p = 2
        List(n) { val w = b[p].toInt() and 255; val h = b[p + 1].toInt() and 255; p += 2
            Draw.Stamp(w, h, IntArray(w * h) { (b[p + it].toInt() and 255) - 1 }).also { p += w * h } }
    }.getOrDefault(emptyList())

    fun load(ctx: android.content.Context) = java.io.File(ctx.filesDir, FILE).takeIf { it.exists() }?.readBytes()?.let(::decode).orEmpty()
    fun store(ctx: android.content.Context, l: List<Draw.Stamp>) = java.io.File(ctx.filesDir, FILE).writeBytes(encode(l))
}

/**
 * The Game Boy Camera's symbols, out of the user's own cartridge or ROM (never shipped): bank 0x2F holds 16 × 16 glyphs
 * laid out like its font (four tiles each); from glyph [FIRST] come shapes, card suits, hearts, money signs, a phone,
 * line pieces, faces, arrows and fills. Kept in the app's files only, offered as stamps after the camera's own.
 */
object CartSymbols {
    const val BANK = 0x2F
    const val FIRST = 96
    private const val COUNT = 76
    private const val FILE = "symbols.bin"

    fun find(bank: ByteArray): List<Draw.Stamp> {
        if (bank.size < (FIRST + COUNT) * 64) return emptyList()
        fun shade(g: Int, x: Int, y: Int): Int {
            val b = (FIRST + g) * 64 + ((y / 8) * 2 + x / 8) * 16 + (y % 8) * 2
            return ((bank[b].toInt() shr (7 - x % 8)) and 1) or (((bank[b + 1].toInt() shr (7 - x % 8)) and 1) shl 1)
        }
        // The first is a filled square: nearly all of it inked. Not that: another ROM's layout, nothing rather than garbage.
        if ((0 until 256).count { shade(0, it % 16, it / 16) != 0 } < 140) return emptyList()
        val out = ArrayList<Draw.Stamp>()
        for (g in 0 until COUNT) {
            val ink = (0 until 256).filter { shade(g, it % 16, it / 16) != 0 }
            if (ink.size < 3) continue
            val l = ink.minOf { it % 16 }; val r = ink.maxOf { it % 16 }; val t = ink.minOf { it / 16 }; val b = ink.maxOf { it / 16 }
            val w = r - l + 1; val h = b - t + 1
            out += Draw.Stamp(w, h, Draw.seeThrough(w, h, IntArray(w * h) { shade(g, l + it % w, t + it / w) }))
        }
        return if (out.size >= 40) out else emptyList()
    }

    fun load(ctx: android.content.Context) = java.io.File(ctx.filesDir, FILE).takeIf { it.exists() }?.readBytes()?.let(CartStamps::decode).orEmpty()
    fun store(ctx: android.content.Context, l: List<Draw.Stamp>) = java.io.File(ctx.filesDir, FILE).writeBytes(CartStamps.encode(l))
}

/**
 * The Game Boy Camera's second sheet of picture stamps (a dog, a cake, a star, wings, a car, a fish…), out of the
 * user's own cartridge or ROM (never shipped): bank 0x2D, 32 × 32 pixels each, 16 tiles row by row. Kept in the app's
 * files only, offered with the camera's other stamps.
 */
object CartPics {
    const val BANK = 0x2D
    private const val MAX = 48
    private const val FILE = "pics.bin"

    fun find(bank: ByteArray): List<Draw.Stamp> {
        if (bank.size < MAX * 256) return emptyList()
        fun shade(s: Int, x: Int, y: Int): Int {
            val b = s * 256 + ((y / 8) * 4 + x / 8) * 16 + (y % 8) * 2
            return ((bank[b].toInt() shr (7 - x % 8)) and 1) or (((bank[b + 1].toInt() shr (7 - x % 8)) and 1) shl 1)
        }
        val out = ArrayList<Draw.Stamp>()
        for (s in 0 until MAX) {
            val ink = (0 until 1024).filter { shade(s, it % 32, it / 32) != 0 }
            // The sheet ends at the first empty one; one mostly ink is data that isn't a picture.
            if (ink.size < 12) break
            if (ink.size > 900) return emptyList()
            val l = ink.minOf { it % 32 }; val r = ink.maxOf { it % 32 }; val t = ink.minOf { it / 32 }; val b = ink.maxOf { it / 32 }
            val w = r - l + 1; val h = b - t + 1
            out += Draw.Stamp(w, h, Draw.seeThrough(w, h, IntArray(w * h) { shade(s, l + it % w, t + it / w) }))
        }
        return if (out.size >= 12) out else emptyList()
    }

    fun load(ctx: android.content.Context) = java.io.File(ctx.filesDir, FILE).takeIf { it.exists() }?.readBytes()?.let(CartStamps::decode).orEmpty()
    fun store(ctx: android.content.Context, l: List<Draw.Stamp>) = java.io.File(ctx.filesDir, FILE).writeBytes(CartStamps.encode(l))
}

/**
 * The camera's own pictures (its hidden album: sample photos, lined paper, a calendar…), from the user's own cartridge
 * or ROM (never shipped): banks 0x36–0x3D, four 0x1000-byte slots each, a 128 × 112 picture at each slot's start (like
 * a save's photo slots). The first two are the album's placeholders ("?" / "Blank"); plain fills and repeats are skipped.
 */
object CartAlbum {
    const val FIRST_BANK = 0x36
    const val BANKS = 8
    const val W = 128; const val H = 112

    /** The pictures, as shades (0..3) row by row; empty if it doesn't look like a camera's album. */
    fun find(bank: (Int) -> ByteArray): List<ByteArray> {
        val out = (2 until BANKS * 4).mapNotNull { s ->
            val b = bank(FIRST_BANK + s / 4); if (b.size < 0x4000) return emptyList()
            val px = GbPicture.decodeTiles(b, (s % 4) * 0x1000, W, H)
            // One shade (white, black, grey fills) is a placeholder, not a picture.
            val counts = IntArray(4).also { c -> px.forEach { c[it.toInt()]++ } }
            if (counts.count { it > W * H / 50 } < 2) null else px
        }.distinctBy { it.contentHashCode() }
        return if (out.size >= 8) out else emptyList()
    }

    fun file(edition: String) = "album_" + edition.lowercase().replace(Regex("[^a-z0-9]"), "") + ".bin"
    fun load(f: java.io.File): List<ByteArray> = f.readBytes().let { d -> (0 until d.size / (W * H)).map { d.copyOfRange(it * W * H, (it + 1) * W * H) } }
    fun store(ctx: android.content.Context, edition: String, l: List<ByteArray>) =
        java.io.File(ctx.filesDir, file(edition)).writeBytes(l.fold(ByteArray(0)) { a, b -> a + b })
}

/**
 * Emoji as pixel art: drawn with the phone's own emoji font at four times the size, each 4 × 4 block averaged into one
 * pixel, see-through where it's mostly clear, the rest in the four shades (its own darkest to lightest spread over
 * them, so a pale emoji still has dark and light). Nothing is stored or shipped: it's drawn when typed.
 */
object EmojiPixels {
    /** [text] split into what reads as one letter each (an emoji with its skin tone or joiners stays whole). */
    fun graphemes(text: String): List<String> {
        val it = java.text.BreakIterator.getCharacterInstance(); it.setText(text)
        val out = ArrayList<String>(); var a = it.first(); var b = it.next()
        while (b != java.text.BreakIterator.DONE) { out += text.substring(a, b); a = b; b = it.next() }
        return out
    }

    fun isEmoji(g: String): Boolean = g.codePoints().anyMatch { c ->
        c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c in 0x2B00..0x2BFF || c == 0x2764 || c == 0x00A9 || c == 0x00AE ||
            Character.getType(c) == Character.OTHER_SYMBOL.toInt()
    }

    private val cache = java.util.concurrent.ConcurrentHashMap<String, IntArray>()

    /** [size] × [size] shades (0 lightest … 3 darkest), -1 see-through; null when the phone has no drawing for it. */
    fun render(g: String, size: Int): IntArray? = cache["$size:$g"] ?: run {
        val k = 4; val big = size * k
        val bm = android.graphics.Bitmap.createBitmap(big, big, android.graphics.Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = big * 0.84f; textAlign = android.graphics.Paint.Align.CENTER }
        val fm = paint.fontMetrics
        android.graphics.Canvas(bm).drawText(g, big / 2f, big / 2f - (fm.ascent + fm.descent) / 2, paint)
        val px = IntArray(big * big).also { bm.getPixels(it, 0, big, 0, 0, big, big) }
        val alpha = FloatArray(size * size); val luma = FloatArray(size * size)
        for (y in 0 until size) for (x in 0 until size) {
            var a = 0f; var l = 0f
            for (dy in 0 until k) for (dx in 0 until k) {
                val c = px[(y * k + dy) * big + x * k + dx]; val ca = (c ushr 24) / 255f
                a += ca; l += ca * (0.299f * (c shr 16 and 255) + 0.587f * (c shr 8 and 255) + 0.114f * (c and 255)) / 255f
            }
            alpha[y * size + x] = a / (k * k); luma[y * size + x] = if (a > 0f) l / a else 1f
        }
        val solid = (0 until size * size).filter { alpha[it] >= 0.5f }
        if (solid.size < 3) return@run null
        val lo = solid.minOf { luma[it] }; val hi = solid.maxOf { luma[it] }
        fun clear(x: Int, y: Int) = x !in 0 until size || y !in 0 until size || alpha[y * size + x] < 0.5f
        IntArray(size * size) { i -> val x = i % size; val y = i / size
            when {
                alpha[i] < 0.5f -> -1
                // A dark line round the shape, so it reads at this size.
                clear(x - 1, y) || clear(x + 1, y) || clear(x, y - 1) || clear(x, y + 1) -> 3
                hi - lo < 0.08f -> 1
                // Inside: three shades, lightest to dark, kept apart from the outline.
                else -> Math.round((hi - luma[i]) / (hi - lo) * 2).coerceIn(0, 2)
            }
        }.also { cache["$size:$g"] = it }
    }
}
