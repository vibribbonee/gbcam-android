package dev.vibribbonee.camdump

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class PrintJobsTest {
    private val pal = Palettes.builtIn[0].colors

    /** A 160×144 test picture using the four shades in bands and blocks. */
    private fun picture(): IntArray = IntArray(160 * 144) { i ->
        val x = i % 160; val y = i / 160
        0xFF000000.toInt() or pal[((x / 20) + (y / 36)) % 4]
    }

    @Test fun packBitsRoundTrips() {
        val r = Random(7)
        repeat(300) {
            val n = r.nextInt(1, 300)
            val data = ByteArray(n) { if (r.nextInt(3) == 0) r.nextInt(256).toByte() else (r.nextInt(3) * 85).toByte() }
            assertArrayEquals(data, PrintJobs.unpackBits(PrintJobs.packBits(data)))
        }
        assertArrayEquals(ByteArray(90), PrintJobs.unpackBits(PrintJobs.packBits(ByteArray(90))))
    }

    @Test fun ditherUsesWholeDotsAndFourLevels() {
        val d = PrintJobs.dither(picture(), 160, 144, 576, 0)
        assertEquals(480, d.w); assertEquals(432, d.h)            // 3 dots per Game Boy pixel on 80 mm paper
        // White prints nothing, black prints everything.
        val white = (0 until 3 * 3).count { d.ink[(it / 3) * d.w + it % 3] }
        assertEquals(0, white)
        val blackX = 60 * 3; val black = (0 until 9).count { d.ink[(it / 3) * d.w + blackX + it % 3] }
        assertEquals(9, black)
    }

    @Test fun layoutsFitTheMedia() {
        for (m in QlMedia.all) {
            val d = PrintJobs.layout(picture(), 160, 144, m)
            assertEquals(m.printableW, d.w)
            if (!m.endless) assertEquals(m.printableH, d.h)
        }
        for (t in PtTape.all) assertEquals(t.printPins, PrintJobs.layout(picture(), 160, 144, t).h)
        for (p in ReceiptPaper.all) assertEquals(p.dots, PrintJobs.layout(picture(), 160, 144, p).w)
    }

    @Test fun escPosHasOneRasterBand() {
        val d = PrintJobs.layout(picture(), 160, 144, ReceiptPaper.all[0])
        val job = PrintJobs.escPos(d)
        assertTrue(job.size > d.w / 8 * d.h)
        assertEquals(0x1D.toByte(), job[5]); assertEquals(0x76.toByte(), job[6])
    }

    @Test fun speedGoesAlongWithTheJobOnly() {
        val receipt = ReceiptPaper.all[0]; val d = PrintJobs.layout(picture(), 160, 144, receipt)
        val normal = PrintJobs.job(d, receipt); val slow = PrintJobs.job(d, receipt, PrintSpeed.SLOW); val fast = PrintJobs.job(d, receipt, PrintSpeed.FAST)
        // The command, then the same picture, then a reset so other apps get the printer's own speed.
        assertEquals(normal.size + 7 + 2, slow.size)
        assertEquals(listOf<Byte>(0x1D, 0x28, 0x4B, 2, 0, 0x32, 1), slow.slice(5..11)); assertEquals(9.toByte(), fast[11])
        assertEquals(listOf<Byte>(0x1B, 0x40), slow.takeLast(2))
        // QL: only the quality bit differs, and quality is what it always was.
        val label = QlMedia.all[0]; val l = PrintJobs.layout(picture(), 160, 144, label)
        val best = PrintJobs.job(l, label); val quick = PrintJobs.job(l, label, PrintSpeed.FAST)
        assertTrue(best.contentEquals(PrintJobs.job(l, label, PrintSpeed.SLOW)))
        assertEquals(listOf(0x40), best.indices.filter { best[it] != quick[it] }.map { (best[it].toInt() xor quick[it].toInt()) and 255 })
    }

    /** Writes jobs and the dot picture for tools/check_print_jobs.py (compares against brother_ql and ptouch). */
    @Test fun writeReferenceJobs() {
        val out = System.getenv("PRINT_REF_OUT"); assumeTrue(out != null)
        val dir = File(out!!).apply { mkdirs() }
        fun pbm(name: String, d: Dots) {
            val rowBytes = (d.w + 7) / 8
            val body = ByteArray(rowBytes * d.h)
            for (y in 0 until d.h) for (x in 0 until d.w) if (d.ink[y * d.w + x]) body[y * rowBytes + x / 8] = (body[y * rowBytes + x / 8].toInt() or (0x80 ushr (x % 8))).toByte()
            File(dir, "$name.pbm").writeBytes("P4\n${d.w} ${d.h}\n".toByteArray() + body)
        }
        for (id in listOf("62", "29", "62x29", "23x23")) {
            val m = QlMedia.all.first { it.id == id }
            val d = PrintJobs.layout(picture(), 160, 144, m)
            pbm("ql_$id", d); File(dir, "ql_$id.bin").writeBytes(PrintJobs.brotherQl(d, m))
        }
        for (id in listOf("12", "24")) {
            val t = PtTape.all.first { it.id == id }
            val d = PrintJobs.layout(picture(), 160, 144, t)
            pbm("pt_$id", d); File(dir, "pt_$id.bin").writeBytes(PrintJobs.brotherPt(d, t))
        }
    }

    @org.junit.Test fun thermalLookSpreadsDotsAndKeepsPaperWhite() {
        // One dot in the middle of 5 × 5: its neighbours darken a little, far corners stay paper.
        val ink = BooleanArray(25); ink[12] = true
        val px = PrintJobs.thermalLook(Dots(5, 5, ink))
        fun lum(c: Int) = (c shr 8) and 255
        org.junit.Assert.assertTrue(lum(px[12]) < 0x40)
        org.junit.Assert.assertTrue(lum(px[11]) in 0x41 until 0xF0)
        org.junit.Assert.assertEquals(0xF6, lum(px[0]))
    }

    @org.junit.Test fun calibrationStacksEveryStep() {
        val ql = QlMedia.all.first { it.id == "62" }
        val d = PrintJobs.calibration(ql)
        // What to look for, then the strip, four dots a pixel with 2 mm around them.
        org.junit.Assert.assertEquals(696, d.w); org.junit.Assert.assertEquals((PrintJobs.GUIDE_H + PrintJobs.STRIP_H) * 4 + 48, d.h)
        // Each row its own darkness: the light grey box has more ink from row to row.
        fun ink(row: Int) = (0 until 80).sumOf { y -> (0 until 112).count { x -> d.ink[(24 + (PrintJobs.GUIDE_H + PrintJobs.STRIP_BAND + row * 24 + 2) * 4 + y) * d.w + 28 + 54 * 4 + x] } }
        val inks = List(5) { ink(it) }; org.junit.Assert.assertEquals(inks.sorted(), inks); org.junit.Assert.assertTrue(inks[0] < inks[4])
        // A cut label gets one label, not one a row.
        val cut = QlMedia.all.first { it.id == "62x29" }
        PrintJobs.calibration(cut).let { org.junit.Assert.assertEquals(cut.printableW to cut.printableH, it.w to it.h) }
        // Every guide line fits the strip.
        PrintJobs.CALIBRATE_GUIDE.forEach { org.junit.Assert.assertTrue(it, 2 + PixelFont.width(it, 1) <= 160) }
        val tape = PtTape.all.first { it.id == "24" }
        org.junit.Assert.assertEquals(tape.printPins, PrintJobs.calibration(tape).h)
    }

    @org.junit.Test fun calibrationGoesFurtherWhenNoneFit() {
        val first = PrintJobs.CALIBRATE_FIRST
        org.junit.Assert.assertEquals(1.0, first[PrintJobs.DARKNESS_DEFAULT - 1], 1e-9)
        // Rows always run light → dark (a bigger curve is lighter).
        val darker = PrintJobs.calibrateNext(first, darker = true)
        org.junit.Assert.assertTrue(darker.max() < first.min())
        org.junit.Assert.assertEquals(darker, darker.sortedDescending())
        val lighter = PrintJobs.calibrateNext(first, darker = false)
        org.junit.Assert.assertTrue(lighter.min() > first.max())
        org.junit.Assert.assertEquals(lighter, lighter.sortedDescending())
    }
}
