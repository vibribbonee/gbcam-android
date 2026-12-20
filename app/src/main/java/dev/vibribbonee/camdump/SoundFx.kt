package dev.vibribbonee.camdump

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** GBCam's own little chiptune sounds, made from square waves and noise the way the Game Boy's sound chip does. */
enum class Sfx { POP, LAND, SWISH, CLICK, OPEN, CLOSE, SHUTTER, SAVED, DELETED, STAMP, EXPLODE, HEAVENLY, DETECTED, PRINT, WARNING, ERROR, BOOT_DMG, BOOT_GBC, BOOT_GBA }

private const val CHARGE_STEPS = 24

class SoundFx {
    private val rate = 22050
    private val tracks = HashMap<Sfx, AudioTrack>()

    fun play(s: Sfx) {
        runCatching {
            val t = tracks.getOrPut(s) { build(synth(s)) }
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop()
            t.reloadStaticData()
            t.play()
        }
    }

    private val chargeTracks = HashMap<Int, AudioTrack>()

    /** One blip of the charge-up while loading: [level] 0..1 climbs from a low tick to a high one. */
    fun charge(level: Float) {
        runCatching {
            val step = (level.coerceIn(0f, 1f) * (CHARGE_STEPS - 1)).toInt()
            val t = chargeTracks.getOrPut(step) {
                val hz = 220.0 * Math.pow(2.0, step * 3.0 / (CHARGE_STEPS - 1)) // three octaves up
                build(render(listOf(Tone(22, hz, hz * 1.06, duty = 0.125, vol = 0.12 + 0.14 * step / (CHARGE_STEPS - 1), fade = 1.0))))
            }
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop()
            t.reloadStaticData()
            t.play()
        }
    }

    private val stepTracks = HashMap<Int, AudioTrack>()

    /**
     * One step of the Advance intro's stairway, GBCam's own: a short glide and a high sparkle, [level] 0..1 climbing
     * an octave and a half and getting brighter. Steps overlap a little, so a run of them shimmers.
     */
    fun step(level: Float) {
        runCatching {
            val k = (level.coerceIn(0f, 1f) * 15).toInt()
            val t = stepTracks.getOrPut(k) {
                val f = 330.0 * Math.pow(2.0, k * 1.5 / 15)
                val v = 0.07 + 0.10 * k / 15
                build(render(listOf(Tone(60, f, f * 1.06, duty = 0.125, vol = v, fade = 0.5), Tone(45, f * 2, duty = 0.125, vol = v * 0.6, fade = 1.0))))
            }
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop()
            t.reloadStaticData()
            t.play()
        }
    }

    fun release() {
        stepTracks.values.forEach { runCatching { it.release() } }; stepTracks.clear()
        chargeTracks.values.forEach { runCatching { it.release() } }; chargeTracks.clear(); tracks.values.forEach { runCatching { it.release() } }; tracks.clear()
    }

    private fun build(pcm: ShortArray): AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(pcm.size * 2)
        .build().also { it.write(pcm, 0, pcm.size) }

    /** One sound part: a square wave (duty 0.125–0.5) or noise, with a frequency sweep and a volume fade. */
    private class Tone(val ms: Int, val hz: Double, val toHz: Double = hz, val duty: Double = 0.5, val vol: Double = 0.5, val fade: Double = 1.0, val noise: Boolean = false)

