package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Test

class GameSavesTest {
    @Test fun sizesFromTheHeader() {
        assertEquals(0x2000, GameSaves.size(0x03, 2))   // MBC1, 8 KB
        assertEquals(0x8000, GameSaves.size(0x13, 3))   // MBC3, 32 KB
        assertEquals(0x20000, GameSaves.size(0x1B, 4))  // MBC5, 128 KB
        assertEquals(512, GameSaves.size(0x06, 0))      // MBC2: its own 512 half-bytes
        assertEquals(0x20000, GameSaves.size(0xFC, 4))  // a camera
        assertEquals(0x800, GameSaves.size(0x09, 1))    // no mapper, 2 KB
    }

    @Test fun noBatteryOrUnsupportedIsNothing() {
        assertEquals(0, GameSaves.size(0x02, 2))  // MBC1 + RAM, no battery
        assertEquals(0, GameSaves.size(0x01, 0))
        assertEquals(0, GameSaves.size(0x22, 0))  // MBC7's EEPROM
        assertEquals(0, GameSaves.size(0x0F, 0))  // a clock, no RAM
    }

    @Test fun fileNames() {
        assertEquals("POKEMON RED 2026-01-02.sav", GameSaves.fileName("POKEMON RED", "2026-01-02"))
        assertEquals("GAME x.sav", GameSaves.fileName("/:*", "x"))
    }
}
