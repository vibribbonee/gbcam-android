package dev.vibribbonee.camdump

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteOrder

/** Songs as audio files: M4A (AAC, small, plays everywhere) or WAV (full quality). */
object SongAudio {
    /** Fades the last [seconds] out (a song cut short, not one that ended by itself). */
    fun fadeOut(pcm: ShortArray, rate: Int, seconds: Double = 2.0) {
        val n = minOf(pcm.size / 2, (rate * seconds).toInt()); val from = pcm.size / 2 - n
        for (i in 0 until n) { val g = 1.0 - i.toDouble() / n; for (k in 0..1) { val j = 2 * (from + i) + k; pcm[j] = (pcm[j] * g * g).toInt().toShort() } }
    }

    /** Stereo 16-bit [pcm] at [rate] as an AAC .m4a in [out] (the phone's own encoder). */
    fun m4a(pcm: ShortArray, rate: Int, out: File, progress: (Float) -> Unit = {}) {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); codec.start()
        val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1; var pos = 0; var inDone = false; val info = MediaCodec.BufferInfo()
        fun pts(p: Int) = p / 2 * 1_000_000L / rate
        try {
            while (true) {
                if (!inDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!; buf.clear()
                        val n = minOf(buf.capacity() / 2, pcm.size - pos) and 1.inv()
                        if (n <= 0) { codec.queueInputBuffer(i, 0, 0, pts(pos), MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else {
                            buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, pos, n)
                            codec.queueInputBuffer(i, 0, n * 2, pts(pos), 0); pos += n; progress(pos.toFloat() / pcm.size)
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(codec.outputFormat); mux.start() }
                else if (o >= 0) {
                    val b = codec.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && track >= 0) { b.position(info.offset); b.limit(info.offset + info.size); mux.writeSampleData(track, b, info) }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release()
            if (track >= 0) runCatching { mux.stop() }; mux.release()
        }
    }
}
