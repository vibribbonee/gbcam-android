package dev.vibribbonee.camdump

/**
 * A song to audio the way LSDj itself plays it: the user's own LSDj ROM runs on [MiniGb] with [GbApu], the song in its
 * save as the song being worked on; once it's up, Start is pressed on the song screen and the sound chip is recorded.
 * Nothing of LSDj is shipped: the ROM is read off the user's cartridge or picked as a file.
 */
class LsdjPlayer(private val banks: Int, private val type: Int, /** Runs as a Game Boy Color. */ private val color: Boolean = false, private val rom: (Int) -> ByteArray) {
    val rate = 44100
    private val second = 4194304L

    /** Starts LSDj with [save] in its save RAM and lets it come up ([cancel]: gives up early). */
    fun boot(save: ByteArray, seconds: Double = BOOT_S, cancel: () -> Boolean = { false }): MiniGb {
        val gb = MiniGb(banks, type, superGb = false, color = color, bank = rom)
        gb.apu = GbApu(rate, color)
        save.copyInto(gb.saveRam, 0, 0, minOf(save.size, gb.saveRam.size))
        var t = 0.0; while (t < seconds && !cancel()) { run(gb, 0.25); t += 0.25 }
        return gb
    }

    /**
     * A save LSDj has made itself. On one without a song it first tests the whole cartridge (some 25 s) and only then
     * writes an empty song: here that runs as fast as it goes, so a new song opens at once and Start isn't pressed in
     * the middle of the test. Null if it never got there.
     */
    fun fresh(cancel: () -> Boolean = { false }): ByteArray? {
        val gb = boot(LsdjSave.empty().bytes, 1.0, cancel)
        for (i in 0 until 120) {
            if (cancel() || !run(gb, 1.0)) return null
            gb.apu!!.drain()
            if (LsdjSave.songLooksRight(gb.saveRam.copyOf(LsdjSave.SONG))) { run(gb, 2.0); return gb.saveRam.copyOf(LsdjSave.SIZE) }
        }
        return null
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
     * [quiet] seconds of silence once it has played. With [onePass], a song that loops stops once it has gone round
     * once (the start of the repeat fading out over 3 s). [progress] gets 0..1; [cancel] stops it.
     */
    fun render(save: ByteArray, maxSeconds: Int = 180, quiet: Double = 3.0, progress: (Float) -> Unit = {}, cancel: () -> Boolean = { false }, hum: Boolean = false,
               onePass: Boolean = false): ShortArray {
        val out = java.io.ByteArrayOutputStream()
        val loops = if (onePass) LoopFinder(rate) else null; var looped: Int? = null
        stream(save, maxSeconds, quiet, { cancel() || looped != null }, { hum }) { pcm, t ->
            val b = java.nio.ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN); pcm.forEach { b.putShort(it) }
            out.write(b.array()); progress((t / maxSeconds).toFloat())
            loops?.let { it.add(pcm); looped = it.passEnd() }
        }
        val bytes = out.toByteArray()
        var all = ShortArray(bytes.size / 2); java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(all)
        looped?.let { end -> val n = minOf(all.size / 2, end + rate * 3); all = all.copyOf(n * 2); SongAudio.fadeOut(all, rate, 3.0); return all }
        // Leave off the silence at the end, but keep a short tail.
        var end = all.size; while (end > 2 && kotlin.math.abs(all[end - 1].toInt()) < 300 && kotlin.math.abs(all[end - 2].toInt()) < 300) end -= 2
        return all.copyOf(minOf(all.size, end + rate * 2 / 2))
    }

    /**
     * The same as [render], handing over each quarter second as it's made ([onChunk] gets the stereo samples and the time
     * played so far): for playing while it runs. [hum] can change while it plays. A song that makes no sound at all ends
     * after [NOTHING_S].
     */
    fun stream(save: ByteArray, maxSeconds: Int = 600, quiet: Double = 3.0, cancel: () -> Boolean = { false }, hum: () -> Boolean = { false }, onChunk: (ShortArray, Double) -> Unit) {
        val buzz = Hum(rate)
        val gb = boot(save, cancel = cancel)
        if (cancel()) return
        gb.apu!!.drain()
        press(gb, START)
        gb.apu!!.drain()
        val chunk = 0.25; var played = false; var silent = 0.0; var t = 0.0
        while (t < maxSeconds && !cancel()) {
            if (!run(gb, chunk)) break
            val pcm = gb.apu!!.drain()
            val peak = pcm.maxOfOrNull { kotlin.math.abs(it.toInt()) } ?: 0
            if (peak > 300) { played = true; silent = 0.0 } else if (played) silent += chunk
            if (hum()) buzz.add(pcm)
            t += chunk; onChunk(pcm, t)
            if (played && silent >= quiet || !played && t >= NOTHING_S) break
        }
    }

