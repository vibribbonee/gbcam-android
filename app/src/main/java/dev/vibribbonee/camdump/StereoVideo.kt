package dev.vibribbonee.camdump

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A 3DS's 3D video (HNI_nnnn.AVI): a plain AVI with two MJPEG streams, one per eye (480 × 240, 20 a second on the
 * ones seen), and one IMA ADPCM sound stream. Read straight from the file's bytes ([parse]); made into what other
 * things show in 3D: a side-by-side MP4 for VR players and YouTube, a red / cyan MP4, a wiggle GIF ([mp4], [gif]).
 */
internal object StereoVideo {
    class Chunk(val at: Int, val size: Int)
    class Avi(
        val w: Int, val h: Int,
        /** Microseconds per picture. */
        val frameUs: Long,
        val left: List<Chunk>, val right: List<Chunk>,
        val rate: Int, val channels: Int, val blockAlign: Int, val sound: List<Chunk>,
    ) {
        val frames get() = minOf(left.size, right.size)
        val durationMs get() = frames * frameUs / 1000
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 255) or (b[o + 1].toInt() and 255 shl 8)
    private fun u32(b: ByteArray, o: Int) = u16(b, o) or (u16(b, o + 2) shl 16)
    private fun id(b: ByteArray, o: Int) = String(b, o, 4, Charsets.ISO_8859_1)

    fun isAvi(b: ByteArray) = b.size > 12 && id(b, 0) == "RIFF" && id(b, 8) == "AVI "

    /** Its streams and where each picture and piece of sound is, or null if it isn't a two-eyed AVI. */
    fun parse(b: ByteArray): Avi? = runCatching {
        if (!isAvi(b)) return null
        class Stream(val type: String, val scale: Int, val rate: Int, val fmt: Int)
        val streams = ArrayList<Stream>(); val fmts = ArrayList<IntArray>()
        val chunks = HashMap<Int, ArrayList<Chunk>>()
        var w = 0; var h = 0; var usPerFrame = 0L
        fun walk(from: Int, end: Int, movi: Boolean) {
            var i = from
            while (i + 8 <= end) {
                val cid = id(b, i); val n = u32(b, i + 4)
                if (n < 0 || i + 8 + n > b.size) break
                when {
                    cid == "LIST" || cid == "RIFF" -> walk(i + 12, i + 8 + n, movi || id(b, i + 8) == "movi")
                    movi && cid[0].isDigit() && cid[1].isDigit() -> chunks.getOrPut((cid[0] - '0') * 10 + (cid[1] - '0')) { ArrayList() }.add(Chunk(i + 8, n))
                    cid == "avih" -> { usPerFrame = u32(b, i + 8).toLong(); w = u32(b, i + 8 + 32); h = u32(b, i + 8 + 36) }
                    cid == "strh" -> streams += Stream(id(b, i + 8), u32(b, i + 8 + 20), u32(b, i + 8 + 24), 0)
                    cid == "strf" -> fmts += IntArray(n) { b[i + 8 + it].toInt() and 255 }
                }
                i += 8 + n + (n and 1)
            }
        }
        walk(12, b.size, false)
        val vids = streams.indices.filter { streams[it].type == "vids" }
        val auds = streams.indices.firstOrNull { streams[it].type == "auds" }
        if (vids.size < 2) return null
        val s = streams[vids[0]]
        val frameUs = if (s.rate > 0) s.scale * 1_000_000L / s.rate else usPerFrame
        val f = vids[0].let { fmts.getOrNull(it) }
        if (f != null && f.size >= 12) { w = f[4] or (f[5] shl 8); h = f[8] or (f[9] shl 8) }
        val a = auds?.let { fmts.getOrNull(it) }
        Avi(w, h, frameUs.coerceAtLeast(1), chunks[vids[0]].orEmpty(), chunks[vids[1]].orEmpty(),
            rate = a?.let { it[4] or (it[5] shl 8) or (it[6] shl 16) } ?: 0, channels = a?.let { it[2] } ?: 0,
            blockAlign = a?.let { it[12] or (it[13] shl 8) } ?: 0, sound = auds?.let { chunks[it] }.orEmpty())
    }.getOrNull()

