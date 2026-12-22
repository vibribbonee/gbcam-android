package dev.vibribbonee.camdump

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
@Composable
fun StereoScreen(vm: CamViewModel, onMenu: () -> Unit) {
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::useStereoTree) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.openStereoFiles(it) }
    var shoot by remember { mutableStateOf(false) }
    // The card may have been put in or taken out since.
    LaunchedEffect(Unit) { vm.scanStereo() }
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle(vm, Page.STEREO.label) }, navigationIcon = { if (!vm.menuRight) NavButton(vm, onMenu) },
            actions = { if (vm.menuRight) NavButton(vm, onMenu) }, modifier = Modifier.gridCover().barEdge(), colors = gbBarColors(vm.gbTheme))
    }) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "top") {
                AppCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp, 12.dp)) {
                    Text(when { vm.stereoFiles.isNotEmpty() -> vm.stereoFiles.count { !it.flat }.let { d3 -> listOfNotNull(if (d3 > 0) "$d3 in 3D" else null,
                            (vm.stereoFiles.size - d3).takeIf { it > 0 }?.let { "$it in 2D" }).joinToString(" · ") }
                        vm.stereoTree != null -> "No DS photos found"; else -> "Pick the 3DS or DSi's SD card" },
                        style = MaterialTheme.typography.titleSmall)
                    ChipRow(Modifier.padding(top = 4.dp)) {
                        AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); tree.launch(vm.stereoTree) }) { GbIcon(Icons.Default.SdCard); Text(if (vm.stereoTree == null) "SD card…" else "Other SD card…") }
                        if (vm.stereoTree != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); vm.scanStereo(said = true) }) { GbIcon(Icons.Default.Refresh); Text("Look again") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); files.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.FolderOpen); Text("Open files…") }
                        // The 3DS theme's own camera: 3D photos from the phone.
                        if (vm.ctrLook) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.CLICK); shoot = true }) { GbIcon(Icons.Default.PhotoCamera); Text("3D camera") }
                    }
                } }
            }
            // 3D first; 2D ones (DSi, a 3DS's flat shots) open as Add a picture….
            for (flat in listOf(false, true)) {
                val list = vm.stereoFiles.filter { it.flat == flat }
                if (list.isEmpty()) continue
                item(span = { GridItemSpan(maxLineSpan) }, key = "label$flat") { GroupLabel(if (flat) "2D" else "3D") }
                items(list, key = { it.uri.toString() }) { f -> StereoTile(vm, f) }
            }
        }
    }
    vm.stereoOpen?.let { f -> StereoDialog(vm, f) { vm.stereoOpen = null } }
    if (shoot) StereoShoot(vm) { shoot = false }
}

/** One 3D photo: its left eye, small. */
@Composable
private fun StereoTile(vm: CamViewModel, f: CamViewModel.StereoFile) {
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(null, f.uri) {
        value = withContext(Dispatchers.IO) {
            // An MPO starts with the left eye's JPEG, so the file decodes as that. Small: a quarter of 640 × 480.
            runCatching { context.contentResolver.openInputStream(f.uri)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }) }?.asImageBitmap() }.getOrNull()
        }
    }
    Column(Modifier.clickable { vm.sfx(Sfx.OPEN); if (f.flat) vm.startConvert(f.uri) else vm.stereoOpen = f }) {
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).noGrid(), contentAlignment = Alignment.Center) {
            thumb?.let { Image(it, f.name, Modifier.fillMaxSize(), filterQuality = FilterQuality.Low) }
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
        confirmButton = { TextButton(shape = btnShape(), onClick = onDismiss) { Text("Close") } },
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
 * The 3DS camera: the phone's back camera; tap Shoot and slide the phone sideways about a hand's width while it takes
 * a burst (1.4 s). [CamViewModel.make3d] picks the two frames best apart.
 */
@Composable
fun StereoShoot(vm: CamViewModel, onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun granted() = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
    var on by remember { mutableStateOf(granted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) on = true else { vm.onPhoneError("Needs camera permission."); onDismiss() } }
    LaunchedEffect(Unit) { if (!on) ask.launch(android.Manifest.permission.CAMERA) }
    var preview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var shooting by remember { mutableStateOf(false) }
    val burst = remember { java.util.Collections.synchronizedList(mutableListOf<PhoneFrames.Frame>()) }
    // Which way the phone faces (gyro, a rotation quaternion) as each frame comes in: a pair taken while it turned is avoided.
    val facing = remember { java.util.Collections.synchronizedList(mutableListOf<FloatArray?>()) }
    var now by remember { mutableStateOf<FloatArray?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val sm = ctx.getSystemService(android.content.Context.SENSOR_SERVICE) as android.hardware.SensorManager
        val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_GAME_ROTATION_VECTOR)
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) { now = FloatArray(4).also { android.hardware.SensorManager.getQuaternionFromVector(it, e.values) } }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        if (sensor != null) sm.registerListener(l, sensor, android.hardware.SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm.unregisterListener(l) }
    }
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    PhoneCameraFeed(on, front = false, onFrame = { f ->
        if (shooting && burst.size < 48) { burst.add(f); facing.add(now) }
        preview = PhoneFrames.bitmap(f, 2).asImageBitmap()
    }, onCamera = { }, onError = { vm.onPhoneError(it); onDismiss() })
    LaunchedEffect(shooting) {
        if (!shooting) return@LaunchedEffect
        progress.snapTo(0f); progress.animateTo(1f, androidx.compose.animation.core.tween(1400, easing = androidx.compose.animation.core.LinearEasing))
        shooting = false; vm.make3d(burst.toList(), facing.toList()); burst.clear(); facing.clear(); onDismiss()
    }
    AlertDialog(onDismissRequest = { if (!shooting) onDismiss() }, title = { Text("3D camera") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(MaterialTheme.shapes.medium).background(Color.Black)) {
                preview?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
                // How far to slide: the mark runs across while it shoots.
                if (shooting) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress.value).height(4.dp).background(MaterialTheme.colorScheme.primary))
            }
            Text(if (shooting) "Slide right…" else "Tap Shoot, then slide the phone right a hand's width.", style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = {
        AppButton(shape = btnShape(), enabled = on && !shooting && preview != null, onClick = { vm.sfx(Sfx.SHUTTER); burst.clear(); facing.clear(); shooting = true }) { Text("Shoot") }
    }, dismissButton = { TextButton(onClick = onDismiss, enabled = !shooting) { Text("Cancel") } })
}
