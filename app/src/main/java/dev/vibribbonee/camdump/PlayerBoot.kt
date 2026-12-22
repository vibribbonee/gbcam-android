package dev.vibribbonee.camdump

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The Player intro's sound, in stereo, timed to the picture (Intro.kt's GBP_ constants). Our own: weighty, not cute.
 * Each tile step is a low knock with a glassy two-note cluster a whole step apart, the pairs walking down a whole-tone
 * line and leaping up; the drop is a deep boom with a low cluster under a wide, dark chord, ringing out across the sides.
 */
internal object PlayerBoot {
    const val RATE = 22050

    fun render(): ShortArray {
        val n = ((GBP_SNAP + 3200) * RATE / 1000).toInt()
        val l = DoubleArray(n); val r = DoubleArray(n); val rnd = java.util.Random(11)
        fun put(k: Int, v: Double, pan: Double) { if (k in 0 until n) { l[k] += v * sqrt((1 - pan) / 2); r[k] += v * sqrt((1 + pan) / 2) } }
        /** A tone: [hz] gliding to [toHz], [attack] ms in, dying with [decay] s; [bell] adds an inharmonic partial (glass). */
        fun tone(at: Long, ms: Int, hz: Double, vol: Double, decay: Double, pan: Double = 0.0, toHz: Double = hz, attack: Double = 3.0, bell: Double = 0.0) {
            val o = (at * RATE / 1000).toInt(); val len = ms * RATE / 1000; var ph = 0.0; var ph2 = 0.0
            for (i in 0 until len) { val t = i / RATE.toDouble(); val f = hz + (toHz - hz) * i / len
                ph += 2 * PI * f / RATE; ph2 += 2 * PI * f * 2.76 / RATE
                val env = minOf(1.0, t * 1000 / attack) * exp(-t / decay)
                put(o + i, (sin(ph) + bell * sin(ph2) * exp(-t / (decay * 0.4))) * env * vol, pan) }
        }
        /** Noise, darkened by [dark] (0..1), dying with [decay] s, or rising into its end. */
        fun noise(at: Long, ms: Int, vol: Double, decay: Double, dark: Double = 0.8, pan: Double = 0.0, rising: Boolean = false) {
            val o = (at * RATE / 1000).toInt(); val len = ms * RATE / 1000; var lp = 0.0; var lp2 = 0.0
            for (i in 0 until len) { val t = i / RATE.toDouble(); val u = i.toDouble() / len
                val k = if (rising) 0.02 + 0.25 * u * u else 1 - dark
                lp += (rnd.nextDouble() * 2 - 1 - lp) * k; lp2 += (lp - lp2) * k
                val env = if (rising) u * u * u else exp(-t / decay)
                put(o + i, lp2 * 3 * env * vol, pan) }
        }
        fun hz(semis: Int) = 440.0 * Math.pow(2.0, semis / 12.0)  // from A4
        // It lands: a deep knock.
        tone(GBP_LAND - 40, 400, 75.0, 0.55, 0.12, toHz = 42.0, attack = 2.0); noise(GBP_LAND - 40, 80, 0.3, 0.025)
        // Each step: a knock and a whole-step cluster, walking down in whole tones, leaping up every fourth.
        val lines = intArrayOf(3, 1, -1, -3, 9, 7, 5, 3, 13, 11, 9, 7, 15, 13)
        for (i in 0 until GBP_ROLLS) {
            val at = GBP_LAND + i * GBP_ROLL + GBP_ROLL * 85 / 100; val pan = 0.55 * sin(i * 0.9)
            tone(at, 160, 140.0, 0.3, 0.045, pan * 0.4, toHz = 85.0, attack = 1.5); noise(at, 30, 0.12, 0.008, pan = pan * 0.4)
            val f = hz(lines[i])
            tone(at, 700, f, 0.11, 0.22, pan - 0.15, bell = 0.35); tone(at + 6, 700, f * Math.pow(2.0, 2 / 12.0), 0.09, 0.2, pan + 0.15, bell = 0.35)
        }
        // Rocking: two muffled knocks.
        GBP_ROCKS.forEachIndexed { i, at -> tone(at, 220, 95.0, 0.35, 0.06, if (i == 0) -0.3 else 0.3, toHz = 70.0, attack = 2.0); noise(at, 40, 0.1, 0.01) }
        // The pull before the drop: dark air rising over a low tone climbing a fifth.
        val pull = (GBP_SNAP - GBP_HOP - GBP_WIG).toInt()
        noise(GBP_HOP + GBP_WIG, pull, 0.35, 1.0, rising = true)
        tone(GBP_HOP + GBP_WIG, pull, 55.0, 0.18, 2.0, toHz = 82.4, attack = 300.0)
        // The drop: a sub boom, a dark burst, a low cluster and a wide, dark chord ringing out.
        tone(GBP_SNAP - 15, 1800, 62.0, 0.75, 0.45, toHz = 31.0, attack = 2.0)
        noise(GBP_SNAP - 15, 900, 0.5, 0.2, dark = 0.9)
        tone(GBP_SNAP, 2600, hz(-35), 0.22, 1.1); tone(GBP_SNAP, 2600, hz(-33), 0.18, 1.0)  // A#1 + C2
        listOf(-5 to -0.7, -3 to 0.7, 3 to -0.45, 5 to 0.45, 10 to -0.2, 15 to 0.25).forEachIndexed { i, (s, p) ->  // E4 F#4 C5 D5 G5 C6
            tone(GBP_SNAP + i * 9, 3000, hz(s), if (s < 0) 0.13 else 0.09, 1.3, p, attack = 25.0, bell = 0.15) }
        // The name: a soft, wide breath of two high tones.
        tone(GBP_GLOW, 1400, hz(14), 0.035, 0.5, -0.6, attack = 300.0); tone(GBP_GLOW, 1400, hz(16), 0.03, 0.5, 0.6, attack = 300.0)
        // The room: echoes bouncing side to side, each darker.
        val d = 160 * RATE / 1000; var srcL = l.copyOf(); var srcR = r.copyOf()
        for (b in 0 until 4) {
            var a = 0.0; var c = 0.0; srcL = DoubleArray(n) { a += (srcL[it] - a) * 0.45; a }; srcR = DoubleArray(n) { c += (srcR[it] - c) * 0.45; c }
            val g = 0.3 * Math.pow(0.55, b.toDouble()); val off = d * (b + 1)
            for (i in off until n) { if (b % 2 == 0) r[i] += srcL[i - off] * g else l[i] += srcR[i - off] * g }
        }
        return ShortArray(n * 2) { k -> (tanh((if (k % 2 == 0) l[k / 2] else r[k / 2]) * 1.1) * 26000).toInt().toShort() }
    }
}
