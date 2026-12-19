package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintGridTest {
    private val black = IntArray(4 * 4) { 0x000000 }.also { it[0] = 0xFFFFFF } // one white pixel so there is a range

    @Test fun gridLeavesAWhiteLineBetweenPixelsWhenThereIsRoom() {
        val d = PrintJobs.dither(black, 4, 4, 20, 0, grid = true) // 5 dots per pixel
        assertEquals(20, d.w)
        // Pixel (1,1) is black: its 4x4 inside is inked, its last column and row are white.
        assertTrue(d.ink[6 * 20 + 6])
        assertFalse(d.ink[6 * 20 + 9])
        assertFalse(d.ink[9 * 20 + 6])
    }

    @Test fun noGridWhenPixelsAreTooSmall() {
        val with = PrintJobs.dither(black, 4, 4, 12, 0, grid = true) // 3 dots per pixel
        val without = PrintJobs.dither(black, 4, 4, 12, 0)
        assertTrue(with.ink.contentEquals(without.ink))
    }

    @Test fun gridFitsOnlyOnWideMedia() {
        assertTrue(PrintJobs.gridFits(QlMedia.all.first { it.id == "62" }))
        assertFalse(PrintJobs.gridFits(QlMedia.all.first { it.id == "29" }))
        assertFalse(PrintJobs.gridFits(PtTape.all.first { it.id == "12" }))
    }
}

class PrintFillTest {
    @Test fun fillUsesTheWholeWidthAndWholeDotsDoNot() {
        val px = IntArray(160 * 144) { if (it % 2 == 0) 0 else 0xFFFFFF }
        val crisp = PrintJobs.dither(px, 160, 144, 696, 0)
        val fill = PrintJobs.dither(px, 160, 144, 696, 0, fill = true)
        assertEquals(640, crisp.w)
        assertEquals(696, fill.w)
    }
}
