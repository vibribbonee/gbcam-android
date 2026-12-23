package dev.vibribbonee.camdump

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** GBCam's own little chiptune sounds, made from square waves and noise the way the Game Boy's sound chip does. */
/** Sounds for parts of the UI that don't hold the view model (set by it); same rules as `vm.sfx`. */
object UiSfx { @Volatile var play: (Sfx) -> Unit = {} }

enum class Sfx { POP, LAND, SWISH, CLICK, OPEN, CLOSE, SHUTTER, SAVED, DELETED, STAMP, EXPLODE, HEAVENLY, DETECTED, PRINT, WARNING, ERROR, BOOT_DMG, BOOT_GBC, BOOT_GBA, BOOT_SGB, BOOT_GBP, BOOT_CTR }

private const val CHARGE_STEPS = 24

class SoundFx {
    private val rate = 22050
    private val tracks = HashMap<Sfx, AudioTrack>()

    /**
     * Game Boy channels (Settings, off by default): like the real sound chip there are two pulse channels, one for
     * waves and one for noise. A sound's notes and its noise play on channels of their own; a new sound takes a free pulse
     * channel, or the one that has been playing longest, and whatever is left of the old sound plays on, thinner. Off,
     * sounds mix freely.
     */
    @Volatile var gbChannels = false
    private val channel = arrayOfNulls<AudioTrack>(4); private val since = LongArray(4)
    private fun busy(ch: Int) = channel[ch]?.playState == AudioTrack.PLAYSTATE_PLAYING
    private fun claim(ch: Int, t: AudioTrack) {
        for (k in channel.indices) if (channel[k] === t) channel[k] = null
        channel[ch]?.takeIf { it.playState == AudioTrack.PLAYSTATE_PLAYING }?.let { runCatching { it.stop() } }
        channel[ch] = t; since[ch] = System.nanoTime()
    }
    private fun pulse() = (0..1).firstOrNull { !busy(it) } ?: if (since[0] <= since[1]) 0 else 1
    /** The notes of a sound (without its noise), and the noise alone. */
    private val stems = HashMap<Pair<Sfx, Boolean>, AudioTrack?>()
    private fun stem(s: Sfx, noise: Boolean) = stems.getOrPut(s to noise) {
        parts(s).takeIf { l -> l.any { it.noise == noise && it.vol > 0 } }?.let { l -> build(voiced(l.map { if (it.noise == noise) it else Tone(it.ms, 0.0, vol = 0.0) })) }
    }

    /**
     * Whose sound the app's sounds are in: the theme's console. The Game Boy, Color and Super played the Game Boy's own
     * sound chip; the Advance had it too plus 8-bit sample channels, so its sounds come out rounder with a little grit;
     * the Player played through a TV, no channels at all: soft sines and triangles with a room echo.
     */
    @Volatile var era: IntroStyle = IntroStyle.DMG
        set(v) {
            if (field == v) return
            field = v
            // The sounds made in the old voice go; the boot chimes stay.
            tracks.keys.filter { it !in BOOTS }.forEach { k -> tracks.remove(k)?.let { runCatching { it.release() } } }
            stems.values.forEach { runCatching { it?.release() } }; stems.clear()
            chargeTracks.values.forEach { runCatching { it.release() } }; chargeTracks.clear()
        }

    /** [parts] in [era]'s voice. */
    private fun voiced(parts: List<Tone>): ShortArray = when (era) {
        IntroStyle.GBA -> soft(parts, player = false)
        IntroStyle.GBP, IntroStyle.CTR -> soft(parts, player = true)
        else -> render(parts)
    }

