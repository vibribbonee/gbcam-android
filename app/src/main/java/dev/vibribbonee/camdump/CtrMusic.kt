package dev.vibribbonee.camdump

import dev.vibribbonee.camdump.PlayerSounds.Note
import kotlin.math.pow

/**
 * The 3DS theme's menu music: our own light, jazzy loop, written for GBCam in the spirit of a handheld's home menu,
 * not taken from one. Three tunes on the same 8 bars ([Tune]): the menu pages, the Camera page and a busy one while
 * something is being made. Each is five parts ([Part]) rendered apart, so the mix can follow what you're doing: each
 * page has its own, every colour shot adds an instrument, drums come in while you slide for a 3D photo.
 */
internal object CtrMusic {
    const val RATE = PlayerSounds.RATE
    enum class Tune { HOME, CAMERA, BUSY }
    enum class Part { KEYS, BASS, LEAD, ARP, DRUMS }

    /** About 115 beats a minute; 8 bars of 4. */
    private const val BEAT = 520
    private const val BARS = 8
    val loopMs = BEAT * 4 * BARS

    private fun hz(name: String): Double {
        val n = "C C# D D# E F F# G G# A A# B".split(' ').indexOf(name.dropLast(1))
        return 440.0 * 2.0.pow((n + 12 * (name.last().digitToInt() + 1) - 69) / 12.0)
    }

    /** One chord a bar: its bass note, then the chord's own notes from low to high. */
    private class Chord(val bass: String, val tones: List<String>)
    private fun ch(bass: String, vararg t: String) = Chord(bass, t.toList())
    private val CHORDS = mapOf(
        // Menu: a bright, easy walk round C.
        Tune.HOME to listOf(ch("F2", "E3", "A3", "C4", "E4"), ch("E2", "D3", "G3", "B3", "D4"), ch("D2", "C3", "F3", "A3", "C4"),
            ch("G2", "F3", "B3", "D4", "E4"), ch("C2", "E3", "G3", "B3", "D4"), ch("A2", "G3", "C4", "E4", "G4"),
            ch("D2", "C3", "F3", "A3", "E4"), ch("G2", "F3", "A3", "B3", "E4")),
        // Camera: airier, in D, lifting at the end.
        Tune.CAMERA to listOf(ch("D2", "C#4", "F#3", "A3", "E4"), ch("B2", "A3", "D4", "F#4", "C#5"), ch("G2", "F#3", "B3", "D4", "A4"),
            ch("A2", "F#3", "B3", "C#4", "E4"), ch("D2", "C#4", "F#3", "A3", "E4"), ch("F#2", "E3", "A3", "C#4", "E4"),
            ch("E2", "D3", "G3", "B3", "F#4"), ch("A2", "D3", "G3", "B3", "E4")),
        // Busy: a patient minor pulse that turns round at the end.
        Tune.BUSY to listOf(ch("A2", "G3", "C4", "E4", "B4"), ch("A2", "G3", "C4", "E4", "A4"), ch("F2", "E3", "A3", "C4", "G4"),
            ch("F2", "E3", "A3", "C4", "E4"), ch("D2", "C3", "F3", "A3", "E4"), ch("D2", "C3", "F3", "A3", "D4"),
            ch("E2", "D3", "A3", "B3", "E4"), ch("E2", "D3", "G#3", "B3", "E4")),
    )
    /** The notes a melody picks from, per tune (its scale, two octaves up). */
    private val SCALE = mapOf(
        Tune.HOME to "C5 D5 E5 G5 A5 C6 D6 E6", Tune.CAMERA to "D5 E5 F#5 A5 B5 D6 E6 F#6", Tune.BUSY to "A4 C5 D5 E5 G5 A5 C6 D6",
    ).mapValues { (_, s) -> s.split(' ') }

