package dev.vibribbonee.camdump

import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.GifBox
import androidx.compose.material.icons.filled.Vrpano
import androidx.compose.material.icons.filled.RemoveRedEye
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.LibraryAddCheck
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A DS camera's own file name (HNI_0001.JPG): its 2D photos can go back onto a card as they are. */
internal fun dsName(n: String) = Regex("^HNI_\\d{4}\\.(JPG|MPO)$", RegexOption.IGNORE_CASE).matches(n)

/** Time each eye shows on a wiggling 3D tile. */
/** What a 3D tile shows until its picture is read. */
internal val NO_PICTURE = listOf(ImageBitmap(4, 3))

/**
 * 3D photos' tile pictures, small: the left eye, or both lined up for a wiggling tile; a 3D video's a few moments of it
 * ([VIDEO_MOMENTS] pictures spread over it, each eye in turn when wiggling). Kept while they fit in [CACHE_KB]: the
 * cache counts bytes, so a few videos' pictures can't crowd out memory.
 */
/** A still point tapped but not saved yet (null = the middle) and, for a video, the picture it was tapped on. */
internal data class Moved(val at: Offset?, val frame: Int)

/** The depth a 3DS gave the photo in [data] ([CtrPhoto.depth]), the other way round when its eyes are [swap]ped; a video has none. */
internal fun ownDepth(data: ByteArray, f: StereoFile, swap: Boolean): Float? = if (f.video || f.flat) null else CtrPhoto.depth(data)?.let { if (swap) -it else it }

internal object StereoThumbs {
    private const val CACHE_KB = 24 * 1024
    const val VIDEO_MOMENTS = 6
    private val cache = object : android.util.LruCache<String, List<ImageBitmap>>(CACHE_KB) {
        override fun sizeOf(key: String, value: List<ImageBitmap>) = value.sumOf { it.width * it.height * 4 / 1024 }.coerceAtLeast(1)
    }
    /** [at] = the still point (`stereoDepth`) and [atFrame] the video picture it was set on: tiles line up as the viewer does. */
    private fun key(f: StereoFile, both: Boolean, play: Boolean, at: Offset?, atFrame: Int, swap: Boolean) = "${f.uri}|$both|${play && f.video}|$at|$atFrame|$swap"
    fun cached(f: StereoFile, both: Boolean, play: Boolean = false, at: Offset? = null, atFrame: Int = 0, swap: Boolean = false): List<ImageBitmap>? = cache.get(key(f, both, play, at, atFrame, swap))
    fun load(data: ByteArray, f: StereoFile, both: Boolean, play: Boolean = false, at: Offset? = null, atFrame: Int = 0, swap: Boolean = false): List<ImageBitmap>? {
        cached(f, both, play, at, atFrame, swap)?.let { return it }
        fun scale(w: Int): Int { var s = 1; while (w / (s * 2) >= 240) s *= 2; return s }
        fun small(b: ByteArray): Bitmap? {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, o)
            return android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = scale(o.outWidth) })
        }
        val pair = if (both && !f.flat || f.video) Stereo.eyes(data) else null
        val l = small(pair?.first ?: data) ?: return null
        // Both eyes lined up on the still point (else the middle), as in the viewer; a video's on the picture it was set on.
        val r = pair?.second?.takeIf { both }?.let(::small)?.takeIf { it.width == l.width && it.height == l.height }
        val va = if (f.video && atFrame > 0) StereoVideo.parse(data) else null
        val ml = va?.let { a -> StereoVideo.frame(data, a, atFrame.coerceIn(0, a.frames - 1), 0, android.graphics.BitmapFactory.Options().apply { inSampleSize = scale(a.w) }) }?.takeIf { it.width == l.width && it.height == l.height }
        val mr = ml?.let { va?.let { a -> StereoVideo.frame(data, a, atFrame.coerceIn(0, a.frames - 1), 1, android.graphics.BitmapFactory.Options().apply { inSampleSize = scale(a.w) }) } }?.takeIf { it.width == l.width && it.height == l.height }
        val box = r?.let { val (dx, dy) = if (ml != null && mr != null) Stereo.align(luma(ml), luma(mr), l.width, l.height, at?.x, at?.y)
                else Stereo.lineUp(luma(l), luma(it), l.width, l.height, at?.x, at?.y, ownDepth(data, f, swap))
            Stereo.overlap(l.width, l.height, dx, dy).toList().takeIf { b -> b[2] >= 8 && b[3] >= 8 }?.let { b -> intArrayOf(b[0], b[1], b[2], b[3], dx, dy) } }
        fun cut(a: Bitmap, b: Bitmap?): List<Bitmap> = if (b == null || box == null) listOf(a) else
            listOf(Bitmap.createBitmap(a, box[0], box[1], box[2], box[3]), Bitmap.createBitmap(b, box[0] + box[4], box[1] + box[5], box[2], box[3]))
        val out = if (play && f.video) StereoVideo.parse(data)?.takeIf { it.frames > 1 }?.let { a ->
            // A few moments spread over the video, all with the same shift.
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = scale(a.w) }
            (0 until VIDEO_MOMENTS).flatMap { k -> val at = (a.frames - 1) * k / (VIDEO_MOMENTS - 1)
                val fl = StereoVideo.frame(data, a, at, 0, opts)?.takeIf { it.width == l.width && it.height == l.height } ?: return@flatMap emptyList()
                cut(fl, if (r != null) StereoVideo.frame(data, a, at, 1, opts)?.takeIf { it.width == l.width && it.height == l.height } else null) }
                .takeIf { it.size > 1 }
        } else null
        return (out ?: cut(l, r)).map { it.asImageBitmap() }.also { cache.put(key(f, both, play, at, atFrame, swap), it) }
    }
}

/** A 3D photo's tile picture, read off the main thread: both eyes with **Wiggle 3D tiles** on; a video's few moments with **Play 3D video tiles**. */
@Composable
internal fun rememberStereoThumb(vm: CamViewModel, f: StereoFile): List<ImageBitmap>? {
    val both = vm.stereoWiggle && !f.flat; val play = vm.stereoPlay && f.video
    val at = vm.stereoDepth(f); val atFrame = vm.stereoDepthFrame(f)
    val swap = vm.stereoSwapped(f)
    val pics by produceState(StereoThumbs.cached(f, both, play, at, atFrame, swap), f.uri, both, play, at, atFrame, swap) {
        (StereoThumbs.cached(f, both, play, at, atFrame, swap) ?: vm.stereoData(f, hold = false)?.let { b -> withContext(Dispatchers.Default) { StereoThumbs.load(b, f, both, play, at, atFrame, swap) } })?.let { value = it } }
    return pics
}