    /**
     * The same notes as [render] without the Game Boy's limits: smooth volume, no 16 steps. Advance: a rounded pulse
     * (square through a gentle low-pass, half a sine under it), kept at 8 bits like its sample channels, a short
     * slap-back. Player: sine and triangle, soft noise, a longer room echo.
     */
    private fun soft(parts: List<Tone>, player: Boolean): ShortArray {
        val total = parts.sumOf { it.ms } + if (player) 420 else 120
        val out = DoubleArray(total * rate / 1000 + 1)
        var o = 0; var phase = 0.0; var lp = 0.0; var nlp = 0.0
        val rnd = java.util.Random(11)
        for (p in parts) {
            val n = p.ms * rate / 1000
            for (i in 0 until n) {
                val t = i.toDouble() / n
                // A quick attack so nothing clicks, then the tone's own fade, smooth.
                val env = p.vol * minOf(1.0, i / (rate * 0.003)) * (1.0 - p.fade * t).coerceIn(0.0, 1.0).let { it * (0.6 + 0.4 * it) }
                val v = if (p.noise) { nlp += (rnd.nextDouble() * 2 - 1 - nlp) * (if (player) 0.18 else 0.45); nlp * 1.6 }
                else {
                    val hz = if (p.hz <= 0.0) 0.0 else p.hz * (p.toHz / p.hz).pow(t)
                    phase = (phase + hz / rate) % 1.0
                    if (player) 0.7 * kotlin.math.sin(2 * Math.PI * phase) + 0.3 * (4 * kotlin.math.abs(phase - 0.5) - 1)
                    else { val sq = if (phase < p.duty) 1.0 else -1.0; lp += (sq - lp) * 0.35; 0.6 * lp + 0.4 * kotlin.math.sin(2 * Math.PI * phase) }
                }
                if (o + i < out.size) out[o + i] += v * env
            }
            o += n
        }
        val d = (if (player) 150 else 55) * rate / 1000; val fb = if (player) 0.3 else 0.18
        for (i in d until out.size) out[i] += out[i - d] * fb
        return ShortArray(out.size) { k ->
            // As loud as the Game Boy voice (matched by ear-level RMS).
            val x = kotlin.math.tanh(out[k] * (if (player) 2.0 else 1.25)) * 0.6
            // The Advance's sample channels are 8 bits.
            val q = if (player) x else Math.round(x * 127) / 127.0
            (q * 32767).toInt().toShort()
        }
    }
    private fun start(t: AudioTrack) { if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop(); t.reloadStaticData(); t.play() }

    fun play(s: Sfx) {
        runCatching {
            // The boot chimes play on their own.
            // The boot chimes play on their own; the Player has no channels to share.
            // The Player's own sounds, in stereo.
            if (era == IntroStyle.GBP && s !in BOOTS) { PlayerSounds.sound(s)?.let { pcm -> start(tracks.getOrPut(s) { build(pcm, stereo = true) }) }; return }
            // The 3DS theme's own, in stereo too.
            if (era == IntroStyle.CTR && s !in BOOTS) { CtrSounds.sound(s)?.let { pcm -> start(tracks.getOrPut(s) { build(pcm, stereo = true) }) }; return }
            if (s == Sfx.BOOT_CTR) { start(tracks.getOrPut(s) { build(CtrSounds.boot(), stereo = true) }); return }
            if (s == Sfx.BOOT_GBP) { start(tracks.getOrPut(s) { build(PlayerBoot.render(), stereo = true) }); return }
            if (!gbChannels || s in BOOTS) { start(tracks.getOrPut(s) { build(synth(s)) }); return }
            stem(s, noise = false)?.let { claim(if (s == Sfx.HEAVENLY) 2 else pulse(), it); start(it) }
            stem(s, noise = true)?.let { claim(3, it); start(it) }
        }
    }

    /** The intro was skipped: its chime and the Advance's climbing notes fade out at once (cut dead, they'd click). */
    fun hushIntro() {
        val on = (BOOTS.mapNotNull { tracks[it] } + listOfNotNull(ladderTrack)).filter { runCatching { it.playState == AudioTrack.PLAYSTATE_PLAYING }.getOrDefault(false) }
        if (on.isEmpty()) return
        kotlin.concurrent.thread {
            for (k in 7 downTo 0) { on.forEach { runCatching { it.setVolume(k / 8f) } }; Thread.sleep(15) }
            on.forEach { runCatching { it.stop(); it.setVolume(1f) } }
        }
    }

    @Volatile private var buildTrack: Pair<Int, AudioTrack>? = null
    /** The 3DS build-up's sound for [tiles] ([CtrSounds.build]), made ahead of time off the main thread. */
    @Synchronized fun readyBuild(tiles: Int) { runCatching {
        if (buildTrack?.first == tiles) return
        buildTrack?.second?.release(); buildTrack = tiles to build(CtrSounds.build(tiles), stereo = true) } }
    /** Plays it from [late] ms on: made too late (the intro was tapped away at once), it joins in where the picture is. */
    fun playBuild(tiles: Int, late: () -> Long) { runCatching { readyBuild(tiles); val t = buildTrack?.second ?: return
        if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop(); t.reloadStaticData()
        t.setPlaybackHeadPosition((late().coerceIn(0, 2000) * rate / 1000).toInt()); t.play() } }

