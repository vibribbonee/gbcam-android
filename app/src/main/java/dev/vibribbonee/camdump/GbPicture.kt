package dev.vibribbonee.camdump

/**
 * Game Boy Camera pictures as bytes: 2bpp tiles, the camera's own 4×4 dithering, thumbnails and the per-photo
 * info block. Pixels are one byte each, 0..3, 0 = lightest (as in [CameraSave]).
 *
 * The dithering tables come from the Game Boy Camera ROM as FlashGBX documents them (PocketCamera.py, GPL-3.0).
 * The slot layout follows Raphaël Boichot's notes on the save format.
 */
object GbPicture {
    const val W = 128
    const val H = 112

    /** Inside a 4 KiB photo slot: picture, thumbnail, then the photo's info block and its copy. */
    const val PICTURE_BYTES = 0xE00
    const val THUMB_BYTES = 0x100
    const val INFO_AT = 0xF00
    /** The photo's own info block plus its echo (0xF00..0xFB7). What lies after it is not the photo's. */
    const val INFO_BYTES = 0xB8
    /**
     * Bytes of a slot that belong to its photo. 0xFB8..0xFFF is shared camera data: the owner's info in slot 0
     * and sensor calibration in two other slots. Writing it with another slot's bytes can make the camera wipe
     * the whole save at its next start, so CamDump never writes past this.
     */
    const val PHOTO_BYTES = INFO_AT + INFO_BYTES

    /** Game Boy Camera ROM 0A:7C60: per contrast step, four anchors for three thresholds. */
    val CONTRAST_ANCHORS = arrayOf(
        intArrayOf(128, 148, 220, 255), intArrayOf(130, 149, 210, 255),
        intArrayOf(132, 150, 202, 255), intArrayOf(134, 150, 196, 255),
        intArrayOf(136, 151, 190, 255), intArrayOf(138, 151, 184, 255),
        intArrayOf(139, 152, 178, 245), intArrayOf(140, 152, 172, 235),
        intArrayOf(141, 152, 170, 221), intArrayOf(142, 152, 168, 208),
        intArrayOf(143, 152, 166, 196), intArrayOf(144, 152, 164, 186),
        intArrayOf(146, 152, 161, 177), intArrayOf(148, 152, 157, 168),
        intArrayOf(150, 152, 153, 160), intArrayOf(152, 152, 152, 152),
    )

    /** ROM 0A:4427: the order the 16 cells of the repeating 4×4 pattern get dark in. */
    val RANKS = intArrayOf(0, 12, 3, 15, 8, 4, 11, 7, 2, 14, 1, 13, 10, 6, 9, 5)
    const val DEFAULT_CONTRAST = 8   // 1..16, as on the camera
    const val DEFAULT_BRIGHTNESS = 10 // 1..16

    /** The 48 threshold bytes the camera's sensor gets for [contrast] (1..16): 3 per cell, cells in row order. */
    fun thresholdMatrix(contrast: Int): ByteArray {
        val a = CONTRAST_ANCHORS[(contrast - 1).coerceIn(0, 15)]
        return ByteArray(48) { i -> val rank = RANKS[i / 3]; val k = i % 3; (a[k] + (a[k + 1] - a[k]) * rank / 16).toByte() }
    }

    /**
     * A phone picture the way the camera would see it: [luma] is 128×112 brightness, 0 (black) to 255 (white).
     * Brightness 1..16 and contrast 1..16 work like the camera's own. Each pixel is compared with the three
     * thresholds of its cell in the camera's 4×4 pattern, which gives the camera's look, not a generic dither.
     */
    fun fromLuma(luma: IntArray, brightness: Int = DEFAULT_BRIGHTNESS, contrast: Int = DEFAULT_CONTRAST): ByteArray {
        require(luma.size == W * H)
        val m = thresholdMatrix(contrast)
        // The camera's thresholds sit in the upper half of the sensor's range (128..255): spread them over 0..255.
        val t = IntArray(48) { ((m[it].toInt() and 0xFF) - 128) * 2 }
        val shift = (brightness - DEFAULT_BRIGHTNESS) * 12
        return ByteArray(W * H) { i ->
            val x = i % W; val y = i / W
            val dark = 255 - (luma[i] + shift).coerceIn(0, 255)
            val c = ((y and 3) * 4 + (x and 3)) * 3
            var shade = 0
            for (k in 0 until 3) if (dark > t[c + k]) shade++
            shade.toByte()
        }
    }