/**
 * To the SD card, where a 3DS shows them: asks the size first (the 3DS's own, quick to open; or the photo's own, sharper
 * when zoomed in on the 3DS), then the card if none is picked.
 */
@Composable
internal fun rememberToCard(vm: CamViewModel): (List<StereoFile>) -> Unit {
    var asking by remember { mutableStateOf<List<StereoFile>>(emptyList()) }
    var waiting by remember { mutableStateOf<List<StereoFile>>(emptyList()) }
    var full by remember { mutableStateOf(false) }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { t ->
        if (t != null && waiting.isNotEmpty()) { vm.useStereoTree(t, open = false); vm.copyToCard(waiting, full) }
        waiting = emptyList()
    }
    fun go(big: Boolean) { val fs = asking; asking = emptyList(); full = big; vm.sfx(Sfx.CLICK)
        if (vm.stereoTree == null) { waiting = fs; tree.launch(null) } else vm.copyToCard(fs, big) }
    if (asking.isNotEmpty()) AppDialog(onDismissRequest = { asking = emptyList() },
        title = { Text(if (asking.size == 1) "Put it on the SD card?" else "Put ${asking.size} on the SD card?") },
        text = { Text("3DS size opens quickly. Full size stays sharp when zoomed in.") },
        confirmButton = { AppButton(shape = btnShape(), onClick = { go(false) }) { Text("3DS size") } },
        dismissButton = { AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { go(true) }) { Text("Full size") } })
    return { fs -> vm.sfx(Sfx.OPEN); asking = fs }
}

/**
 * Above the 3D photos (the Library's tab, [card] = the SD card on the Cartridge page): where they come from. The card
 * also offers its LSDj and its games' frames.
 */
@Composable
internal fun StereoShelfButtons(vm: CamViewModel, card: Boolean) {
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { t -> if (t != null) vm.useStereoTree(t) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.openShared(it) }
    // The card may have been put in or taken out since.
    LaunchedEffect(card) { vm.scanStereo(); if (card) vm.scanCard() }
    vm.busy?.let { b ->
        Text(b, style = MaterialTheme.typography.bodySmall)
        Column(Modifier.padding(vertical = 4.dp)) { PxProgress(vm.progress) }
    }
    ChipRow {
        if (card) {
            // LSDj's saves and songs on the card: the Songs page (its game file there unlocks it).
            if (vm.cardHasLsdj) AppButton(shape = btnShape(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.CLICK); vm.cardLsdj() }) {
                GbIcon(Icons.Default.VideogameAsset); Text(vm.cardSaves.size.let { n -> if (n == 0) "LSDj" else if (n == 1) "LSDj · 1 save" else "LSDj · $n saves" }) }
            // Games on the card: their frames and borders, read only when asked (a flash cart's card can hold hundreds).
            if (vm.cardGames.isNotEmpty()) AppButton(shape = btnShape(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.CLICK); vm.openGames(vm.cardGames, fromCard = true) }) {
                GbIcon(FrameIcon); Text(if (vm.cardGames.size == 1) "Frames from 1 game" else "Frames from ${vm.cardGames.size} games") }
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); vm.scanStereo(said = true); vm.scanCard() }) { GbIcon(Icons.Default.Refresh); Text("Look again") }
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLOSE); vm.sdOpen = false }) { GbIcon(Icons.Default.Close); Text("Close") }
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); tree.launch(vm.stereoTree) }) { GbIcon(Icons.Default.SdCard); Text("Other SD card…") }
        } else {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); if (vm.stereoTree == null) tree.launch(null) else vm.openCard() }) { GbIcon(Icons.Default.SdCard); Text("SD card…") }
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); files.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.FolderOpen); Text("Open files…") }
        }
    }
}

/**
 * A 3D photo in the viewer ([PhotoDialog], the same one every photo opens in): the two eyes take turns (a wiggle), lined
 * up on the point tapped (or the middle) so that stays still and the rest rocks round it. Saved or shared as a GIF, as a
 * side-by-side picture for VR, or red / cyan; in the Game Boy look kept in the library as an animation. A 2D one shows as
 * it is and can become a Game Boy picture.
 */
