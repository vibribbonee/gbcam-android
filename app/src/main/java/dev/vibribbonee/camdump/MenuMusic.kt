package dev.vibribbonee.camdump

import dev.vibribbonee.camdump.PlayerSounds.Note
import kotlin.math.pow

/**
 * The Player theme's menu music: our own slow loop in D (wide held chords that swell in, sparse bell notes bouncing
 * left and right), written for GBCam in the spirit of a console's menu, not taken from one. About 1:36, seamless.
 */
internal object MenuMusic {
    const val RATE = PlayerSounds.RATE
    private const val CHORD_MS = 6000
    private val CHORDS = listOf(
        listOf("D3", "A3", "E4", "F#4"), listOf("B2", "F#3", "A3", "D4"), listOf("G2", "D3", "F#3", "B3"), listOf("A2", "E3", "B3", "C#4"),
        listOf("F#2", "C#3", "E3", "A3"), listOf("G2", "D3", "A3", "B3"), listOf("E2", "B2", "F#3", "G3"), listOf("A2", "D3", "E3", "A3"))
    private val BELLS = listOf("D5", "E5", "F#5", "A5", "B5", "D6")

    private fun hz(name: String): Double {
        val n = "C C# D D# E F F# G G# A A# B".split(' ').indexOf(name.dropLast(1))
        return 440.0 * 2.0.pow((n + 12 * (name.last().digitToInt() + 1) - 69) / 12.0)
    }

    /** The loop's length in ms: the chords twice. */
    val loopMs = CHORDS.size * CHORD_MS * 2

    fun notes(): List<Note> {
        val out = ArrayList<Note>(); val rnd = java.util.Random(2026)
        for (pass in 0..1) for ((c, chord) in CHORDS.withIndex()) {
            val at = (pass * CHORDS.size + c) * CHORD_MS
            // The chord swells in over 1.5 s and holds into the next one.
            chord.forEach { out += Note(at, hz(it), CHORD_MS + 1800, attack = 1500, vol = 0.1, decay = 0.22, bright = 0.03, wide = true) }
            // A low swell on the second time round.
            if (pass == 1) out += Note(at, hz(chord[0]) / 2, CHORD_MS + 1200, attack = 2200, vol = 0.12, decay = 0.3, bright = 0.0)
            // Two to four bell notes, from the chord's own scale, at loose times, alternating sides.
            repeat(2 + rnd.nextInt(3)) { k ->
                val t = at + 400 + k * (1100 + rnd.nextInt(700))
                if (t < at + CHORD_MS - 600) out += Note(t, hz(BELLS[rnd.nextInt(BELLS.size)]), 1400, attack = 6, vol = 0.16, decay = 1.4,
                    bright = 0.22, pan = if ((c + k) % 2 == 0) -0.5 else 0.5)
            }
        }
        return out
    }

    /** The whole loop as stereo samples; what rings past the end is folded onto the start, so it loops without a seam. */
    fun render(): ShortArray {
        val raw = PlayerSounds.render(notes(), PlayerSounds.Echo(ms = 375, fb = 0.35, first = 0.3), gain = 0.8)
        val n = (loopMs.toLong() * RATE / 1000 * 2).toInt()
        val out = raw.copyOf(n)
        for (i in n until raw.size) out[i % n] = (out[i % n] + raw[i]).coerceIn(-32767, 32767).toShort()
        return out
    }
}
