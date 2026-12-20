package dev.vibribbonee.camdump

/**
 * How fast the phone camera's viewfinder runs. GAME_BOY times each frame like the real camera: the sensor exposes
 * and reads out in 32446 + 512 + 16 × exposure M-cycles of the cartridge's 1.048576 MHz clock (Pan Docs, "Game Boy
 * Camera"; exposure in 16-cycle steps, 1 to 0xFFFF, so up to about 1 s), and the camera's own auto exposure picks
 * a longer exposure the darker it is. The exposure here comes from the phone's own: its exposure time × ISO / 100
 * (the light the scene needs) taken as the Game Boy exposure, which is an estimate: the two sensors differ.
 * [ROM_MS] is the camera's time to show the picture after it's read out: an estimate too (about one screen frame),
 * no measurement was found.
 */
enum class GbSpeed(val label: String) {
    GAME_BOY("Game Boy"), DOUBLE("2×"), PHONE("Phone");
    companion object {
        const val CLOCK_HZ = 1_048_576.0
        const val ROM_MS = 17L
        /** Exposure steps (16 cycles each) for the phone's exposure time and ISO; mid-room light without them. */
        fun steps(exposure: Pair<Long, Int>?): Int {
            val (ns, iso) = exposure ?: return 0x0300
            val seconds = ns / 1e9 * iso / 100.0
            return (seconds * CLOCK_HZ / 16).toInt().coerceIn(1, 0xFFFF)
        }
        /** One viewfinder frame, in ms. */
        fun frameMs(exposure: Pair<Long, Int>?): Long = ((32446 + 512 + 16.0 * steps(exposure)) / CLOCK_HZ * 1000).toLong() + ROM_MS
    }
}

/** Colour on the Camera page. ONCE: the phone splits each frame into red, green and blue. STEPS: three shots, each
 *  through a simulated filter (the viewfinder shows that channel). FILTERS: three plain shots, you hold real filters. */
enum class ColorStyle(val label: String) { OFF("Off"), ONCE("At once"), STEPS("Shot by shot"), FILTERS("Real filters") }
