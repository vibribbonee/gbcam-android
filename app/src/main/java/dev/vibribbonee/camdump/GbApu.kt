package dev.vibribbonee.camdump

/**
 * The Game Boy's sound chip, for [MiniGb]: two pulse channels (one with sweep), the wave channel and noise, the 512 Hz
 * frame sequencer (length, sweep, envelope), panning and master volume, as Pan Docs describes them. Output is stereo
 * 16-bit at [rate], each sample the average over its clock ticks, then the DMG's output capacitor (a high-pass).
 * "Zombie" volume (writing a playing channel's volume register nudges its volume, as on the DMG) is copied: LSDj's
 * soft envelopes use it. As a [color] it has the Color's own rules for those. Wave RAM corruption on retrigger isn't (LSDj turns the wave channel off before writing it).
 */
class GbApu(val rate: Int = 44100, private val color: Boolean = false) {
    private val reg = IntArray(0x30)
    private var on = true

    // Per channel: enabled, DAC, length counter + enable, volume + envelope, frequency timer.
    private val enabled = BooleanArray(4); private val length = IntArray(4); private val lengthOn = BooleanArray(4)
    private val vol = IntArray(4); private val envTimer = IntArray(4)
    private val timer = IntArray(4); private val freq = IntArray(3)
    private var wavePos = 0; private var waveSample = 0
    private var lfsr = 0x7FFF
    private var sweepTimer = 0; private var sweepOn = false; private var shadow = 0
    init {
        // As a Game Boy or Color leaves it (Pan Docs): its start-up ding still on channel 1, so FF26 reads F1. LSDj looks:
        // F0 (a Super Game Boy's, no ding) makes it play 2.4 % low and slow for that console's faster clock. The ding is
        // already faded here (its DAC left off, so starting makes no click).
        reg[0x11 - 0x10] = 0xBF; reg[0x14 - 0x10] = 0xBF; reg[0x24 - 0x10] = 0x77; reg[0x25 - 0x10] = 0xF3
        enabled[0] = true
    }
    private var seqClock = 0; private var seqStep = 0

    // Output: averaged over each sample's ticks.
    private val perSample = 4194304.0 / rate
    private var accL = 0.0; private var accR = 0.0; private var accN = 0.0
    private var capL = 0.0; private var capR = 0.0
    // One capacitor for both: Pan Docs gives the Color 0.998943, but that takes 12 dB off LSDj's kicks, and SameBoy
    // (checked against real ones) uses the first Game Boy's for every model.
    private val charge = Math.pow(0.999958, perSample)
    private var out = ShortArray(rate * 2 * 4); var samples = 0; private set

    /** Takes the stereo samples made so far (L, R, L, R…). */
    fun drain(): ShortArray { val r = out.copyOf(samples * 2); samples = 0; return r }

    fun read(r: Int): Int = when (r) {
        in 0x30..0x3F -> waveByte(r - 0x30)
        0x26 -> (if (on) 0x80 else 0) or 0x70 or (0..3).sumOf { if (enabled[it]) 1 shl it else 0 }
        in 0x10..0x2F -> reg[r - 0x10] or MASK[r - 0x10]
        else -> 0xFF
    }
    private val waveRam = ByteArray(16)
    private fun waveByte(i: Int) = waveRam[i].toInt() and 0xFF

    fun write(r: Int, v: Int) {
        if (r in 0x30..0x3F) { waveRam[r - 0x30] = v.toByte(); return }
        if (r == 0x26) {
            val was = on; on = v and 0x80 != 0
            if (was && !on) { for (i in 0x10..0x25) reg[i - 0x10] = 0; enabled.fill(false); if (color) length.fill(0) }
            if (!was && on) seqStep = 0
            return
        }
        if (!on || r !in 0x10..0x25) return
        val old = reg[r - 0x10]
        reg[r - 0x10] = v
        when (r) {
            0x11 -> length[0] = 64 - (v and 0x3F)
            0x16 -> length[1] = 64 - (v and 0x3F)
            0x1B -> length[2] = 256 - v
            0x20 -> length[3] = 64 - (v and 0x3F)
            0x12, 0x17, 0x21 -> { val c = if (r == 0x12) 0 else if (r == 0x17) 1 else 3
                if (enabled[c]) zombie(c, old, v)
                if (v and 0xF8 == 0) enabled[c] = false }
            0x1A -> if (v and 0x80 == 0) enabled[2] = false
            0x13 -> freq[0] = (freq[0] and 0x700) or v
            0x18 -> freq[1] = (freq[1] and 0x700) or v
            0x1D -> freq[2] = (freq[2] and 0x700) or v
            0x14 -> { freq[0] = (freq[0] and 0xFF) or ((v and 7) shl 8); lengthOn[0] = v and 0x40 != 0; if (v and 0x80 != 0) trigger(0) }
            0x19 -> { freq[1] = (freq[1] and 0xFF) or ((v and 7) shl 8); lengthOn[1] = v and 0x40 != 0; if (v and 0x80 != 0) trigger(1) }
            0x1E -> { freq[2] = (freq[2] and 0xFF) or ((v and 7) shl 8); lengthOn[2] = v and 0x40 != 0; if (v and 0x80 != 0) trigger(2) }
            0x23 -> { lengthOn[3] = v and 0x40 != 0; if (v and 0x80 != 0) trigger(3) }
        }
    }

