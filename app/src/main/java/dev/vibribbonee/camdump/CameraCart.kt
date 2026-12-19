package dev.vibribbonee.camdump

import java.io.IOException

/** Game Boy Camera operations on top of a connected [GbxCart]. */
class CameraCart(private val cart: GbxCart) {

    fun interface Progress { fun update(done: Int, total: Int) }

    /** Checks the header says "Pocket Camera" mapper (0xFC). Returns the cartridge title. */
    fun checkCamera(): String {
        cart.setModeDmg()
        var header = cart.readRom(0, 0x150)
        if ((header[0x147].toInt() and 0xFF) != 0xFC) {
            // First read after power-on is sometimes garbage; try once more.
            Thread.sleep(150)
            header = cart.readRom(0, 0x150)
        }
        val type = header[0x147].toInt() and 0xFF
        if (type != 0xFC) {
            val title = header.copyOfRange(0x134, 0x144).toString(Charsets.US_ASCII).trimEnd('\u0000', ' ')
            throw IOException(
                if (title.isBlank() || header.all { it == 0xFF.toByte() } || header.all { it == 0.toByte() })
                    "No cartridge found. Reseat the Game Boy Camera and try again."
                else "\"$title\" isn't a Game Boy Camera (cartridge type 0x%02X).".format(type)
            )
        }
        return header.copyOfRange(0x134, 0x144).toString(Charsets.US_ASCII).trimEnd('\u0000', ' ')
    }

    /** Reads the whole save. [onData] sees the buffer and how many bytes are in after each piece (same buffer: copy it). */
    /**
     * Reads the whole 128 KiB save. Bank 0 (album list, Game Face) comes first; then, if [firstSlots] names photo
     * slots, the banks holding them, in that order, so the album is complete early; then the rest (deleted photos and
     * empty slots, still needed for Show deleted, Recover, backups and the safety checks).
     * [onData] gets the buffer and whether a byte offset has been read yet.
     */
    fun readSave(
        progress: Progress,
        firstSlots: ((ByteArray) -> List<Int>)? = null,
        onData: ((ByteArray, (Int) -> Boolean) -> Unit)? = null,
    ): ByteArray {
        val started = System.nanoTime()
        // Each full read tries big transfers again; a fallback only lasts for the read it happened in.
        GbxCart.fastReadsFailed = false
        val out = ByteArray(CameraSave.SAVE_SIZE)
        val chunkRead = BooleanArray(CameraSave.SAVE_SIZE / CHUNK)
        val isRead: (Int) -> Boolean = { off -> off in 0 until CameraSave.SAVE_SIZE && chunkRead[off / CHUNK] }
        var done = 0
        fun readBank(bank: Int) {
            cart.selectRamBank(bank)
            // 512 bytes per request, the address set again each time. (A whole bank in one request came back
            // wrong on a real reader: don't rely on the address counting up across a bank.)
            var pos = 0
            while (pos < BANK_SIZE) {
                cart.readRam(pos, CHUNK).copyInto(out, bank * BANK_SIZE + pos)
                chunkRead[(bank * BANK_SIZE + pos) / CHUNK] = true
                pos += CHUNK; done += CHUNK
                progress.update(done, CameraSave.SAVE_SIZE)
                onData?.invoke(out, isRead)
            }
        }
        cart.beginRamAccess()
        try {
            readBank(0)
            val first = firstSlots?.invoke(out.copyOf()).orEmpty().map { bankOf(it) }.filter { it in 1 until BANKS }.distinct()
            (first + (1 until BANKS).filter { it !in first }).forEach(::readBank)
        } finally {
            cart.endRamAccess()
        }
        // Timing and a checksum, to compare fast and slow reads: adb logcat -s CamDumpUsb
        val crc = java.util.zip.CRC32().apply { update(out) }.value
        runCatching { android.util.Log.i("CamDumpUsb", "Read %d bytes in %d ms (fast reads %s), CRC32 %08X".format(
            out.size, (System.nanoTime() - started) / 1_000_000,
            if (GbxCart.fastReads && !GbxCart.fastReadsFailed) "on" else "off", crc)) }
        return out
    }

