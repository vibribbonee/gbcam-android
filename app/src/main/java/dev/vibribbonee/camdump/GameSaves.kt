package dev.vibribbonee.camdump

/**
 * Saves of any game cartridge (nanoloop, Pokémon, …): which ones the reader can back up and restore, how big they are
 * and how their banks are switched. Only battery-backed RAM; clock chips and EEPROMs (MBC7) are left out.
 */
object GameSaves {
    enum class Mbc { NONE, MBC1, MBC2, MBC3, MBC5, HUC1, CAMERA }

    /** How the cartridge's save banks are switched, for battery-backed types; null: no save, or one the reader can't do. */
    fun mbc(type: Int): Mbc? = when (type) {
        0x09 -> Mbc.NONE
        0x03 -> Mbc.MBC1
        0x06 -> Mbc.MBC2
        0x10, 0x13 -> Mbc.MBC3
        0x1B, 0x1E -> Mbc.MBC5
        0xFF -> Mbc.HUC1
        0xFC -> Mbc.CAMERA
        else -> null
    }

    /** The save's size in bytes from the header's cartridge type and RAM size code (0x147, 0x149); 0 = nothing to save. */
    fun size(type: Int, ramCode: Int): Int {
        val m = mbc(type) ?: return 0
        if (m == Mbc.MBC2) return 512
        val s = when (ramCode) { 1 -> 0x800; 2 -> 0x2000; 3 -> 0x8000; 4 -> 0x20000; 5 -> 0x10000; else -> 0 }
        // Without banking only the one 8 KB window is there.
        return if (m == Mbc.NONE) minOf(s, 0x2000) else s
    }

    /** A file name for a backup: the game's title, safe for any file system. */
    fun fileName(title: String, stamp: String) = (title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifEmpty { "GAME" }) + " $stamp.sav"
}
