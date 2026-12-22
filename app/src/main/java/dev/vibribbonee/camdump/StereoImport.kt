package dev.vibribbonee.camdump

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile

/**
 * 3D photos and videos made elsewhere (3D TV files, VR files, interlaced ones) turned into the 3DS's own kinds, so
 * everything GBCam does with a 3DS photo or video works on them, To SD card included: a photo becomes an `.MPO`, a
 * video a 3DS-style AVI (two MJPEG eyes of 480 × 240, 20 a second, IMA ADPCM sound at 16 kHz). Coloured-glasses
 * pictures can't come back: each eye kept only part of its colours.
 */
internal object StereoImport {
    /** Where the two eyes are in each picture. */
    enum class Split(val label: String) { SIDE("Side by side"), TOP("Top and bottom"), ROWS("Every other row"), COLUMNS("Every other column"), GLASSES("Red / cyan (grey)") }

    /** What the file's name says, as 3D players read it ("…3D.HSBS…", "_SBS_LR", "TAB", "OU", "interlaced"…), or null. */
    fun splitOf(name: String): Split? {
        val n = name.uppercase().substringBeforeLast('.')
        val word = Regex("(^|[^A-Z])(%s)([^A-Z]|$)")
        fun has(vararg w: String) = w.any { Regex(word.pattern.format(it)).containsMatchIn(n) }
        return when {
            has("SBS", "HSBS", "FSBS", "LR", "RL", "SIDEBYSIDE", "SIDE-BY-SIDE") -> Split.SIDE
            has("TAB", "HTAB", "FTAB", "TB", "OU", "HOU", "TOPBOTTOM", "OVERUNDER") -> Split.TOP
            has("ROWS", "INTERLACED", "LINE", "ROW") -> Split.ROWS
            has("COLUMNS", "COLUMN", "COL") -> Split.COLUMNS
            else -> null
        }
    }
    /**
     * A red / cyan picture ([px], ARGB): plenty of places strongly red and plenty strongly cyan. Its eyes come back in
     * grey only (each lens let through part of the colours), which suits the mostly grey scenes these are made of.
     */
    fun isRedCyan(px: IntArray): Boolean {
        var red = 0; var cyan = 0
        for (c in px) { val r = c shr 16 and 255; val gb = ((c shr 8 and 255) + (c and 255)) / 2
            if (r - gb > 60) red++ else if (gb - r > 60) cyan++ }
        return red > px.size / 50 && cyan > px.size / 50
    }
    /**
     * Two near-identical halves (side by side, or one above the other) in a picture's brightness ([luma], [w] × [h],
     * small is plenty): the eyes of a 3D picture whose name and shape don't say so, as a 3D TV's half side-by-side
     * pictures are a usual shape. Each half is compared with the other moved up to a twelfth sideways (the eyes
     * differ by depth); a match must explain most of the picture's own variation. Null for an ordinary picture.
     */
    fun splitByLook(luma: IntArray, w: Int, h: Int): Split? {
        fun score(ax: Int, ay: Int, bx: Int, by: Int, pw: Int, ph: Int): Float {
            var mean = 0L; for (y in 0 until ph) for (x in 0 until pw) mean += luma[(ay + y) * w + ax + x]
            val m = (mean / (pw * ph).coerceAtLeast(1)).toInt()
            var spread = 0L; for (y in 0 until ph) for (x in 0 until pw) spread += abs(luma[(ay + y) * w + ax + x] - m)
            if (spread < pw * ph * 6L) return 0f  // flat: nothing to tell by
            val reach = pw / 12; var best = Long.MAX_VALUE
            for (dx in -reach..reach) {
                var d = 0L; var n = 0
                for (y in 0 until ph) for (x in maxOf(0, -dx) until minOf(pw, pw - dx)) { d += abs(luma[(ay + y) * w + ax + x] - luma[(by + y) * w + bx + x + dx]); n++ }
                if (n > 0) best = minOf(best, d * pw * ph / n)
            }
            return 1f - best.toFloat() / spread
        }
        val side = score(0, 0, w / 2, 0, w / 2, h); val top = score(0, 0, 0, h / 2, w, h / 2)
        return when { side >= 0.6f && side >= top -> Split.SIDE; top >= 0.6f -> Split.TOP; else -> null }
    }
    /**
     * Every other column (or row) from the other eye, as pictures for striped 3D screens are made: next-door columns
     * differ far more than ones two apart, which in any ordinary picture is the other way round. [luma] must be at
     * full size (any shrinking mixes the eyes).
     */
    fun interlaced(luma: IntArray, w: Int, h: Int): Split? {
        fun ratio(dx: Int, dy: Int): Float {
            var one = 0L; var two = 0L
            for (y in 0 until h - 2 * dy) for (x in 0 until w - 2 * dx) { val p = luma[y * w + x]
                one += abs(p - luma[(y + dy) * w + x + dx]); two += abs(p - luma[(y + 2 * dy) * w + x + 2 * dx]) }
            return if (one < (w * h).toLong() * 3) 0f else one.toFloat() / two.coerceAtLeast(1)
        }
        val c = ratio(1, 0); val r = ratio(0, 1)
        return when { c >= 1.5f && c >= r -> Split.COLUMNS; r >= 1.5f -> Split.ROWS; else -> null }
    }
    private fun abs(v: Int) = if (v < 0) -v else v
    fun isVideo(name: String) = Regex("\\.(mp4|m4v|mkv|webm|mov|3gp)$", RegexOption.IGNORE_CASE).containsMatchIn(name)
    fun isPicture(name: String) = Regex("\\.(jpe?g|png|webp|heic|heif)$", RegexOption.IGNORE_CASE).containsMatchIn(name)

