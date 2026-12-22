package dev.vibribbonee.camdump

import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

/** 3D photos' tile pictures, small: the left eye, or both lined up for a wiggling tile. Kept while they fit. */
internal object StereoThumbs {
    private val cache = android.util.LruCache<String, List<ImageBitmap>>(64)
    fun cached(f: StereoFile, both: Boolean): List<ImageBitmap>? = cache.get("${f.uri}|$both")
    fun load(data: ByteArray, f: StereoFile, both: Boolean): List<ImageBitmap>? {
        cached(f, both)?.let { return it }
        fun small(b: ByteArray): Bitmap? {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, o)
            var s = 1; while (o.outWidth / (s * 2) >= 240) s *= 2
            return android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = s })
        }
        val pair = if (both && !f.flat || f.video) Stereo.eyes(data) else null
        val l = small(pair?.first ?: data) ?: return null
        // Both eyes lined up on the middle, as the viewer's wiggle starts.
        val out = pair?.second?.takeIf { both }?.let(::small)?.takeIf { it.width == l.width && it.height == l.height }?.let { r ->
            val (dx, dy) = Stereo.align(luma(l), luma(r), l.width, l.height)
            val (x0, y0, w, h) = Stereo.overlap(l.width, l.height, dx, dy).toList()
            if (w < 8 || h < 8) null else listOf(Bitmap.createBitmap(l, x0, y0, w, h), Bitmap.createBitmap(r, x0 + dx, y0 + dy, w, h))
        } ?: listOf(l)
        return out.map { it.asImageBitmap() }.also { cache.put("${f.uri}|$both", it) }
    }
}

