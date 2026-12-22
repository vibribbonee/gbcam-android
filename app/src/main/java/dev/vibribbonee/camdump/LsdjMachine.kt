package dev.vibribbonee.camdump

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The owner's own LSDj running in [MiniGb], with picture and sound: the real thing, every screen and key as on a Game Boy.
 * It starts from [save] (a whole 128 KB save: LSDj's own file menu sees its songs); [save] after [stop] is what it holds
 * then. Runs on its own thread, kept in time by the sound (writing waits while the buffer is full). [onAudio] hears every
 * piece of sound it makes (for Record).
 */
class LsdjMachine(rom: ByteArray, start: ByteArray, private val hum: Boolean, private val onAudio: (ShortArray) -> Unit = {}) {
    private val gb = MiniGb(rom.size / 0x4000, SgbBorder.Header(rom).type) { n -> rom.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
    val rate = 44100
    /** The latest picture: 160 × 144 shades, 0 (lightest) to 3. */
    val picture = ByteArray(160 * 144)
    /** Counts finished pictures: reading it redraws. */
    var frames by mutableIntStateOf(0); private set
    /** It ran into something it can't run (not LSDj, a bad file). */
    var failed by mutableStateOf(false); private set
    /** Buttons held: A B Select Start in the low four bits, Right Left Up Down in the high four. */
    @Volatile var held = 0
    @Volatile private var running = false
    private var thread: Thread? = null

    init {
        gb.apu = GbApu(rate); gb.draws = true
        start.copyInto(gb.saveRam, 0, 0, minOf(start.size, gb.saveRam.size))
        gb.onFrame = { System.arraycopy(gb.screen, 0, picture, 0, picture.size); frames++ }
    }

    fun start() {
        if (running || failed) return
        running = true
        thread = Thread({ loop() }, "lsdj").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    fun stop() { running = false; thread?.join(2000); thread = null }

    /** What the save holds now (after [stop]). */
    fun save(): ByteArray = gb.saveRam.copyOf(LsdjSave.SIZE)

    private fun loop() {
        val min = android.media.AudioTrack.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_OUT_STEREO, android.media.AudioFormat.ENCODING_PCM_16BIT)
        val track = android.media.AudioTrack.Builder()
            .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_GAME)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(android.media.AudioTrack.MODE_STREAM)
            // Small, so a press is heard quickly; at least 60 ms so a slow moment doesn't crackle.
            .setBufferSizeInBytes(maxOf(min * 2, rate * 4 * 60 / 1000)).build()
        val buzz = if (hum) LsdjPlayer.Hum(rate) else null
        try {
            track.play()
            while (running) {
                gb.held = held
                // One screen's worth (70224 clocks) at a time.
                val end = gb.clock + 70224
                while (gb.clock < end) { if (gb.stuck) { failed = true; running = false; break }; gb.step() }
                val pcm = gb.apu!!.drain()
                buzz?.add(pcm)
                onAudio(pcm)
                track.write(pcm, 0, pcm.size)
            }
        } catch (_: Exception) {
            failed = true
        } finally {
            runCatching { track.stop() }; track.release()
        }
    }
}