@Composable
internal fun StereoView(vm: CamViewModel, p: CameraSave.Photo, pic: Modifier, onSwipe: (Int) -> Unit, onDismiss: () -> Unit,
                        onRecover: () -> Unit, onForget: () -> Unit, onRemove: () -> Unit, onDelete: () -> Unit) {
    val f = p.stereo ?: return
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val toCard = rememberToCard(vm)
    val swap = vm.stereoSwapped(f)
    val pair by produceState<Pair<Bitmap, Bitmap>?>(null, f.uri, swap) { if (!f.flat) value = vm.stereoPair(f) }
    val flat by produceState<ImageBitmap?>(null, f.uri) {
        if (f.flat) value = vm.stereoData(f)?.let { b -> withContext(Dispatchers.Default) { android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() } }
    }
    // The still point (the depth) is kept per photo; Undo goes back to the one saved before.
    // A tap moves the point here at once but keeps it only on **Set point** (owner: closing by accident lost one);
    // closing without saving drops it. [Moved.at] null = the middle.
    var moved by remember(f.uri) { mutableStateOf<Moved?>(null) }
    val point = moved?.let { it.at } ?: if (moved == null) vm.stereoDepth(f) else null
    val stem = f.name.substringBeforeLast('.')
    // Brightness of each eye, once; the shift whenever the point changes.
    // A video's point is measured on the picture it was tapped on (pause, tap), not always the first.
    val pointFrame = moved?.frame ?: vm.stereoDepthFrame(f)
    val video by produceState<Pair<ByteArray, StereoVideo.Avi>?>(null, f.uri, swap) {
        if (f.video) value = vm.stereoData(f)?.let { b -> withContext(Dispatchers.Default) { StereoVideo.parse(b)?.let { b to it } } } }
    val base by produceState<Pair<Bitmap, Bitmap>?>(null, pair, video, pointFrame) {
        val v = video; value = if (v == null || pointFrame == 0) pair else withContext(Dispatchers.Default) {
            val i = pointFrame.coerceIn(0, v.second.frames - 1)
            StereoVideo.frame(v.first, v.second, i, 0)?.let { l -> StereoVideo.frame(v.first, v.second, i, 1)?.let { l to it } } } ?: pair
    }
    val lumas by produceState<Pair<IntArray, IntArray>?>(null, base) {
        value = base?.let { (l, r) -> withContext(Dispatchers.Default) { luma(l) to luma(r) } }
    }
    // With no point of its own, a 3DS photo has the depth it was given on the 3DS.
    var own by remember(f.uri, swap) { mutableStateOf<Float?>(null) }
    val shift by produceState<Pair<Int, Int>?>(null, lumas, point) {
        val pr = base; val lm = lumas
        value = if (pr == null || lm == null) null else { val d = vm.stereoData(f)?.let { b -> withContext(Dispatchers.Default) { ownDepth(b, f, swap) } }; own = d
            withContext(Dispatchers.Default) { Stereo.lineUp(lm.first, lm.second, pr.first.width, pr.first.height, point?.x, point?.y, d) } }
    }
    // A video plays: its pictures one after another with its sound, the eyes still taking turns (one shift for all,
    // measured where the depth was set).
    var playing by remember(f.uri) { mutableStateOf(true) }
    var at by remember(f.uri) { mutableIntStateOf(0) }
    val sound = remember(video) { video?.let { (b, a) -> StereoVideo.pcm(b, a).takeIf { it.isNotEmpty() && a.rate > 0 }?.let { it to a.rate } } }
    // The sound's player is made off the screen's thread (filling it can wait), and let go when the viewer closes.
    val track by produceState<android.media.AudioTrack?>(null, sound) {
        val (pcm, rate) = sound ?: return@produceState
        val t = withContext(Dispatchers.IO) { runCatching {
            android.media.AudioTrack.Builder().setAudioFormat(android.media.AudioFormat.Builder().setSampleRate(rate)
                .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(android.media.AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
                .let { t -> t.write(pcm, 0, pcm.size); t.setLoopPoints(0, pcm.size, -1)
                    // One that couldn't be set up (swiping through videos quickly can run out of players) is dropped: silent, never a crash.
                    if (t.state == android.media.AudioTrack.STATE_INITIALIZED) t else { t.release(); null } } }.getOrNull() }
        value = t
        awaitDispose { t?.run { runCatching { stop() }; release() } }
    }
    var now by remember(f.uri) { mutableStateOf<Pair<Bitmap, Bitmap>?>(null) }; var nowAt by remember(f.uri) { mutableIntStateOf(0) }
    LaunchedEffect(video, playing, track) {
        val (b, a) = video ?: return@LaunchedEffect
        track?.let { t -> runCatching { if (playing) t.play() else t.pause() } }
        // Each picture decoded before the next is asked for: a slow phone skips pictures, never stalls.
        do {
            val t0 = android.os.SystemClock.uptimeMillis()
            val i = at
            withContext(Dispatchers.Default) { StereoVideo.frame(b, a, i, 0)?.let { l -> StereoVideo.frame(b, a, i, 1)?.let { l to it } } }?.let { now = it; nowAt = i }
            if (!playing) break
            delay((a.frameUs / 1000 - (android.os.SystemClock.uptimeMillis() - t0)).coerceAtLeast(1))
            // Kept to the sound when there is some, so they stay together.
            at = track?.let { t -> val n = sound!!.first.size; runCatching { ((t.playbackHeadPosition.toLong() % n) * 1_000_000 / sound.second / a.frameUs).toInt().coerceIn(0, a.frames - 1) }.getOrNull() }
                ?: (at + 1) % a.frames
        } while (true)
    }
    // The two crops, lined up: what the wiggle shows.
    val crops = remember(pair, now, shift) {
        val (l, r) = now ?: pair ?: return@remember null; val (dx, dy) = shift ?: return@remember null
        val (x0, y0, cw, ch) = Stereo.overlap(l.width, l.height, dx, dy).toList()
        if (l.width != (pair?.first?.width ?: l.width) || r.width != l.width) return@remember null
        Bitmap.createBitmap(l, x0, y0, cw, ch) to Bitmap.createBitmap(r, x0 + dx, y0 + dy, cw, ch)
    }
    val frames: List<ImageBitmap>? = remember(crops) { crops?.toList()?.map { it.asImageBitmap() } }
    var eye by remember { mutableIntStateOf(0) }
    val delayMs = vm.wiggleMs
    LaunchedEffect(delayMs) { while (true) { delay(delayMs.toLong()); eye = 1 - eye } }
    fun photoGif(): ByteArray { val (a, b) = crops!!; val w = a.width; val h = a.height
        return Merge.gif(2, w, h, delayMs) { k -> IntArray(w * h).also { (if (k == 0) a else b).getPixels(it, 0, w, 0, 0, w, h) } } }
    fun busy(what: suspend () -> Unit) { scope.launch { what() } }
    // A swipe goes to the next photo, as on every other photo; a tap picks the still point.
    var swept by remember { mutableStateOf(0f) }
    val swipe = Modifier.pointerInput(f.uri) {
        detectHorizontalDragGestures(onDragStart = { swept = 0f },
            onDragEnd = { if (kotlin.math.abs(swept) > 60.dp.toPx()) onSwipe(if (swept < 0) 1 else -1) }) { _, d -> swept += d }
    }
    // What it's saved as (owner: like picking a palette, see it first): null = the wiggle, else a layout shown in place.
    // The last pick stays, photo to photo and next time (owner kept switching to glasses); null = Wiggle GIF.
    val saveAs = vm.stereoExportAs
    val laid: ImageBitmap? = remember(saveAs, vm.glasses, vm.crossDots, crops, pair, now) { saveAs?.let { lay ->
        // Glasses use the lined-up crops (the still point on the screen); the rest the whole eyes.
        val (l, r) = (if (Stereo.lined(lay)) crops else (now ?: pair)) ?: return@remember null
        layOut(l, r, lay, vm.glasses, dots = vm.crossDots).asImageBitmap() } }
    val shown = if (f.flat) flat else laid ?: frames?.getOrNull(eye)

    val ratio = shown?.let { it.width.toFloat() / it.height } ?: pair?.first?.let { it.width.toFloat() / it.height } ?: (4f / 3f)
    Box(pic.pictureSize(ratio).then(swipe), contentAlignment = Alignment.Center) {
        if (shown == null) Text(if (f.flat) "Opening…" else "Lining up…", style = MaterialTheme.typography.bodySmall)
        // Every format lined up on the point takes its taps and shows its cross, as the wiggle does (owner); VR and 2D
        // (the whole eyes) don't.
        else if (f.flat || laid != null && !Stereo.lined(saveAs!!)) Image(shown, stem, Modifier.fillMaxSize().noGrid(), filterQuality = FilterQuality.Medium)
        else {
            val c = crops!!
            val lay = saveAs
            // Where in the lined-up cut (0..1 each way) a spot on the preview is: side by side and top and bottom have it
            // in each half; Cross-eyed's dots strip is above the picture.
            val strip = if (lay == Stereo.Layout.CROSS) (shown.height - c.first.height).coerceAtLeast(0) / shown.height.toFloat() else 0f
            fun inCut(o: Offset, w: Float, h: Float): Offset? {
                val x = o.x / w; val y = (o.y / h - strip) / (1f - strip)
                if (y < 0f) return null
                return when (lay) {
                    Stereo.Layout.CROSS, Stereo.Layout.TV_SIDE -> Offset(x * 2 % 1f, y)
                    Stereo.Layout.TV_TOP -> Offset(x, y * 2 % 1f)
                    else -> Offset(x, y)
                }
            }
            fun onPreview(p: Offset, w: Float, h: Float): List<Offset> {
                fun at(x: Float, y: Float) = Offset(x * w, (strip + y * (1f - strip)) * h)
                return when (lay) {
                    Stereo.Layout.CROSS, Stereo.Layout.TV_SIDE -> listOf(at(p.x / 2, p.y), at(0.5f + p.x / 2, p.y))
                    Stereo.Layout.TV_TOP -> listOf(at(p.x, p.y / 2), at(p.x, 0.5f + p.y / 2))
                    else -> listOf(at(p.x, p.y))
                }
            }
            Image(shown, "3D photo", Modifier.fillMaxSize().noGrid()
                .pointerInput(c.first.width, pair, lay) {
                    // Tap what should stay still: back to the whole picture's place.
                    detectTapGestures { o ->
                        val (l, _) = pair ?: return@detectTapGestures; val (dx, dy) = shift ?: return@detectTapGestures
                        val (x0, y0, cw, ch) = Stereo.overlap(l.width, l.height, dx, dy).toList()
                        val q = inCut(o, size.width.toFloat(), size.height.toFloat()) ?: return@detectTapGestures
                        vm.sfx(Sfx.CLICK)
                        moved = Moved(Offset((x0 + q.x * cw) / l.width, (y0 + q.y * ch) / l.height), if (f.video) nowAt else 0)
                    }
                }
                .drawWithContent {
                    drawContent()
                    // A small cross on the still point (the middle until one is tapped), while **Point** is on: it draws the eye, so it can go.
                    if (!vm.stereoPoint && moved == null || point == null && own != null) return@drawWithContent
                    val (l, _) = pair ?: return@drawWithContent; val (dx, dy) = shift ?: return@drawWithContent
                    val (x0, y0, cw, ch) = Stereo.overlap(l.width, l.height, dx, dy).toList()
                    val q = point?.let { pt -> Offset((pt.x * l.width - x0) / cw, (pt.y * l.height - y0) / ch) } ?: Offset(0.5f, 0.5f)
                    val k = 6.dp.toPx(); val t = 2.dp.toPx()
                    for (at in onPreview(q, size.width, size.height)) for ((col, d) in listOf(Color.Black to t, Color.White to t / 2)) {
                        drawRect(col, Offset(at.x - k - d / 2, at.y - d / 2), Size(2 * k + d, d)); drawRect(col, Offset(at.x - d / 2, at.y - k - d / 2), Size(d, 2 * k + d))
                    }
                }, filterQuality = FilterQuality.Medium)
        }
    }
    if (!f.flat) {
        // The point is picked on the wiggle and on every format lined up on it (Cross-eyed, TV, glasses); VR and 2D use
        // the whole eyes, so there's nothing to tap there (owner: the + and the line made no sense on them).
        val wiggling = saveAs == null || Stereo.lined(saveAs)
        if (saveAs == null) Text("Tap what should stay still.", style = MaterialTheme.typography.bodySmall)
        else if (wiggling) Text("Tap what should sit on the screen.", style = MaterialTheme.typography.bodySmall)
        ChipRow {
            if (f.video) PxChip(playing, { vm.sfx(Sfx.CLICK); playing = !playing }, { Text(if (playing) "Pause" else "Play") },
                icon = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow)
            if (wiggling) PxChip(vm.stereoPoint, { vm.turnStereoPoint(!vm.stereoPoint) }, { Text("Point") }, icon = Icons.Default.Add)
            // Left and right the other way round, for a pair made elsewhere that comes in reversed (owner).
            PxChip(swap, { vm.turnStereoSwap(f) }, { Text("Swap") }, icon = Icons.Default.SwapHoriz)
            // A tapped point waiting to be set stays offered whatever is picked, so it isn't lost by looking.
            moved?.let { m ->
                PxChip(true, { vm.sfx(Sfx.SAVED); vm.setStereoDepth(f, m.at, m.frame); moved = null }, { Text("Set point") }, icon = Icons.Default.Check)
                PxChip(false, { vm.sfx(Sfx.CLICK); moved = null }, { Text("Cancel") })
            }
            if (wiggling && point != null) PxChip(false, { vm.sfx(Sfx.CLICK); moved = Moved(null, 0) }, { Text(if (own != null) "3DS depth" else "Middle") })
            if (wiggling && moved == null && vm.canUndoDepth(f)) PxChip(false, { vm.undoDepth(f) }, { Text("Undo") }, icon = Icons.Default.Restore)
        }
        // How fast the eyes take turns: further right is quicker (each eye 400 ms down to 40). Only while they do: a
        // picked export other than the wiggle shows still (owner).
        if (saveAs == null) {
            Text("Speed", style = MaterialTheme.typography.titleSmall)
            // Three steps to start from (owner), the slider for anything between.
            ChipRow { for ((l, ms) in WIGGLE_PRESETS) PxChip(vm.wiggleMs == ms, { vm.sfx(Sfx.CLICK); vm.setWiggle(ms) }, { Text(l) }) }
            AppSlider(1f - (vm.wiggleMs - 40) / 360f, { vm.setWiggle((40 + (1f - it) * 360).toInt()) }, Modifier.fillMaxWidth())
        }
    }
    if (p.deleted) {
        Text(p.binnedAt?.let { Library.hoursLeft(it) }?.let { "In the bin: gone in $it h." } ?: "In the bin.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton(shape = btnShape(), onClick = onRecover) { GbIcon(Icons.Default.Restore); Text("Recover") }
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onForget,
                colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete forever…") }
        }
        return
    }
    ChipRow {
        // As with the cartridge's photos: off the card, Keep comes first; GBCam's own go back onto a card.
        if (!p.inLibrary) { val kept = vm.stereoKept(f)
            AppButton(shape = btnShape(), enabled = !kept, onClick = { vm.sfx(Sfx.CLICK); vm.keepStereo(listOf(f)) }) {
                GbIcon(if (kept) Icons.Default.LibraryAddCheck else Icons.Default.LibraryAdd); Text(if (kept) "Kept" else "Keep") }
        } else if (!f.flat || dsName(f.name)) AppButton(shape = btnShape(), onClick = { toCard(listOf(f)) }) { GbIcon(Icons.Default.SdCard); Text("To SD card") }
        if (f.flat) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { onDismiss(); vm.startConvert(f.uri) }) { GbIcon(Icons.Default.PhotoCamera); Text("Game Boy picture…") }
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.saveStereoFiles(listOf(p)) }) { GbIcon(Icons.Default.Download); Text("Save") }
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { busy { shareStereo(context, vm, listOf(p)) } }) {
            GbIcon(Icons.Default.Share); Text("Share") }
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = if (p.inLibrary) onRemove else onDelete,
            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            GbIcon(Icons.Default.Delete); Text(if (p.inLibrary) "Remove" else "Delete") }
    }
    if (f.flat) return
    // Export as (owner: like picking a palette): pick one and it shows above (the wiggle, or the picture laid out),
    // then Export or Share makes the file. Keep / Save at the top are for the 3D photo itself.
    GroupLabel("Export as")
    ChipRow {
        PxChip(saveAs == null, { vm.sfx(Sfx.CLICK); vm.pickStereoExport(null) }, { Text("Wiggle GIF") }, icon = Icons.Default.GifBox)
        for (l in listOf(Stereo.Layout.VR, Stereo.Layout.CROSS, Stereo.Layout.TV_SIDE, Stereo.Layout.TV_TOP, Stereo.Layout.GLASSES, Stereo.Layout.FLAT))
            PxChip(saveAs == l, { vm.sfx(Sfx.CLICK); vm.pickStereoExport(l) }, { Text(l.label) }, icon = layoutIcon(l))
    }
    if (saveAs == Stereo.Layout.GLASSES) ChipRow { for (g in Stereo.Glasses.entries) PxChip(vm.glasses == g, { vm.sfx(Sfx.CLICK); vm.pickGlasses(g) }, { Text(g.label) }) }
    if (saveAs == Stereo.Layout.CROSS) ChipRow { PxChip(vm.crossDots, { vm.turnCrossDots(!vm.crossDots) }, { Text("Dots") }) }
    val ready = if (f.video) vm.busy == null else crops != null
    fun save(share: Boolean) {
        val lay = saveAs
        // A video's: made whole, through the busy bar (they take a while).
        if (f.video) { vm.exportVideo(f, lay, share, point, pointFrame); return }
        busy {
            val (data, name, mime) = withContext(Dispatchers.Default) {
                if (lay == null) Triple(photoGif(), "$stem-wiggle.gif", "image/gif")
                else { val (l, r) = (if (Stereo.lined(lay)) crops else pair) ?: return@withContext null
                    Triple(jpeg(layOut(l, r, lay, vm.glasses, dots = vm.crossDots)), Stereo.fileName(lay, stem, vm.glasses, "jpg"), "image/jpeg") }
            } ?: return@busy
            if (share) vm.stereoShareUri(data, name)?.let { shareUris(context, arrayListOf(it), mime) }
            else vm.saveStereo(data, name, mime, if (lay == null) "the wiggle" else "it")
        }
    }
    ChipRow {
        AppButton(shape = btnShape(), enabled = ready, onClick = { save(false) }) { GbIcon(Icons.Default.Download); Text("Export") }
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = ready, onClick = { save(true) }) { GbIcon(Icons.Default.Share); Text("Share") }
    }
    if (f.video) vm.busy?.let { b -> Text(b, style = MaterialTheme.typography.bodySmall); PxProgress(vm.progress) }
}

