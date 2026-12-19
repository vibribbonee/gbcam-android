package dev.vibribbonee.camdump

/**
 * Game Boy Camera save data (128 KiB SRAM) decoder.
 * Layout and album logic follow FlashGBX's PocketCamera.py (GPL-3.0).
 *
 * Pixel values are 0..3 (0 = lightest). Rendering to colors happens in [PhotoRenderer].
 */
class CameraSave(val data: ByteArray) {

    class Photo(
        /** Album position 0..29, or GAME_FACE / LAST_SEEN. */
        val index: Int,
        val width: Int,
        val height: Int,
        val pixels: ByteArray,
        val deleted: Boolean,
        val empty: Boolean,
    ) {
        val title: String get() = when (index) {
            GAME_FACE -> "Game Face"
            LAST_SEEN -> "Last Seen Image"
            else -> "Photo %02d".format(index + 1)
        }
        val fileStem: String get() = when (index) {
            GAME_FACE -> "GameFace"
            LAST_SEEN -> "LastSeen"
            else -> "IMG_PC%02d".format(index + 1)
        }
    }

    val photos: List<Photo>
    val gameFace: Photo
    val lastSeen: Photo
    val hasMagic: Boolean = String(data, 0x1FFB1, 5, Charsets.US_ASCII) == "Magic" ||
        String(data, 0x11D7 + 30, 5, Charsets.US_ASCII) == "Magic"

    init {
        require(data.size == SAVE_SIZE) { "A Game Boy Camera save is 128 KiB, this file is ${data.size} bytes." }

        // Album order: byte i at 0x11D7 says which album position slot i holds; 0xFF or a repeat means deleted.
        val orderRaw = data.copyOfRange(0x11D7, 0x11D7 + 30)
        val order = arrayOfNulls<Int>(30)
        val deletedSlots = mutableListOf<Int>()
        val seen = HashSet<Int>()
        for (i in 0 until 30) {
            val v = orderRaw[i].toInt() and 0xFF
            if (v == 0xFF || v in seen || v >= 30) deletedSlots += i else order[v] = i
            seen += v
        }
        val ordered = order.filterNotNull().toMutableList()
        val active = ordered.size
        ordered += deletedSlots

        photos = ordered.mapIndexed { position, slot ->
            val px = decode(0x2000 + slot * 0x1000, lastSeen = false)
            Photo(position, 128, 112, px, deleted = position >= active, empty = px.all { it.toInt() == 0 })
        }
        gameFace = decode(0x11FC, false).let { Photo(GAME_FACE, 128, 112, it, false, it.all { p -> p.toInt() == 0 }) }
        lastSeen = decode(0, true).let { Photo(LAST_SEEN, 128, 123, it, false, it.all { p -> p.toInt() == 0 }) }
    }

    val activeCount: Int get() = photos.count { !it.deleted }

    /** 2bpp Game Boy tiles → one byte per pixel. */
    private fun decode(offset: Int, lastSeen: Boolean): ByteArray {
        val tilesHigh = if (lastSeen) 16 else 14
        val fullH = tilesHigh * 8
        val out = ByteArray(128 * fullH)
        for (ty in 0 until tilesHigh) for (tx in 0 until 16) {
            val tile = offset + 16 * (ty * 16 + tx)
            for (row in 0 until 8) {
                val a = data[tile + row * 2].toInt()
                val b = data[tile + row * 2 + 1].toInt()
                for (col in 0 until 8) {
                    val lo = (a shr (7 - col)) and 1
                    val hi = (b shr (7 - col)) and 1
                    out[(ty * 8 + row) * 128 + tx * 8 + col] = ((hi shl 1) or lo).toByte()
                }
            }
        }
        val h = if (lastSeen) 123 else 112
        return out.copyOf(128 * h)
    }

    companion object {
        const val SAVE_SIZE = 128 * 1024
        const val GAME_FACE = 30
        const val LAST_SEEN = 31

        /**
         * FlashGBX "Erase cartridge save data" for the camera's MAC-GBD mapper: all zeros, plus both copies
         * of the album state block marked "no photos" so the camera starts with an empty, valid album.
         */
        fun erasedImage(): ByteArray {
            val b = ByteArray(SAVE_SIZE)
            ALBUM_EMPTY_BLOCK.copyInto(b, 0x11B2)
            ALBUM_EMPTY_BLOCK.copyInto(b, 0x11D7)
            return b
        }

        /** 30 × 0xFF (every slot free) + "Magic" + checksum, as FlashGBX writes it. */
        val ALBUM_EMPTY_BLOCK: ByteArray = ByteArray(30) { 0xFF.toByte() } +
            "Magic".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x11, 0x15)
    }
}
