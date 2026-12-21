package dev.vibribbonee.camdump

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LsdjSaveTest {
    /** A made-up song: "rb" marks, default instruments and waves, runs, C0 / E0 bytes and some noise. */
    private fun song(seed: Int, noise: Int = 2000): ByteArray {
        val s = ByteArray(LsdjSave.SONG)
        val r = java.util.Random(seed.toLong())
        for (i in 0 until noise) s[r.nextInt(LsdjSave.SONG)] = r.nextInt(256).toByte()
        for (k in 0 until 20) LsdjSave.DEFAULT_INSTRUMENT.copyInto(s, 0x3080 + k * 16)
        for (k in 0 until 16) LsdjSave.DEFAULT_WAVE.copyInto(s, 0x6000 + k * 16)
        s[0x100] = 0xC0.toByte(); s[0x101] = 0xE0.toByte(); s[0x102] = 0xE0.toByte(); s[0x103] = 0xC0.toByte()
        for (m in listOf(0x1E78, 0x3E80, 0x7FF0)) { s[m] = 'r'.code.toByte(); s[m + 1] = 'b'.code.toByte() }
        return s
    }

    @Test fun packsAndUnpacks() {
        for (seed in 0 until 6) {
            val s = song(seed, noise = seed * 3000)
            val blocks = LsdjSave.pack(s, (1..191).toList())!!
            val flat = blocks.fold(ByteArray(0)) { a, b -> a + b }
            val (back, read) = LsdjSave.unpack(flat, 0, follow = false, firstBlock = 1)
            assertArrayEquals(s, back)
            assertEquals(blocks.size, read.size)
        }
    }

    @Test fun shortForms() {
        // A song of zeros is one run after another (255 at a time), all in one block.
        val zeros = LsdjSave.pack(ByteArray(LsdjSave.SONG), (1..191).toList())!!
        assertEquals(1, zeros.size)
        assertEquals(0xC0, zeros[0][0].toInt() and 0xFF); assertEquals(0, zeros[0][1].toInt()); assertEquals(255, zeros[0][2].toInt() and 0xFF)
        // Default instruments: E0 F1 count.
        val s = ByteArray(LsdjSave.SONG); for (k in 0 until 3) LsdjSave.DEFAULT_INSTRUMENT.copyInto(s, k * 16)
        val b = LsdjSave.pack(s, (1..191).toList())!![0]
        assertEquals(listOf(0xE0, 0xF1, 3), (0..2).map { b[it].toInt() and 0xFF })
    }

    @Test fun addsListsExportsAndDeletes() {
        var sav = LsdjSave.empty(song(9))
        assertTrue(sav.valid); assertEquals(191, sav.freeBlocks); assertTrue(sav.songs.isEmpty())
        val a = LsdjSave.SongFile("FIRST", 3, song(1, 9000)); val b = LsdjSave.SongFile("second!", 0x1A, song(2, 500))
        val (s1, r1) = sav.with(a)!!
        assertEquals(LsdjSave.HEADER until LsdjSave.FIRST, r1.last())
        sav = s1.with(b)!!.first
        assertEquals(listOf("FIRST", "SECONDX"), sav.songs.map { it.name })
        assertEquals(listOf(3, 0x1A), sav.songs.map { it.version })
        assertArrayEquals(a.song, sav.file(0).song)
        assertArrayEquals(b.song, sav.file(1).song)
        // Through a .lsdsng and back.
        val f = LsdjSave.readFile(sav.file(1).bytes())
        assertEquals("SECONDX", f.name); assertEquals(0x1A, f.version); assertArrayEquals(b.song, f.song)
        // Deleting the first leaves the second untouched and frees its blocks; the next song reuses them.
        val used = 191 - sav.freeBlocks
        val gone = sav.without(0)
        assertEquals(listOf(1), gone.songs.map { it.slot })
        assertArrayEquals(b.song, gone.file(1).song)
        assertEquals(sav.songs[0].blocks.size, gone.freeBlocks - sav.freeBlocks)
        val again = gone.with(LsdjSave.SongFile("THIRD", 0, song(3, 4000)))!!.first
        assertEquals(listOf(0, 1), again.songs.map { it.slot })
        assertEquals("THIRD", again.name(0))
        assertArrayEquals(b.song, again.file(1).song)
        assertTrue(used > 0)
    }

    @Test fun songsSplitOverScatteredBlocks() {
        // A song whose blocks aren't next to each other is followed by its jumps.
        var sav = LsdjSave.empty()
        repeat(3) { sav = sav.with(LsdjSave.SongFile("S$it", 0, song(10 + it, 12000)))!!.first }
        sav = sav.without(1)
        val big = LsdjSave.SongFile("BIG", 0, song(20, 30000))
        val withBig = sav.with(big)!!.first
        val bl = withBig.songs.first { it.name == "BIG" }.blocks
        assertTrue("blocks are scattered: $bl", bl.zipWithNext().any { (x, y) -> y != x + 1 })
        assertArrayEquals(big.song, withBig.file(1).song)
        assertArrayEquals(sav.file(0).song, withBig.file(0).song)
    }

    @Test fun fullSaveSaysNo() {
        var sav: LsdjSave = LsdjSave.empty()
        var added = 0
        while (true) { val n = sav.with(LsdjSave.SongFile("N$added", 0, song(100 + added, 30000))) ?: break; sav = n.first; added++ }
        assertTrue(added in 1..31)
        assertNull(sav.with(LsdjSave.SongFile("MORE", 0, song(7, 30000))))
    }

    @Test fun recognises() {
        assertTrue(LsdjSave.isLsdj("LSDj-v9.4.2"))
        assertTrue(!LsdjSave.looksLike(ByteArray(LsdjSave.SIZE)))
    }
}