/** The Speed presets: each eye's time (ms). */
internal val WIGGLE_PRESETS = listOf("Slow" to 250, "Normal" to 140, "Fast" to 80)
/** How long each eye shows when they take turns: one speed for the viewer, the tiles and GIFs (the Speed slider). */
internal object Wiggle { var ms by mutableIntStateOf(140) }

internal fun luma(b: Bitmap): IntArray { val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    return IntArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000 } }

internal fun sideBySide(l: Bitmap, r: Bitmap): Bitmap = Bitmap.createBitmap(l.width + r.width, l.height, Bitmap.Config.ARGB_8888).also { out ->
    android.graphics.Canvas(out).apply { drawBitmap(l, 0f, 0f, null); drawBitmap(r, l.width.toFloat(), 0f, null) } }

internal fun anaglyph(a: Bitmap, b: Bitmap, g: Stereo.Glasses = Stereo.Glasses.RED_CYAN): Bitmap { val w = a.width; val h = a.height
    val pa = IntArray(w * h).also { a.getPixels(it, 0, w, 0, 0, w, h) }; val pb = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
    return Bitmap.createBitmap(Stereo.anaglyph(pa, pb, g), w, h, Bitmap.Config.ARGB_8888) }

/**
 * Both eyes laid out as [layout] ([Stereo.Layout]), into [into] when given (a video's pictures reuse one). For
 * the layouts lined up on the still point ([Stereo.lined]) the right eye is moved left by [dx] so it sits on the screen.
 */