    /**
     * The same video with its eyes the other way round (**Swap**): the two picture streams trade chunk tags, in the
     * pictures and in the index, so every player reads them swapped. Null if it isn't a two-eyed AVI.
     */
    fun swapped(b: ByteArray): ByteArray? {
        val a = parse(b) ?: return null
        val l0 = a.left.firstOrNull() ?: return null; val r0 = a.right.firstOrNull() ?: return null
        val lt = id(b, l0.at - 8).take(2); val rt = id(b, r0.at - 8).take(2)
        val out = b.copyOf()
        fun tag(o: Int, t: String) { out[o] = t[0].code.toByte(); out[o + 1] = t[1].code.toByte() }
        for (c in a.left) tag(c.at - 8, rt)
        for (c in a.right) tag(c.at - 8, lt)
        // idx1: 16 bytes an entry, its chunk's tag first.
        var i = 12
        while (i + 8 <= b.size) {
            val cid = id(b, i); val n = u32(b, i + 4); if (n < 0 || i + 8 + n > b.size) break
            if (cid == "idx1") { var e = i + 8; while (e + 16 <= i + 8 + n) { val t = id(b, e).take(2)
                if (t == lt) tag(e, rt) else if (t == rt) tag(e, lt); e += 16 } }
            i += 8 + n + (n and 1)
        }
        return out
    }

    /** One eye's picture [i] (0 = left), decoded. */
    fun frame(b: ByteArray, a: Avi, i: Int, eye: Int, opts: BitmapFactory.Options? = null): Bitmap? =
        (if (eye == 0) a.left else a.right).getOrNull(i)?.let { BitmapFactory.decodeByteArray(b, it.at, it.size, opts) }

