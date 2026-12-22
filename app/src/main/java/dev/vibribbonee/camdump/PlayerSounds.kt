package dev.vibribbonee.camdump

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The Player theme's sounds, in stereo: GBCam's own notes in the way that console's menus sounded (studied from
 * recordings, nothing taken from them). Round tones with a faint second harmonic, often a fifth or a chord on top;
 * soft swells for opening and choosing, short plucks for moving; the first hit in the middle and its echoes bouncing
 * left and right; glides that travel across; wide, slightly detuned pairs for confirming.
 */
internal object PlayerSounds {
    const val RATE = 22050

    /**
     * One note: starts at [at] ms, [hz] gliding to [toHz] over [len] ms, rising over [attack] ms then dying away
     * ([decay] = how fast, 1 = gone by the end of [len]); [pan] -1 left … 1 right, moving to [toPan]; [wide] plays it as a
     * left/right pair a few cents apart.
     */
    class Note(val at: Int, val hz: Double, val len: Int, val toHz: Double = hz, val attack: Int = 8, val vol: Double = 0.5,
               val decay: Double = 1.0, val pan: Double = 0.0, val toPan: Double = pan, val bright: Double = 0.06,
               val wide: Boolean = false, val noise: Boolean = false)

    /** The echo: [ms] apart, alternating sides, each [fb] of the one before. */
    class Echo(val ms: Int = 170, val fb: Double = 0.42, val first: Double = 0.38)

    private fun hz(name: String): Double {
        val n = "C C# D D# E F F# G G# A A# B".split(' ').indexOf(name.dropLast(1))
        return 440.0 * 2.0.pow((n + 12 * (name.last().digitToInt() + 1) - 69) / 12.0)
    }

    /** What each sound is: our own little phrases. */
    fun notes(s: Sfx): Pair<List<Note>, Echo?> = when (s) {
        // Moving: a soft round pluck, echoing off to the sides.
        Sfx.CLICK -> listOf(Note(0, hz("E4"), 230, attack = 6, vol = 0.55, bright = 0.05)) to Echo()
        // Opening: a swell up into a note with its fifth over it, opening out wide.
        Sfx.OPEN -> listOf(Note(0, hz("A4"), 620, attack = 140, vol = 0.42, wide = true),
            Note(30, hz("E5"), 560, attack = 150, vol = 0.22, wide = true)) to Echo(190, 0.35, 0.3)
        // Closing, going back: a short pair falling a fourth.
        Sfx.CLOSE -> listOf(Note(0, hz("B4"), 160, attack = 8, vol = 0.45), Note(90, hz("F#4"), 360, attack = 10, vol = 0.42)) to Echo(160, 0.38, 0.32)
        // A photo lands: a light high pluck.
        Sfx.POP -> listOf(Note(0, hz("C6"), 150, attack = 4, vol = 0.32, bright = 0.03)) to Echo(140, 0.3, 0.25)
        // Rows landing: a soft low thump.
        Sfx.LAND -> listOf(Note(0, 120.0, 150, toHz = 80.0, attack = 3, vol = 0.6, bright = 0.12)) to null
        // Things flying: a breath of air crossing over.
        Sfx.SWISH -> listOf(Note(0, 0.0, 300, attack = 120, vol = 0.22, pan = -0.7, toPan = 0.7, noise = true)) to null
        // A picture taken: two quick bright plucks.
        // Click, clack, and a glass tink once it's taken, panned a little apart.
        Sfx.SHUTTER -> listOf(Note(0, 0.0, 14, vol = 0.55, noise = true, pan = -0.2), Note(0, hz("D3"), 60, toHz = hz("A2"), attack = 1, vol = 0.35, decay = 1.6),
            Note(58, 0.0, 20, vol = 0.45, noise = true, pan = 0.2), Note(58, hz("A2"), 80, toHz = hz("E2"), attack = 1, vol = 0.3, decay = 1.6),
            Note(150, hz("E6"), 420, attack = 3, vol = 0.16, bright = 0.2, wide = true)) to Echo(150, 0.3, 0.25)
        // Saved, confirmed: up a fifth and an octave, the top note wide.
        Sfx.SAVED -> listOf(Note(0, hz("C4"), 220, attack = 10, vol = 0.45, pan = 0.5), Note(0, hz("G4"), 220, attack = 10, vol = 0.25, pan = 0.5),
            Note(150, hz("C5"), 900, attack = 25, vol = 0.45, wide = true)) to Echo(200, 0.3, 0.25)
        // Deleted: a glide falling away to one side.
        Sfx.DELETED -> listOf(Note(0, hz("A4"), 480, toHz = hz("E3"), attack = 20, vol = 0.45, pan = 0.4, toPan = -0.6)) to Echo(170, 0.32, 0.3)
        // The stamp: a dull knock and a little air.
        Sfx.STAMP -> listOf(Note(0, 150.0, 140, toHz = 90.0, attack = 2, vol = 0.6, bright = 0.15), Note(0, 0.0, 90, attack = 2, vol = 0.18, noise = true)) to Echo(130, 0.25, 0.2)
        // Gone for good: a wide rush of air sinking with a low tone under it.
        Sfx.EXPLODE -> listOf(Note(0, 0.0, 700, attack = 5, vol = 0.45, wide = true, noise = true), Note(0, 110.0, 600, toHz = 55.0, attack = 5, vol = 0.5, bright = 0.1)) to Echo(220, 0.35, 0.3)
        // Brought back: a major chord swelling in, wide.
        Sfx.HEAVENLY -> listOf(Note(0, hz("C5"), 1300, attack = 320, vol = 0.3, wide = true), Note(60, hz("E5"), 1240, attack = 320, vol = 0.24, wide = true),
            Note(120, hz("G5"), 1180, attack = 320, vol = 0.22, wide = true)) to Echo(240, 0.3, 0.25)
        // Something plugged in: a glide climbing across from left to right.
        Sfx.DETECTED -> listOf(Note(0, hz("E3"), 520, toHz = hz("B4"), attack = 30, vol = 0.45, pan = -0.8, toPan = 0.8)) to Echo(180, 0.3, 0.25)
        // Printing: three rising plucks.
        Sfx.PRINT -> listOf(Note(0, hz("G4"), 140, attack = 5, vol = 0.4), Note(110, hz("B4"), 140, attack = 5, vol = 0.4), Note(220, hz("D5"), 380, attack = 5, vol = 0.42)) to Echo(160, 0.35, 0.3)
        // Careful: two notes a half step apart, beating.
        Sfx.WARNING -> listOf(Note(0, hz("B3"), 420, attack = 40, vol = 0.4), Note(0, hz("C4"), 420, attack = 40, vol = 0.32)) to Echo(170, 0.3, 0.25)
        // Wrong: a low cluster that rubs.
        Sfx.ERROR -> listOf(Note(0, hz("G3"), 520, attack = 60, vol = 0.4, bright = 0.12), Note(0, hz("F#3"), 520, attack = 60, vol = 0.3, bright = 0.12),
            Note(0, hz("G#3"), 520, attack = 60, vol = 0.26, bright = 0.12)) to Echo(170, 0.3, 0.25)
        else -> emptyList<Note>() to null
    }