internal fun layOut(l: Bitmap, r: Bitmap, layout: Stereo.Layout, g: Stereo.Glasses, dx: Int = 0, into: Bitmap? = null, dots: Boolean = false): Bitmap {
    val (w, h) = Stereo.size(layout, l.width, l.height, dots)
    val out = into ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(out); val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    // A video's whole eyes: the right one moved by [dx] for the layouts lined up on the still point.
    @Suppress("NAME_SHADOWING") val r = if (dx == 0 || !Stereo.lined(layout)) r else Bitmap.createBitmap(r.width, r.height, Bitmap.Config.ARGB_8888).also { m -> android.graphics.Canvas(m).drawBitmap(r, -dx.toFloat(), 0f, null) }
    c.drawColor(android.graphics.Color.BLACK)
    fun put(b: Bitmap, x: Int, y: Int, ww: Int, hh: Int) = c.drawBitmap(b, null, android.graphics.Rect(x, y, x + ww, y + hh), p)
    when (layout) {
        Stereo.Layout.VR -> { put(l, 0, 0, l.width, h); put(r, l.width, 0, l.width, h) }
        Stereo.Layout.TV_SIDE -> { put(l, 0, 0, w / 2, h); put(r, w / 2, 0, w - w / 2, h) }
        Stereo.Layout.TV_TOP -> { put(l, 0, 0, w, h / 2); put(r, 0, h / 2, w, h - h / 2) }
        Stereo.Layout.FLAT -> put(l, 0, 0, w, h)
        Stereo.Layout.CROSS -> {
            // With dots, a black strip above holds one over the middle of each half: cross until there are three, look at the middle one.
            val top = if (dots) Stereo.dotStrip(l.height) else 0
            put(r, 0, top, l.width, l.height); put(l, l.width, top, l.width, l.height)
            if (dots) { val p2 = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
                for (cx in listOf(l.width / 2f, l.width * 1.5f)) c.drawCircle(cx, top / 2f, top / 4f, p2) } }
        Stereo.Layout.GLASSES -> {
            put(anaglyph(l, r, g), 0, 0, w, h)
        }
    }
    return out
}

