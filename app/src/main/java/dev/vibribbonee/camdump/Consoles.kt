package dev.vibribbonee.camdump

/** Which console a game file is for: what loading it unlocks ([CamViewModel.unlock]). */
object Consoles {
    /** An Advance game, a Color game (also one that runs on both), else a Game Boy game; null if it's no game. */
    fun of(rom: ByteArray): IntroStyle? = when {
        advance(rom) -> IntroStyle.GBA
        rom.size >= 0x150 && SgbBorder.Header(rom).game -> if (rom[0x143].toInt() and 0x80 != 0) IntroStyle.GBC else IntroStyle.DMG
        else -> null
    }

    /** An Advance game's header: the fixed 0x96 and its own check byte. */
    fun advance(rom: ByteArray): Boolean {
        if (rom.size < 0xC0 || rom[0xB2] != 0x96.toByte()) return false
        var c = 0
        for (i in 0xA0..0xBC) c -= rom[i]
        return ((c - 0x19) and 0xFF) == (rom[0xBD].toInt() and 0xFF)
    }
}