/** A 3D photo's tile picture, read off the main thread: both eyes with **Wiggle 3D tiles** on. */
@Composable
internal fun rememberStereoThumb(vm: CamViewModel, f: StereoFile): List<ImageBitmap>? {
    val both = vm.stereoWiggle && !f.flat
    val pics by produceState(StereoThumbs.cached(f, both), f.uri, both) {
        (StereoThumbs.cached(f, both) ?: vm.stereoData(f, hold = false)?.let { b -> withContext(Dispatchers.Default) { StereoThumbs.load(b, f, both) } })?.let { value = it } }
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
    if (asking.isNotEmpty()) AlertDialog(modifier = Modifier.popOpen().screenGrid(), onDismissRequest = { asking = emptyList() },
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
    val pair by produceState<Pair<Bitmap, Bitmap>?>(null, f.uri) { if (!f.flat) value = vm.stereoPair(f) }
    val flat by produceState<ImageBitmap?>(null, f.uri) {
        if (f.flat) value = vm.stereoData(f)?.let { b -> withContext(Dispatchers.Default) { android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() } }
    }
    // The still point (the depth) is kept per photo; Undo goes back to the one saved before.
    val point = vm.stereoDepth(f)
    val stem = f.name.substringBeforeLast('.')
    // Brightness of each eye, once; the shift whenever the point changes.
    val lumas by produceState<Pair<IntArray, IntArray>?>(null, pair) {
        value = pair?.let { (l, r) -> withContext(Dispatchers.Default) { luma(l) to luma(r) } }
    }
    val shift by produceState<Pair<Int, Int>?>(null, lumas, point) {
        val pr = pair; val lm = lumas
        value = if (pr == null || lm == null) null else withContext(Dispatchers.Default) { Stereo.align(lm.first, lm.second, pr.first.width, pr.first.height, point?.x, point?.y) }
    }
    // A video plays: its pictures one after another with its sound, the eyes still taking turns (the shift is the
    // first picture's, where the depth was set).
    val video by produceState<Pair<ByteArray, StereoVideo.Avi>?>(null, f.uri) {
        if (f.video) value = vm.stereoData(f)?.let { b -> withContext(Dispatchers.Default) { StereoVideo.parse(b)?.let { b to it } } } }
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
                .also { it.write(pcm, 0, pcm.size); it.setLoopPoints(0, pcm.size, -1) } }.getOrNull() }
        value = t
        awaitDispose { t?.run { runCatching { stop() }; release() } }
    }
    var now by remember(f.uri) { mutableStateOf<Pair<Bitmap, Bitmap>?>(null) }
    LaunchedEffect(video, playing, track) {
        val (b, a) = video ?: return@LaunchedEffect
        if (playing) track?.play() else track?.pause()
        // Each picture decoded before the next is asked for: a slow phone skips pictures, never stalls.
        do {
            val t0 = android.os.SystemClock.uptimeMillis()
            val i = at
            withContext(Dispatchers.Default) { StereoVideo.frame(b, a, i, 0)?.let { l -> StereoVideo.frame(b, a, i, 1)?.let { l to it } } }?.let { now = it }
            if (!playing) break
            delay((a.frameUs / 1000 - (android.os.SystemClock.uptimeMillis() - t0)).coerceAtLeast(1))
            // Kept to the sound when there is some, so they stay together.
            at = track?.let { t -> val n = sound!!.first.size; ((t.playbackHeadPosition.toLong() % n) * 1_000_000 / sound.second / a.frameUs).toInt().coerceIn(0, a.frames - 1) }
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
    val shown = if (f.flat) flat else frames?.getOrNull(eye)
    val ratio = shown?.let { it.width.toFloat() / it.height } ?: pair?.first?.let { it.width.toFloat() / it.height } ?: (4f / 3f)
    Box(pic.pictureSize(ratio).then(swipe), contentAlignment = Alignment.Center) {
        if (shown == null) Text(if (f.flat) "Opening…" else "Lining up…", style = MaterialTheme.typography.bodySmall)
        else if (f.flat) Image(shown, stem, Modifier.fillMaxSize().noGrid(), filterQuality = FilterQuality.Medium)
        else {
            val c = crops!!
            Image(shown, "3D photo", Modifier.fillMaxSize().noGrid()
                .pointerInput(c.first.width, pair) {
                    // Tap what should stay still: back to the whole picture's place.
                    detectTapGestures { o ->
                        val (l, _) = pair ?: return@detectTapGestures; val (dx, dy) = shift ?: return@detectTapGestures
                        val (x0, y0, cw, ch) = Stereo.overlap(l.width, l.height, dx, dy).toList()
                        vm.sfx(Sfx.CLICK)
                        vm.setStereoDepth(f, Offset((x0 + o.x / size.width * cw) / l.width, (y0 + o.y / size.height * ch) / l.height))
                    }
                }
                .drawWithContent {
                    drawContent()
                    // A small cross on the still point.
                    val pt = point ?: return@drawWithContent; val (l, _) = pair ?: return@drawWithContent; val (dx, dy) = shift ?: return@drawWithContent
                    val (x0, y0, cw, ch) = Stereo.overlap(l.width, l.height, dx, dy).toList()
                    val at = Offset((pt.x * l.width - x0) / cw * size.width, (pt.y * l.height - y0) / ch * size.height)
                    val k = 6.dp.toPx(); val t = 2.dp.toPx()
                    for ((col, d) in listOf(Color.Black to t, Color.White to t / 2)) {
                        drawRect(col, Offset(at.x - k - d / 2, at.y - d / 2), Size(2 * k + d, d)); drawRect(col, Offset(at.x - d / 2, at.y - k - d / 2), Size(d, 2 * k + d))
                    }
                }, filterQuality = FilterQuality.Medium)
        }
    }
    if (!f.flat) {
        Text("Tap what should stay still.", style = MaterialTheme.typography.bodySmall)
        ChipRow {
            if (f.video) PxChip(playing, { vm.sfx(Sfx.CLICK); playing = !playing }, { Text(if (playing) "Pause" else "Play") },
                icon = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow)
            if (point != null) PxChip(false, { vm.sfx(Sfx.CLICK); vm.setStereoDepth(f, null) }, { Text("Middle") })
            if (vm.canUndoDepth(f)) PxChip(false, { vm.undoDepth(f) }, { Text("Undo") }, icon = Icons.Default.Restore)
        }
        // How fast the eyes take turns: further right is quicker (each eye 400 ms down to 40).
        Text("Speed", style = MaterialTheme.typography.titleSmall)
        AppSlider(1f - (vm.wiggleMs - 40) / 360f, { vm.setWiggle((40 + (1f - it) * 360).toInt()) }, Modifier.fillMaxWidth())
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
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { busy { vm.stereoShareUris(listOf(p)).takeIf { it.isNotEmpty() }?.let { shareUris(context, it, vm.stereoShareMime(it)) } } }) {
            GbIcon(Icons.Default.Share); Text("Share") }
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = if (p.inLibrary) onRemove else onDelete,
            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            GbIcon(Icons.Default.Delete); Text(if (p.inLibrary) "Remove" else "Delete") }
    }
    if (f.flat) return
    if (f.video) {
        // A video's own: made whole, through the busy bar (they take a while).
        GroupLabel("GIF")
        ChipRow {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { vm.exportVideo(f, null) }) { GbIcon(Icons.Default.Download); Text("Save") }
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { vm.exportVideo(f, null, share = true) }) { GbIcon(Icons.Default.Share); Text("Share") }
        }
        StereoExports(vm, vm.busy == null) { vm.exportVideo(f, it) }
        vm.busy?.let { b -> Text(b, style = MaterialTheme.typography.bodySmall); PxProgress(vm.progress) }
        return
    }
    val ready = crops != null
    GroupLabel("GIF")
    ChipRow {
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = ready, onClick = {
            busy { vm.saveStereo(withContext(Dispatchers.Default) { photoGif() }, "$stem-wiggle.gif", "image/gif", "the wiggle") }
        }) { GbIcon(Icons.Default.Download); Text("Save") }
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = ready, onClick = { busy {
            val uri = vm.stereoShareUri(withContext(Dispatchers.Default) { photoGif() }, "$stem-wiggle.gif")
            uri?.let { shareUris(context, arrayListOf(it), "image/gif") }
        } }) { GbIcon(Icons.Default.Share); Text("Share") }
    }
    StereoExports(vm, ready) { layout -> busy {
        // Glasses use the lined-up crops (the still point on the screen); the rest the whole eyes.
        val (l, r) = (if (layout == Stereo.Layout.GLASSES) crops else pair) ?: return@busy
        vm.saveStereo(withContext(Dispatchers.Default) { jpeg(layOut(l, r, layout, vm.glasses)) }, Stereo.fileName(layout, stem, vm.glasses, "jpg"), "image/jpeg", "it")
    } }
}