/** Each export's chip icon: what it's looked at with (owner: the Export as chips had none). */
private fun layoutIcon(l: Stereo.Layout) = when (l) {
    Stereo.Layout.VR -> Icons.Default.Vrpano
    Stereo.Layout.CROSS -> Icons.Default.RemoveRedEye
    Stereo.Layout.TV_SIDE, Stereo.Layout.TV_TOP -> Icons.Default.Tv
    Stereo.Layout.GLASSES -> Icons.Default.Contrast
    Stereo.Layout.FLAT -> Icons.Default.Image
}

/** A picture as JPEG: the one helper for every 3D file GBCam writes. */
internal fun jpeg(b: Bitmap, q: Int = 95): ByteArray = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()

/**
 * The 3DS camera (Camera page → 3D): the phone's back camera, held upright or sideways. Shoot (after an optional 3-2-1)
 * and slide the phone right. Every frame is tracked against the first ([StereoTrack]): the gyro says how much the phone
 * turned, the picture how far everything moved, and only what turning doesn't explain counts as sliding. One instruction
 * at the top, an arrow travelling to "enough"; it stops by itself once far enough (at most [STEREO_MAX_MS]).
 * [CamViewModel.make3d] picks the two best frames and lines them up; the 3D photo opens right here.
 */
@Composable
fun StereoShootPanel(vm: CamViewModel) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun granted() = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
    var on by remember { mutableStateOf(granted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) on = true else vm.onPhoneError("Needs camera permission.") }
    LaunchedEffect(Unit) { if (!on) ask.launch(android.Manifest.permission.CAMERA) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var counting by remember { mutableIntStateOf(0) }
    var shooting by remember { mutableStateOf(false) }
    var g by remember { mutableStateOf(Guide()) }
    val shots = remember { java.util.Collections.synchronizedList(mutableListOf<StereoShot>()) }
    val gyro = remember { GyroLog() }
    /** How far the phone is rolled (degrees, + = its right side up), from the gyro. */
    var roll by remember { mutableStateOf(0f) }
    /** Upright or sideways; fixed while it shoots, so all of a burst is turned the same. */
    var hold by remember { mutableStateOf(PhoneFrames.Hold.UPRIGHT) }
    /** The camera's focal length in widths of the picture's long side (from the camera when it says). */
    var focal by remember { mutableStateOf(StereoTurn.FOCAL_LONG) }
    var track by remember { mutableStateOf<StereoTrack?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val sm = ctx.getSystemService(android.content.Context.SENSOR_SERVICE) as android.hardware.SensorManager
        val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_GAME_ROTATION_VECTOR)
        val rm = FloatArray(9)
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                gyro.add(e.timestamp, FloatArray(4).also { android.hardware.SensorManager.getQuaternionFromVector(it, e.values) })
                android.hardware.SensorManager.getRotationMatrixFromVector(rm, e.values)
                // The heights in the world of the phone's own x axis (across the screen) and y axis (up it).
                if (!shooting) hold = PhoneFrames.Hold.of(rm[6], rm[7], hold)
                roll = hold.roll(rm[6], rm[7])
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        if (sensor != null) sm.registerListener(l, sensor, android.hardware.SensorManager.SENSOR_DELAY_FASTEST)
        onDispose { sm.unregisterListener(l) }
    }
    PhoneCameraFeed(on && vm.busy == null, front = false, onFrame = { f ->
        preview = PhoneFrames.bitmap(f, 2).asImageBitmap()
        if (!shooting || shots.size >= STEREO_MAX_FRAMES) return@PhoneCameraFeed
        val up = f.turned(hold.turn); val q = gyro.at(f.time)
        val small = PhoneFrames.bitmap(up, 4); val w = small.width; val h = small.height
        val luma = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }.let { px -> IntArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 } }
        val t = track?.takeIf { it.w == w && it.h == h } ?: StereoTrack(luma, q, w, h, focal * maxOf(w, h).toDouble(), hold.turn).also { track = it }
        val at = t.add(luma, q, System.currentTimeMillis())
        shots.add(StereoShot(up, q, at[0] / w, at[1] / w, Stereo.sharpness(luma, w, h)))
        g = t.guide
    }, onCamera = { c -> c?.let(::focalOf)?.let { focal = it } }, onError = { vm.onPhoneError(it) })
    fun go() { shots.clear(); track = null; g = Guide(); vm.sfx(Sfx.SHUTTER); shooting = true }
    // The countdown, then the burst until it has slid far enough (net of any turning) or time is up.
    LaunchedEffect(counting) {
        if (counting <= 0) return@LaunchedEffect
        kotlinx.coroutines.delay(700); vm.sfx(Sfx.CLICK)
        if (counting > 1) counting-- else { counting = 0; go() }
    }
    LaunchedEffect(shooting) {
        if (!shooting) return@LaunchedEffect
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < STEREO_MAX_MS && g.slide < STEREO_DONE) kotlinx.coroutines.delay(40)
        // A moment more once it's there, so the frames either side of "enough" are in.
        if (g.slide >= STEREO_DONE) kotlinx.coroutines.delay(120)
        shooting = false
        vm.make3d(shots.toList(), focal, hold.turn); shots.clear(); track = null
    }
    LaunchedEffect(counting, shooting) { vm.stereoShot = if (shooting) 2 else if (counting > 0) 1 else 0 }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.stereoShot = 0 } }
    val say = when {
        counting > 0 -> "Hold still"
        shooting -> g.say
        kotlin.math.abs(roll) > 4f -> "Hold it level"
        else -> "Shoot, then slide right"
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StereoViewfinder(preview, g, roll, shooting, counting, hold, say)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppButton(shape = btnShape(), enabled = on && vm.busy == null && !shooting && counting == 0 && preview != null,
                onClick = { vm.sfx(Sfx.CLICK); if (vm.stereoCountdown) counting = 3 else go() }) {
                // The icon turns with the phone; pixels jump there, the rest eases.
                val turn by androidx.compose.animation.core.animateFloatAsState(hold.shown, if (LocalGbLook.current) androidx.compose.animation.core.snap() else androidx.compose.animation.core.spring(), label = "turn")
                Box(Modifier.graphicsLayer { rotationZ = turn }) { GbIcon(Icons.Default.PhotoCamera, gap = false) }
                androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp)); Text("Shoot")
            }
            PxChip(vm.stereoCountdown, { vm.toggleStereoCountdown() }, { Text("3-2-1") })
        }
    }
}

