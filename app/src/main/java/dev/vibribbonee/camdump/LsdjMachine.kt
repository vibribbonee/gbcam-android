package dev.vibribbonee.camdump

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The owner's own LSDj running in [MiniGb], with picture and sound: the real thing, every screen and key as on a Game Boy.
 * It starts from [save] (a whole 128 KB save: LSDj's own file menu sees its songs); [save] after [stop] is what it holds
 * then. Runs on its own thread, kept in time by the sound (writing waits while the buffer is full). [onAudio] hears every
 * piece of sound it makes (for Record); [hum] is asked for each, so it can be switched while it runs.
 */
class LsdjMachine(rom: ByteArray, start: ByteArray, /** Runs as a Game Boy Color. */ val color: Boolean = false, private val hum: () -> Boolean, private val onAudio: (ShortArray) -> Unit = {}) {
    private val gb = MiniGb(rom.size / 0x4000, SgbBorder.Header(rom).type, superGb = false, color = color) { n -> rom.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }
    val rate = 44100
    /** The latest picture: 160 × 144 shades, 0 (lightest) to 3. Read it holding its lock, or it can be half of two. */
    val picture = ByteArray(160 * 144)
    /** The same as 15-bit colours when it runs as a Color ([picture]'s lock too). */
    val colors = IntArray(if (color) 160 * 144 else 0)
    /** Counts finished pictures: reading it redraws. */
    var frames by mutableIntStateOf(0); private set
    /** It ran into something it can't run (not LSDj, a bad file). */
    var failed by mutableStateOf(false); private set
    private val pad = PadQueue()
    /** The buttons held from now on: A B Select Start in the low four bits, Right Left Up Down in the high four. */
    fun press(mask: Int) = pad.press(mask)
    val held get() = pad.held
    @Volatile private var running = false
    @Volatile private var track: android.media.AudioTrack? = null
    private var thread: Thread? = null

    init {
        gb.apu = GbApu(rate, color); gb.draws = true
        start.copyInto(gb.saveRam, 0, 0, minOf(start.size, gb.saveRam.size))
        gb.onFrame = { synchronized(picture) { if (color) gb.colors.copyInto(colors) else gb.screen.copyInto(picture) }; frames++ }
    }

    fun start() {
        if (running || failed) return
        running = true
        thread = Thread({ loop() }, "lsdj").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    /** Stops at once (what's waiting to be heard is dropped) and lets go of every button. */
    fun stop() {
        running = false; pad.clear()
        track?.let { runCatching { it.pause(); it.flush() } }
        thread?.join(2000); thread = null
    }

    /** What the save holds now (after [stop]). */
    fun save(): ByteArray = gb.saveRam.copyOf(LsdjSave.SIZE)

    private fun loop() {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val min = android.media.AudioTrack.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_OUT_STEREO, android.media.AudioFormat.ENCODING_PCM_16BIT)
        val track = android.media.AudioTrack.Builder()
            .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_GAME)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(android.media.AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(min * 2, rate * 4 * 240 / 1000)).build()
        // Starts small, so a press is heard quickly, and grows a little each time the phone couldn't keep up.
        var wait = maxOf(min / 4, rate * 60 / 1000)
        track.setBufferSizeInFrames(wait)
        var late = 0
        this.track = track
        val buzz = LsdjPlayer.Hum(rate)
        try {
            track.play()
            while (running) {
                gb.held = pad.frame()
                // One screen's worth (70224 clocks) at a time.
                val end = gb.clock + 70224
                while (gb.clock < end) { if (gb.stuck) { failed = true; running = false; break }; gb.step() }
                val pcm = gb.apu!!.drain()
                if (hum()) buzz.add(pcm)
                onAudio(pcm)
                track.write(pcm, 0, pcm.size)
                val n = track.underrunCount
                if (n > late) { late = n; wait += rate * 20 / 1000; track.setBufferSizeInFrames(wait) }
            }
        } catch (_: Exception) {
            failed = true
        } finally {
            this.track = null
            runCatching { track.stop() }; track.release()
        }
    }
}

/**
 * Presses in order, each kept for two frames at least: the machine makes its frames in bursts, as the sound asks for
 * them, and LSDj looks at the buttons once a frame, so a quick tap would fall between two looks.
 */
internal class PadQueue {
    private val next = ArrayDeque<Int>()
    private var now = 0; private var shown = 2
    /** What the fingers hold now (the machine may still be a tap behind). */
    var held = 0; private set
    @Synchronized fun press(mask: Int) { if (mask != held) { held = mask; next.addLast(mask) } }
    /** The buttons for the frame about to be made. */
    @Synchronized fun frame(): Int {
        if (next.isNotEmpty() && shown >= 2) { now = next.removeFirst(); shown = 0 }
        shown++
        return now
    }
    @Synchronized fun clear() { next.clear(); held = 0; now = 0; shown = 2 }
}