    /** Writes a full 128 KiB image and reads it back to verify. */
    fun writeSave(image: ByteArray, progress: Progress) {
        require(image.size == CameraSave.SAVE_SIZE)
        cart.beginRamAccess()
        try {
            for (bank in 0 until BANKS) {
                cart.selectRamBank(bank)
                var pos = 0
                while (pos < BANK_SIZE) {
                    val off = bank * BANK_SIZE + pos
                    cart.writeRam(pos, image.copyOfRange(off, off + CHUNK))
                    pos += CHUNK
                    progress.update(off + CHUNK, CameraSave.SAVE_SIZE * 2)
                }
            }
            for (bank in 0 until BANKS) {
                cart.selectRamBank(bank)
                var pos = 0
                while (pos < BANK_SIZE) {
                    val off = bank * BANK_SIZE + pos
                    val got = cart.readRam(pos, CHUNK)
                    for (i in 0 until CHUNK) if (got[i] != image[off + i]) {
                        throw IOException("Verify failed at 0x%05X. Clean the cartridge contacts and try again.".format(off + i))
                    }
                    pos += CHUNK
                    progress.update(CameraSave.SAVE_SIZE + off + CHUNK, CameraSave.SAVE_SIZE * 2)
                }
            }
        } finally {
            cart.endRamAccess()
        }
    }

    /**
     * Marks every album slot free (both copies of the album state block in bank 0) and leaves the picture
     * data, Game Face and settings alone. The camera then treats all 30 slots as available.
     */
    fun deleteAllPhotos() = writeAlbum(CameraSave.ALBUM_EMPTY_BLOCK)

    /** Reads [length] bytes at save offset [offset] (inside one bank). */
    fun readRange(offset: Int, length: Int): ByteArray {
        val pos = offset % BANK_SIZE
        require(pos + length <= BANK_SIZE)
        cart.beginRamAccess()
        try {
            cart.selectRamBank(offset / BANK_SIZE)
            return cart.readRam(pos, length)
        } finally {
            cart.endRamAccess()
        }
    }

    /** Writes [bytes] at save offset [offset] (inside one bank) and verifies them. */
    fun writeRange(offset: Int, bytes: ByteArray) {
        val bank = offset / BANK_SIZE
        val pos = offset % BANK_SIZE
        require(pos + bytes.size <= BANK_SIZE)
        cart.beginRamAccess()
        try {
            cart.selectRamBank(bank)
            var done = 0
            while (done < bytes.size) {
                val n = minOf(CHUNK, bytes.size - done)
                cart.writeRam(pos + done, bytes.copyOfRange(done, done + n))
                done += n
            }
            if (!cart.readRam(pos, bytes.size).contentEquals(bytes)) throw IOException("Verify failed. Clean the cartridge contacts and try again.")
        } finally {
            cart.endRamAccess()
        }
    }

    /** Writes [album] (one state block from [CameraSave.albumBlock]) to both copies in bank 0 and verifies it. */
    fun writeAlbum(album: ByteArray) {
        require(album.size == 37)
        val block = album + album
        cart.beginRamAccess()
        try {
            cart.selectRamBank(0)
            cart.writeRam(0x11B2, block)
            val back = cart.readRam(0x11B2, block.size)
            if (!back.contentEquals(block)) throw IOException("Verify failed. Clean the cartridge contacts and try again.")
        } finally {
            cart.endRamAccess()
        }
    }

    companion object {
        /** The RAM bank holding a photo slot (two slots per 8 KiB bank, from bank 1). */
        fun bankOf(slot: Int) = CameraSave.slotOffset(slot) / BANK_SIZE

        const val BANKS = 16
        const val BANK_SIZE = 0x2000
        const val CHUNK = 0x200
    }
}