/** The camera's focal length over its sensor's long side, as the phone reports it (null when it doesn't, or it's odd). */
@androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
private fun focalOf(c: androidx.camera.core.Camera): Float? = runCatching {
    val info = androidx.camera.camera2.interop.Camera2CameraInfo.from(c.cameraInfo)
    val f = info.getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
    val s = info.getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
    if (f == null || s == null) null else (f / maxOf(s.width, s.height)).takeIf { it in 0.4f..1.5f }
}.getOrNull()

/** One frame of a 3D burst: the frame (upright), which way the phone faced, how far it had slid from the first (net of turning, in widths: sideways, up-down) and how sharp it is. */
class StereoShot(val frame: PhoneFrames.Frame, val q: FloatArray?, val par: Float, val parY: Float, val sharp: Float)

/** The last second or so of gyro readings, so each camera frame gets the one taken with it. */
internal class GyroLog {
    private val t = LongArray(128); private val q = arrayOfNulls<FloatArray>(128); private var n = 0
    @Synchronized fun add(time: Long, v: FloatArray) { t[n % t.size] = time; q[n % t.size] = v; n++ }
    /** The reading nearest [time] (the camera's clock is the sensors' on nearly every phone); the latest when none is near. */
    @Synchronized fun at(time: Long): FloatArray? {
        if (n == 0) return null
        val latest = q[(n - 1) % t.size]; if (time == 0L) return latest
        var best = -1; var d = Long.MAX_VALUE
        for (k in maxOf(0, n - t.size) until n) { val e = kotlin.math.abs(t[k % t.size] - time); if (e < d) { d = e; best = k } }
        return if (best >= 0 && d < 200_000_000L) q[best % t.size] else latest
    }
}

/**
 * Follows a 3D burst frame by frame against its [first] (brightness, [w] × [h]; [q0] the gyro then, [f] the focal
 * length in pixels, [turn] how the frames were turned up). Each frame: what turning moved (gyro), where the picture
 * actually is (looked for near where it was plus that turn, to a fraction of a pixel), and the difference: how far the
 * phone slid. [guide] is what to show.
 */
internal class StereoTrack(private val first: IntArray, private val q0: FloatArray?, val w: Int, val h: Int, private val f: Double, private val turn: Int) {
    private var gx = 0f; private var gy = 0f; private var rx = 0.0; private var ry = 0.0
    var guide = Guide(); private set
    /** (sideways, up-down) slid since the first frame, in pixels, net of turning. */
    fun add(luma: IntArray, q: FloatArray?, ms: Long): FloatArray {
        val m = if (q0 != null && q != null) StereoTurn.between(q0, q, turn) else null
        val rot = m?.let { StereoTurn.shift(it, f) } ?: doubleArrayOf(0.0, 0.0)
        val ex = gx + (rot[0] - rx).toFloat(); val ey = gy + (rot[1] - ry).toFloat()
        var s = Stereo.shift(first, luma, w, h, ex, ey, 4)
        // Unsure (it jumped, or something passed in front): look wider.
        if (s[2] < 0.15f) {
            val wide = Stereo.shift(first, luma, w, h, s[0], s[1], 12); if (wide[2] >= s[2]) s = wide }
        gx = s[0]; gy = s[1]; rx = rot[0]; ry = rot[1]
        val par = s[0] - rot[0].toFloat(); val parY = s[1] - rot[1].toFloat()
        guide = guide.next(par / w, parY / w, m, s[2], ms)
        return floatArrayOf(par, parY)
    }
}

/** What the camera sees with the guide over it. The picture turns with the phone by itself; the guide is turned to stay upright. */
@Composable
internal fun StereoViewfinder(preview: ImageBitmap?, g: Guide, roll: Float, shooting: Boolean, counting: Int, hold: PhoneFrames.Hold, say: String) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium).background(Color.Black).noGrid(), contentAlignment = Alignment.Center) {
        // Just the camera: no ghost of the first frame over it (the owner: it read as blur).
        preview?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
        val side = hold != PhoneFrames.Hold.UPRIGHT
        Box(Modifier.requiredSize(if (side) maxHeight else maxWidth, if (side) maxWidth else maxHeight).graphicsLayer { rotationZ = hold.shown }, contentAlignment = Alignment.Center) {
            GuideOverlay(g, roll, shooting, counting > 0)
            if (counting > 0) Text("$counting", style = MaterialTheme.typography.displayLarge, color = Color.White)
            // What to do, inside the picture, at the top.
            Text(say, color = Color.White, style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp).background(Color.Black.copy(alpha = 0.5f), MaterialTheme.shapes.small).padding(horizontal = 10.dp, vertical = 4.dp))
        }
    }
}

/**
 * Where a 3D shot is: [slide] = how far it slid sideways, net of turning, against what's wanted (1 = enough; [shown] the
 * same, smoothed for the arrow); [height] = how far it went up or down, on the same scale; [turned] / [roll] degrees
 * since the first frame (both are undone afterwards; only a lot of either loses picture); [fast] = sliding too quickly
 * to stay sharp; [lost] = nothing to follow (a blank wall).
 */