    /**
     * The eyes of [b] ([s]) at their real shape: a squeezed half (a 3D TV's "half" files, rows, columns) is stretched
     * back to the whole picture's shape.
     */
    fun eyes(b: Bitmap, s: Split): Pair<Bitmap, Bitmap> {
        val w = b.width; val h = b.height
        fun part(x: Int, y: Int, pw: Int, ph: Int) = Bitmap.createBitmap(b, x, y, pw, ph)
        fun every(rows: Boolean, k: Int): Bitmap {
            val pw = if (rows) w else w / 2; val ph = if (rows) h / 2 else h
            val src = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
            val px = IntArray(pw * ph) { i -> val x = i % pw; val y = i / pw; if (rows) src[(y * 2 + k) * w + x] else src[y * w + x * 2 + k] }
            return Bitmap.createBitmap(px, pw, ph, Bitmap.Config.ARGB_8888)
        }
        val (l, r) = when (s) {
            Split.SIDE -> part(0, 0, w / 2, h) to part(w / 2, 0, w / 2, h)
            Split.TOP -> part(0, 0, w, h / 2) to part(0, h / 2, w, h / 2)
            Split.ROWS -> every(true, 0) to every(true, 1)
            Split.COLUMNS -> every(false, 0) to every(false, 1)
            Split.GLASSES -> {
                val src = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
                fun grey(v: Int) = 0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
                Bitmap.createBitmap(IntArray(w * h) { grey(src[it] shr 16 and 255) }, w, h, Bitmap.Config.ARGB_8888) to
                    Bitmap.createBitmap(IntArray(w * h) { grey(((src[it] shr 8 and 255) + (src[it] and 255)) / 2) }, w, h, Bitmap.Config.ARGB_8888)
            }
        }
        if (s == Split.GLASSES) return l to r
        // A half squeezed to under a usual picture's shape (or stretched past it) was a half file: back to the whole's.
        val a = l.width.toFloat() / l.height
        // Striped ones always are: every other row or column is half the picture, whatever its shape.
        val squeezed = s == Split.ROWS || s == Split.COLUMNS || a < 1.05f && w.toFloat() / h > 1.2f || a > 2.6f && w.toFloat() / h < 2.6f
        if (!squeezed) return l to r
        val (tw, th) = if (s == Split.SIDE || s == Split.COLUMNS) w to l.height else l.width to h
        return Bitmap.createScaledBitmap(l, tw, th, true) to Bitmap.createScaledBitmap(r, tw, th, true)
    }

