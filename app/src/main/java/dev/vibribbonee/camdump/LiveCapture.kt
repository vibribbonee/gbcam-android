package dev.vibribbonee.camdump

import java.io.IOException

/**
 * Live View: the Game Boy Camera cart takes pictures with no Game Boy, clocked by the reader.
 * Ported from FlashGBX's PocketCameraCapture (PocketCamera.py, GPL-3.0), which follows the camera ROM.
 *
 * Each picture lands where the camera keeps its Last Seen image (bank 0, 0x100..0xEFF), as on a Game Boy.
 * Use it as `LiveCapture(cart).use { it.start(); while (…) it.capture() }`.
 */
class LiveCapture(private val cart: GbxCart) : AutoCloseable {
    private var state: GbxCart.LiveState? = null
    private var contrastSet = -1
    /** The sensor's exposure time; follows the light like the camera's auto exposure. */
    var exposure = 0x1000; private set

    fun start() {
        if (cart.firmware?.canLiveView != true) throw Unsupported()
        state = cart.beginLive()
        Thread.sleep(200)
        cart.beginRamAccess()
        cart.selectRamBank(REGISTERS)
        if (busy() ) { Thread.sleep(100); if (busy()) throw IOException("The Game Boy Camera isn't responding. Reseat it and try again.") }
        // Fixed mid gain, reference voltage and offset; the exposure follows each picture.
        cart.writeRam(1, byteArrayOf(0xE4.toByte(), 0, 0, 0x03, 0xA0.toByte()))
        contrastSet = -1
    }

    private fun busy() = (cart.readRam(0, 1)[0].toInt() and 1) != 0

    /**
     * Takes one picture: 128×112 pixels, 0..3, 0 = lightest. [brightness] and [contrast] are 1..16 like the camera's.
     * [sharpen] is the camera's edge enhancement in both directions (off: horizontal only).
     */
    fun capture(brightness: Int = GbPicture.DEFAULT_BRIGHTNESS, contrast: Int = GbPicture.DEFAULT_CONTRAST, sharpen: Boolean = true): ByteArray {
        val b = brightness.coerceIn(1, 16); val c = contrast.coerceIn(1, 16)
        cart.selectRamBank(REGISTERS)
        if (c != contrastSet) { cart.writeRam(6, GbPicture.thresholdMatrix(c)); contrastSet = c }
        cart.writeRam(1, byteArrayOf((if (sharpen) 0xE4 else 0x24).toByte(), (exposure shr 8).toByte(), exposure.toByte()))
        cart.writeRam(0, byteArrayOf(0x03))
        cart.clockToggle(clocksFor(exposure, sharpen))
        if (busy()) { Thread.sleep(100); if (busy()) throw IOException("The Game Boy Camera isn't responding. Reseat it and try again.") }
        cart.selectRamBank(0)
        val pixels = cart.readRam(0x100, GbPicture.PICTURE_BYTES)
        exposure = nextExposure(exposure, pixels, b)
        return GbPicture.decodeTiles(pixels, 0, GbPicture.W, GbPicture.H)
    }

    override fun close() {
        val s = state ?: return
        state = null
        try { cart.endRamAccess() } catch (_: Exception) {}
        try { cart.endLive(s) } catch (_: Exception) {}
    }

    class Unsupported : IOException(
        "Live View needs a GBxCart RW v1.4 or newer, or a Mini, with firmware L16 or newer. Update it with FlashGBX on a computer, then try again.")

    companion object {
        /** The camera's register bank (A000 status, A001.. settings, A006.. thresholds). */
        const val REGISTERS = 0x10

        fun clocksFor(exposure: Int, sharpen: Boolean): Long = 32446L + (if (sharpen) 0 else 512) + 16L * exposure + 1024

        /** ROM 0A:7B00: exposure correction shifts by metered level. */
        private val EXPOSURE_SHIFTS: IntArray = (intArrayOf(
            2, 3, 3, 3, 4, 3, 4, 4, 4, 4, 4, 4, 4, 4, 4, 4,
            4, 4, 4, 5, 4, 5, 5, 5, 5, 5, 6, 5, 6, 6, 6, 7,
            7, 8, 9, 16, 16, 16, 9, 8, 7, 7, 6, 6, 5, 6, 5, 5,
            5, 5, 4, 5,
        ) + IntArray(28) { 4 } + IntArray(80) { 3 })

        /**
         * The camera's auto exposure (ROM 0A:4FBD / 0A:4000): weighted samples of the picture's dark bits give a
         * light level; too bright shortens the exposure, too dark lengthens it. [pixels] is the picture's tiles.
         */
        fun nextExposure(exposure: Int, pixels: ByteArray, brightness: Int): Int {
            var total = 0
            fun bits(i: Int) = Integer.bitCount(pixels[i].toInt() and 0xFF)
            for (row in 0 until 10) for (col in intArrayOf(0, 22, 44, 50, 72, 94, 100, 122, 128, 150, 172, 178)) {
                val o = 0x220 + row * 0x103 + col
                total += 2 * (bits(o) + 2 * bits(o + 1))
            }
            for (row in 0 until 6) for (col in intArrayOf(0, 22, 44, 50, 72, 94, 100, 122)) {
                val o = 0x440 + row * 0x100 + col
                total += bits(o) + 2 * bits(o + 1)
            }
            val divisor = 12 * (17 - brightness.coerceIn(1, 16))
            val level = minOf(159, total / divisor)
            val step = exposure shr EXPOSURE_SHIFTS[level]
            return (if (level < 36) exposure - step else exposure + step).coerceIn(0x10, 0xFFFF)
        }
    }
}