/**
 * The 3D exports, the same for photos and videos: For VR, For 3D TV (side by side or top and bottom), 3D glasses
 * (the pair picked, remembered) and 2D. [make] makes one.
 */
/** How long each eye shows when they take turns: one speed for the viewer, the tiles and GIFs (the Speed slider). */
internal object Wiggle { var ms by mutableIntStateOf(140) }

@Composable
internal fun StereoExports(vm: CamViewModel, enabled: Boolean, make: (Stereo.Layout) -> Unit) {
    GroupLabel("3D")
    var tv by remember { mutableStateOf(false) }; var glasses by remember { mutableStateOf(false) }
    ChipRow {
        // Side by side, left eye left, full size: what VR headsets' viewers take.
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = enabled, onClick = { make(Stereo.Layout.VR) }) { GbIcon(Icons.Default.ViewInAr); Text("For VR") }
        Box {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = enabled, onClick = { vm.sfx(Sfx.OPEN); tv = true }) { GbIcon(Icons.Default.Tv); Text("For 3D TV") }
            AppMenu(tv, { tv = false }) {
                for (l in listOf(Stereo.Layout.TV_SIDE, Stereo.Layout.TV_TOP)) DropdownMenuItem(text = { Text(l.label) }, onClick = { tv = false; make(l) })
            }
        }
        Box {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = enabled, onClick = { vm.sfx(Sfx.OPEN); glasses = true }) { GbIcon(Icons.Default.Visibility); Text("3D glasses") }
            AppMenu(glasses, { glasses = false }) {
                for (g in Stereo.Glasses.entries) DropdownMenuItem(text = { Text(g.label) }, onClick = { glasses = false; vm.pickGlasses(g); make(Stereo.Layout.GLASSES) },
                    trailingIcon = if (g == vm.glasses) ({ Icon(Icons.Default.Check, "Picked") }) else null)
            }
        }
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = enabled, onClick = { make(Stereo.Layout.FLAT) }) { GbIcon(Icons.Default.Image); Text("2D") }
    }
}

internal fun luma(b: Bitmap): IntArray { val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    return IntArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000 } }

internal fun sideBySide(l: Bitmap, r: Bitmap): Bitmap = Bitmap.createBitmap(l.width + r.width, l.height, Bitmap.Config.ARGB_8888).also { out ->
    android.graphics.Canvas(out).apply { drawBitmap(l, 0f, 0f, null); drawBitmap(r, l.width.toFloat(), 0f, null) } }