    // The envelope stops once it reaches 0 or 15.
    private val envDone = BooleanArray(4)

    /** DMG "zombie mode": the volume of a playing channel changes on a write to its envelope register (SameBoy's rules). */
    private fun zombie(c: Int, old: Int, new: Int) {
        if (color) { zombieColor(c, old, new); return }
        var v = vol[c]
        if (old and 7 == 0 && !envDone[c]) v++ else if (old and 8 == 0) v += 2
        if ((old xor new) and 8 != 0) v = 16 - v
        vol[c] = v and 15
    }

    /** The later Colors': turning round the direction mirrors the volume, else it steps by one, only from a stopped envelope. */
    private fun zombieColor(c: Int, old: Int, new: Int) {
        val v = vol[c]; val going = !envDone[c]
        val n = if ((old xor new) and 8 != 0) {
            if (new and 8 == 0) 16 - v - (if (new and 7 != 0 && old and 7 == 0 && going) 1 else 0)
            else if (old and 7 == 0 && going) 15 - v else 14 - v
        } else if (going && (new and 7 != 0 && old and 7 == 0 || new and 15 == 8 && old and 15 == 8)) { if (new and 8 != 0) v + 1 else v - 1 } else v
        vol[c] = n and 15
    }

    private fun envReg(c: Int) = reg[when (c) { 0 -> 0x02; 1 -> 0x07; else -> 0x11 }]
    private fun dacOn(c: Int) = if (c == 2) reg[0x1A - 0x10] and 0x80 != 0 else envReg(c) and 0xF8 != 0

    private fun trigger(c: Int) {
        enabled[c] = dacOn(c)
        if (length[c] == 0) length[c] = if (c == 2) 256 else 64
        when (c) {
            0, 1 -> timer[c] = (2048 - freq[c]) * 4
            2 -> { timer[2] = (2048 - freq[2]) * 2 + 6; wavePos = 0 }
            3 -> { timer[3] = noisePeriod(); lfsr = 0x7FFF }
        }
        if (c != 2) { val e = envReg(c); vol[c] = e shr 4; envTimer[c] = e and 7; envDone[c] = false }
        if (c == 0) {
            val s = reg[0]; shadow = freq[0]; sweepTimer = ((s shr 4) and 7).let { if (it == 0) 8 else it }
            sweepOn = (s shr 4) and 7 != 0 || s and 7 != 0
            if (s and 7 != 0) sweepCalc()
        }
    }

    private fun sweepCalc(): Int {
        val s = reg[0]; val d = shadow shr (s and 7)
        val n = if (s and 8 != 0) shadow - d else shadow + d
        if (n > 2047) enabled[0] = false
        return n
    }

    private fun noisePeriod(): Int { val n = reg[0x22 - 0x10]; val d = (n and 7).let { if (it == 0) 8 else it * 16 }; return d shl (n shr 4) }

    private fun sequencer() {
        if (seqStep % 2 == 0) for (c in 0..3) if (lengthOn[c] && length[c] > 0 && --length[c] == 0) enabled[c] = false
        if (seqStep == 2 || seqStep == 6) {
            if (--sweepTimer <= 0) {
                val s = reg[0]; sweepTimer = ((s shr 4) and 7).let { if (it == 0) 8 else it }
                if (sweepOn && (s shr 4) and 7 != 0) {
                    val n = sweepCalc()
                    if (n <= 2047 && s and 7 != 0) { shadow = n; freq[0] = n; reg[3] = n and 0xFF; reg[4] = (reg[4] and 0xF8) or (n shr 8); sweepCalc() }
                }
            }
        }
        if (seqStep == 7) for (c in 0..3) {
            if (c == 2) continue
            val e = envReg(c); val p = e and 7
            if (p != 0 && --envTimer[c] <= 0) {
                envTimer[c] = p
                if (e and 8 != 0 && vol[c] < 15) vol[c]++ else if (e and 8 == 0 && vol[c] > 0) vol[c]-- else envDone[c] = true
            }
        }
        seqStep = (seqStep + 1) and 7
    }

    private val dutyPos = IntArray(2)