    /** A 3D photo as an `.MPO`, both eyes as they are. */
    fun photo(data: ByteArray, s: Split): ByteArray? {
        val b = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        val (l, r) = eyes(b, s)
        fun jpeg(x: Bitmap) = java.io.ByteArrayOutputStream().also { x.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
        return Stereo.mpo(jpeg(l), jpeg(r))
    }

    const val W = 480; const val H = 240; const val FRAME_US = 50_000; const val RATE = 16_000

    /** An eye cut to the 3DS video's shape (2:1, its middle) and size. */
    fun fit(b: Bitmap): Bitmap {
        val a = b.width.toFloat() / b.height
        val (cw, ch) = if (a > 2f) (b.height * 2) to b.height else b.width to (b.width / 2)
        val cut = Bitmap.createBitmap(b, (b.width - cw) / 2, (b.height - ch) / 2, cw.coerceAtLeast(1), ch.coerceAtLeast(1))
        return Bitmap.createScaledBitmap(cut, W, H, true)
    }

    /**
     * A 3D video ([uri], eyes as [s]) as a 3DS-style AVI in [out], at most [maxMs] long. Pictures are taken in order,
     * the nearest one to each twentieth of a second; the sound is made mono and 16 kHz. False if nothing could be read.
     */
    fun video(ctx: Context, uri: Uri, s: Split, out: File, maxMs: Long = 10 * 60_000L, progress: (Float) -> Unit = {}): Boolean {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(ctx, uri)
            val count = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: return false
            val ms = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return false
            if (count <= 0 || ms <= 0) return false
            val sound = runCatching { sound(ctx, uri, minOf(ms, maxMs)) }.getOrNull() ?: ShortArray(0)
            val blocks = StereoVideo.ima(sound)
            val frames = (minOf(ms, maxMs) * 1000 / FRAME_US).toInt().coerceAtLeast(1)
            var sent = 0
            StereoVideo.AviWriter(out, W, H, FRAME_US).use { avi ->
                // Some sound first, as the 3DS writes it.
                while (sent < minOf(3, blocks.size)) avi.sound(blocks[sent++])
                var next = 0; val batch = 15
                while (next < frames) {
                    // The source's pictures for this batch of ours, read in one go (reading them one by one seeks each time).
                    val want = (next until minOf(frames, next + batch)).map { (it.toLong() * FRAME_US * count / (ms * 1000)).toInt().coerceIn(0, count - 1) }
                    val first = want.first(); val got = mmr.getFramesAtIndex(first, want.last() - first + 1)
                    for (i in want.indices) {
                        val (l, r) = eyes(got[want[i] - first], s)
                        fun jpeg(x: Bitmap) = java.io.ByteArrayOutputStream().also { fit(x).compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
                        while (sent < blocks.size && sent.toLong() * StereoVideo.PER_BLOCK < (next + i + 1).toLong() * RATE * FRAME_US / 1_000_000 + 3 * StereoVideo.PER_BLOCK)
                            avi.sound(blocks[sent++])
                        avi.frame(jpeg(l), jpeg(r))
                    }
                    got.forEach { it.recycle() }
                    next += want.size; progress(next.toFloat() / frames)
                }
                while (sent < blocks.size) avi.sound(blocks[sent++])
            }
            return true
        } catch (e: Exception) {
            out.delete(); return false
        } finally { runCatching { mmr.release() } }
    }

    /** The video's sound, decoded, made mono and 16 kHz (nearest-neighbour would alias: averaged over each step). */
    private fun sound(ctx: Context, uri: Uri, maxMs: Long): ShortArray? {
        val ex = MediaExtractor(); ex.setDataSource(ctx, uri, null)
        val t = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
        ex.selectTrack(t); val fmt = ex.getTrackFormat(t)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0); codec.start()
        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val mono = java.io.ByteArrayOutputStream(); val info = MediaCodec.BufferInfo(); var inDone = false
        try {
            while (true) {
                if (!inDone) { val k = codec.dequeueInputBuffer(10_000)
                    if (k >= 0) { val n = ex.readSampleData(codec.getInputBuffer(k)!!, 0)
                        if (n < 0 || ex.sampleTime > maxMs * 1000) { codec.queueInputBuffer(k, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(k, 0, n, ex.sampleTime, 0); ex.advance() } } }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { codec.outputFormat.let { rate = it.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = it.getInteger(MediaFormat.KEY_CHANNEL_COUNT) } }
                else if (o >= 0) {
                    val b = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.LITTLE_ENDIAN); b.position(info.offset); b.limit(info.offset + info.size)
                    val sb = b.asShortBuffer(); val frames = sb.remaining() / ch
                    for (i in 0 until frames) { var sum = 0; for (c in 0 until ch) sum += sb.get(i * ch + c); val v = sum / ch; mono.write(v and 255); mono.write(v shr 8 and 255) }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally { runCatching { codec.stop() }; codec.release(); ex.release() }
        val raw = mono.toByteArray(); val n = raw.size / 2
        val src = ShortArray(n) { ((raw[it * 2].toInt() and 255) or (raw[it * 2 + 1].toInt() shl 8)).toShort() }
        return resample(src, rate, RATE)
    }

    /** [s] from [from] Hz to [to] Hz, each new sample the average of the old ones it covers (or between two, going up). */
    fun resample(s: ShortArray, from: Int, to: Int): ShortArray {
        if (from == to || s.isEmpty()) return s
        val n = (s.size.toLong() * to / from).toInt()
        return ShortArray(n) { i ->
            val a = i.toDouble() * from / to; val b = (i + 1).toDouble() * from / to
            if (b - a <= 1.0) { val k = a.toInt().coerceAtMost(s.size - 1); val f = a - k; (s[k] * (1 - f) + s[(k + 1).coerceAtMost(s.size - 1)] * f).toInt().toShort() }
            else { var sum = 0L; var c = 0; for (k in a.toInt() until minOf(s.size, b.toInt())) { sum += s[k]; c++ }; (if (c > 0) sum / c else 0).toShort() }
        }
    }
}