internal fun anaglyph(a: Bitmap, b: Bitmap, g: Stereo.Glasses = Stereo.Glasses.RED_CYAN): Bitmap { val w = a.width; val h = a.height
    val pa = IntArray(w * h).also { a.getPixels(it, 0, w, 0, 0, w, h) }; val pb = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
    return Bitmap.createBitmap(Stereo.anaglyph(pa, pb, g), w, h, Bitmap.Config.ARGB_8888) }

/**
 * Both eyes laid out as [layout] ([Stereo.Layout]), into [into] when given (a video's pictures reuse one). For
 * glasses the right eye is moved left by [dx] so the still point sits on the screen.
 */
internal fun layOut(l: Bitmap, r: Bitmap, layout: Stereo.Layout, g: Stereo.Glasses, dx: Int = 0, into: Bitmap? = null): Bitmap {
    val (w, h) = Stereo.size(layout, l.width, l.height)
    val out = into ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(out); val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    c.drawColor(android.graphics.Color.BLACK)
    fun put(b: Bitmap, x: Int, y: Int, ww: Int, hh: Int) = c.drawBitmap(b, null, android.graphics.Rect(x, y, x + ww, y + hh), p)
    when (layout) {
        Stereo.Layout.VR -> { put(l, 0, 0, l.width, h); put(r, l.width, 0, l.width, h) }
        Stereo.Layout.TV_SIDE -> { put(l, 0, 0, w / 2, h); put(r, w / 2, 0, w - w / 2, h) }
        Stereo.Layout.TV_TOP -> { put(l, 0, 0, w, h / 2); put(r, 0, h / 2, w, h - h / 2) }
        Stereo.Layout.FLAT -> put(l, 0, 0, w, h)
        Stereo.Layout.GLASSES -> {
            val moved = if (dx == 0) r else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { m -> android.graphics.Canvas(m).drawBitmap(r, -dx.toFloat(), 0f, null) }
            put(anaglyph(l, moved, g), 0, 0, w, h)
        }
    }
    return out
}

internal fun jpeg(b: Bitmap): ByteArray = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()

/**
 * The 3DS camera (Camera page → 3D): the phone's back camera, held upright or sideways. Shoot (after an optional 3-2-1) and slide
 * the phone right: the preview wiggles between the first frame and now so the depth shows, a bar fills to "enough",
 * and it stops by itself once far enough (at most [STEREO_MAX_MS]). [CamViewModel.make3d] picks the two frames best
 * apart; the 3D photo opens right here.
 */