    /**
     * Runs the chip for [cycles] clock ticks (4194304 a second), from one change of a channel's output to the next, so
     * every edge lands on its own tick however long the stretch (and nothing is made that has to be cleared up).
     */
    fun tick(cycles: Int) {
        if (!on) { mix(cycles); return }
        var left = cycles
        while (left > 0) {
            var n = minOf(left, 8192 - seqClock)
            for (c in 0..3) if (enabled[c] && timer[c] in 1 until n) n = timer[c]
            mix(n); left -= n
            for (c in 0..1) { timer[c] -= n; if (timer[c] <= 0) { val p = (2048 - freq[c]) * 4; val k = -timer[c] / p + 1; timer[c] += k * p; dutyPos[c] = (dutyPos[c] + k) and 7 } }
            timer[2] -= n
            if (timer[2] <= 0) { val p = (2048 - freq[2]) * 2; val k = -timer[2] / p + 1; timer[2] += k * p; wavePos = (wavePos + k) and 31
                val b = waveByte(wavePos / 2); waveSample = if (wavePos % 2 == 0) b shr 4 else b and 15 }
            timer[3] -= n
            while (timer[3] <= 0) {
                timer[3] += noisePeriod()
                // The two highest shifts stop its clock.
                if (!enabled[3] || reg[0x22 - 0x10] shr 4 >= 14) continue
                val x = (lfsr xor (lfsr shr 1)) and 1
                lfsr = (lfsr shr 1) or (x shl 14)
                if (reg[0x22 - 0x10] and 8 != 0) lfsr = (lfsr and 0x40.inv()) or (x shl 6)
            }
            seqClock += n; if (seqClock >= 8192) { seqClock -= 8192; sequencer() }
        }
    }

    /** What channel [c] puts out now, 0..15. */
    private fun digital(c: Int): Int = if (!enabled[c]) 0 else when (c) {
        0 -> if (DUTY[reg[1] shr 6][dutyPos[0]] == 1) vol[0] else 0
        1 -> if (DUTY[reg[6] shr 6][dutyPos[1]] == 1) vol[1] else 0
        2 -> when ((reg[0x1C - 0x10] shr 5) and 3) { 0 -> 0; 1 -> waveSample; 2 -> waveSample shr 1; else -> waveSample shr 2 }
        else -> if (lfsr and 1 == 0) vol[3] else 0
    }

    /** [cycles] ticks of what's put out now, into the samples. */
    private fun mix(cycles: Int) {
        // Each DAC: 0..15 to -1..1, silent when off. NR51 picks the sides, NR50 their volume.
        val pan = reg[0x25 - 0x10]; val nr50 = reg[0x24 - 0x10]
        var l = 0.0; var r = 0.0
        if (on) for (c in 0..3) if (dacOn(c)) { val a = 1.0 - digital(c) / 7.5; if (pan and (0x10 shl c) != 0) l += a; if (pan and (1 shl c) != 0) r += a }
        l *= ((nr50 shr 4) and 7) + 1; r *= (nr50 and 7) + 1
        var left = cycles.toDouble()
        while (accN + left >= perSample) {
            // What of this stretch belongs to the sample being made; the rest is for the next.
            val part = perSample - accN; left -= part
            val sl = (accL + l * part) / perSample; val sr = (accR + r * part) / perSample
            accL = 0.0; accR = 0.0; accN = 0.0
            val ol = sl - capL; capL = sl - ol * charge; val or = sr - capR; capR = sr - or * charge
            if (samples * 2 + 2 > out.size) out = out.copyOf(out.size * 2)
            out[samples * 2] = clip(ol); out[samples * 2 + 1] = clip(or); samples++
        }
        accL += l * left; accR += r * left; accN += left
    }
    // At most 4 channels × 8 (master volume) a side: full scale with a little headroom.
    private fun clip(x: Double) = (x / 32.0 * 32767 * 0.8).coerceIn(-32767.0, 32767.0).toInt().toShort()

    companion object {
        private val MASK = intArrayOf(0x80, 0x3F, 0x00, 0xFF, 0xBF, 0xFF, 0x3F, 0x00, 0xFF, 0xBF, 0x7F, 0xFF, 0x9F, 0xFF, 0xBF, 0xFF,
            0xFF, 0x00, 0x00, 0xBF, 0x00, 0x00, 0x70, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF)
        private val DUTY = arrayOf(intArrayOf(0, 0, 0, 0, 0, 0, 0, 1), intArrayOf(1, 0, 0, 0, 0, 0, 0, 1), intArrayOf(1, 0, 0, 0, 0, 1, 1, 1), intArrayOf(0, 1, 1, 1, 1, 1, 1, 0))

        /** 16-bit stereo PCM as a WAV file. */
        fun wav(pcm: ShortArray, rate: Int): ByteArray {
            val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
                .putInt(rate).putInt(rate * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
            pcm.forEach { b.putShort(it) }
            return b.array()
        }
    }
}
