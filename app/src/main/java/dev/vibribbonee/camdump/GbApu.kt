package dev.vibribbonee.camdump

/**
 * The Game Boy's sound chip, for [MiniGb]: two pulse channels (one with sweep), the wave channel and noise, the 512 Hz
 * frame sequencer (length, sweep, envelope), panning and master volume, as Pan Docs describes them. Output is stereo
 * 16-bit at [rate], each sample the average over its clock ticks, then the DMG's output capacitor (a high-pass).
 * "Zombie" volume (writing a playing channel's volume register nudges its volume, as on the DMG) is copied: LSDj's
 * soft envelopes use it. Wave RAM corruption on retrigger isn't (LSDj turns the wave channel off before writing it).
 */
class GbApu(val rate: Int = 44100) {
    private val reg = IntArray(0x30)
    private var on = true

    // Per channel: enabled, DAC, length counter + enable, volume + envelope, frequency timer.
    private val enabled = BooleanArray(4); private val length = IntArray(4); private val lengthOn = BooleanArray(4)
    private val vol = IntArray(4); private val envTimer = IntArray(4)
    private val timer = IntArray(4); private val freq = IntArray(3)
    private var wavePos = 0; private var waveSample = 0
    private var lfsr = 0x7FFF
    private var sweepTimer = 0; private var sweepOn = false; private var shadow = 0
    private var seqClock = 0; private var seqStep = 0

    // Output: averaged over each sample's ticks.
    private val perSample = 4194304.0 / rate
    private var accL = 0.0; private var accR = 0.0; private var accN = 0.0
    private var capL = 0.0; private var capR = 0.0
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
            if (was && !on) { for (i in 0x10..0x25) reg[i - 0x10] = 0; enabled.fill(false) }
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
        var v = vol[c]
        if (old and 7 == 0 && !envDone[c]) v++ else if (old and 8 == 0) v += 2
        if ((old xor new) and 8 != 0) v = 16 - v
        vol[c] = v and 15
    }

    private fun envReg(c: Int) = reg[intArrayOf(0x12, 0x17, 0, 0x21)[c] - 0x10]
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

    private fun noisePeriod(): Int { val n = reg[0x22 - 0x10]; val d = intArrayOf(8, 16, 32, 48, 64, 80, 96, 112)[n and 7]; return d shl (n shr 4) }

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
        if (seqStep == 7) for (c in intArrayOf(0, 1, 3)) {
            val e = envReg(c); val p = e and 7
            if (p != 0 && --envTimer[c] <= 0) {
                envTimer[c] = p
                if (e and 8 != 0 && vol[c] < 15) vol[c]++ else if (e and 8 == 0 && vol[c] > 0) vol[c]-- else envDone[c] = true
            }
        }
        seqStep = (seqStep + 1) and 7
    }

    /** Runs the chip for [cycles] clock ticks (4194304 a second). */
    fun tick(cycles: Int) {
        if (!on) { mix(cycles, 0, 0, 0, 0); return }
        seqClock += cycles
        while (seqClock >= 8192) { seqClock -= 8192; sequencer() }
        for (c in 0..1) { timer[c] -= cycles; while (timer[c] <= 0) { timer[c] += (2048 - freq[c]) * 4; dutyPos[c] = (dutyPos[c] + 1) and 7 } }
        timer[2] -= cycles
        while (timer[2] <= 0) { timer[2] += (2048 - freq[2]) * 2; wavePos = (wavePos + 1) and 31; val b = waveByte(wavePos / 2); waveSample = if (wavePos % 2 == 0) b shr 4 else b and 15 }
        timer[3] -= cycles
        while (timer[3] <= 0) {
            timer[3] += noisePeriod()
            val x = (lfsr xor (lfsr shr 1)) and 1
            lfsr = (lfsr shr 1) or (x shl 14)
            if (reg[0x22 - 0x10] and 8 != 0) lfsr = (lfsr and 0x40.inv()) or (x shl 6)
        }
        val d0 = if (enabled[0] && DUTY[reg[1] shr 6][dutyPos[0]] == 1) vol[0] else 0
        val d1 = if (enabled[1] && DUTY[reg[6] shr 6][dutyPos[1]] == 1) vol[1] else 0
        val d2 = if (enabled[2]) when ((reg[0x1C - 0x10] shr 5) and 3) { 0 -> 0; 1 -> waveSample; 2 -> waveSample shr 1; else -> waveSample shr 2 } else 0
        val d3 = if (enabled[3] && lfsr and 1 == 0) vol[3] else 0
        mix(cycles, d0, d1, d2, d3)
    }
    private val dutyPos = IntArray(2)

    private fun mix(cycles: Int, d0: Int, d1: Int, d2: Int, d3: Int) {
        // Each DAC: 0..15 to -1..1, silent when off. NR51 picks the sides, NR50 their volume.
        val d = intArrayOf(d0, d1, d2, d3); val pan = reg[0x25 - 0x10]; val nr50 = reg[0x24 - 0x10]
        var l = 0.0; var r = 0.0
        for (c in 0..3) if (on && dacOn(c)) { val a = 1.0 - d[c] / 7.5; if (pan and (0x10 shl c) != 0) l += a; if (pan and (1 shl c) != 0) r += a }
        l *= ((nr50 shr 4) and 7) + 1; r *= (nr50 and 7) + 1
        accL += l * cycles; accR += r * cycles; accN += cycles
        while (accN >= perSample) {
            // The share of this tick that belongs to the next sample stays for it.
            val over = accN - perSample; val k = over / cycles
            val sl = (accL - l * cycles * k) / perSample; val sr = (accR - r * cycles * k) / perSample
            accL = l * cycles * k; accR = r * cycles * k; accN = over
            val ol = sl - capL; capL = sl - ol * charge; val or = sr - capR; capR = sr - or * charge
            if (samples * 2 + 2 > out.size) out = out.copyOf(out.size * 2)
            out[samples * 2] = clip(ol); out[samples * 2 + 1] = clip(or); samples++
        }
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
