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
        // Pixel (1,1) is black: its inside is inked, its last column and row are dotted (every other dot white).
        assertTrue(d.ink[6 * 20 + 6])
        assertFalse(d.ink[7 * 20 + 9]); assertTrue(d.ink[6 * 20 + 9])
        assertFalse(d.ink[9 * 20 + 7]); assertTrue(d.ink[9 * 20 + 6])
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
    @Test fun fillTrimsTheBorderInsteadOfStretching() {
        val px = IntArray(160 * 144) { if (it % 2 == 0) 0 else 0xFFFFFF }
        val roll = QlMedia.all.first { it.id == "62" }
        assertEquals(640, PrintJobs.dither(px, 160, 144, roll.printableW, 0).w)
        val (t, tw, th) = PrintJobs.trimToFill(px, 160, 144, roll.printableW, 0)
        assertEquals(roll.printableW / 5, tw)
        assertTrue((160 - tw) / 2 <= PrintJobs.MAX_TRIM)
        // Whole 5-dot pixels: no mixels.
        assertEquals(tw * 5, PrintJobs.dither(t, tw, th, roll.printableW, 0).w)
        // A photo without a frame is never cut.
        assertEquals(128, PrintJobs.trimToFill(IntArray(128 * 112), 128, 112, roll.printableW, 0).second)
    }
}

class PrintGridToneTest {
    @Test fun blackStaysMostlyInkedUnderTheGrid() {
        val black = IntArray(16 * 16) { if (it == 0) 0xFFFFFF else 0 }
        val d = PrintJobs.dither(black, 16, 16, 64, 0, grid = true)
        assertTrue(d.ink.count { it } > d.ink.size * 0.75)
    }

    @Test fun gridKeepsMiddleShadesAboutAsDarkAsWithout() {
        val gray = IntArray(16 * 16) { if (it == 0) 0xFFFFFF else if (it == 1) 0x000000 else 0x555555 }
        fun coverage(d: Dots) = d.ink.count { it }.toDouble() / d.ink.size
        val plain = coverage(PrintJobs.dither(gray, 16, 16, 64, 0))
        val grid = coverage(PrintJobs.dither(gray, 16, 16, 64, 0, grid = true))
        assertTrue("grid $grid vs plain $plain", grid > plain * 0.92)
    }
}

class CleanWhitesTest {
    @Test fun grainOnPaperGoesWhiteButLightGrayStays() {
        val px = intArrayOf(0xF2F2F2, 0xE0E6DA, 0xAAAAAA, 0xB4B4B4, 0x000000)
        PrintJobs.cleanWhites(px)
        assertEquals(0xFFFFFFFF.toInt(), px[0]); assertEquals(0xFFFFFFFF.toInt(), px[1])
        assertEquals(0xAAAAAA, px[2]); assertEquals(0xB4B4B4, px[3]); assertEquals(0, px[4])
    }
}

class CropWhiteSidesTest {
    @Test fun cropsOnlyBlankColumns() {
        val w = 10; val h = 2
        val px = IntArray(w * h) { 0xFFFFFFFF.toInt() }.also { it[4] = 0; it[w + 6] = 0 }
        val (out, cw) = PrintJobs.cropWhiteSides(px, w, h, margin = 0)
        assertEquals(3, cw)
        assertEquals(0, out[0]); assertEquals(0, out[cw + 2])
    }
}