    /**
     * What a real Game Boy adds under its sound: the screen's buzz (a raspy 59.7 Hz with its overtones, from the LCD
     * drawing each frame) and a little hiss. Loud notes pull current through the same power rail, so the buzz swells
     * with how loud the music is (following it fast up, slower down) and the sound sags a touch. Quiet; our own model
     * of it, not a recording.
     */
    class Hum(private val rate: Int) {
        private var t = 0.0; private var lp = 0.0; private var hp = 0.0; private val rnd = java.util.Random(3)
        private var load = 0.0
        private val up = 1 - kotlin.math.exp(-1.0 / (rate * 0.004)); private val down = 1 - kotlin.math.exp(-1.0 / (rate * 0.15))
        fun add(pcm: ShortArray) {
            for (i in 0 until pcm.size / 2) {
                val level = kotlin.math.abs(pcm[2 * i] + pcm[2 * i + 1]) / 65534.0
                load += (level - load) * (if (level > load) up else down)
                t += 59.73 / rate; if (t >= 1) t -= 1
                // A short pulse each frame, softened: the buzz; then the hiss.
                val pulse = if (t < 0.06) 1.0 else if (t < 0.12) -0.5 else 0.0
                lp += (pulse - lp) * 0.25; val b = lp - hp; hp += (lp - hp) * 0.01
                val swell = 0.6 + 2.4 * load.coerceAtMost(0.6); val sag = 1 - 0.04 * load
                val x = (b * 0.022 * swell + (rnd.nextDouble() * 2 - 1) * 0.0025) * 32767
                for (k in 0..1) pcm[2 * i + k] = (pcm[2 * i + k] * sag + x).coerceIn(-32767.0, 32767.0).toInt().toShort()
            }
        }
    }

    /**
     * Finds where a song starts over: chip music repeats exactly, so once the last 8 s of loudness and pitch (20 times a
     * second) match an earlier stretch, the distance between them is the loop (once it has repeated a whole turn, 30 s at least). [passEnd] is then the frame where the
     * first time round ends (where the repeat begins), else null. Checked every 2 s.
     */
    class LoopFinder(private val rate: Int) {
        private val level = ArrayList<Float>(); private val zc = ArrayList<Float>()
        private var acc = 0.0; private var cross = 0; private var n = 0; private var last = 0; private var checked = 0
        private val per = rate / 20
        fun add(pcm: ShortArray) {
            for (i in 0 until pcm.size / 2) {
                val m = (pcm[2 * i] + pcm[2 * i + 1]) / 2
                acc += m.toDouble() * m; if ((m >= 0) != (last >= 0)) cross++; last = m
                if (++n == per) { level += kotlin.math.sqrt(acc / per).toFloat(); zc += cross.toFloat(); acc = 0.0; cross = 0; n = 0 }
            }
        }
        fun passEnd(): Int? {
            val size = level.size; val w = 160; val minLag = 200
            if (size < w + minLag || size - checked < 40) return null
            checked = size
            val a = size - w
            val mean = (a until size).sumOf { level[it].toDouble() } / w
            if (mean < 200) return null
            val zMean = (a until size).sumOf { zc[it].toDouble() } / w
            // Every distance's difference; the loop is a clear standout (the noise channel keeps it from being exact).
            val lags = minLag..a; val dls = DoubleArray(lags.count()); val dzs = DoubleArray(dls.size)
            for ((k, lag) in lags.withIndex()) {
                var dl = 0.0; var dz = 0.0
                for (i in a until size) { dl += kotlin.math.abs(level[i] - level[i - lag]); dz += kotlin.math.abs(zc[i] - zc[i - lag]) }
                dls[k] = dl / w; dzs[k] = dz / w
            }
            val median = dls.sorted()[dls.size / 2]
            // The shortest distance that matches (twice the loop matches too).
            for (k in dls.indices) {
                if (dls[k] >= 0.11 * mean + 20 || dzs[k] >= 0.5 * zMean + 1 || dls[k] >= 0.45 * median) continue
                // Only the best of its neighbourhood (a lag a step off matches nearly as well).
                if ((k - 10..k + 10).any { it in dls.indices && dls[it] < dls[k] }) continue
                val lag = minLag + k
                // Back to where the repeat starts matching (2 s at a time, loosely: the frames don't line up with the loop
                // exactly): the first time round ends a loop after that.
                var s = a - lag
                fun alike(from: Int, n: Int) = (from until from + n).sumOf { kotlin.math.abs(level[it] - level[it + lag]).toDouble() } / n < 0.3 * mean + 40
                while (s >= 40 && alike(s - 40, 40)) s -= 40
                // Then half a second at a time from one step later, so it never ends early (cutting the song's end off).
                if (s < a - lag) s += 40
                while (s >= 10 && alike(s - 10, 10)) s -= 10
                // Only once it has repeated a whole turn, and at least 30 s: a pattern repeating in a song's intro isn't its loop.
                if (size - (s + lag) >= maxOf(lag, 600)) return (s + lag) * per
            }
            return null
        }
    }

    companion object {
        /** A ROM that's LSDj (by its header's title). */
        fun isLsdjRom(b: ByteArray) = b.size >= 0x8000 && b.size % 0x4000 == 0 && LsdjSave.isLsdj(String(b, 0x134, 11, Charsets.US_ASCII))
        const val START = 0x08
        const val BOOT_S = 4.0
        const val NOTHING_S = 15.0
    }
}