    /**
     * Volumes stay above a 15th: the Game Boy voice has 16 steps and rounds anything under one to silence.
     * A page change of [ms]: down to nothing and back up in the steps it's drawn in. [mosaic]: the blocks grow, so the
     * noise crunches coarser and coarser (its clock drops), a low note sinking with it, then the way back. A fade:
     * [steps] soft notes down to white and up again (4 on the Color, 16 on the Advance, where they run together).
     */
    private fun turnParts(mosaic: Boolean, steps: Int, ms: Int): List<List<Tone>> {
        val n = if (mosaic) 15 else steps.coerceIn(1, 16); val each = maxOf(1, ms / 2 / n)
        val levels = (0 until n).toList().let { it + it.reversed() }
        return if (mosaic) listOf(levels.map { k -> Tone(each, 9000.0 * 0.8.pow(k), noise = true, vol = 0.14) },
                levels.map { k -> Tone(each, 330.0 * 0.93.pow(k), duty = 0.5, vol = 0.14) })
            else listOf(levels.map { k -> Tone(each, (if (steps > 4) 880.0 else 784.0) * 2.0.pow(-k.toDouble() / n), duty = 0.25, vol = 0.22 - 0.08 * k / n, fade = if (steps > 4) 0.2 else 0.8) })
    }
    private val turnTracks = HashMap<Triple<IntroStyle, Boolean, Int>, AudioTrack>()
    internal fun turnPcm(mosaic: Boolean, steps: Int, ms: Int): ShortArray = mix(turnParts(mosaic, steps, ms).map { 0 to voiced(it) })
    fun turn(mosaic: Boolean, steps: Int, ms: Int) { runCatching { start(turnTracks.getOrPut(Triple(era, mosaic, steps)) { build(turnPcm(mosaic, steps, ms)) }) } }

    private val chargeTracks = HashMap<Int, AudioTrack>()

    /** One blip of the charge-up while loading: [level] 0..1 climbs from a low tick to a high one. */
    fun charge(level: Float) {
        runCatching {
            val step = (level.coerceIn(0f, 1f) * (CHARGE_STEPS - 1)).toInt()
            val t = chargeTracks.getOrPut(step) {
                if (era == IntroStyle.GBP || era == IntroStyle.CTR) return@getOrPut build(PlayerSounds.charge(step / (CHARGE_STEPS - 1.0)), stereo = true)
                val hz = 220.0 * Math.pow(2.0, step * 3.0 / (CHARGE_STEPS - 1)) // three octaves up
                build(voiced(listOf(Tone(22, hz, hz * 1.06, duty = 0.125, vol = 0.12 + 0.14 * step / (CHARGE_STEPS - 1), fade = 1.0))))
            }
            if (gbChannels) claim(pulse(), t)
            start(t)
        }
    }

    private var ladderTrack: AudioTrack? = null

    /**
     * The Advance intro's ladder, GBCam's own: a quiet shimmer climbing two octaves for [ms], each rung a short glide
     * with a high sparkle after it, getting brighter towards the landing chime.
     */
    fun ladder(ms: Long) {
        runCatching {
            // Harp-like: plucked notes climbing a major pentatonic (GBCam's own run), each ringing on under the next,
            // spread over the letters' flight so the last one rings as the last letter lands.
            val scale = intArrayOf(0, 2, 4, 7, 9)
            val plucks = (ms / 75).toInt().coerceIn(6, 16)
            val step = ms.toInt() / plucks
            ladderTrack?.release()
            ladderTrack = build(mix((0 until plucks).map { i ->
                val semis = 12 * (i / 5) + scale[i % 5]
                val f = 392.0 * Math.pow(2.0, semis / 12.0)
                val v = 0.10 + 0.08 * i / (plucks - 1)
                i * step to render(listOf(
                    Tone(14, f, duty = 0.5, vol = v, fade = 0.1),
                    Tone(420, f, duty = 0.25, vol = v * 0.8, fade = 1.0),
                ))
            })).also { it.play() }
        }
    }

    /** Sounds laid over each other: (start ms, samples) pairs, summed and clipped. */
    private fun mix(parts: List<Pair<Int, ShortArray>>): ShortArray {
        val len = parts.maxOf { (at, pcm) -> at * rate / 1000 + pcm.size }
        val acc = IntArray(len)
        for ((at, pcm) in parts) { val o = at * rate / 1000; for (i in pcm.indices) acc[o + i] += pcm[i] }
        return ShortArray(len) { acc[it].coerceIn(-32768, 32767).toShort() }
    }

    fun release() {
        ladderTrack?.let { runCatching { it.release() } }; ladderTrack = null; buildTrack?.second?.let { runCatching { it.release() } }; buildTrack = null; turnTracks.values.forEach { runCatching { it.release() } }; turnTracks.clear()
        chargeTracks.values.forEach { runCatching { it.release() } }; chargeTracks.clear(); tracks.values.forEach { runCatching { it.release() } }; tracks.clear()
        stems.values.forEach { runCatching { it?.release() } }; stems.clear()
    }