    private val STEP = intArrayOf(7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66,
        73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
        724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428,
        4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385,
        24623, 27086, 29794, 32767)
    private val INDEX = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)

    /**
     * The sound as 16-bit samples (mono: the 3DS records one channel). IMA ADPCM in Microsoft's blocks: each starts
     * with the sample and step it carries on from, then two samples a byte, low half first.
     */
    fun pcm(b: ByteArray, a: Avi): ShortArray {
        if (a.blockAlign < 5 || a.channels != 1) return ShortArray(0)
        val out = ShortArrayBuilder()
        for (c in a.sound) {
            var o = c.at; val end = c.at + c.size
            while (o + 4 <= end) {
                val blockEnd = minOf(o + a.blockAlign, end)
                var p = u16(b, o).toShort().toInt(); var idx = (b[o + 2].toInt() and 255).coerceIn(0, 88)
                out.add(p); o += 4
                while (o < blockEnd) {
                    val byte = b[o++].toInt() and 255
                    for (n in intArrayOf(byte and 15, byte shr 4)) {
                        val st = STEP[idx]; var d = st shr 3
                        if (n and 4 != 0) d += st; if (n and 2 != 0) d += st shr 1; if (n and 1 != 0) d += st shr 2
                        p = (if (n and 8 != 0) p - d else p + d).coerceIn(-32768, 32767)
                        idx = (idx + INDEX[n and 7]).coerceIn(0, 88)
                        out.add(p)
                    }
                }
            }
        }
        return out.done()
    }

    private class ShortArrayBuilder { var a = ShortArray(65536); var n = 0
        fun add(v: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v.toShort() }
        fun done() = a.copyOf(n) }

    /**
     * The video as an MP4 (H.264, AAC sound): both eyes next to each other at full size (left on the left, as VR
     * players and YouTube's side-by-side 3D want it), or red / cyan from the two lined up by [dx] (right eye moved
     * left by it, so the still point sits on the screen). [progress] 0..1.
     */
    fun mp4(b: ByteArray, a: Avi, layout: Stereo.Layout, glasses: Stereo.Glasses, dx: Int, out: File, dots: Boolean = false, progress: (Float) -> Unit = {}) {
        val (lw, lh) = Stereo.size(layout, a.w, a.h, dots); val w = lw and 15.inv(); val h = lh and 15.inv()
        val sound = pcm(b, a)
        // The sound first, kept until the picture's track is known: a muxer takes no track after it starts.
        val audio = if (sound.isEmpty() || a.rate <= 0) null else aac(sound, a.rate)
        val vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, w * h * 8)
            setInteger(MediaFormat.KEY_FRAME_RATE, (1_000_000 / a.frameUs).toInt().coerceAtLeast(1))
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); codec.start()
        val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var vTrack = -1; var started = false; var i = 0; var inDone = false; val info = MediaCodec.BufferInfo()
        val canvasBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val cv = android.graphics.Canvas(canvasBmp)
        val px = IntArray(w * h)
        try {
            while (true) {
                if (!inDone) {
                    val k = codec.dequeueInputBuffer(10_000)
                    if (k >= 0) {
                        if (i >= a.frames) { codec.queueInputBuffer(k, 0, 0, i * a.frameUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else {
                            val l = frame(b, a, i, 0); val r = frame(b, a, i, 1)
                            if (l != null && r != null) cv.drawBitmap(layOut(l, r, layout, glasses, dx, dots = dots), 0f, 0f, null)
                            canvasBmp.getPixels(px, 0, w, 0, 0, w, h)
                            val img = codec.getInputImage(k)!!
                            yuv(px, w, h, img)
                            codec.queueInputBuffer(k, 0, w * h * 3 / 2, i * a.frameUs, 0)
                            i++; progress(i.toFloat() / a.frames)
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    vTrack = mux.addTrack(codec.outputFormat)
                    val aTrack = audio?.let { mux.addTrack(it.first) }
                    mux.start(); started = true
                    if (aTrack != null) for ((buf, bi) in audio.second) mux.writeSampleData(aTrack, buf, bi)
                } else if (o >= 0) {
                    val ob = codec.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && started) { ob.position(info.offset); ob.limit(info.offset + info.size); mux.writeSampleData(vTrack, ob, info) }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release()
            if (started) runCatching { mux.stop() }; mux.release()
        }
    }

    /** ARGB into the encoder's YUV 4:2:0 picture, whatever its planes' layout. */
    private fun yuv(px: IntArray, w: Int, h: Int, img: android.media.Image) {
        val (yp, up, vp) = img.planes
        val yb = yp.buffer; val ub = up.buffer; val vb = vp.buffer
        for (y in 0 until h) for (x in 0 until w) {
            val c = px[y * w + x]; val r = c shr 16 and 255; val g = c shr 8 and 255; val bl = c and 255
            yb.put(y * yp.rowStride + x * yp.pixelStride, ((66 * r + 129 * g + 25 * bl + 128 shr 8) + 16).toByte())
            if (y and 1 == 0 && x and 1 == 0) {
                ub.put(y / 2 * up.rowStride + x / 2 * up.pixelStride, ((-38 * r - 74 * g + 112 * bl + 128 shr 8) + 128).toByte())
                vb.put(y / 2 * vp.rowStride + x / 2 * vp.pixelStride, ((112 * r - 94 * g - 18 * bl + 128 shr 8) + 128).toByte())
            }
        }
    }

    /** The sound as AAC, its format and samples, for [mp4]'s muxer. */
    private fun aac(pcm: ShortArray, rate: Int): Pair<MediaFormat, List<Pair<ByteBuffer, MediaCodec.BufferInfo>>> {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); codec.start()
        val got = ArrayList<Pair<ByteBuffer, MediaCodec.BufferInfo>>(); var outFmt: MediaFormat? = null
        var pos = 0; var inDone = false; val info = MediaCodec.BufferInfo()
        fun pts(p: Int) = p * 1_000_000L / rate
        try {
            while (true) {
                if (!inDone) {
                    val k = codec.dequeueInputBuffer(10_000)
                    if (k >= 0) {
                        val buf = codec.getInputBuffer(k)!!; buf.clear()
                        val n = minOf(buf.capacity() / 2, pcm.size - pos)
                        if (n <= 0) { codec.queueInputBuffer(k, 0, 0, pts(pos), MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, pos, n); codec.queueInputBuffer(k, 0, n * 2, pts(pos), 0); pos += n }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) outFmt = codec.outputFormat
                else if (o >= 0) {
                    val b = codec.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        b.position(info.offset); b.limit(info.offset + info.size)
                        val copy = ByteBuffer.allocate(info.size).put(b).also { it.flip() }
                        got += copy to MediaCodec.BufferInfo().also { it.set(0, info.size, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()) }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally { runCatching { codec.stop() }; codec.release() }
        return outFmt!! to got
    }

    /**
     * A wiggle GIF: the eyes in turn every [eyeMs], the video moving on underneath (one picture in two, at most
     * [maxMs]), half size, lined up by [dx] so the still point stays put.
     */
    fun gif(b: ByteArray, a: Avi, dx: Int, eyeMs: Int = 100, maxMs: Long = 8000): ByteArray {
        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
        val w = a.w / 2 - kotlin.math.abs(dx) / 2; val h = a.h / 2
        val step = ((eyeMs * 1000L / a.frameUs).toInt()).coerceAtLeast(1)
        val picks = (0 until a.frames step step).takeWhile { it * a.frameUs / 1000 < maxMs }
        return Merge.gif(picks.size * 2, w, h, eyeMs) { k ->
            val i = picks[k / 2]; val eye = k % 2
            val bm = frame(b, a, i, eye, opts)!!
            val x0 = if (eye == 0) maxOf(0, dx / 2) else maxOf(0, -dx / 2)
            IntArray(w * h).also { bm.getPixels(it, 0, w, x0.coerceAtMost(bm.width - w), 0, w, h) }
        }
    }

    const val BLOCK = 256; const val PER_BLOCK = 505

    /** 16-bit mono samples as IMA ADPCM in Microsoft's blocks of [BLOCK] bytes ([PER_BLOCK] samples each), as the 3DS records. */
    fun ima(pcm: ShortArray): List<ByteArray> {
        val blocks = ArrayList<ByteArray>(); var idx = 0; var i = 0
        while (i < pcm.size) {
            val o = ByteArray(BLOCK); var p = pcm[i].toInt()
            o[0] = p.toByte(); o[1] = (p shr 8).toByte(); o[2] = idx.toByte()
            var k = 4; var high = false
            for (j in 1 until PER_BLOCK) {
                val st = STEP[idx]; var diff = pcm.getOrElse(i + j) { 0 }.toInt() - p; var n = 0
                if (diff < 0) { n = 8; diff = -diff }
                var d = st shr 3
                if (diff >= st) { n = n or 4; diff -= st; d += st }
                if (diff >= st shr 1) { n = n or 2; diff -= st shr 1; d += st shr 1 }
                if (diff >= st shr 2) { n = n or 1; d += st shr 2 }
                p = (if (n and 8 != 0) p - d else p + d).coerceIn(-32768, 32767)
                idx = (idx + INDEX[n and 7]).coerceIn(0, 88)
                if (!high) o[k] = n.toByte() else o[k] = (o[k].toInt() or (n shl 4)).toByte().also { k++ }
                high = !high
            }
            blocks += o; i += PER_BLOCK
        }
        return blocks
    }

    /**
     * Writes a two-eyed AVI laid out as a 3DS's: streams left (00dc), sound (01wb), right (02dc), the sound blocks
     * before each picture pair, an index at the end. Written as it goes; the sizes are filled in on [close].
     */
    class AviWriter(file: File, private val w: Int, private val h: Int, private val frameUs: Int) : java.io.Closeable {
        private val f = java.io.RandomAccessFile(file, "rw").apply { setLength(0) }
        private val index = java.io.ByteArrayOutputStream()
        private var frames = 0; private var blocks = 0
        private val moviAt: Long
        init { f.write(header(0)); moviAt = f.filePointer; f.write(tag("LIST")); f.write(le(0)); f.write(tag("movi")) }
        private fun tag(s: String) = s.toByteArray(Charsets.ISO_8859_1)
        private fun le(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        private fun chunk(id: String, data: ByteArray, key: Boolean) {
            val at = (f.filePointer - (moviAt + 8)).toInt()
            f.write(tag(id)); f.write(le(data.size)); f.write(data); if (data.size and 1 == 1) f.write(0)
            index.write(tag(id)); index.write(le(if (key) 0x10 else 0)); index.write(le(at)); index.write(le(data.size))
        }
        fun sound(b: ByteArray) { chunk("01wb", b, false); blocks++ }
        fun frame(l: ByteArray, r: ByteArray) { chunk("00dc", l, true); chunk("02dc", r, true); frames++ }
        private fun header(end: Long): ByteArray {
            val o = java.io.ByteArrayOutputStream()
            fun put(vararg v: Int) = v.forEach { o.write(le(it)) }
            fun t(s: String) = o.write(tag(s))
            fun vids() { t("LIST"); put(116); t("strl")
                t("strh"); put(56); t("vids"); t("mjpg"); put(0, 0, 0, 10, 200, 0, frames, 0, 0, 0, 0, (h shl 16) or w)
                t("strf"); put(40, 40, w, h, 0x180001); t("MJPG"); put(w * h * 3, 0, 0, 0, 0) }
            t("RIFF"); put((end - 8).coerceAtLeast(0).toInt()); t("AVI ")
            t("LIST"); put(420); t("hdrl")
            t("avih"); put(56, frameUs, 0, 0, 0x10810, frames, 0, 3, 0, w, h, 0, 0, 0, 0)
            vids()
            t("LIST"); put(96); t("strl")
            t("strh"); put(56); t("auds"); put(0x11, 0, 0, 0, BLOCK, 8110, 0, blocks, 0, 0, BLOCK, 0, 0)
            t("strf"); put(20, 0x10011, 16000, 8110, 0x40000 or BLOCK, (PER_BLOCK shl 16) or 2)
            vids()
            return o.toByteArray()
        }
        override fun close() {
            val moviEnd = f.filePointer
            f.write(tag("idx1")); f.write(le(index.size())); f.write(index.toByteArray())
            val end = f.filePointer
            f.seek(0); f.write(header(end))
            f.seek(moviAt + 4); f.write(le((moviEnd - moviAt - 8).toInt()))
            f.close()
        }
    }
}