    fun notes(t: Tune, p: Part): List<Note> {
        val out = ArrayList<Note>(); val rnd = java.util.Random(31L * t.ordinal + 2026)
        val chords = CHORDS.getValue(t); val e = BEAT / 2
        var last = 3
        for ((b, c) in chords.withIndex()) {
            val at = b * 4 * BEAT
            when (p) {
                // Short round keys on the off-beats (the "and" of 1 and of 3, a push into the next bar), wide.
                Part.KEYS -> {
                    val hits = if (t == Tune.BUSY) (0 until 8).map { it * e } else listOf(e, 2 * BEAT + e, 3 * BEAT + e)
                    for ((k, h) in hits.withIndex()) c.tones.forEach {
                        out += Note(at + h, hz(it), if (t == Tune.BUSY) 300 else 420, attack = 5, vol = if (t == Tune.BUSY && k % 2 == 1) 0.05 else 0.085,
                            decay = 1.3, bright = 0.14, wide = true)
                    }
                }
                // A walking bass: root, up, the fifth, a step into the next bar's root.
                Part.BASS -> {
                    val r = hz(c.bass); val next = hz(chords[(b + 1) % chords.size].bass)
                    val walk = if (t == Tune.BUSY) List(8) { r } else listOf(r, r * 2.0.pow(4 / 12.0), r * 1.5, next * (if (next > r) 2.0.pow(-1 / 12.0) else 2.0.pow(1 / 12.0)))
                    val step = if (t == Tune.BUSY) e else BEAT
                    walk.forEachIndexed { k, f -> out += Note(at + k * step, f, step - 40, attack = 6, vol = 0.32, decay = 0.9, bright = 0.2) }
                }
                // A little tune, mostly steps, a few notes a bar at loose places; bell-like, side to side.
                Part.LEAD -> {
                    val sc = SCALE.getValue(t)
                    val spots = if (t == Tune.BUSY) listOf(0, 3 * e, 4 * e, 7 * e) else listOf(listOf(0, 3 * e, 5 * e), listOf(e, 2 * BEAT, 3 * BEAT + e), listOf(0, BEAT + e, 2 * BEAT, 3 * BEAT))[rnd.nextInt(3)]
                    for ((k, s) in spots.withIndex()) {
                        last = (last + listOf(-2, -1, -1, 1, 1, 2, 0)[rnd.nextInt(7)]).coerceIn(0, sc.lastIndex)
                        val long = k == spots.lastIndex && b % 2 == 1
                        out += Note(at + s, hz(sc[last]), if (long) 900 else 380, attack = 4, vol = 0.15, decay = if (long) 0.8 else 1.6, bright = 0.28,
                            pan = if ((b + k) % 2 == 0) -0.35 else 0.35)
                    }
                }
                // Eighths up and down the chord, an octave up, soft plucks moving across.
                Part.ARP -> {
                    val up = c.tones.map { hz(it) * 2 }; val run = up + up.reversed().drop(1).dropLast(1)
                    for (k in 0 until 8) out += Note(at + k * e, run[k % run.size], 200, attack = 3, vol = 0.07, decay = 2.0, bright = 0.1,
                        pan = -0.6 + 1.2 * k / 7)
                }
                // Kick (a quick drop in pitch), a soft snare on 2 and 4, shaker eighths.
                Part.DRUMS -> {
                    for (k in 0 until 4) {
                        if (k == 0 || k == 2 || (k == 3 && b % 2 == 1 && t != Tune.BUSY)) out += Note(at + k * BEAT + (if (k == 3) e else 0), 130.0, 170, toHz = 42.0, attack = 2, vol = 0.55, decay = 1.6, bright = 0.0)
                        if ((k == 1 || k == 3) && t != Tune.BUSY) out += Note(at + k * BEAT, 0.0, 150, attack = 2, vol = 0.22, decay = 2.2, noise = true)
                    }
                    for (k in 0 until 8) out += Note(at + k * e, 0.0, 45, attack = 1, vol = if (k % 2 == 1) 0.09 else 0.05, decay = 3.0, noise = true,
                        pan = if (k % 2 == 1) 0.3 else -0.1)
                }
            }
        }
        return out
    }

