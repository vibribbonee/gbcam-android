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
        /** Storage slot 0..29 the picture lives in; -1 for the Game Face and Last Seen Image. */
        val slot: Int,
        val width: Int,
        val height: Int,
        val pixels: ByteArray,
        val deleted: Boolean,
        val empty: Boolean,
        /** Name for a photo that isn't on the camera (one kept in the library). */
        val label: String? = null,
        /** File name for such a photo. */
        val stem: String? = null,
        /** A colour picture from the library: drawn from these instead of [pixels] (which hold its grey version). */
        val color: ColorCombine.Layers? = null,
        /** A library photo in the bin: when it went in. */
        val binnedAt: Long? = null,
        /** A library animation or merge: what it's made of (an animation's frames, a merge's photos), and for an
         *  animation the time per frame (0 = a merge, shown still). */
        val parts: List<Part>? = null,
        val frameMs: Int = 0,
        /** A 3D photo (the 3D photos tab, or the SD card on the Cartridge page): shown from its file, not [pixels]. */
        val stereo: StereoFile? = null,
    ) {
        /** An animation's frames (same size; [pixels] is the first). */
        val frames: List<ByteArray>? get() = parts?.takeIf { frameMs > 0 }?.map { it.pixels }
        /** Made from other photos by Merge… (double exposure, HDR, panorama). */
        val merged: Boolean get() = parts != null && frameMs == 0
        /** Frame [i] of an animation as a still photo. */
        fun frame(i: Int) = Photo(index, slot, width, height, frames?.getOrNull(i) ?: pixels, deleted, empty, label, stem, parts?.getOrNull(i)?.color, binnedAt)
        /** Every frame as a still (one for a still photo). */
        val stills: List<Photo> get() = frames?.indices?.map(::frame) ?: listOf(this)
        val title: String get() = label ?: when (index) {
            GAME_FACE -> "Game Face"
            LAST_SEEN -> "Last Seen Image"
            else -> "Photo %02d".format(index + 1)
        }
        val fileStem: String get() = stem ?: when (index) {
            GAME_FACE -> "GameFace"
            LAST_SEEN -> "LastSeen"
            else -> "IMG_PC%02d".format(index + 1)
        }
        /** Whether this photo lives in the library rather than on the camera. */
        val inLibrary: Boolean get() = index in LIBRARY_BASE until CARD3D_BASE
    }

    /** One of the photos an animation or merge is made of ([color]: a colour picture, [pixels] its grey version). */
    class Part(val width: Int, val height: Int, val pixels: ByteArray, val color: ColorCombine.Layers? = null)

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
            Photo(position, slot, 128, 112, px, deleted = position >= active, empty = px.all { it.toInt() == 0 })
        }
        gameFace = decode(0x11FC, false).let { Photo(GAME_FACE, -1, 128, 112, it, false, it.all { p -> p.toInt() == 0 }) }
        lastSeen = decode(0, true).let { Photo(LAST_SEEN, -1, 128, 123, it, false, it.all { p -> p.toInt() == 0 }) }
    }

    val activeCount: Int get() = photos.count { !it.deleted }

    /** True if both saves have the same album state (which photo is where). */
    fun sameAlbumAs(other: CameraSave): Boolean =
        data.copyOfRange(ALBUM_START, ALBUM_END).contentEquals(other.data.copyOfRange(ALBUM_START, ALBUM_END))

    /**
     * The album state block with the photo in [slot] removed, as the camera's own delete does: its slot
     * becomes free and the photos after it move up one position.
     */
    fun albumWithout(slot: Int): ByteArray = albumWithout(setOf(slot))

    /** The same for several photos at once. */
    fun albumWithout(slots: Set<Int>): ByteArray {
        require(slots.all { it in 0 until 30 })
        // The remaining photos keep their album order, numbered 0, 1, 2… without gaps.
        val order = ByteArray(30) { 0xFF.toByte() }
        photos.filter { !it.deleted && it.slot !in slots }.forEachIndexed { position, p -> order[p.slot] = position.toByte() }
        return albumBlock(order)
    }

    /** The album state block as it is now (37 bytes). */
    val albumState: ByteArray get() = data.copyOfRange(ALBUM_START, ALBUM_START + 37)

    /** A copy with [album] (a state block) in both places, as the camera keeps it. */
    fun withAlbum(album: ByteArray): CameraSave =
        CameraSave(data.copyOf().also { album.copyInto(it, ALBUM_START); album.copyInto(it, 0x11D7) })

    /** The album state block with the deleted photo in [slot] put back, as the newest photo at the end of the album. */
    fun albumWith(slot: Int): ByteArray {
        require(slot in 0 until 30)
        val order = ByteArray(30) { 0xFF.toByte() }
        val kept = photos.filter { !it.deleted && it.slot != slot }
        kept.forEachIndexed { position, p -> order[p.slot] = position.toByte() }
        order[slot] = kept.size.toByte()
        return albumBlock(order)
    }

    /** A copy with the picture and thumbnail of [slot] wiped (all white), its info block left as it was. */
    fun withSlotWiped(slot: Int): CameraSave =
        CameraSave(data.copyOf().also { java.util.Arrays.fill(it, slotOffset(slot), slotOffset(slot) + SLOT_PICTURE_BYTES, 0) })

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
        /** Where photo [slot] starts: 4 KiB each from 0x2000. */
        fun slotOffset(slot: Int) = 0x2000 + slot * 0x1000
        /** The picture (0xE00) and its thumbnail (0x100); the info block after it is left alone. */
        const val SLOT_PICTURE_BYTES = 0xF00
        /** The photo's own bytes in a slot: picture, thumbnail and its info block with its copy (0x000..0xFB7). */
        const val SLOT_PHOTO_BYTES = 0xFB8
        const val GAME_FACE = 30
        const val LAST_SEEN = 31
        /** Library photos are numbered from here, so they never clash with the camera's. */
        const val LIBRARY_BASE = 1000
        /** GBCam's own 3D photos (in the library: kept, binned), by their place. */
        const val STEREO_BASE = 1_000_000
        /** The SD card's photos (like the cartridge's: not in the library), by their place. */
        const val CARD3D_BASE = 2_000_000
        /** Photos from an earlier read that the camera has written over since (kept while GBCam is open). */
        const val LOST_BASE = 500
        /** The photo Settings plays effect previews on (and the two beside it for Combining colors). */
        const val PREVIEW = 490
        /** The photo the erase preview in Settings erases. */
        const val ERASE_PREVIEW = 480
        /** A backup's photos on their way onto the cartridge. */
        const val RESTORE_BASE = 700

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

        /** The album state block and its backup copy, back to back. */
        const val ALBUM_START = 0x11B2
        const val ALBUM_END = 0x11D7 + 37

        /**
         * One album state block: 30 order bytes (slot i holds album position order[i], 0xFF = free), "Magic"
         * and the camera's checksum (0x2F + sum of the order bytes, 0x15 xor them), as checked on a real save.
         */
        fun albumBlock(order: ByteArray): ByteArray {
            require(order.size == 30)
            var sum = 0x2F; var xor = 0x15
            for (b in order) { sum += b.toInt() and 0xFF; xor = xor xor (b.toInt() and 0xFF) }
            return order + "Magic".toByteArray(Charsets.US_ASCII) + byteArrayOf(sum.toByte(), xor.toByte())
        }

        /** Whether [block] (37 bytes from [at]) is a real album state block: "Magic" and a checksum that adds up. */
        fun validAlbumBlock(block: ByteArray, at: Int = 0): Boolean =
            block.size >= at + 37 && albumBlock(block.copyOfRange(at, at + 30)).contentEquals(block.copyOfRange(at, at + 37))

        /** 30 × 0xFF (every slot free) + "Magic" + checksum. */
        val ALBUM_EMPTY_BLOCK: ByteArray = albumBlock(ByteArray(30) { 0xFF.toByte() })
    }
}