@Composable
fun StereoShootPanel(vm: CamViewModel) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun granted() = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
    var on by remember { mutableStateOf(granted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) on = true else vm.onPhoneError("Needs camera permission.") }
    LaunchedEffect(Unit) { if (!on) ask.launch(android.Manifest.permission.CAMERA) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var first by remember { mutableStateOf<ImageBitmap?>(null) }
    var counting by remember { mutableIntStateOf(0) }
    var shooting by remember { mutableStateOf(false) }
    // What the guide shows, measured on every frame against the first (see Guide).
    var g by remember { mutableStateOf(Guide()) }
    val burst = remember { java.util.Collections.synchronizedList(mutableListOf<PhoneFrames.Frame>()) }
    // Which way the phone faces (gyro, a rotation quaternion) as each frame comes in: a pair taken while it turned is avoided.
    val facing = remember { java.util.Collections.synchronizedList(mutableListOf<FloatArray?>()) }
    var now by remember { mutableStateOf<FloatArray?>(null) }
    /** How far the phone is rolled (degrees, + = its right side up), from the gyro. */
    var roll by remember { mutableStateOf(0f) }
    /** Upright or sideways; fixed while it shoots, so all of a burst is turned the same. */
    var hold by remember { mutableStateOf(PhoneFrames.Hold.UPRIGHT) }
    var firstLuma by remember { mutableStateOf<IntArray?>(null) }
    var firstFacing by remember { mutableStateOf<FloatArray?>(null) }
    var startedAt by remember { mutableStateOf(0L) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val sm = ctx.getSystemService(android.content.Context.SENSOR_SERVICE) as android.hardware.SensorManager
        val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_GAME_ROTATION_VECTOR)
        val rm = FloatArray(9)
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                now = FloatArray(4).also { android.hardware.SensorManager.getQuaternionFromVector(it, e.values) }
                android.hardware.SensorManager.getRotationMatrixFromVector(rm, e.values)
                // The heights in the world of the phone's own x axis (across the screen) and y axis (up it).
                if (!shooting) hold = PhoneFrames.Hold.of(rm[6], rm[7], hold)
                roll = hold.roll(rm[6], rm[7])
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        if (sensor != null) sm.registerListener(l, sensor, android.hardware.SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm.unregisterListener(l) }
    }
    PhoneCameraFeed(on && vm.busy == null, front = false, onFrame = { f ->
        val shown = PhoneFrames.bitmap(f, 2).asImageBitmap()
        if (shooting && burst.size < STEREO_MAX_FRAMES) {
            val up = f.turned(hold.turn); burst.add(up); facing.add(now)
            val small = PhoneFrames.bitmap(up, 4); val w = small.width; val h = small.height
            val luma = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }.let { px -> IntArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 } }
            val f0 = firstLuma
            if (f0 == null || f0.size != luma.size) { firstLuma = luma; first = shown; firstFacing = now; startedAt = System.currentTimeMillis() }
            else g = Guide.measure(f0, luma, w, h, turned(firstFacing, now), roll, g, System.currentTimeMillis() - startedAt)
        }
        preview = shown
    }, onCamera = { }, onError = { vm.onPhoneError(it) })
    // The countdown, then the burst until it has slid far enough (net of any turning) or time is up.
    LaunchedEffect(counting) {
        if (counting <= 0) return@LaunchedEffect
        kotlinx.coroutines.delay(700); vm.sfx(Sfx.CLICK)
        if (counting > 1) counting-- else { counting = 0; start(burst, facing) { firstLuma = null; first = null; g = Guide(); vm.sfx(Sfx.SHUTTER); shooting = true } }
    }
    LaunchedEffect(shooting) {
        if (!shooting) return@LaunchedEffect
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < STEREO_MAX_MS && g.slide < 1.5f) kotlinx.coroutines.delay(50)
        shooting = false
        vm.make3d(burst.toList(), facing.toList()); burst.clear(); facing.clear(); first = null
    }
    LaunchedEffect(counting, shooting) { vm.stereoShot = if (shooting) 2 else if (counting > 0) 1 else 0 }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.stereoShot = 0 } }
    val say = when {
        counting > 0 -> "Hold still"
        shooting -> g.say
        kotlin.math.abs(roll) > 3f -> "Hold it level"
        else -> "Shoot, then slide right"
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StereoViewfinder(preview, if (shooting) first else null, g, roll, shooting, counting, hold, say)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppButton(shape = btnShape(), enabled = on && vm.busy == null && !shooting && counting == 0 && preview != null,
                onClick = { vm.sfx(Sfx.CLICK); if (vm.stereoCountdown) counting = 3 else start(burst, facing) { firstLuma = null; first = null; g = Guide(); vm.sfx(Sfx.SHUTTER); shooting = true } }) {
                // The icon turns with the phone; pixels jump there, the rest eases.
                val turn by androidx.compose.animation.core.animateFloatAsState(hold.shown, if (LocalGbLook.current) androidx.compose.animation.core.snap() else androidx.compose.animation.core.spring(), label = "turn")
                Box(Modifier.graphicsLayer { rotationZ = turn }) { GbIcon(Icons.Default.PhotoCamera, gap = false) }
                androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp)); Text("Shoot")
            }
            PxChip(vm.stereoCountdown, { vm.toggleStereoCountdown() }, { Text("3-2-1") })
        }
    }
}

