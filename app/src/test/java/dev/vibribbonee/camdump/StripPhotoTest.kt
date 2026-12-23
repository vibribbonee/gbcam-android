package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

/** Made-up photos of a printed strip: turned, tilted, in a shadow, with noise, on a dark or a busy table. */
class StripPhotoTest {
    private val ql = QlMedia.all.first { it.id == "62" }
    private val scales = PrintJobs.CALIBRATE_FIRST

    /** [w] × [h] with the print in it, [turn] degrees round, [size] of the photo's height tall and [tilt] narrower at the top. */
    private fun photo(media: PrintMedia, profile: ThermalProfile, turn: Double, w: Int = 1500, h: Int = 1200, size: Double = 0.8, tilt: Double = 0.15, dim: Double = 1.0, busy: Boolean = false, strip: List<Double> = scales): Pair<IntArray, Int> {
        val d = PrintJobs.calibration(media, strip); val look = PrintJobs.thermalLook(d, profile); val paper = 30
        val a = Math.toRadians(turn); val ca = cos(a); val sa = sin(a); val per = d.h / (h * size); val rnd = java.util.Random(7)
        val out = IntArray(w * h) { i -> var sum = 0.0
            for (s in 0 until 4) { val x = i % w + 0.25 + 0.5 * (s % 2) - w / 2; val y = i / w + 0.25 + 0.5 * (s / 2) - h / 2
                val u0 = (x * ca + y * sa) * per; val v0 = (-x * sa + y * ca) * per; val z = 1 + tilt * v0 / d.h; val u = u0 / z + d.w / 2.0; val v = v0 / z + d.h / 2.0
                val c = if (u >= 0 && v >= 0 && u < d.w && v < d.h) look[v.toInt() * d.w + u.toInt()] and 255
                    else if (u >= -paper && v >= -paper && u < d.w + paper && v < d.h + paper) 0xF6
                    else if (busy && ((x / 23).toInt() + (y / 31).toInt()) % 2 == 0) 0xB0 else 0x38
                sum += Math.pow(c / 255.0, 2.2) / 4 }
            // A lamp to one side: the far corner gets under half the light.
            val light = dim * (1.0 - 0.55 * (i % w + i / w) / (w + h))
            val g = (Math.pow(sum * light, 1 / 2.2) * 255 + rnd.nextGaussian() * 3).toInt().coerceIn(0, 255); (255 shl 24) or g * 0x10101 }
        return out to w
    }
    private fun read(p: Pair<IntArray, Int>): StripPhoto.Result { val (px, w) = p; val h = px.size / w; return StripPhoto.read(StripPhoto.shrink(w, h) { y, row -> px.copyInto(row, 0, y * w, (y + 1) * w) }) }
    private fun best(p: Pair<IntArray, Int>, s: List<Double> = scales): StripPhoto.Best { val r = read(p); assertTrue("not found: $r", r is StripPhoto.Result.Found); return StripPhoto.best((r as StripPhoto.Result.Found).read, s) }

    @Test fun howeverItsHeldItSaysTheSame() {
        val straight = best(photo(ql, ThermalProfile.QL, 0.0, tilt = 0.0)); println("STRIP straight ${straight.scale} ${straight.light} ${straight.dark}")
        for ((turn, tilt, dim, busy) in listOf(listOf(12.0, 0.2, 1.0, 0), listOf(90.0, 0.1, 0.5, 1), listOf(197.0, 0.25, 1.0, 1), listOf(270.0, 0.0, 0.3, 0), listOf(45.0, 0.1, 1.0, 1))) {
            val b = best(photo(ql, ThermalProfile.QL, turn as Double, tilt = tilt as Double, dim = dim as Double, busy = busy == 1, size = if (turn % 90 > 10) 0.62 else 0.8)); println("STRIP $turn ${b.scale} ${b.light} ${b.dark}")
            assertTrue("$turn: ${b.scale} against ${straight.scale}", abs(ln(b.scale / straight.scale)) < 0.08)
        }
    }

    @Test fun aPrinterThatRunsDarkerIsToldToGoLighter() {
        val same = best(photo(ql, ThermalProfile.QL, 5.0)); val dark = best(photo(ql, ThermalProfile.QL.copy(spread = 0.24f), 5.0)); val pale = best(photo(ql, ThermalProfile.QL.copy(spread = 0.04f), 5.0))
        println("STRIP pale ${pale.scale} ${pale.off} same ${same.scale} dark ${dark.scale} ${dark.off}")
        assertTrue(dark.scale > same.scale); assertTrue(pale.scale < same.scale)
    }

    @Test fun aStripThatsAllTooLightOrTooDarkSaysSo() {
        val lighter = scales.map { it * 2.2 }; assertEquals(1, best(photo(ql, ThermalProfile.QL, 3.0, strip = lighter), lighter).off)
        val darker = scales.map { it * 0.35 }; assertEquals(-1, best(photo(ql, ThermalProfile.QL, 3.0, strip = darker), darker).off)
    }

    @Test fun itReadsReceiptsAndCutLabels() {
        for (m in listOf(ReceiptPaper.all[0], ReceiptPaper.all[1], QlMedia.all.first { it.id == "62x29" }, QlMedia.all.first { it.id == "29" })) { val b = best(photo(m, ThermalProfile.QL, 8.0)); println("STRIP ${m.id} ${b.scale} ${b.light} ${b.dark} ${b.off}"); assertEquals(m.id, 0, b.off); assertTrue(m.id, b.light in 0.5..0.8 && b.dark in 0.15..0.45) }
    }

    @Test fun noStripIsNoStrip() {
        val rnd = java.util.Random(3); assertEquals(StripPhoto.Result.None, read(IntArray(900 * 700) { (255 shl 24) or rnd.nextInt(256) * 0x10101 } to 900))
        assertEquals(StripPhoto.Result.None, read(IntArray(900 * 700) { -1 } to 900))
        // Too small to measure isn't guessed at.
        assertTrue(read(photo(ql, ThermalProfile.QL, 0.0, size = 0.2)) !is StripPhoto.Result.Found)
    }
}
