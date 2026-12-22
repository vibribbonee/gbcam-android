package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 3D TV / VR files' layouts by name, and the 3DS-style video GBCam writes read back (the splitting is drawn by `sh tools/frames.sh stereoImport`). */
class StereoImportTest {
    @Test fun namesSayTheLayout() {
        assertEquals(StereoImport.Split.SIDE, StereoImport.splitOf("Trip.3D.HSBS.mp4"))
        assertEquals(StereoImport.Split.SIDE, StereoImport.splitOf("beach_SBS_LR.jpg"))
        assertEquals(StereoImport.Split.TOP, StereoImport.splitOf("Film.3D.HTAB.mkv"))
        assertEquals(StereoImport.Split.TOP, StereoImport.splitOf("clip-OU.mp4"))
        assertEquals(StereoImport.Split.ROWS, StereoImport.splitOf("garden interlaced.png"))
        assertNull(StereoImport.splitOf("holiday.mp4"))
        // Words inside other words don't count.
        assertNull(StereoImport.splitOf("TABLE.jpg")); assertNull(StereoImport.splitOf("cobble.jpg"))
        // Red / cyan by its colours; a grey or an ordinary picture isn't.
        val red = 0xFFC02020.toInt(); val cyan = 0xFF20C0C0.toInt(); val grey = 0xFF808080.toInt()
        assertTrue(StereoImport.isRedCyan(IntArray(1000) { when (it % 10) { 0 -> red; 1 -> cyan; else -> grey } }))
        assertFalse(StereoImport.isRedCyan(IntArray(1000) { if (it % 10 == 0) red else grey }))
    }

    @Test fun writtenVideoReadsBack() {
        val tone = ShortArray(16_000) { (8000 * kotlin.math.sin(it * 2 * Math.PI * 440 / 16_000)).toInt().toShort() }
        val blocks = StereoVideo.ima(tone)
        val l = byteArrayOf(1, 2, 3); val r = byteArrayOf(4, 5, 6, 7)
        val f = java.io.File.createTempFile("stereo", ".avi")
        StereoVideo.AviWriter(f, 480, 240, 50_000).use { w -> blocks.forEach { w.sound(it) }; repeat(20) { w.frame(l, r) } }
        val b = f.readBytes(); f.delete()
        val a = StereoVideo.parse(b); assertNotNull(a); a!!
        assertEquals(480, a.w); assertEquals(240, a.h); assertEquals(50_000L, a.frameUs); assertEquals(20, a.frames); assertEquals(16_000, a.rate)
        assertEquals(4, a.right[3].size)
        val back = StereoVideo.pcm(b, a)
        assertTrue(back.size >= tone.size)
        // ADPCM is lossy, but a tone comes back close.
        val err = tone.indices.sumOf { abs(tone[it] - back[it]).toLong() } / tone.size
        assertTrue("error $err", err < 400)
    }

    /** Two halves of the same made-up scene (the near thing shifted) are found; an ordinary picture isn't. */
    @Test fun halvesThatMatchAreEyes() {
        val scene = IntArray(100 * 60) { i -> val x = i % 100; val y = i / 100; (128 + 70 * kotlin.math.sin(x / 4.0) * kotlin.math.cos(y / 6.0) + 40 * kotlin.math.sin((x + y) / 9.0)).toInt() }
        fun eye(shift: Int) = IntArray(40 * 60) { i -> val x = i % 40; val y = i / 40; scene[y * 100 + (x * 2 + 10 + if (y in 25..35) shift else 0)] }
        val l = eye(0); val r = eye(2)
        val sbs = IntArray(80 * 60) { i -> val x = i % 80; val y = i / 80; if (x < 40) l[y * 40 + x] else r[y * 40 + x - 40] }
        assertEquals(StereoImport.Split.SIDE, StereoImport.splitByLook(sbs, 80, 60))
        val tab = IntArray(40 * 120) { i -> val x = i % 40; val y = i / 40; if (y < 60) l[y * 40 + x] else r[(y - 60) * 40 + x] }
        assertEquals(StereoImport.Split.TOP, StereoImport.splitByLook(tab, 40, 120))
        assertNull(StereoImport.splitByLook(IntArray(80 * 60) { i -> val x = i % 80; val y = i / 80; (128 + 100 * kotlin.math.sin(x / 13.0 + y * y / 400.0)).toInt() }, 80, 60))
        assertNull(StereoImport.splitByLook(IntArray(80 * 60) { 128 }, 80, 60))
    }

    /** Columns (or rows) taken in turn from two eyes are found; a smooth ordinary picture isn't striped. */
    @Test fun stripesAreEyes() {
        fun at(x: Int, y: Int) = (128 + 60 * kotlin.math.sin(x / 5.0) + 50 * kotlin.math.cos(y / 7.0)).toInt()
        val cols = IntArray(120 * 80) { i -> val x = i % 120; val y = i / 120; val k = x / 2; if (x % 2 == 0) at(k, y) else at(k + 4, y) }
        assertEquals(StereoImport.Split.COLUMNS, StereoImport.interlaced(cols, 120, 80))
        val rows = IntArray(80 * 120) { i -> val x = i % 80; val y = i / 80; val k = y / 2; if (y % 2 == 0) at(x, k) else at(x + 4, k) }
        assertEquals(StereoImport.Split.ROWS, StereoImport.interlaced(rows, 80, 120))
        assertNull(StereoImport.interlaced(IntArray(120 * 80) { at(it % 120, it / 120) }, 120, 80))
    }
}
