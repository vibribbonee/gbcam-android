package dev.vibribbonee.camdump

/**
 * A song to audio the way LSDj itself plays it: the user's own LSDj ROM runs on [MiniGb] with [GbApu], the song in its
 * save as the song being worked on; once it's up, Start is pressed on the song screen and the sound chip is recorded.
 * Nothing of LSDj is shipped: the ROM is read off the user's cartridge or picked as a file.
 */
class LsdjPlayer(private val banks: Int, private val type: Int, private val rom: (Int) -> ByteArray) {
    val rate = 44100
    private val second = 4194304L

    /** Starts LSDj with [save] in its save RAM and lets it come up. */
    fun boot(save: ByteArray, seconds: Double = BOOT_S): MiniGb {
        val gb = MiniGb(banks, type, rom)
        gb.apu = GbApu(rate)
        save.copyInto(gb.saveRam, 0, 0, minOf(save.size, gb.saveRam.size))
        run(gb, seconds)
        return gb
    }

    /** Runs [gb] for [seconds] of Game Boy time. False if it hit an instruction that doesn't exist. */
    fun run(gb: MiniGb, seconds: Double): Boolean {
        val until = gb.clock + (seconds * second).toLong()
        while (gb.clock < until) { if (gb.stuck) return false; gb.step() }
        return true
    }

    /** Holds [buttons] ([MiniGb.held] bits) for a moment, then lets go. */
    fun press(gb: MiniGb, buttons: Int) { gb.held = buttons; run(gb, 0.12); gb.held = 0; run(gb, 0.12) }

    /**
     * Plays [save]'s working song from the top for up to [maxSeconds]: stereo 16-bit at [rate]. Stops early after
     * [quiet] seconds of silence once it has played. [progress] gets 0..1; [cancel] stops it.
     */
    fun render(save: ByteArray, maxSeconds: Int = 180, quiet: Double = 3.0, progress: (Float) -> Unit = {}, cancel: () -> Boolean = { false }, hum: Boolean = false): ShortArray {
        val out = java.io.ByteArrayOutputStream()
        stream(save, maxSeconds, quiet, cancel, hum) { pcm, t ->
            val b = java.nio.ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN); pcm.forEach { b.putShort(it) }
            out.write(b.array()); progress((t / maxSeconds).toFloat())
        }
        val bytes = out.toByteArray()
        val all = ShortArray(bytes.size / 2); java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(all)
        // Leave off the silence at the end, but keep a short tail.
        var end = all.size; while (end > 2 && kotlin.math.abs(all[end - 1].toInt()) < 300 && kotlin.math.abs(all[end - 2].toInt()) < 300) end -= 2
        return all.copyOf(minOf(all.size, end + rate * 2 / 2))
    }

    /**
     * The same as [render], handing over each quarter second as it's made ([onChunk] gets the stereo samples and the time
     * played so far): for playing while it runs.
     */
    fun stream(save: ByteArray, maxSeconds: Int = 600, quiet: Double = 3.0, cancel: () -> Boolean = { false }, hum: Boolean = false, onChunk: (ShortArray, Double) -> Unit) {
        val buzz = if (hum) Hum(rate) else null
        val gb = boot(save)
        gb.apu!!.drain()
        press(gb, START)
        gb.apu!!.drain()
        val chunk = 0.25; var played = false; var silent = 0.0; var t = 0.0
        while (t < maxSeconds && !cancel()) {
            if (!run(gb, chunk)) break
            val pcm = gb.apu!!.drain()
            val peak = pcm.maxOfOrNull { kotlin.math.abs(it.toInt()) } ?: 0
            if (peak > 300) { played = true; silent = 0.0 } else if (played) silent += chunk
            buzz?.add(pcm)
            t += chunk; onChunk(pcm, t)
            if (played && silent >= quiet) break
        }
    }

    /**
     * What a real Game Boy adds under its sound: the screen's buzz (a raspy 59.7 Hz with its overtones, from the LCD
     * drawing each frame) and a little hiss. Quiet; our own model of it, not a recording.
     */
    class Hum(private val rate: Int) {
        private var t = 0.0; private var lp = 0.0; private var hp = 0.0; private val rnd = java.util.Random(3)
        fun add(pcm: ShortArray) {
            for (i in 0 until pcm.size / 2) {
                t += 59.73 / rate; if (t >= 1) t -= 1
                // A short pulse each frame, softened: the buzz; then the hiss.
                val pulse = if (t < 0.06) 1.0 else if (t < 0.12) -0.5 else 0.0
                lp += (pulse - lp) * 0.25; val b = lp - hp; hp += (lp - hp) * 0.01
                val x = (b * 0.022 + (rnd.nextDouble() * 2 - 1) * 0.0025) * 32767
                for (k in 0..1) pcm[2 * i + k] = (pcm[2 * i + k] + x).coerceIn(-32767.0, 32767.0).toInt().toShort()
            }
        }
    }

    companion object {
        /** A ROM that's LSDj (by its header's title). */
        fun isLsdjRom(b: ByteArray) = b.size >= 0x8000 && b.size % 0x4000 == 0 && LsdjSave.isLsdj(String(b, 0x134, 11, Charsets.US_ASCII))
        const val START = 0x08
        const val BOOT_S = 4.0
    }
}