    /** One byte per pixel → 2bpp Game Boy tiles (16 bytes per 8×8 tile, tiles left to right, top to bottom). */
    fun encodeTiles(px: ByteArray, w: Int, h: Int): ByteArray {
        require(px.size == w * h && w % 8 == 0 && h % 8 == 0)
        val out = ByteArray(w * h / 4)
        var o = 0
        for (ty in 0 until h / 8) for (tx in 0 until w / 8) for (row in 0 until 8) {
            var lo = 0; var hi = 0
            for (col in 0 until 8) {
                val v = px[(ty * 8 + row) * w + tx * 8 + col].toInt() and 3
                lo = lo or ((v and 1) shl (7 - col)); hi = hi or ((v shr 1) shl (7 - col))
            }
            out[o++] = lo.toByte(); out[o++] = hi.toByte()
        }
        return out
    }

    fun decodeTiles(data: ByteArray, offset: Int, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h)
        for (ty in 0 until h / 8) for (tx in 0 until w / 8) {
            val tile = offset + 16 * (ty * (w / 8) + tx)
            for (row in 0 until 8) {
                val a = data[tile + row * 2].toInt(); val b = data[tile + row * 2 + 1].toInt()
                for (col in 0 until 8) out[(ty * 8 + row) * w + tx * 8 + col] = ((((b shr (7 - col)) and 1) shl 1) or ((a shr (7 - col)) and 1)).toByte()
            }
        }
        return out
    }

    /**
     * The 32×32 thumbnail, laid out like the camera's: the picture shrunk to 30×26 inside a black line, and four
     * white rows at the bottom. The camera draws its own again whenever it saves the photo.
     */
    fun thumbnail(px: ByteArray): ByteArray {
        val t = ByteArray(32 * 32)
        for (y in 0 until 28) for (x in 0 until 32) {
            t[y * 32 + x] = if (x == 0 || x == 31 || y == 0 || y == 27) 3 else {
                // Darkest of the source block, so thin lines survive the shrink.
                val sx = (x - 1) * W / 30; val sy = (y - 1) * H / 26
                var v = 0
                for (yy in sy until minOf(H, sy + 4)) for (xx in sx until minOf(W, sx + 4)) v += px[yy * W + xx]
                (((v + 8) / 16).coerceIn(0, 3)).toByte()
            }
        }
        return encodeTiles(t, 32, 32)
    }

    /** Picture + thumbnail, 0xF00 bytes, ready for the start of a slot. */
    fun slotPicture(px: ByteArray): ByteArray = encodeTiles(px, W, H) + thumbnail(px)

    /** Whether a slot's info block (0xB8 bytes from 0xF00) was written by the camera: "Magic" in it and in its copy. */
    fun infoLooksValid(info: ByteArray): Boolean {
        if (info.size < INFO_BYTES) return false
        fun magic(at: Int) = String(info, at, 5, Charsets.US_ASCII) == "Magic"
        return magic(0x55) && magic(0x5C + 0x55)
    }
}

/**
 * The part of a phone picture that fills the camera's 128 × 112 shape: the largest such window, made [zoom] times
 * smaller, centred on ([cx], [cy]) (0..1 across the picture) but kept inside it. Returns left, top, width, height.
 */
fun cameraWindow(srcW: Int, srcH: Int, zoom: Float = 1f, cx: Float = 0.5f, cy: Float = 0.5f): IntArray {
    val w = GbPicture.W; val h = GbPicture.H
    val fit = minOf(srcW.toFloat() / w, srcH.toFloat() / h) / zoom.coerceAtLeast(1f)
    val cw = (w * fit).toInt().coerceIn(1, srcW); val ch = (h * fit).toInt().coerceIn(1, srcH)
    val left = (cx * srcW - cw / 2f).toInt().coerceIn(0, srcW - cw); val top = (cy * srcH - ch / 2f).toInt().coerceIn(0, srcH - ch)
    return intArrayOf(left, top, cw, ch)
}

/**
 * A phone picture as the camera sensor would see it: the [cameraWindow] for [zoom] and centre ([cx], [cy]), shrunk
 * with smoothing to 128 × 112, then brightness per pixel (0..255) for [GbPicture.fromLuma].
 */
/** Like [cameraLuma], but red, green and blue apart (0..255 each), as if taken through the three filters. */
fun cameraChannels(src: android.graphics.Bitmap, zoom: Float = 1f, cx: Float = 0.5f, cy: Float = 0.5f): List<IntArray> {
    val w = GbPicture.W; val h = GbPicture.H
    val (left, top, cw, ch) = cameraWindow(src.width, src.height, zoom, cx, cy)
    val small = android.graphics.Bitmap.createScaledBitmap(android.graphics.Bitmap.createBitmap(src, left, top, cw, ch), w, h, true)
    val px = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    return listOf(16, 8, 0).map { sh -> IntArray(w * h) { i -> (px[i] shr sh) and 0xFF } }
}