    private fun synth(s: Sfx): ShortArray = render(when (s) {
        Sfx.CLICK -> listOf(Tone(28, 1760.0, 1320.0, duty = 0.25, vol = 0.35))
        // A photo has landed: a quick upward chirp.
        Sfx.POP -> listOf(Tone(26, 520.0, 1560.0, duty = 0.25, vol = 0.3), Tone(30, 1560.0, 1560.0, duty = 0.5, vol = 0.12))
        // A row of tiles hitting the stack: a short low thunk.
        Sfx.LAND -> listOf(Tone(18, 0.0, noise = true, vol = 0.16), Tone(26, 150.0, 90.0, duty = 0.5, vol = 0.22))
        // Tiles flying around: a soft rising hiss.
        Sfx.SWISH -> listOf(Tone(140, 0.0, noise = true, vol = 0.10, fade = 0.4))
        // A quick rising arpeggio: the picture pops up.
        Sfx.OPEN -> listOf(
            Tone(35, 659.0, duty = 0.25, vol = 0.28, fade = 0.3),
            Tone(35, 988.0, duty = 0.25, vol = 0.28, fade = 0.3),
            Tone(70, 1319.0, 1760.0, duty = 0.125, vol = 0.26, fade = 1.0),
        )
        // The same, falling: it tucks away.
        Sfx.CLOSE -> listOf(
            Tone(35, 1319.0, duty = 0.25, vol = 0.26, fade = 0.3),
            Tone(35, 988.0, duty = 0.25, vol = 0.26, fade = 0.3),
            Tone(70, 659.0, 440.0, duty = 0.25, vol = 0.24, fade = 1.0),
        )
        // Two quick swishes (the X being drawn) and a dull thud as it drops away.
        Sfx.STAMP -> listOf(
            Tone(60, 0.0, noise = true, vol = 0.22, fade = 1.0),
            Tone(40, 0.0, vol = 0.0),
            Tone(60, 0.0, noise = true, vol = 0.24, fade = 1.0),
            Tone(70, 0.0, vol = 0.0),
            Tone(120, 180.0, 90.0, duty = 0.5, vol = 0.32, fade = 1.0),
        )
        // A rising whine, then a crunchy noise blast that rumbles down: kaboom.
        Sfx.EXPLODE -> listOf(
            Tone(180, 300.0, 1400.0, duty = 0.125, vol = 0.18, fade = 0.0),
            Tone(40, 0.0, noise = true, vol = 0.6, fade = 0.2),
            Tone(380, 0.0, noise = true, vol = 0.5, fade = 1.0),
        )
        // Heavenly: a soft harp-like sweep up a major seventh chord, ending on a long shimmering high note.
        Sfx.HEAVENLY -> listOf(
            Tone(80, 523.0, duty = 0.5, vol = 0.16, fade = 0.5),
            Tone(80, 659.0, duty = 0.5, vol = 0.18, fade = 0.5),
            Tone(80, 784.0, duty = 0.5, vol = 0.20, fade = 0.5),
            Tone(80, 988.0, duty = 0.5, vol = 0.20, fade = 0.5),
            Tone(80, 1047.0, duty = 0.5, vol = 0.22, fade = 0.5),
            Tone(80, 1319.0, duty = 0.5, vol = 0.22, fade = 0.5),
            Tone(90, 1568.0, duty = 0.5, vol = 0.22, fade = 0.4),
            Tone(600, 2093.0, 2117.0, duty = 0.5, vol = 0.20, fade = 1.0),
        )
        // Two bright pings: the app found something (the loaded roll, an update).
        Sfx.DETECTED -> listOf(
            Tone(50, 1568.0, duty = 0.125, vol = 0.24, fade = 0.6),
            Tone(30, 0.0, vol = 0.0),
            Tone(90, 2093.0, duty = 0.125, vol = 0.24, fade = 1.0),
        )
        Sfx.SHUTTER -> listOf(
            Tone(18, 0.0, noise = true, vol = 0.55, fade = 0.6),
            Tone(70, 0.0, noise = true, vol = 0.35, fade = 1.0),
            Tone(40, 988.0, 1568.0, duty = 0.125, vol = 0.30),
        )
        Sfx.SAVED -> listOf(
            Tone(70, 784.0, duty = 0.25, vol = 0.32, fade = 0.4),
            Tone(70, 1175.0, duty = 0.25, vol = 0.32, fade = 0.4),
            Tone(180, 1568.0, duty = 0.5, vol = 0.30, fade = 1.0),
        )
        // A falling sweep with a puff of noise: something went away, on purpose.
        Sfx.DELETED -> listOf(
            Tone(120, 1320.0, 440.0, duty = 0.25, vol = 0.30, fade = 0.5),
            Tone(60, 0.0, noise = true, vol = 0.25, fade = 1.0),
        )
        // Two short alternating beeps, like an alarm: stop and read before you tap.
        Sfx.WARNING -> listOf(
            Tone(80, 880.0, duty = 0.5, vol = 0.30),
            Tone(40, 0.0, vol = 0.0),
            Tone(80, 660.0, duty = 0.5, vol = 0.30),
            Tone(40, 0.0, vol = 0.0),
            Tone(80, 880.0, duty = 0.5, vol = 0.30),
            Tone(110, 660.0, duty = 0.5, vol = 0.30, fade = 1.0),
        )
        // A little victory fanfare: C-E-G up to a held high C, a step back, and the high C again to finish.
        Sfx.PRINT -> listOf(
            Tone(70, 523.0, duty = 0.5, vol = 0.28, fade = 0.4),
            Tone(70, 659.0, duty = 0.5, vol = 0.28, fade = 0.4),
            Tone(70, 784.0, duty = 0.5, vol = 0.28, fade = 0.4),
            Tone(200, 1047.0, duty = 0.25, vol = 0.30, fade = 0.3),
            Tone(70, 784.0, duty = 0.25, vol = 0.26, fade = 0.4),
            Tone(320, 1047.0, duty = 0.25, vol = 0.30, fade = 1.0),
        )
        // Start-up chimes (GBCam's own): a two-note ping, a sparkly run, and a bright rising chord.
        Sfx.BOOT_DMG -> listOf(
            Tone(90, 880.0, duty = 0.5, vol = 0.30, fade = 0.15),
            Tone(900, 1319.0, duty = 0.5, vol = 0.30, fade = 1.0),
        )
        Sfx.BOOT_GBC -> listOf(
            Tone(85, 784.0, duty = 0.5, vol = 0.30, fade = 0.3),
            Tone(850, 1568.0, duty = 0.5, vol = 0.30, fade = 1.0),
        )
        Sfx.BOOT_GBA -> listOf(
            Tone(120, 392.0, 523.0, duty = 0.5, vol = 0.22, fade = 0.3),
            Tone(110, 659.0, duty = 0.25, vol = 0.22, fade = 0.4),
            Tone(110, 784.0, duty = 0.25, vol = 0.22, fade = 0.4),
            Tone(900, 1047.0, 1052.0, duty = 0.5, vol = 0.24, fade = 1.0),
        )
        Sfx.ERROR -> listOf(
            Tone(110, 330.0, duty = 0.5, vol = 0.32, fade = 0.5),
            Tone(220, 233.0, 196.0, duty = 0.5, vol = 0.32, fade = 1.0),
        )
    })