    /** One part of one tune as stereo samples, exactly a loop long; what rings past the end is folded onto the start. */
    fun render(t: Tune, p: Part): ShortArray {
        val echo = when (p) { Part.BASS, Part.DRUMS -> null; else -> PlayerSounds.Echo(ms = BEAT * 3 / 4, fb = 0.3, first = 0.22) }
        val raw = PlayerSounds.render(notes(t, p), echo, gain = 0.8)
        val n = (loopMs.toLong() * RATE / 1000 * 2).toInt()
        val out = raw.copyOf(n)
        for (i in n until raw.size) out[i % n] = (out[i % n] + raw[i]).coerceIn(-32767, 32767).toShort()
        return out
    }

    /**
     * Plays the parts together: each one fades toward what [fill] is asked for (in over 2 s, out over 1 s), the tunes
     * cross over the same way and keep time, as they share their bars. A tune is rendered on the side the first time
     * it's wanted (all three stay, ~22 MB); until it's ready the one playing carries on, so the sound never stops.
     */
    class Mixer {
        private val stems = java.util.concurrent.ConcurrentHashMap<Tune, Array<ShortArray>>()
        private val making = java.util.Collections.synchronizedSet(mutableSetOf<Tune>())
        private val gain = Array(Tune.entries.size) { DoubleArray(Part.entries.size) }
        private var pos = 0
        private var last: Tune? = null
        private fun ready(t: Tune): Boolean {
            if (stems.containsKey(t)) return true
            if (making.add(t)) Thread { stems[t] = Array(Part.entries.size) { render(t, Part.entries[it]) } }.apply { isDaemon = true; start() }
            return false
        }

        /** Renders [tunes] now (for scenes and tests, which can't wait). */
        fun warm(vararg tunes: Tune) = tunes.forEach { t -> making.add(t); stems.getOrPut(t) { Array(Part.entries.size) { render(t, Part.entries[it]) } } }

        /** Fills [buf] (stereo) with the next part of the loop, mixed toward [tune] with [parts] on. */
        fun fill(buf: ShortArray, tune0: Tune, parts0: Set<Part>) {
            val now = ready(tune0)
            if (!now && last == null) { buf.fill(0); return }
            val tune = if (now) tune0 else last!!; val parts = if (now) parts0 else Part.entries.filter { gain[tune.ordinal][it.ordinal] > 0 }.toSet()
            last = tune
            val frames = buf.size / 2; val inStep = 1.0 / (2.0 * RATE); val outStep = 1.0 / RATE
            // The gains move once per chunk (a tenth of a second): smooth enough at these speeds.
            val playing = Tune.entries.filter { t -> t == tune || gain[t.ordinal].any { it > 0 } }.filter { stems.containsKey(it) }
            val from = playing.associateWith { gain[it.ordinal].copyOf() }
            for (t in playing) for (p in Part.entries) {
                val want = t == tune && p in parts
                gain[t.ordinal][p.ordinal] = (gain[t.ordinal][p.ordinal] + frames * (if (want) inStep else -outStep)).coerceIn(0.0, 1.0)
            }
            val n = stems.getValue(tune)[0].size
            for (i in 0 until frames) {
                val f = i.toDouble() / frames
                for (k in 0..1) {
                    var s = 0.0
                    for (t in playing) { val st = stems[t] ?: continue; val g0 = from.getValue(t); val g1 = gain[t.ordinal]
                        for (p in st.indices) { val g = g0[p] + (g1[p] - g0[p]) * f; if (g > 0) s += st[p][(pos + k) % n] * g * g } }
                    buf[2 * i + k] = s.toInt().coerceIn(-32767, 32767).toShort()
                }
                pos = (pos + 2) % n
            }
        }
    }
}
