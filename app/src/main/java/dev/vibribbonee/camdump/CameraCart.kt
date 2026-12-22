package dev.vibribbonee.camdump

import java.io.IOException

/**
 * What a cartridge job works on: the camera cartridge in the reader ([CameraCart]) or an opened backup ([FileCart]).
 * The same jobs (delete, recover, put on, erase…) run on either, so a backup is edited exactly like the cartridge.
 */
interface CartIo {
    fun checkCamera(): String
    fun readSave(progress: CameraCart.Progress, firstSlots: ((ByteArray) -> List<Int>)? = null,
                 onData: ((ByteArray, (Int) -> Boolean) -> Unit)? = null): ByteArray
    fun writeSave(image: ByteArray, progress: CameraCart.Progress)
    fun readRange(offset: Int, length: Int): ByteArray
    fun writeRange(offset: Int, bytes: ByteArray)
    fun writeAlbum(album: ByteArray)
    fun readRolls(progress: CameraCart.Progress? = null): List<Pair<Int, ByteArray>>
    /** [count] 16 KB ROM banks from [first] (empty for a backup file). */
    fun readRomBanks(first: Int, count: Int): ByteArray = ByteArray(0)
    /** Any game's header and a way to read its 16 KB ROM banks, one at a time. */
    fun game(): Pair<SgbBorder.Header, (Int) -> ByteArray> = throw IOException("No cartridge found. Reseat it.")
    /** Checks it's LSDj with its 128 KB save; returns the title. */
    fun checkLsdj(): String = "Backup"
}

/** The cartridge in the reader is some other game; [sgb]: it has a Super Game Boy border. */
class NotACamera(val title: String, val sgb: Boolean, type: Int, /** Its save's size (GameSaves.size), 0 if none the reader can do. */ val saveSize: Int = 0) : IOException("\"$title\" isn't a Game Boy Camera (cartridge type 0x%02X).".format(type))

/** A flash cart that keeps games and saves on an SD card (only its loader shows in the reader). */
class SdFlashCart : IOException("Flash cart with an SD card." + if (MenuPages.songs) " Open its card on the Songs page." else "")

/** An opened backup (.sav) as a cartridge: jobs read and write these bytes; nothing to check or verify. */
class FileCart(val data: ByteArray) : CartIo {
    override fun checkCamera() = "Backup"
    override fun readSave(progress: CameraCart.Progress, firstSlots: ((ByteArray) -> List<Int>)?, onData: ((ByteArray, (Int) -> Boolean) -> Unit)?): ByteArray {
        val copy = data.copyOf()
        onData?.invoke(copy) { true }
        progress.update(1, 1)
        return copy
    }
    override fun writeSave(image: ByteArray, progress: CameraCart.Progress) { image.copyInto(data); progress.update(1, 1) }
    override fun readRange(offset: Int, length: Int) = data.copyOfRange(offset, offset + length)
    override fun writeRange(offset: Int, bytes: ByteArray) { bytes.copyInto(data, offset) }
    override fun writeAlbum(album: ByteArray) { require(album.size == 37); (album + album).copyInto(data, 0x11B2) }
    override fun readRolls(progress: CameraCart.Progress?): List<Pair<Int, ByteArray>> = emptyList()
}

/** Game Boy Camera operations on top of a connected [GbxCart]. */
class CameraCart(private val cart: GbxCart) : CartIo {

    fun interface Progress { fun update(done: Int, total: Int) }

    /** Hears each time [checkCamera] finds a camera cartridge in the reader. */
    var onCamera: (() -> Unit)? = null