    private fun build(pcm: ShortArray, stereo: Boolean = false): AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
            .setChannelMask(if (stereo) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(pcm.size * 2)
        .build().also { it.write(pcm, 0, pcm.size) }

    /** One sound part: a square wave (duty 0.125–0.5) or noise, with a frequency sweep and a volume fade. */
    private class Tone(val ms: Int, val hz: Double, val toHz: Double = hz, val duty: Double = 0.5, val vol: Double = 0.5, val fade: Double = 1.0, val noise: Boolean = false)

    internal fun synth(s: Sfx): ShortArray = if (era == IntroStyle.GBP && s !in BOOTS) PlayerSounds.sound(s)?.let(PlayerSounds::mono) ?: ShortArray(1)
        else if (era == IntroStyle.CTR && s !in BOOTS) CtrSounds.sound(s)?.let(PlayerSounds::mono) ?: ShortArray(1) else when (s) { Sfx.BOOT_CTR -> PlayerSounds.mono(CtrSounds.boot()); Sfx.BOOT_GBA -> bling(); Sfx.BOOT_SGB -> twinkle(); Sfx.BOOT_GBP -> PlayerSounds.mono(PlayerBoot.render()); else -> voiced(parts(s)) }
    private fun parts(s: Sfx): List<Tone> = when (s) {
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
        // A shutter: the first curtain's sharp click, the second's lower clack, a short rattle, then a small blip: taken.
        Sfx.SHUTTER -> listOf(
            Tone(8, 16000.0, noise = true, vol = 0.7, fade = 1.0),
            Tone(52, 0.0, vol = 0.0),
            Tone(12, 5000.0, noise = true, vol = 0.6, fade = 0.8),
            Tone(45, 2200.0, noise = true, vol = 0.22, fade = 1.0),
            Tone(40, 0.0, vol = 0.0),
            Tone(35, 1760.0, duty = 0.125, vol = 0.18, fade = 1.0),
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
        Sfx.BOOT_GBA, Sfx.BOOT_SGB, Sfx.BOOT_GBP, Sfx.BOOT_CTR -> emptyList()
        Sfx.ERROR -> listOf(
            Tone(110, 330.0, duty = 0.5, vol = 0.32, fade = 0.5),
            Tone(220, 233.0, 196.0, duty = 0.5, vol = 0.32, fade = 1.0),
        )
    }

    /**
     * Renders like the Game Boy's sound path: channels are unipolar (0 or the volume step, never negative), go
     * through the console's DC-blocking capacitor (a high-pass with the DMG's charge factor, which makes long low
     * notes droop), and are made at 4x the output rate and softened before being brought down, so the square
     * waves don't alias the way naive digital squares do.
     */
    /**
     * Advance: the "bling" as the sparkle crosses the name. A quick run of high bell notes over a soft chord that
     * rings out. GBCam's own notes.
     */
    private fun bling() = mix(listOf(
        0 to render(listOf(Tone(55, 1568.0, duty = 0.25, vol = 0.20, fade = 0.3), Tone(55, 2093.0, duty = 0.25, vol = 0.20, fade = 0.3),
            Tone(900, 2637.0, 2645.0, duty = 0.125, vol = 0.22, fade = 1.0))),
        110 to render(listOf(Tone(950, 1319.0, duty = 0.5, vol = 0.08, fade = 1.0))),
        110 to render(listOf(Tone(950, 784.0, duty = 0.5, vol = 0.07, fade = 1.0))),
    ))

    /** Super: a scratchy glitter while the pen writes, then a warm two-part chord as the second line lights up. GBCam's own notes. */
    private fun twinkle() = mix((0 until 14).map { i ->
        i * 85 to render(listOf(Tone(18, 0.0, noise = true, vol = 0.05), Tone(110, 1175.0 * Math.pow(2.0, intArrayOf(0, 7, 3, 10, 5, 12, 8)[i % 7] / 12.0), duty = 0.125, vol = 0.09, fade = 1.0)))
    } + listOf(392.0, 587.0, 988.0).mapIndexed { i, f -> 1300 + i * 70 to render(listOf(Tone(1100, f, duty = 0.5, vol = 0.12, fade = 1.0))) })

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
                    // The noise clock: [Tone.hz] when given, else 8 kHz.
                    noiseAcc += (if (p.hz > 0) p.hz else 8000.0) / hi
                    while (noiseAcc >= 1) {
                        noiseAcc -= 1
                        val bit = (lfsr xor (lfsr shr 1)) and 1
                        lfsr = (lfsr shr 1) or (bit shl 14)
                        noiseOut = if (lfsr and 1 == 0) 1.0 else 0.0
                    }
                    noiseOut
                } else {
                    val hz = if (p.hz <= 0.0) 0.0 else p.hz * (p.toHz / p.hz).pow(t)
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
        private val BOOTS = setOf(Sfx.BOOT_DMG, Sfx.BOOT_GBC, Sfx.BOOT_GBA, Sfx.BOOT_SGB, Sfx.BOOT_GBP, Sfx.BOOT_CTR)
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