    /** [notes] with [echo], as interleaved 16-bit stereo. */
    fun render(notes: List<Note>, echo: Echo?, gain: Double = 1.0): ShortArray {
        if (notes.isEmpty()) return ShortArray(2)
        val tail = echo?.let { (it.ms * 6) } ?: 60
        val n = ((notes.maxOf { it.at + it.len } + tail).toLong() * RATE / 1000).toInt()
        val l = DoubleArray(n); val r = DoubleArray(n)
        val rnd = java.util.Random(7)
        for (nt in notes) {
            val start = (nt.at.toLong() * RATE / 1000).toInt(); val len = (nt.len.toLong() * RATE / 1000).toInt(); val att = maxOf(1, nt.attack * RATE / 1000)
            // Two voices a few cents apart, one each side, for a wide note; one otherwise.
            val voices = if (nt.wide) listOf(-1.0 to 0.997, 1.0 to 1.003) else listOf(0.0 to 1.0)
            for ((side, det) in voices) {
                var ph = 0.0; var lp = 0.0
                for (i in 0 until len) {
                    val k = start + i; if (k >= n) break
                    val t = i.toDouble() / len
                    val rise = if (i < att) (i.toDouble() / att).let { it * it * (3 - 2 * it) } else 1.0
                    val env = nt.vol * rise * exp(-4.0 * nt.decay * maxOf(0.0, (i - att).toDouble() / len)) * (1.0 - t).pow(0.3)
                    val v = if (nt.noise) { lp += (rnd.nextDouble() * 2 - 1 - lp) * 0.12; lp * 2.2 } else {
                        val f = if (nt.toHz == nt.hz) nt.hz else nt.hz * (nt.toHz / nt.hz).pow(t)
                        ph += 2 * PI * f * det / RATE
                        sin(ph) + nt.bright * sin(2 * ph) + nt.bright * 0.35 * sin(3 * ph)
                    }
                    val p = if (nt.wide) side * 0.75 else nt.pan + (nt.toPan - nt.pan) * t
                    val a = env * v / (if (nt.wide) 1.4 else 1.0)
                    // Equal-power pan.
                    l[k] += a * sqrt((1 - p) / 2); r[k] += a * sqrt((1 + p) / 2)
                }
            }
        }
        // Echoes bounce: the first to the left, the next to the right, each quieter and a little duller.
        if (echo != null) {
            val d = echo.ms * RATE / 1000
            var src = DoubleArray(n) { (l[it] + r[it]) / 2 }
            for (bounce in 0 until 6) {
                val off = d * (bounce + 1); if (off >= n) break
                // Each bounce is the one before, duller.
                var lp = 0.0; src = DoubleArray(n) { lp += (src[it] - lp) * 0.55; lp }
                val g = echo.first * echo.fb.pow(bounce); val left = bounce % 2 == 0
                for (i in off until n) { val e = src[i - off] * g; if (left) { l[i] += e * 0.9; r[i] += e * 0.25 } else { r[i] += e * 0.9; l[i] += e * 0.25 } }
            }
        }
        return ShortArray(n * 2) { k -> val x = if (k % 2 == 0) l[k / 2] else r[k / 2]; (tanh(x * 1.3 * gain) * 0.62 * 32767).toInt().toShort() }
    }

    fun sound(s: Sfx): ShortArray? = notes(s).takeIf { it.first.isNotEmpty() }?.let { (ns, e) -> render(ns, e) }

    /** One tick of the charge-up while loading: a short pluck, higher with [level] 0..1, no echo (they come fast). */
    fun charge(level: Double): ShortArray =
        render(listOf(Note(0, 196.0 * 2.0.pow(level * 3), 90, attack = 3, vol = 0.18 + 0.2 * level, pan = -0.4 + 0.8 * level)), null)

    /** Stereo → mono, for whoever needs one channel (tests, the WAV dump). */
    fun mono(st: ShortArray) = ShortArray(st.size / 2) { ((st[2 * it] + st[2 * it + 1]) / 2).toShort() }

}