    /** Checks the header says "Pocket Camera" mapper (0xFC). Returns the cartridge title. */
    override fun checkCamera(): String {
        cart.setModeDmg()
        var header = cart.readRom(0, 0x150)
        if ((header[0x147].toInt() and 0xFF) != 0xFC) {
            // First read after power-on is sometimes garbage; try once more.
            Thread.sleep(150)
            header = cart.readRom(0, 0x150)
        }
        val type = header[0x147].toInt() and 0xFF
        if (type != 0xFC) {
            // Only the readable start: newer headers put a maker code and flags in the title's last bytes.
            val title = SgbBorder.Header(header).title
            // Nothing answering reads as all 0xFF (or 0x00): no cartridge.
            if (header.all { it == 0xFF.toByte() } || header.all { it == 0.toByte() }) throw IOException("No cartridge found. Reseat it.")
            // Anything else that fails the header's own checksum is a cartridge the reader can't read: a loose one, or a flash
            // cart it can't drive (the EZ-Flash Junior answers 0x80 everywhere).
            if (title.isBlank() || !SgbBorder.Header(header).valid) throw IOException("Can't read this cartridge. Reseat it.")
            // The EZ-Flash Junior's own loader: its games and saves live on its microSD card, out of the reader's reach.
            if (title == "GBOS") throw SdFlashCart()
            throw NotACamera(title, SgbBorder.Header(header).let { it.valid && it.sgb }, type, GameSaves.size(type, header[0x149].toInt() and 0xFF))
        }
        onCamera?.invoke()
        return header.copyOfRange(0x134, 0x144).toString(Charsets.US_ASCII).trimEnd('\u0000', ' ')
    }

    /** Reads the whole save. [onData] sees the buffer and how many bytes are in after each piece (same buffer: copy it). */
    /**
     * Reads the whole 128 KiB save. Bank 0 (album list, Game Face) comes first; then, if [firstSlots] names photo
     * slots, the banks holding them, in that order, so the album is complete early; then the rest (deleted photos and
     * empty slots, still needed for Show deleted, Recover, backups and the safety checks).
     * [onData] gets the buffer and whether a byte offset has been read yet.
     */
    override fun readSave(
        progress: Progress,
        firstSlots: ((ByteArray) -> List<Int>)?,
        onData: ((ByteArray, (Int) -> Boolean) -> Unit)?,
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
        // Timing and a checksum, to compare fast and slow reads: adb logcat -s GBCamUsb
        val crc = java.util.zip.CRC32().apply { update(out) }.value
        runCatching { android.util.Log.i("GBCamUsb", "Read %d bytes in %d ms (fast reads %s), CRC32 %08X".format(
            out.size, (System.nanoTime() - started) / 1_000_000,
            if (GbxCart.fastReads && !GbxCart.fastReadsFailed) "on" else "off", crc)) }
        return out
    }