fun cameraLuma(src: android.graphics.Bitmap, zoom: Float = 1f, cx: Float = 0.5f, cy: Float = 0.5f): IntArray {
    val w = GbPicture.W; val h = GbPicture.H
    val (left, top, cw, ch) = cameraWindow(src.width, src.height, zoom, cx, cy)
    val crop = android.graphics.Bitmap.createBitmap(src, left, top, cw, ch)
    val small = android.graphics.Bitmap.createScaledBitmap(crop, w, h, true)
    val px = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    return IntArray(w * h) { i -> val c = px[i]; (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000 }
}

/**
 * A picture file that already is a Game Boy photo (saved by this app or another): its pixels are taken as they are
 * instead of going through the camera's dithering once more.
 */
object GbExact {
    class Photo(val width: Int, val height: Int, val pixels: ByteArray, val color: ColorCombine.Layers? = null)

    /**
     * [px] is [w] × [h] ARGB. Bare photos, ones in a frame and ones in a Super Game Boy border are known by their size, at any whole
     * enlargement with every pixel flat; the photo is cut out of the middle. At most four shades (a palette of
     * [palettes] when they're from one, else by brightness), or the colours three filter shots make. Null for any other picture.
     */
    fun read(px: IntArray, w: Int, h: Int, palettes: List<List<Int>> = emptyList()): Photo? {
        // A border is as wide as two bare photos: that size can be either.
        sizes@ for ((bw, bh, ph) in listOf(Triple(128, 112, 112), Triple(128, 123, 123), Triple(160, 144, 112), Triple(256, 224, 112))) {
            if (w % bw != 0 || h % bh != 0 || w / bw != h / bh) continue
            val k = w / bw; val x0 = (bw - 128) / 2; val y0 = (bh - ph) / 2
            val out = IntArray(128 * ph)
            for (y in 0 until ph) for (x in 0 until 128) {
                val at = (y0 + y) * k * w + (x0 + x) * k; val c = px[at]
                if (c ushr 24 != 255) continue@sizes
                for (j in 0 until k) for (i in 0 until k) if (px[at + j * w + i] != c) continue@sizes
                out[y * 128 + x] = c and 0xFFFFFF
            }
            // Made of 2 × 2 blocks: the middle of a bare photo with something wrong in it, not a border's photo.
            if (bw == 256 && out.indices.all { out[it] == out[it / 256 * 256 + it % 128 / 2 * 2] }) return null
            shades(out, palettes)?.let { return Photo(128, ph, it) }; layers(out, ph)?.let { return Photo(128, ph, it.grey(), it) }
        }
        return null
    }

    private fun luma(c: Int) = (299 * (c shr 16 and 255) + 587 * (c shr 8 and 255) + 114 * (c and 255)) / 1000

    private fun shades(px: IntArray, palettes: List<List<Int>>): ByteArray? {
        val used = HashSet<Int>(); for (c in px) { used += c; if (used.size > 4) return null }
        if (used.size < 2) return null
        val greys = listOf(0xFFFFFF, 0xAAAAAA, 0x555555, 0x000000)
        val from = (listOf(greys) + palettes).firstOrNull { it.containsAll(used) }
        val shade: Map<Int, Int> = if (from != null) used.associateWith { from.indexOf(it) }
            // Four unknown colours: lightest to darkest. Fewer: each to the nearest of four even steps.
            else if (used.size == 4) used.sortedByDescending(::luma).withIndex().associate { it.value to it.index }
            else used.associateWith { 3 - (luma(it) + 42) / 85 }.also { if (it.values.toSet().size != used.size) return null }
        return ByteArray(px.size) { shade[px[it]]!!.toByte() }
    }

    /** Every channel only has the camera's four steps: it was made of three photos. */
    private fun layers(px: IntArray, h: Int): ColorCombine.Layers? {
        if (px.any { c -> (c shr 16 and 255) % 85 != 0 || (c shr 8 and 255) % 85 != 0 || (c and 255) % 85 != 0 }) return null
        return ColorCombine.Layers(128, h, listOf(16, 8, 0).map { s -> ByteArray(px.size) { (3 - (px[it] shr s and 255) / 85).toByte() } } + null)
    }
}
