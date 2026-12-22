package dev.vibribbonee.camdump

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
import androidx.compose.foundation.gestures.detectTapGestures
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

/** Photos from a 3DS or DSi's SD card: 3D ones make a wiggle, a VR picture or a red / cyan one; 2D ones open as Add a picture…. */
@OptIn(ExperimentalMaterial3Api::class)
/**
 * DS photos, both sides, as with the cartridge: [card] = the SD card, opened on the Cartridge page (Keep into DS
 * photos, Delete); else DS photos, GBCam's own (a tab of the Library: To SD card, Delete). One grid, one tile, one
 * way of picking.
 */
@Composable
fun StereoScreen(vm: CamViewModel, onMenu: () -> Unit, card: Boolean = false) {
    var copying by remember { mutableStateOf<List<CamViewModel.StereoFile>>(emptyList()) }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { t ->
        // Asked for by To SD card: the photos go on once it's picked; else the card opens on the Cartridge page.
        if (t != null) { if (copying.isNotEmpty()) { vm.useStereoTree(t, open = false); vm.copyToCard(copying) } else vm.useStereoTree(t) }
        copying = emptyList()
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.openStereoFiles(it) }
    // The card may have been put in or taken out since.
    LaunchedEffect(Unit) { vm.scanStereo() }
    val shown = if (card) vm.cardStereo else vm.ownStereoFiles
    // Hold a photo to pick; then taps add or remove, as in the Album and Library.
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var askDelete by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(picked.isNotEmpty()) { picked = emptySet() }
    val pickedFiles = shown.filter { it.uri.toString() in picked }
    Scaffold(bottomBar = {
        if (picked.isNotEmpty()) androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().gridCover().background(MaterialTheme.colorScheme.surface)
            .navigationBarsPadding().padding(12.dp, 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${picked.size} picked", style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false)
            ScrollRow(Modifier.weight(1f)) {
            AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); picked = shown.map { it.uri.toString() }.toSet() }) { Text("All") }
            if (card) {
                // Keep first, as on the cartridge: into DS photos, the card stays as it is.
                val toKeep = pickedFiles.filter { !vm.stereoKept(it) }
                if (toKeep.isNotEmpty()) AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); vm.keepStereo(toKeep); picked = emptySet() }) { GbIcon(Icons.Default.LibraryAdd); Text("Keep") }
            } else if (pickedFiles.any { !it.flat }) AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK)
                // To the SD card, where a 3DS shows them; asks for the card first if none is picked.
                if (vm.stereoTree == null) { copying = pickedFiles; tree.launch(null) } else vm.copyToCard(pickedFiles); picked = emptySet() }) { GbIcon(Icons.Default.SdCard); Text("To SD card") }
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.WARNING); askDelete = true }) { GbIcon(Icons.Default.Delete); Text("Delete") }
            AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); picked = emptySet() }) { Text("Cancel") }
            }
        }
    }, topBar = {
        TopAppBar(title = { BarTitle(vm, if (card) Page.ALBUM.label else Page.LIBRARY.label) }, navigationIcon = { if (!vm.menuRight) NavButton(vm, onMenu) },
            actions = { if (vm.menuRight) NavButton(vm, onMenu) }, modifier = Modifier.gridCover().barEdge(), colors = gbBarColors(vm.gbTheme))
    }) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!card) item(span = { GridItemSpan(maxLineSpan) }, key = "tabs") { LibraryTabs(vm, Page.STEREO) }
            item(span = { GridItemSpan(maxLineSpan) }, key = "top") {
                AppCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp, 12.dp)) {
                    val counts = shown.count { !it.flat }.let { d3 -> listOfNotNull(if (d3 > 0) "$d3 in 3D" else null,
                        (shown.size - d3).takeIf { it > 0 }?.let { "$it in 2D" }).joinToString(" · ") }
                    Text(when { card && shown.isNotEmpty() -> "SD card · $counts"; card && (vm.cardGames.isNotEmpty() || vm.cardHasLsdj) -> "SD card"
                        card -> "Nothing for GBCam on this card"; shown.isNotEmpty() -> counts; else -> "No DS photos yet" }, style = MaterialTheme.typography.titleSmall)
                    ChipRow(Modifier.padding(top = 4.dp)) {
                        if (card) {
                            // Games on the card: their frames and borders, read only when asked (a flash cart's card can hold hundreds).
                            // LSDj's saves and songs on the card: the Songs page (its game file there unlocks it).
                            if (vm.cardHasLsdj) AppButton(shape = btnShape(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.CLICK); vm.cardLsdj() }) {
                                GbIcon(Icons.Default.VideogameAsset); Text(vm.cardSaves.size.let { n -> if (n == 0) "LSDj" else if (n == 1) "LSDj · 1 save" else "LSDj · $n saves" }) }
                            if (vm.cardGames.isNotEmpty()) AppButton(shape = btnShape(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.CLICK); vm.openGames(vm.cardGames, fromCard = true) }) {
                                GbIcon(FrameIcon); Text(if (vm.cardGames.size == 1) "Frames from 1 game" else "Frames from ${vm.cardGames.size} games") }
                            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); vm.scanStereo(said = true) }) { GbIcon(Icons.Default.Refresh); Text("Look again") }
                            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLOSE); vm.sdOpen = false }) { GbIcon(Icons.Default.Close); Text("Close") }
                            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); tree.launch(vm.stereoTree) }) { GbIcon(Icons.Default.SdCard); Text("Other SD card…") }
                        } else {
                            AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); if (vm.stereoTree == null) tree.launch(null) else vm.openCard() }) { GbIcon(Icons.Default.SdCard); Text("SD card…") }
                            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); files.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.FolderOpen); Text("Open files…") }
                        }
                    }
                } }
            }
            // 3D first; 2D ones (DSi, a 3DS's flat shots) open as Add a picture….
            for (flat in listOf(false, true)) {
                val list = shown.filter { it.flat == flat }
                if (list.isEmpty()) continue
                item(span = { GridItemSpan(maxLineSpan) }, key = "label$flat") { GroupLabel(if (flat) "2D" else "3D") }
                items(list, key = { it.uri.toString() }) { f -> val k = f.uri.toString()
                    StereoTile(vm, f, k in picked, picking = picked.isNotEmpty(), kept = card && vm.stereoKept(f),
                        onPick = { vm.sfx(Sfx.CLICK); picked = if (k in picked) picked - k else picked + k }) }
            }
        }
    }
    vm.stereoOpen?.let { f -> StereoDialog(vm, f) { vm.stereoOpen = null } }
    if (askDelete) AlertDialog(modifier = Modifier.popOpen().screenGrid(), onDismissRequest = { askDelete = false },
        title = { Text(if (pickedFiles.size == 1) "Delete this photo?" else "Delete ${pickedFiles.size} photos?") },
        text = { Text(if (card) "From the SD card. This can't be undone." else "From this phone. This can't be undone.") },
        confirmButton = { AppButton(shape = btnShape(), onClick = { askDelete = false; vm.deleteStereo(pickedFiles); picked = emptySet() }) { Text("Delete") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { askDelete = false }) { Text("Cancel") } })
}