    /** Writes a full 128 KiB image and reads it back to verify. */
    override fun writeSave(image: ByteArray, progress: Progress) {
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
                        throw IOException("Verify failed at 0x%05X. Clean the contacts.".format(off + i))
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

    /** Reads [length] bytes at save offset [offset] (inside one bank). */
    override fun readRange(offset: Int, length: Int): ByteArray {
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
    override fun writeRange(offset: Int, bytes: ByteArray) {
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
            if (!cart.readRam(pos, bytes.size).contentEquals(bytes)) throw IOException("Verify failed. Clean the contacts.")
        } finally {
            cart.endRamAccess()
        }
    }

    /** Writes [album] (one state block from [CameraSave.albumBlock]) to both copies in bank 0 and verifies it. */
    override fun writeAlbum(album: ByteArray) {
        require(album.size == 37)
        val block = album + album
        cart.beginRamAccess()
        try {
            cart.selectRamBank(0)
            cart.writeRam(0x11B2, block)
            val back = cart.readRam(0x11B2, block.size)
            if (!back.contentEquals(block)) throw IOException("Verify failed. Clean the contacts.")
        } finally {
            cart.endRamAccess()
        }
    }

    /**
     * Photo! (a replacement camera ROM on flash carts) keeps up to 7 more "rolls" of 30 photos in the cart's ROM:
     * roll n is a byte-for-byte copy of the 128 KB save at ROM 0x20000 × (n + 1), two 8 KB RAM banks per 16 KB ROM
     * bank (gb-photo's slot_to_sector). A roll counts only if its album block is valid. Read-only. Returns
     * (roll number from 1, save) for each roll in use.
     */
    override fun readRolls(progress: Progress?): List<Pair<Int, ByteArray>> {
        cart.setModeDmg()
        try {
            val used = (0 until ROLLS).filter { n ->
                selectRom(rollBank(n, 0))
                CameraSave.validAlbumBlock(cart.readRom(ROM_WINDOW + CameraSave.ALBUM_START, 37))
            }
            val total = used.size * ROLL_BANKS
            var done = 0
            return used.map { n ->
                val data = ByteArray(CameraSave.SAVE_SIZE)
                for (k in 0 until ROLL_BANKS) {
                    selectRom(rollBank(n, k))
                    cart.readRom(ROM_WINDOW, ROM_BANK_SIZE).copyInto(data, k * ROM_BANK_SIZE)
                    progress?.update(++done, total)
                }
                n + 1 to data
            }
        } finally { selectRom(1) }
    }

    override fun readRomBanks(first: Int, count: Int): ByteArray {
        cart.setModeDmg()
        try {
            val out = ByteArray(count * ROM_BANK_SIZE)
            for (k in 0 until count) { selectRom(first + k); cart.readRom(ROM_WINDOW, ROM_BANK_SIZE).copyInto(out, k * ROM_BANK_SIZE) }
            return out
        } finally { selectRom(1) }
    }

    /** Any game's save, as big as its header says, read bank by bank the way its cartridge switches them. */
    fun readGameSave(progress: Progress): Pair<String, ByteArray> {
        val h = game().first; val raw = cart.readRom(0, 0x150)
        val size = GameSaves.size(h.type, raw[0x149].toInt() and 0xFF)
        val mbc = GameSaves.mbc(h.type)
        if (size == 0 || mbc == null) throw IOException("\"${h.title}\" has no save the reader can copy.")
        val out = ByteArray(size)
        cart.beginRamAccess()
        try {
            gameBanks(mbc, size) { bank, from, n -> var pos = 0
                while (pos < n) { val k = minOf(CHUNK, n - pos); cart.readRam(pos, k).copyInto(out, from + pos); pos += k; progress.update(from + pos, size) } }
        } finally { endGameBanks(mbc); cart.endRamAccess() }
        return h.title to out
    }

    /** Writes [save] over the game's save and reads it back to check. It must be the size the header says. */
    fun writeGameSave(given: ByteArray, progress: Progress) {
        val h = game().first; val raw = cart.readRom(0, 0x150)
        val size = GameSaves.size(h.type, raw[0x149].toInt() and 0xFF)
        val mbc = GameSaves.mbc(h.type) ?: throw IOException("\"${h.title}\" has no save the reader can write.")
        // Emulators put a clock's state after an MBC3 save (44 or 48 bytes): the cartridge keeps that itself.
        val save = if (given.size - size in 1..48 && mbc == GameSaves.Mbc.MBC3) given.copyOf(size) else given
        if (save.size != size) throw IOException("That backup is ${save.size / 1024.0} KB; \"${h.title}\" takes ${size / 1024.0} KB.".replace(".0 KB", " KB"))
        cart.beginRamAccess()
        try {
            gameBanks(mbc, size) { _, from, n -> var pos = 0
                while (pos < n) { val k = minOf(CHUNK, n - pos); cart.writeRam(pos, save.copyOfRange(from + pos, from + pos + k)); pos += k; progress.update(from + pos, size * 2) } }
            gameBanks(mbc, size) { _, from, n -> var pos = 0
                while (pos < n) { val k = minOf(CHUNK, n - pos); val got = cart.readRam(pos, k)
                    // MBC2 keeps only the low four bits.
                    for (i in 0 until k) { val a = got[i].toInt(); val b = save[from + pos + i].toInt(); if ((if (mbc == GameSaves.Mbc.MBC2) (a xor b) and 0x0F else a xor b) != 0)
                        throw IOException("Verify failed at 0x%05X. Clean the contacts.".format(from + pos + i)) }
                    pos += k; progress.update(size + from + pos, size * 2) } }
        } finally { endGameBanks(mbc); cart.endRamAccess() }
    }

    /** Calls [each] (bank, offset in the save, bytes in it) with that bank switched in at 0xA000. */
    private fun gameBanks(mbc: GameSaves.Mbc, size: Int, each: (Int, Int, Int) -> Unit) {
        val banks = maxOf(1, size / BANK_SIZE)
        // MBC1 switches save banks only in its second mode.
        if (mbc == GameSaves.Mbc.MBC1 && banks > 1) cart.cartWrite(0x6000, 1)
        for (b in 0 until banks) {
            if (mbc != GameSaves.Mbc.NONE && mbc != GameSaves.Mbc.MBC2) cart.selectRamBank(b)
            each(b, b * BANK_SIZE, minOf(BANK_SIZE, size))
        }
    }
    private fun endGameBanks(mbc: GameSaves.Mbc) {
        if (mbc != GameSaves.Mbc.NONE && mbc != GameSaves.Mbc.MBC2) cart.selectRamBank(0)
        if (mbc == GameSaves.Mbc.MBC1) cart.cartWrite(0x6000, 0)
    }

    override fun checkLsdj(): String {
        val h = game().first
        if (!LsdjSave.isLsdj(h.title)) throw IOException("\"${h.title}\" isn't LSDj.")
        return h.title
    }

    override fun game(): Pair<SgbBorder.Header, (Int) -> ByteArray> {
        cart.setModeDmg()
        var h = SgbBorder.Header(cart.readRom(0, 0x150))
        if (!h.valid) { Thread.sleep(150); h = SgbBorder.Header(cart.readRom(0, 0x150)) }
        if (!h.valid) throw IOException("No cartridge found. Reseat it.")
        return h to { n -> readBank(h.type, n) }
    }

    /** ROM bank [n] of any game, switched the way its cartridge does it. Only the ROM bank registers are touched, never the save. */
    private fun readBank(type: Int, n: Int): ByteArray {
        var from = ROM_WINDOW
        if (n == 0) from = 0
        else when (type) {
            0x00, 0x08, 0x09 -> {}
            in 0x01..0x03, 0xFF -> {
                // The low five bits can't be 0 in the upper window: those banks show in the lower one.
                val low = n and 0x1F
                cart.cartWrite(0x6000, if (low == 0) 1 else 0); cart.cartWrite(0x4000, n shr 5)
                if (low == 0) from = 0 else cart.cartWrite(0x2000, low)
            }
            in 0x19..0x1E -> { cart.cartWrite(0x3000, n shr 8); cart.cartWrite(0x2000, n and 0xFF) }
            else -> cart.cartWrite(0x2100, n and 0xFF)
        }
        return cart.readRom(from, ROM_BANK_SIZE)
    }

    /** The camera's ROM bank register (MAC-GBD, like MBC5's low byte). */
    private fun selectRom(bank: Int) = cart.cartWrite(0x2100, bank)

    companion object {
        const val ROLLS = 7
        const val ROLL_BANKS = 8
        const val ROM_BANK_SIZE = 0x4000
        const val ROM_WINDOW = 0x4000
        /** The 16 KB ROM bank holding part [k] (0..7) of Photo! roll [n] (0..6). */
        fun rollBank(n: Int, k: Int) = 8 * (n + 1) + k

        /** The RAM bank holding a photo slot (two slots per 8 KiB bank, from bank 1). */
        fun bankOf(slot: Int) = CameraSave.slotOffset(slot) / BANK_SIZE

        const val BANKS = 16
        const val BANK_SIZE = 0x2000
        const val CHUNK = 0x200
    }
}