data class Guide(val slide: Float = 0f, val shown: Float = 0f, val height: Float = 0f, val turned: Float = 0f, val roll: Float = 0f,
                 val fast: Boolean = false, val lost: Boolean = false, val speed: Float = 0f, val ms: Long = 0) {
    val level get() = kotlin.math.abs(roll) < 3f && kotlin.math.abs(height) < 0.35f
    val say: String get() = when {
        lost -> "Aim at something with detail"
        turned > 12f -> "Don't turn it, slide it"
        kotlin.math.abs(roll) > 10f -> "Keep it level"
        kotlin.math.abs(height) > 0.5f && kotlin.math.abs(height) > slide * 0.6f -> "Keep it at the same height"
        fast -> "Slower"
        slide < 0.12f -> "Slide right →"
        slide < 1f -> "Keep going →"
        else -> "Got it!"
    }

    /** The next frame: [par] / [parY] slid since the first (widths), [m] the turn since ([StereoTurn.between]), [quality] how sure the match was. */
    fun next(par: Float, parY: Float, m: DoubleArray?, quality: Float, ms: Long): Guide {
        // Either way counts: a slide left just swaps the eyes.
        val s = kotlin.math.abs(par) / Stereo.SLIDE
        val dt = (ms - this.ms).coerceAtLeast(1L)
        // Per tenth of a second, smoothed; over a third of the way in one blurs the frames.
        val v = if (this.ms == 0L) 0f else speed * 0.6f + 0.4f * (s - slide) / dt * 100f
        return Guide(s, if (this.ms == 0L) s else shown + (s - shown) * 0.45f, parY / Stereo.SLIDE,
            m?.let { StereoTurn.degrees(it).toFloat() } ?: 0f, m?.let { StereoTurn.roll(it).toFloat() } ?: 0f,
            v > 0.33f, quality < 0.06f, v, ms)
    }
}

/**
 * Drawn over the viewfinder. Before shooting: a level line (green when level). While shooting: a track across the
 * middle with a mark where it's enough and an arrow travelling there (green once it's there), and lines along the top
 * and bottom that tip with any roll and move with any up-down drift (green while the two eyes still match).
 */
@Composable
private fun GuideOverlay(g: Guide, roll: Float, shooting: Boolean, counting: Boolean) {
    val green = Color(0xFF4CC46A); val amber = Color(0xFFF2B33D)
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val sw = 2.5.dp.toPx()
        if (!shooting) {
            val c = if (kotlin.math.abs(roll) < 2f) green else amber
            // Lies along the real horizon: right side of the phone up = the line's right end down.
            rotate(roll, center) { drawLine(c.copy(alpha = 0.85f), Offset(size.width * 0.15f, center.y), Offset(size.width * 0.85f, center.y), sw) }
            drawLine(Color.White.copy(alpha = 0.5f), Offset(size.width * 0.08f, center.y), Offset(size.width * 0.13f, center.y), sw)
            drawLine(Color.White.copy(alpha = 0.5f), Offset(size.width * 0.87f, center.y), Offset(size.width * 0.92f, center.y), sw)
            if (counting) return@Canvas
        } else {
            val c = if (g.level) green else amber
            val dy = (g.height * Stereo.SLIDE * size.width).coerceIn(-size.height * 0.08f, size.height * 0.08f)
            for (y in listOf(size.height * 0.1f, size.height * 0.9f)) {
                drawLine(Color.White.copy(alpha = 0.3f), Offset(size.width * 0.06f, y), Offset(size.width * 0.94f, y), 1.dp.toPx())
                rotate(g.roll.coerceIn(-15f, 15f), Offset(center.x, y)) {
                    drawLine(c, Offset(size.width * 0.06f, y + dy), Offset(size.width * 0.94f, y + dy), sw) }
            }
        }
        // The track, the mark where it's enough, and the arrow.
        val x0 = size.width * 0.18f; val x1 = size.width * 0.82f; val y = center.y
        val enough = x0 + (x1 - x0) / STEREO_DONE
        val ax = if (shooting) x0 + (x1 - x0) * (g.shown / STEREO_DONE).coerceIn(0f, 1f) else center.x
        val done = shooting && g.slide >= 1f
        if (shooting) {
            drawLine(Color.Black.copy(alpha = 0.3f), Offset(x0, y), Offset(x1, y), sw * 2.4f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(Color.White.copy(alpha = 0.45f), Offset(x0, y), Offset(x1, y), sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(if (done) green else Color.White, Offset(x0, y), Offset(ax, y), sw * 1.4f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(Color.White.copy(alpha = 0.9f), Offset(enough, y - 10.dp.toPx()), Offset(enough, y + 10.dp.toPx()), sw)
        }
        val a = 14.dp.toPx(); val col = if (done) green else Color.White
        val path = androidx.compose.ui.graphics.Path().apply { moveTo(ax - a, y - a); lineTo(ax, y); lineTo(ax - a, y + a) }
        drawPath(path, Color.Black.copy(alpha = 0.4f), style = Stroke(sw * 2.4f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        drawPath(path, col, style = Stroke(sw * 1.4f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

/** Where a burst stops: a quarter past "enough", so there are frames on both sides of it to choose from. */
const val STEREO_DONE = 1.25f
/** The longest a 3D burst runs (slow sliders get time); it stops sooner once the phone has slid far enough. */
const val STEREO_MAX_MS = 4500L
/** The most frames a burst keeps. */
const val STEREO_MAX_FRAMES = 130

/**
 * [r] made as bright, and the same colour, as [l] (the camera's exposure and white balance can change while it slides):
 * each of red, green and blue scaled so its average over the middle (inside [mx], [my]) matches.
 */
internal fun matchLight(l: Bitmap, r: Bitmap, mx: Int, my: Int): Bitmap {
    val w = l.width; val h = l.height
    fun means(b: Bitmap): DoubleArray { val s = DoubleArray(3); var n = 0
        for (y in maxOf(my, h / 6) until h - maxOf(my, h / 6) step 4) for (x in maxOf(mx, w / 6) until w - maxOf(mx, w / 6) step 4) {
            val c = b.getPixel(x, y); s[0] += c shr 16 and 255; s[1] += c shr 8 and 255; s[2] += c and 255; n++ }
        return DoubleArray(3) { s[it] / maxOf(1, n) } }
    val a = means(l); val b = means(r)
    val k = FloatArray(3) { (a[it] / maxOf(b[it], 1.0)).toFloat().coerceIn(0.7f, 1.4f) }
    if (k.all { kotlin.math.abs(it - 1f) < 0.01f }) return r
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(out).drawBitmap(r, 0f, 0f, android.graphics.Paint().apply {
        colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setScale(k[0], k[1], k[2], 1f) }) })
    return out
}