    /**
     * Renders like the Game Boy's sound path: channels are unipolar (0 or the volume step, never negative), go
     * through the console's DC-blocking capacitor (a high-pass with the DMG's charge factor, which makes long low
     * notes droop), and are made at 4x the output rate and softened before being brought down, so the square
     * waves don't alias the way naive digital squares do.
     */
    private fun render(parts: List<Tone>): ShortArray {
        val os = 4
        val hi = rate * os
        val raw = ArrayList<Double>()
        var phase = 0.0
        var lfsr = 0x7FFF
        var noiseAcc = 0.0
        var noiseOut = 1.0
        for (p in parts) {
            val n = p.ms * hi / 1000
            for (i in 0 until n) {
                val t = i.toDouble() / n
                // Volume steps in 16 levels like the hardware envelope.
                val env = (p.vol * (1.0 - p.fade * t).coerceIn(0.0, 1.0) * 15).toInt() / 15.0
                val v = if (p.noise) {
                    noiseAcc += 8000.0 / hi
                    while (noiseAcc >= 1) {
                        noiseAcc -= 1
                        val bit = (lfsr xor (lfsr shr 1)) and 1
                        lfsr = (lfsr shr 1) or (bit shl 14)
                        noiseOut = if (lfsr and 1 == 0) 1.0 else 0.0
                    }
                    noiseOut
                } else {
                    val hz = p.hz * (p.toHz / p.hz).pow(t)
                    phase = (phase + hz / hi) % 1.0
                    if (phase < p.duty) 1.0 else 0.0
                }
                raw.add(v * env)
            }
        }
        val out = filter(raw, hi, os)
        // Short fade-out so the last sample doesn't click.
        val tail = min(out.size, rate / 200)
        for (i in 0 until tail) { val k = out.size - tail + i; out[k] = (out[k] * (1.0 - i.toDouble() / tail)).toInt().toShort() }
        return if (out.isEmpty()) ShortArray(1) else out
    }

    companion object {
        /** The DMG's output capacitor: charge factor per 4.194304 MHz cycle (about a 28 Hz high-pass). */
        private const val DMG_CHARGE = 0.999958
        private const val CPU_HZ = 4194304.0
        /** The small speaker and the analogue path lose the top end; one gentle corner around here. */
        private const val TOP_HZ = 7500.0

        /** High-pass (capacitor), two one-pole low-passes, then average down by [os]. Visible for tests. */
        internal fun filter(raw: List<Double>, hiRate: Int, os: Int): ShortArray {
            val charge = DMG_CHARGE.pow(CPU_HZ / hiRate)
            val a = 1.0 - kotlin.math.exp(-2.0 * Math.PI * TOP_HZ / hiRate)
            var cap = 0.0; var l1 = 0.0; var l2 = 0.0
            val n = raw.size / os
            val out = ShortArray(n)
            var acc = 0.0
            for (i in 0 until n * os) {
                val x = raw[i]
                val y = x - cap
                cap = x - y * charge
                l1 += a * (y - l1); l2 += a * (l1 - l2)
                acc += l2
                if (i % os == os - 1) { out[i / os] = (acc / os * Short.MAX_VALUE * 1.1).toInt().coerceIn(-32767, 32767).toShort(); acc = 0.0 }
            }
            return out
        }
    }
}