/** One 3D photo: its left eye, small. */
@Composable
private fun StereoTile(vm: CamViewModel, f: CamViewModel.StereoFile, picked: Boolean, picking: Boolean, kept: Boolean = false, onPick: () -> Unit) {
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(null, f.uri) {
        value = withContext(Dispatchers.IO) {
            // An MPO starts with the left eye's JPEG, so the file decodes as that. Small: a quarter of 640 × 480.
            runCatching { context.contentResolver.openInputStream(f.uri)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }) }?.asImageBitmap() }.getOrNull()
        }
    }
    Column(Modifier.combinedClickable(onLongClick = onPick) { if (picking) onPick() else { vm.sfx(Sfx.OPEN); if (f.flat) vm.startConvert(f.uri) else vm.stereoOpen = f } }) {
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).noGrid()
            .then(if (picked) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier), contentAlignment = Alignment.Center) {
            thumb?.let { Image(it, f.name, Modifier.fillMaxSize().then(if (picked) Modifier.padding(6.dp) else Modifier), filterQuality = FilterQuality.Low) }
            if (picked) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).background(MaterialTheme.colorScheme.primary)) { CheckMark(MaterialTheme.colorScheme.onPrimary) }
            // In DS photos already: the Library mark, as on cartridge photos that are in the library.
            else if (kept) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).background(MaterialTheme.colorScheme.surface).padding(2.dp)) { SmallIcon(Icons.Default.PhotoLibrary) }
        }
        Text(f.name.substringBeforeLast('.'), style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * One 3D photo: the two eyes take turns (a wiggle), lined up on the point tapped (or the middle) so that stays still
 * and the rest rocks round it. Saved or shared as a GIF, as a side-by-side picture for VR, or red / cyan; in the
 * Game Boy look it can be kept in the library as an animation.
 */
@Composable
fun StereoDialog(vm: CamViewModel, f: CamViewModel.StereoFile, onDismiss: () -> Unit) {
    ShowingPicture(vm)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val pair by produceState<Pair<Bitmap, Bitmap>?>(null, f.uri) { value = vm.stereoPair(f) ?: run { onDismiss(); null } }
    var point by remember { mutableStateOf<Offset?>(null) }
    var speed by remember { mutableIntStateOf(1) }
    var gb by remember { mutableStateOf(false) }
    val stem = f.name.substringBeforeLast('.')
    // Brightness of each eye, once; the shift whenever the point changes.
    val lumas by produceState<Pair<IntArray, IntArray>?>(null, pair) {
        value = pair?.let { (l, r) -> withContext(Dispatchers.Default) { luma(l) to luma(r) } }
    }
    val shift by produceState<Pair<Int, Int>?>(null, lumas, point) {
        val p = pair; val lm = lumas
        value = if (p == null || lm == null) null else withContext(Dispatchers.Default) { Stereo.align(lm.first, lm.second, p.first.width, p.first.height, point?.x, point?.y) }
    }
    // The two crops, lined up: what the wiggle shows.
    val crops = remember(pair, shift) {
        val (l, r) = pair ?: return@remember null; val (dx, dy) = shift ?: return@remember null
        val (x0, y0, cw, ch) = Stereo.overlap(l.width, l.height, dx, dy).toList()
        Bitmap.createBitmap(l, x0, y0, cw, ch) to Bitmap.createBitmap(r, x0 + dx, y0 + dy, cw, ch)
    }
    // The Game Boy look: each eye as a camera photo (128 × 112, four shades).
    val gbPhotos = remember(crops, gb) {
        // Both eyes stretched the same way (from the left one's darkest and lightest), as the camera's exposure would.
        if (!gb) null else crops?.toList()?.map(::cameraLuma)?.let { ls -> val lv = Stereo.levels(ls[0])
            ls.map { CameraSave.Photo(96, -1, GbPicture.W, GbPicture.H, GbPicture.fromLuma(Stereo.stretch(it, lv)), deleted = false, empty = false, label = "$stem 3D") } }
    }
    val frames: List<ImageBitmap>? = remember(crops, gbPhotos, vm.palette) {
        gbPhotos?.map { evenPixels(PhotoRenderer.render(it, vm.palette)).asImageBitmap() } ?: crops?.toList()?.map { it.asImageBitmap() }
    }
    var eye by remember { mutableIntStateOf(0) }
    val delayMs = Stereo.SPEEDS[speed].second
    LaunchedEffect(speed) { while (true) { delay(delayMs.toLong()); eye = 1 - eye } }
    fun photoGif(): ByteArray { val (a, b) = crops!!; val w = a.width; val h = a.height
        return Merge.gif(2, w, h, delayMs) { k -> IntArray(w * h).also { (if (k == 0) a else b).getPixels(it, 0, w, 0, 0, w, h) } } }
    fun busy(what: suspend () -> Unit) { scope.launch { what() } }
    AlertDialog(
        modifier = Modifier.popOpen().screenGrid(),
        onDismissRequest = onDismiss,
        title = { Text(stem) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth().heightIn(max = 300.dp), contentAlignment = Alignment.Center) {
                    val shown = frames?.getOrNull(eye)
                    if (shown == null) Text("Lining up…", style = MaterialTheme.typography.bodySmall)
                    else {
                        val c = crops!!
                        Image(shown, "3D photo", Modifier.aspectRatio(shown.width.toFloat() / shown.height).noGrid()
                            .pointerInput(c.first.width, pair) {
                                // Tap what should stay still: back to the whole picture's place.
                                detectTapGestures { o ->
                                    val (l, _) = pair ?: return@detectTapGestures; val (dx, dy) = shift ?: return@detectTapGestures
                                    val (x0, y0, cw, ch) = Stereo.overlap(l.width, l.height, dx, dy).toList()
                                    vm.sfx(Sfx.CLICK)
                                    point = Offset((x0 + o.x / size.width * cw) / l.width, (y0 + o.y / size.height * ch) / l.height)
                                }
                            }
                            .drawWithContent {
                                drawContent()
                                // A small cross on the still point.
                                val p = point ?: return@drawWithContent; val (l, _) = pair ?: return@drawWithContent; val (dx, dy) = shift ?: return@drawWithContent
                                val (x0, y0, cw, ch) = Stereo.overlap(l.width, l.height, dx, dy).toList()
                                val at = Offset((p.x * l.width - x0) / cw * size.width, (p.y * l.height - y0) / ch * size.height)
                                val k = 6.dp.toPx(); val t = 2.dp.toPx()
                                for ((col, d) in listOf(androidx.compose.ui.graphics.Color.Black to t, androidx.compose.ui.graphics.Color.White to t / 2)) {
                                    drawRect(col, Offset(at.x - k - d / 2, at.y - d / 2), Size(2 * k + d, d)); drawRect(col, Offset(at.x - d / 2, at.y - k - d / 2), Size(d, 2 * k + d))
                                }
                            }, filterQuality = if (gb) FilterQuality.Low else FilterQuality.Medium)
                    }
                }
                Text("Tap what should stay still.", style = MaterialTheme.typography.bodySmall)
                ChipRow {
                    Stereo.SPEEDS.forEachIndexed { i, (l, _) -> PxChip(speed == i, { vm.sfx(Sfx.CLICK); speed = i }, { Text(l) }) }
                }
                ChipRow {
                    PxChip(!gb, { vm.sfx(Sfx.CLICK); gb = false }, { Text("Photo") })
                    PxChip(gb, { vm.sfx(Sfx.CLICK); gb = true }, { Text("Game Boy") })
                    if (point != null) PxChip(false, { vm.sfx(Sfx.CLICK); point = null }, { Text("Middle") })
                }
                val ready = crops != null
                GroupLabel("GIF")
                ChipRow {
                    if (gb) AppButton(shape = btnShape(), enabled = gbPhotos != null, onClick = { onDismiss(); vm.keepAnimation(gbPhotos!!, delayMs) }) { GbIcon(Icons.Default.LibraryAdd); Text("Keep") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = ready, onClick = {
                        if (gb) vm.saveGif(gbPhotos!!, delayMs) else busy { vm.saveStereo(withContext(Dispatchers.Default) { photoGif() }, "$stem-wiggle.gif", "image/gif", "the wiggle") }
                    }) { GbIcon(Icons.Default.Download); Text("Save") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = ready, onClick = { busy {
                        val uri = if (gb) vm.gifUri(gbPhotos!!, delayMs) else vm.stereoShareUri(withContext(Dispatchers.Default) { photoGif() }, "$stem-wiggle.gif")
                        uri?.let { shareUris(context, arrayListOf(it), "image/gif") }
                    } }) { GbIcon(Icons.Default.Share); Text("Share") }
                }
                GroupLabel("3D")
                ChipRow {
                    // Side by side, left eye left, full size: what VR headsets' photo viewers take (Quest: a 3D / SBS viewer).
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = pair != null, onClick = { busy {
                        val (l, r) = pair ?: return@busy
                        vm.saveStereo(withContext(Dispatchers.Default) { jpeg(sideBySide(l, r)) }, "${stem}_SBS_LR.jpg", "image/jpeg", "the VR picture")
                    } }) { GbIcon(Icons.Default.ViewInAr); Text("For VR") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = ready, onClick = { busy {
                        val (a, b) = crops ?: return@busy
                        vm.saveStereo(withContext(Dispatchers.Default) { jpeg(anaglyph(a, b)) }, "$stem-red-cyan.jpg", "image/jpeg", "the red / cyan picture")
                    } }) { GbIcon(Icons.Default.Download); Text("Red / cyan") }
                }
            }
        },
        confirmButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Close") } },
    )
}

internal fun luma(b: Bitmap): IntArray { val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    return IntArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000 } }

internal fun sideBySide(l: Bitmap, r: Bitmap): Bitmap = Bitmap.createBitmap(l.width + r.width, l.height, Bitmap.Config.ARGB_8888).also { out ->
    android.graphics.Canvas(out).apply { drawBitmap(l, 0f, 0f, null); drawBitmap(r, l.width.toFloat(), 0f, null) } }

internal fun anaglyph(a: Bitmap, b: Bitmap): Bitmap { val w = a.width; val h = a.height
    val pa = IntArray(w * h).also { a.getPixels(it, 0, w, 0, 0, w, h) }; val pb = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
    return Bitmap.createBitmap(Stereo.anaglyph(pa, pb), w, h, Bitmap.Config.ARGB_8888) }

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