/** What the camera sees with the guide over it. The picture turns with the phone by itself; the guide is turned to stay upright. */
@Composable
internal fun StereoViewfinder(preview: ImageBitmap?, first: ImageBitmap?, g: Guide, roll: Float, shooting: Boolean, counting: Int, hold: PhoneFrames.Hold, say: String) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(MaterialTheme.shapes.medium).background(Color.Black).noGrid(), contentAlignment = Alignment.Center) {
        preview?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
        // The first frame, faint and still, over the live one: things pull apart as it slides, and the nearer
        // ones further (no wiggle: the owner found it jarring).
        first?.let { Image(it, null, Modifier.fillMaxSize().graphicsLayer { alpha = 0.35f }, contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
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

private fun start(burst: MutableList<PhoneFrames.Frame>, facing: MutableList<FloatArray?>, go: () -> Unit) { burst.clear(); facing.clear(); go() }

/** Degrees turned between two gyro quaternions (null = unknown, 0). */
private fun turned(a: FloatArray?, b: FloatArray?): Float {
    if (a == null || b == null) return 0f
    return Math.toDegrees(kotlin.math.acos(kotlin.math.abs(a.indices.sumOf { (a[it] * b[it]).toDouble() }).coerceAtMost(1.0)) * 2).toFloat()
}

/**
 * Where a 3D shot is (measured each frame against the first): [slide] = how far it really slid, net of turning, against
 * what's wanted (1 = enough); [dyL] / [dyR] = how far the left and right of the picture have gone up or down (of its
 * height; both the same = moved up or down, apart = rolled); [turned] degrees; [fast] = sliding too quickly to stay sharp.
 */
data class Guide(val slide: Float = 0f, val dyL: Float = 0f, val dyR: Float = 0f, val turned: Float = 0f, val roll: Float = 0f, val fast: Boolean = false, val ms: Long = 0) {
    val matched get() = kotlin.math.abs(dyL) < 0.02f && kotlin.math.abs(dyR) < 0.02f && turned < 2.5f
    val say: String get() = when {
        turned > 2.5f -> "Don't turn it, slide it"
        kotlin.math.abs(roll) > 4f -> "Keep it level"
        kotlin.math.abs(dyL + dyR) / 2 > 0.03f -> "Keep it at the same height"
        fast -> "Slower"
        slide < 0.15f -> "Slide right →"
        slide < 1f -> "Good, keep going"
        else -> "Great! Hold on…"
    }
    companion object {
        fun measure(f0: IntArray, now: IntArray, w: Int, h: Int, turned: Float, roll: Float, last: Guide, ms: Long): Guide {
            val (dx, _) = Stereo.align(f0, now, w, h, 0.5f, 0.5f)
            val l = Stereo.align(f0, now, w, h, 0.2f, 0.5f).second; val r = Stereo.align(f0, now, w, h, 0.8f, 0.5f).second
            val slide = Stereo.netSlide(dx / w.toFloat(), turned) / Stereo.SLIDE
            // More than a third of the way in a tenth of a second blurs.
            val fast = ms > last.ms && (slide - last.slide) / (ms - last.ms) * 100f > 0.33f
            return Guide(slide, l / h.toFloat(), r / h.toFloat(), turned, roll, fast, ms)
        }
    }
}

/**
 * Drawn over the viewfinder: before shooting, a level line (green when level); while shooting, lines along the top
 * and bottom that tip and move as the picture slips up or down against the first frame (green while matched, else
 * amber), and an arrow in the middle travelling right with how far it has slid, to a mark where it's enough.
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
            // Top and bottom: where the picture is up or down against the first frame (×3, so a small slip shows).
            val c = if (g.matched) green else amber
            for (y in listOf(size.height * 0.12f, size.height * 0.88f)) {
                drawLine(Color.White.copy(alpha = 0.35f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                drawLine(c, Offset(0f, y + g.dyL * size.height * 3), Offset(size.width, y + g.dyR * size.height * 3), sw)
            }
        }
        // The track, the mark where it's enough, and the arrow.
        val x0 = size.width * 0.18f; val x1 = size.width * 0.82f; val y = center.y
        val enough = x0 + (x1 - x0) / 1.5f
        if (shooting) {
            drawLine(Color.White.copy(alpha = 0.4f), Offset(x0, y), Offset(x1, y), sw)
            drawLine(Color.White.copy(alpha = 0.8f), Offset(enough, y - 10.dp.toPx()), Offset(enough, y + 10.dp.toPx()), sw)
        }
        val ax = if (shooting) x0 + (x1 - x0) * (g.slide / 1.5f).coerceIn(0f, 1f) else center.x
        val a = 14.dp.toPx(); val col = if (shooting && g.slide >= 1f) green else Color.White
        val path = androidx.compose.ui.graphics.Path().apply { moveTo(ax - a, y - a); lineTo(ax, y); lineTo(ax - a, y + a) }
        drawPath(path, Color.Black.copy(alpha = 0.4f), style = Stroke(sw * 2.4f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        drawPath(path, col, style = Stroke(sw * 1.4f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

/** The longest a 3D burst runs (slow sliders get time); it stops sooner once the phone has slid far enough. */
const val STEREO_MAX_MS = 4500L
/** The most frames a burst keeps. */
const val STEREO_MAX_FRAMES = 130
