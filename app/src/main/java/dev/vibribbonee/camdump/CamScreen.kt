package dev.vibribbonee.camdump

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CamScreen(vm: CamViewModel) {
    val snackbar = remember { SnackbarHostState() }
    var menu by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<CameraSave.Photo?>(null) }
    var confirm by remember { mutableStateOf<ConfirmAction?>(null) }
    var editColor by remember { mutableStateOf<Int?>(null) }
    var editBorder by remember { mutableStateOf(false) }
    var printing by remember { mutableStateOf<List<CameraSave.Photo>?>(null) }
    var managePrinters by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var look by remember { mutableStateOf(false) }
    // Photos picked for a bulk delete (by album index). Long-press starts picking; taps add or remove.
    var picked by remember { mutableStateOf(setOf<Int>()) }
    BackHandler(picked.isNotEmpty()) { picked = emptySet() }
    // Shockwaves: when a photo is hit (stamped or blown up) a ring travels out through the grid and nudges the others.
    val centers = remember { mutableStateMapOf<Int, Offset>() }
    val waves = remember { mutableStateListOf<Wave>() }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(vm.exploding) {
        val ids = vm.exploding.sorted()
        if (ids.isEmpty()) return@LaunchedEffect
        val hit = (EXPLODE_MS * if (vm.stamping) 0.35 else 0.3).toLong()
        ids.forEachIndexed { i, id ->
            launch {
                kotlinx.coroutines.delay(60L * i.coerceAtMost(10) + hit)
                centers[id]?.let { waves += Wave(it, System.nanoTime(), if (vm.stamping) 14f else 24f) }
            }
        }
    }
    LaunchedEffect(waves.size) {
        while (waves.isNotEmpty()) {
            androidx.compose.runtime.withFrameNanos { }
            now = System.nanoTime()
            waves.removeAll { now - it.start > WAVE_LIFE_NS }
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    // Each wave reaches a photo after distance / speed; the photo is flung away from the hit at once, then springs
    // back with a damped wobble. Closer photos are hit sooner and harder.
    fun shove(at: Offset?): Offset {
        if (at == null || waves.isEmpty()) return Offset.Zero
        var out = Offset.Zero
        for (w in waves) {
            val d = (at - w.center).getDistance()
            if (d < 1f) continue
            val dt = (now - w.start) / 1e9f - d / (WAVE_SPEED_DP * density)
            if (dt <= 0f) continue
            val amp = w.strength * density / (1f + d / (140f * density))
            val disp = amp * kotlin.math.exp(-dt * 7f) * kotlin.math.sin(dt * 34f + 0.35f) / kotlin.math.sin(0.35f + 0.6f)
            out += (at - w.center) / d * disp
        }
        return out
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val updater = remember { Updater.get(context) }
    val update by updater.status.collectAsState()
    var updateLater by remember { mutableStateOf(false) }
    LaunchedEffect(update.message) { update.message?.let { snackbar.showSnackbar(it, withDismissAction = true) } }
    LaunchedEffect(update.newer?.version) { if (update.newer != null) vm.sfx(Sfx.DETECTED) }

    val openSav = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openSaveFile) }
    val restoreSav = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { confirm = ConfirmAction.Restore(it) }
    }
    val pickFrame = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { it?.let(vm::setCustomFrame) }

    LaunchedEffect(vm.undoOffer) {
        val offer = vm.undoOffer ?: return@LaunchedEffect
        val r = snackbar.showSnackbar(offer, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Long)
        vm.undoOffer = null
        if (r == SnackbarResult.ActionPerformed) vm.undoDelete()
    }
    LaunchedEffect(vm.message) {
        vm.message?.let { snackbar.showSnackbar(it, withDismissAction = true); vm.message = null }
    }

    if (settings) {
        BackHandler { settings = false }
        SettingsScreen(
            vm, onBack = { settings = false },
            onEditColor = { editColor = it }, onPickFrame = { pickFrame.launch("image/*") }, onEditBorder = { editBorder = true },
            onPrinters = { managePrinters = true }, onConfirm = { confirm = it }, onWriteSav = { restoreSav.launch(arrayOf("*/*")) },
        )
    } else Scaffold(
        topBar = {
            TopAppBar(
                title = { if (vm.gbTheme) PixelTitle("CamDump", vm.palette) else Text("CamDump") },
                colors = if (vm.gbTheme) TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary, actionIconContentColor = MaterialTheme.colorScheme.onPrimary)
                    else TopAppBarDefaults.topAppBarColors(),
                actions = {
                    if (LocalGbLook.current) TextButton(shape = btnShape(), onClick = { menu = true }) { Text("MENU", color = MaterialTheme.colorScheme.onPrimary) }
                    else {
                        IconButton(onClick = { settings = true }) { Icon(Icons.Default.Settings, "Settings") }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                    }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Open .sav file…") }, { menu = false; openSav.launch(arrayOf("*/*")) },
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.FolderOpen, null) }))
                        DropdownMenuItem({ Text("Save .sav file") }, { menu = false; vm.exportSav() }, enabled = vm.save != null,
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.SaveAlt, null) }))
                        DropdownMenuItem({ Text("Print all photos…") }, { menu = false; printing = vm.bulkPhotos() }, enabled = vm.save != null,
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.Print, null) }))
                        HorizontalDivider()
                        DropdownMenuItem({ Text("Settings") }, { menu = false; settings = true },
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.Settings, null) }))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        val save = vm.save
        // Deleted photos wiped for good are blank, so they aren't shown at all.
        // Deleted photos only once the whole save is in.
        val shown = save?.photos?.filter { !it.deleted || (vm.showDeleted && !vm.partial && !it.empty) } ?: emptyList()
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            update.newer?.takeIf { !updateLater }?.let { r ->
                item(span = { GridItemSpan(maxLineSpan) }) { UpdateCard(r, update.progress, onUpdate = updater::install, onLater = { updateLater = true }) }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { ReaderCard(vm) }

            val live = vm.live
            if (live != null) {
                // Laid out exactly like the finished album's header, so nothing moves when the photos are in.
                item(span = { GridItemSpan(maxLineSpan) }) {
                    AlbumHeader("${live.photos.size} of ${live.count} photos in…", vm.showDeleted, null, null, null, null)
                }
                // Each photo can be opened as soon as it has landed.
                items(live.count, key = { "live$it" }) { i ->
                    LiveThumb(i, live.photos[i], vm.palette, vm.loadEffect, vm::loadSound, onOpen = { p -> vm.sfx(Sfx.OPEN); viewing = p })
                }
            } else if (save != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        val pickedPhotos = save.photos.filter { it.index in picked }
                        fun share(list: List<CameraSave.Photo>?) = scope.launch {
                            val uris = vm.shareAllUris(list) ?: return@launch
                            context.startActivity(Intent.createChooser(
                                Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/png")
                                    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                        }
                        if (picked.isNotEmpty()) {
                            // Selecting: the same actions, for just the picked photos.
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${picked.size} selected", style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
                                TextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); picked = emptySet() }) { Text("Cancel") }
                            }
                            Text("Tap photos to add or remove them.", style = MaterialTheme.typography.bodySmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilledTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.busy == null,
                                    onClick = { vm.saveAll(pickedPhotos); picked = emptySet() }) { GbIcon(Icons.Default.Download); Text("Save") }
                                FilledTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.busy == null,
                                    onClick = { share(pickedPhotos) }) { GbIcon(Icons.Default.Share); Text("Share") }
                                FilledTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.busy == null,
                                    onClick = { printing = pickedPhotos }) { GbIcon(Icons.Default.Print); Text("Print") }
                                val toRecover = pickedPhotos.filter { it.deleted }
                                val toDelete = pickedPhotos.filter { !it.deleted }
                                if (toRecover.isNotEmpty()) FilledTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.readerPresent && vm.busy == null,
                                    onClick = { picked = emptySet(); vm.recoverPhotos(toRecover) }) {
                                    GbIcon(Icons.Default.Restore); Text(if (toDelete.isEmpty()) "Recover" else "Recover ${toRecover.size}")
                                }
                                if (toDelete.isNotEmpty()) Button(shape = btnShape(), enabled = vm.readerPresent && vm.busy == null,
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                    onClick = { confirm = ConfirmAction.DeleteMany(toDelete) }) {
                                    GbIcon(Icons.Default.Delete); Text(if (toRecover.isEmpty()) "Delete" else "Delete ${toDelete.size}")
                                }
                            }
                        } else {
                            val ready = vm.busy == null
                            AlbumHeader(if (vm.partial) "${save.activeCount} of 30 photos · reading the rest…" else "${save.activeCount} of 30 photos · ${vm.saveSource}",
                                vm.showDeleted, onShowDeleted = if (vm.partial) null else ({ vm.toggleShowDeleted() }),
                                onSaveAll = if (ready) ({ vm.saveAll(); Unit }) else null, onShareAll = if (ready) ({ share(null); Unit }) else null,
                                hint = if (vm.showDeleted) "Hold a photo to select several, deleted ones too." else "Hold a photo to select several.")
                        }
                    }
                }
                if (shown.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("No photos on the camera.", Modifier.padding(vertical = 24.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                items(shown, key = { it.index }) { p ->
                    val canPick = p.slot >= 0 && !p.empty && vm.readerPresent && vm.busy == null
                    val boomAt = vm.exploding.sorted().indexOf(p.index)
                    Thumb(p, vm.palette, exploding = boomAt >= 0, stamp = vm.stamping, stayInPlace = vm.showDeleted, shove = shove(centers[p.index]),
                        onPlaced = { centers[p.index] = it }, explodeDelay = 60L * boomAt.coerceIn(0, 10), reviving = p.index in vm.reviving,
                        picked = p.index in picked,
                        onLongClick = if (canPick) ({ vm.sfx(Sfx.CLICK); picked = picked + p.index }) else null) {
                        when {
                            picked.isEmpty() -> { vm.sfx(Sfx.OPEN); viewing = p }
                            canPick -> { vm.sfx(Sfx.CLICK); picked = if (p.index in picked) picked - p.index else picked + p.index }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); viewing = save.gameFace }) { Text("Game Face") }
                        OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); viewing = save.lastSeen }) { Text("Last Seen Image") }
                    }
                }
            }
        }
    }

    viewing?.let {
        // Swipes go through the photos in the order the album shows them.
        val around = if (it.index >= 30) listOf(it) else vm.live?.let { l -> l.photos.values.sortedBy { q -> q.index } } ?: vm.save?.photos?.filter { q -> !q.deleted || (vm.showDeleted && !vm.partial && !q.empty) }.orEmpty()
        PhotoDialog(vm, it, around, onGo = { n -> viewing = n }, onPrint = { printing = listOf(it) }, onEditBorder = { editBorder = true },
            onRecover = { viewing = null; vm.recoverPhoto(it) },
            onForget = { confirm = ConfirmAction.Forget(it); viewing = null }) { vm.sfx(Sfx.CLOSE); viewing = null }
    }
    // No printer yet: go straight to finding one; once one is added the print dialog takes over.
    printing?.let { list ->
        if (vm.printers.isEmpty()) PrintersDialog(vm) { if (vm.printers.isEmpty()) printing = null }
        else PrintDialog(vm, list, onManage = { managePrinters = true }) { printing = null }
    }
    if (look) LookSheet(vm) { look = false }
    if (managePrinters) PrintersDialog(vm) { managePrinters = false }
    if (editBorder) BorderEditor(vm) { editBorder = false }
    editColor?.let { slot -> ColorDialog(vm.palette.colors[slot], onDismiss = { editColor = null }) { vm.setCustomColor(slot, it); editColor = null } }
    var eraseBackup by remember { mutableStateOf(false) }
    confirm?.let { action ->
        // Its own warning tone, so a confirmation that changes the camera never sounds like an ordinary tap.
        LaunchedEffect(action) { vm.sfx(Sfx.WARNING) }
        AlertDialog(
            onDismissRequest = { confirm = null },
            icon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.Warning, null) }),
            title = { Text(action.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(action.text)
                    if (action == ConfirmAction.EraseAll) Row(verticalAlignment = Alignment.CenterVertically) {
                        PxCheckbox(eraseBackup, { eraseBackup = !eraseBackup })
                        Text("Save a backup to Download/CamDump first", Modifier.clickable { eraseBackup = !eraseBackup })
                    }
                }
            },
            confirmButton = {
                Button(shape = btnShape(), onClick = {
                    confirm = null
                    when (action) {
                        ConfirmAction.DeletePhotos -> vm.deleteAllPhotos()
                        is ConfirmAction.DeleteOne -> vm.deletePhoto(action.photo)
                        is ConfirmAction.DeleteMany -> { picked = emptySet(); vm.deletePhotos(action.photos) }
                        ConfirmAction.EraseAll -> vm.eraseEverything(eraseBackup)
                        is ConfirmAction.Forget -> vm.forgetPhoto(action.photo)
                        is ConfirmAction.Restore -> vm.restoreSave(action.uri)
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(action.button) }
            },
            dismissButton = { TextButton(shape = btnShape(), onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

internal sealed class ConfirmAction(val title: String, val text: String, val button: String) {
    data object DeletePhotos : ConfirmAction(
        "Delete all photos?",
        "All 30 photo slots on the camera are marked free, so you can take new pictures. Your Game Face and settings stay.\n\nUntil you take new ones, the old photos can still be seen under Show deleted photos.",
        "Delete photos",
    )
    class DeleteMany(val photos: List<CameraSave.Photo>) : ConfirmAction(
        if (photos.size == 1) "Delete ${photos[0].title}?" else "Delete ${photos.size} photos?",
        "They're removed from the camera, like deleting them on the camera itself, and the photos after them move up. You can undo it right after.",
        "Delete",
    )
    class DeleteOne(val photo: CameraSave.Photo) : ConfirmAction(
        "Delete ${photo.title}?",
        "It's removed from the camera, like deleting it on the camera itself, and the photos after it move up one.",
        "Delete",
    )
    data object EraseAll : ConfirmAction(
        "Erase all save data?",
        "Everything on the camera is wiped: photos, Game Face, settings and scores, like FlashGBX's \"Erase cartridge save data\".",
        "Erase everything",
    )
    class Forget(val photo: CameraSave.Photo) : ConfirmAction(
        "Delete ${photo.title} forever?",
        "The picture is wiped from the camera, so it can't be recovered any more.",
        "Delete forever",
    )
    class Restore(val uri: android.net.Uri) : ConfirmAction(
        "Write this save to the camera?",
        "The camera's current save is replaced with the file you picked. CamDump backs the current one up to Download/CamDump first.",
        "Write",
    )
}

/** The album's title block. A null action shows its control greyed out, so the layout is the same while reading. */
@Composable
private fun AlbumHeader(line: String, showDeleted: Boolean, onShowDeleted: (() -> Unit)?, onSaveAll: (() -> Unit)?, onShareAll: (() -> Unit)?, hint: String?) {
    Column {
        Text("Album", style = MaterialTheme.typography.titleLarge)
        Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        Row(verticalAlignment = Alignment.CenterVertically) {
            PxCheckbox(showDeleted, { onShowDeleted?.invoke() }, enabled = onShowDeleted != null)
            Text("Show deleted photos", Modifier.clickable(enabled = onShowDeleted != null) { onShowDeleted?.invoke() },
                color = if (onShowDeleted != null) Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(shape = btnShape(), border = pxBorder(), onClick = { onSaveAll?.invoke() }, enabled = onSaveAll != null) {
                GbIcon(Icons.Default.Collections); Text("Save all")
            }
            Spacer(Modifier.width(6.dp))
            FilledTonalButton(shape = btnShape(), border = pxBorder(), onClick = { onShareAll?.invoke() }, enabled = onShareAll != null) {
                GbIcon(Icons.Default.Share); Text("Share all")
            }
        }
        Text(hint ?: "Hold a photo to select several.", style = MaterialTheme.typography.bodySmall, maxLines = 1)
    }
}

@Composable
private fun ReaderCard(vm: CamViewModel) {
    AppCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(pxCircle()).background(if (vm.readerPresent) Color(0xFF4CAF50) else Color(0xFF9E9E9E)))
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        vm.readerPresent -> vm.readerLabel ?: "GBxCart RW connected"
                        else -> "Plug in your GBxCart RW (USB OTG)"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            // Same height busy or not, so the album below never jumps when a read starts or ends.
            val busy = vm.busy
            Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
                if (busy != null) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(busy, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    PxProgress(vm.progress)
                } else Button(shape = btnShape(), onClick = { vm.readCamera() }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    GbIcon(Icons.Default.PhotoCamera); Text("Read photos from camera")
                }
            }
        }
    }
}

@Composable
private fun Thumb(p: CameraSave.Photo, palette: Palette, exploding: Boolean = false, stamp: Boolean = false, stayInPlace: Boolean = false,
                  shove: Offset = Offset.Zero, onPlaced: (Offset) -> Unit = {}, explodeDelay: Long = 0, reviving: Boolean = false, picked: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val bmp = remember(p, palette) { PhotoRenderer.render(p, palette).asImageBitmap() }
    // Explosion: a quick shake, then the picture flashes, shrinks away and bursts into palette-coloured pixels.
    val boom = remember(p.index) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(exploding) {
        if (exploding) { kotlinx.coroutines.delay(explodeDelay); boom.animateTo(1f, androidx.compose.animation.core.tween(EXPLODE_MS.toInt() - 50, easing = androidx.compose.animation.core.LinearEasing)) }
        else boom.snapTo(0f)
    }
    val t = boom.value
    // Recovery: a beam of light, the picture fading in from white, and sparkles drifting up.
    val glow = remember(p.index) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(reviving) {
        if (reviving) { glow.snapTo(0f); glow.animateTo(1f, androidx.compose.animation.core.tween(REVIVE_MS.toInt(), easing = androidx.compose.animation.core.LinearEasing)) }
        else glow.snapTo(0f)
    }
    val g = glow.value
    val shards = remember(p.index) {
        val r = java.util.Random(p.index * 7919L)
        List(28) { floatArrayOf(r.nextFloat() * 6.283f, 0.5f + r.nextFloat(), r.nextInt(4).toFloat(), 0.5f + r.nextFloat()) }
    }
    Box(Modifier
        .onGloballyPositioned { onPlaced(it.boundsInRoot().center) }
        .graphicsLayer {
            translationX = shove.x; translationY = shove.y
            // Recovering: it lifts off, floats with a gentle bob while it heals, then settles back down.
            if (g > 0f && g < 1f) {
                val rise = kotlin.math.sin((g / 0.25f).coerceAtMost(1f) * Math.PI.toFloat() / 2)
                val settle = ((g - 0.8f) / 0.2f).coerceIn(0f, 1f)
                val lift = rise * (1f - settle * settle)
                translationY += -lift * size.height * 0.14f + kotlin.math.sin(g * 14f) * 2.5f * lift
                scaleX = 1f + 0.06f * lift; scaleY = 1f + 0.06f * lift
                shadowElevation = 18f * lift
            }
            if (stamp) {
                // Stamped: the X slams in (a little squash on impact); then, unless deleted photos are shown, it drops away.
                // The moment the X lands the photo is slammed flat and kicked, then wobbles back.
                if (t >= 0.35f) {
                    val dt = (t - 0.35f) * EXPLODE_MS / 1000f
                    val hitK = kotlin.math.exp(-dt * 12f) * kotlin.math.cos(dt * 45f)
                    scaleX = 1f + 0.10f * hitK; scaleY = 1f - 0.14f * hitK
                    translationY += 6f * density * hitK
                }
                if (!stayInPlace) {
                    val drop = ((t - 0.6f) / 0.4f).coerceIn(0f, 1f)
                    translationY += drop * drop * size.height * 0.5f
                    alpha = 1f - drop
                    rotationZ = drop * 8f
                }
            } else {
                translationX += if (t in 0.001f..0.3f) kotlin.math.sin(t * 90f) * 6f * (1f - t / 0.3f) else 0f
            }
        }
        .drawWithContent {
            drawContent()
            if (g > 0f && g < 1f) {
                // White wash fading off the picture, a soft beam, and rising sparkles.
                drawRect(Color.White.copy(alpha = (1f - g / 0.6f).coerceIn(0f, 1f) * 0.9f))
                val beam = (if (g < 0.3f) g / 0.3f else (1f - g) / 0.7f).coerceIn(0f, 1f)
                drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFFFFF4C0).copy(alpha = 0.7f * beam), Color.Transparent)),
                    Offset(size.width * 0.2f, 0f), androidx.compose.ui.geometry.Size(size.width * 0.6f, size.height))
                shards.forEach { (ang, speed, _, sz) ->
                    val x = size.width * (0.5f + kotlin.math.cos(ang) * 0.4f)
                    val y = size.height * (1f - ((g * speed + sz * 0.3f) % 1f))
                    val a = kotlin.math.sin(g * 3.1416f) * (0.5f + 0.5f * kotlin.math.sin(g * 20f + ang * 3))
                    val s = size.width / 28 * sz
                    drawRect(Color.White.copy(alpha = a.coerceIn(0f, 1f)), Offset(x - s / 2, y - s / 2), androidx.compose.ui.geometry.Size(s, s))
                }
            }
            if (t > 0f && stamp) {
                // The X flies in from off-screen, huge and spinning, and slams onto the photo; grey wash after impact.
                val k = (t / 0.35f).coerceIn(0f, 1f)
                val scale = 1f + 5f * (1f - k) * (1f - k)
                val spin = (1f - k) * 90f
                if (t >= 0.35f) drawRect(Color(0x99808080).copy(alpha = ((t - 0.35f) / 0.2f).coerceIn(0f, 1f) * 0.6f))
                val red = Color(0xFFFF0000).copy(alpha = 0.35f + 0.6f * k)
                val c = Offset(size.width / 2, size.height / 2)
                rotate(spin, c) {
                    scale(scale, c) {
                        drawLine(red, Offset.Zero, Offset(size.width, size.height), 8f / scale * 1.5f)
                        drawLine(red, Offset(size.width, 0f), Offset(0f, size.height), 8f / scale * 1.5f)
                    }
                }
            } else if (t > 0f) {
                // Flash over the picture, then shards flying out and fading.
                if (t < 0.45f) drawRect(Color.White.copy(alpha = (if (t < 0.3f) t / 0.3f else (0.45f - t) / 0.15f).coerceIn(0f, 1f) * 0.8f))
                if (t >= 0.3f) {
                    val q = (t - 0.3f) / 0.7f
                    val c = Offset(size.width / 2, size.height / 2)
                    val px = size.width / 16
                    shards.forEach { (ang, speed, slot, sz) ->
                        val d = q * speed * size.width * 0.75f
                        val pos = c + Offset(kotlin.math.cos(ang) * d, kotlin.math.sin(ang) * d + q * q * size.height * 0.3f)
                        val s = px * sz * (1f - q * 0.5f)
                        drawRect(Color(0xFF000000 or palette.colors[slot.toInt()].toLong()).copy(alpha = 1f - q), pos - Offset(s / 2, s / 2), androidx.compose.ui.geometry.Size(s, s))
                    }
                }
            }
        }) {
    Box(Modifier
        .graphicsLayer { if (!stamp) { val sc = if (t < 0.3f) 1f else (1f - (t - 0.3f) / 0.2f).coerceIn(0f, 1f); scaleX = sc; scaleY = sc; alpha = sc } }
        .graphicsLayer { if (picked) { scaleX = 0.86f; scaleY = 0.86f } }
        .clip(pxShape(6.dp)).border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp))
        .combinedClickable(onLongClickLabel = onLongClick?.let { "Select" }, onLongClick = onLongClick, onClick = onClick)) {
        Image(
            bmp, p.title,
            modifier = Modifier.fillMaxWidth().aspectRatio(128f / 112f)
                .drawWithContent {
                    drawContent()
                    if (p.deleted) {
                        val red = Color(0xC0FF0000)
                        drawLine(red, Offset.Zero, Offset(size.width, size.height), 6f)
                        drawLine(red, Offset(0f, size.height), Offset(size.width, 0f), 6f)
                    }
                },
            contentScale = ContentScale.FillBounds,
            filterQuality = FilterQuality.None,
        )
        Text(
            "%02d".format(p.index + 1),
            color = Color.White, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomEnd).background(Color(0x99000000)).padding(horizontal = 4.dp),
        )
    }
    // Picked: a ring and a check badge in the theme's colours, so it shows in every palette.
    if (picked) {
        Box(Modifier.matchParentSize().border(3.dp, MaterialTheme.colorScheme.primary, pxShape(6.dp)))
        Box(Modifier.align(Alignment.TopStart).padding(4.dp).size(22.dp).clip(pxShape(11.dp))
            .background(MaterialTheme.colorScheme.primary).border(2.dp, MaterialTheme.colorScheme.onPrimary, pxShape(11.dp)),
            contentAlignment = Alignment.Center) {
            Text("✓", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium)
        }
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoDialog(vm: CamViewModel, p: CameraSave.Photo, around: List<CameraSave.Photo>, onGo: (CameraSave.Photo) -> Unit, onPrint: () -> Unit, onEditBorder: () -> Unit, onRecover: () -> Unit, onForget: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // The LCD look takes a moment to draw, so the preview is made off the main thread.
    // Drawn at the save size, so zooming in shows exactly what gets saved, dot grid and all.
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, p, vm.palette, vm.scale, vm.frame, vm.customFrame, vm.frameSpec, vm.lcd) {
        value = withContext(Dispatchers.Default) { vm.exportBitmap(p).asImageBitmap() }
    }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Card(Modifier.fillMaxWidth(0.94f)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val at = around.indexOfFirst { it.index == p.index }
                fun go(d: Int) { around.getOrNull(at + d)?.let { vm.sfx(Sfx.SWISH); onGo(it) } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.title + if (p.deleted) " (deleted)" else "", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (at >= 0 && around.size > 1) {
                        TextButton(shape = btnShape(), enabled = at > 0, onClick = { go(-1) }) { Text("‹") }
                        Text("${at + 1} / ${around.size}", style = MaterialTheme.typography.bodySmall)
                        TextButton(shape = btnShape(), enabled = at < around.size - 1, onClick = { go(1) }) { Text("›") }
                    }
                }
                val b = bmp
                if (b == null) Box(Modifier.fillMaxWidth().aspectRatio(160f / 144f), contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxWidth(0.6f)) { PxProgress(null) }
                } else ZoomImage(b, "${p.title}. Pinch or double-tap to zoom, swipe for the next photo.", Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height), key = p,
                    onSwipe = { d -> go(d) })
                // Quick screen-effect controls: changes show in the picture right away.
                val l = vm.lcd
                var palettes by remember { mutableStateOf(false) }
                if (palettes) PaletteStrip(vm)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PxChip(palettes, { vm.sfx(Sfx.CLICK); palettes = !palettes }, { Text("Palette: ${vm.palette.short}") })
                    PxChip(l.enabled, { vm.updateLcd(l.copy(enabled = !l.enabled)) }, { Text("Screen") })
                    if (l.enabled) {
                        PxChip(l.shadow > 0, { vm.updateLcd(l.copy(shadow = (l.shadow + 1) % 3)) },
                            { Text(listOf("No shadow", "Soft shadow", "Strong shadow")[l.shadow]) })
                        PxChip(l.boldGrid, { vm.updateLcd(l.copy(boldGrid = !l.boldGrid)) }, { Text("Bold grid") })
                        PxChip(l.grain, { vm.updateLcd(l.copy(grain = !l.grain)) }, { Text("Grain") })
                        PxChip(l.bezel, { vm.updateLcd(l.copy(bezel = !l.bezel)) }, { Text("Edge shade") })
                    }
                    // Frame: tap to step through them (My frame image only once one is picked in Settings).
                    PxChip(vm.frame != FrameMode.NONE, {
                        val modes = FrameMode.entries.filter { it != FrameMode.CUSTOM || vm.customFrame != null }
                        vm.sfx(Sfx.CLICK); vm.updateFrame(modes[(modes.indexOf(vm.frame) + 1) % modes.size])
                    }, { Text(vm.frame.label) })
                    // The border editor opens on top, so the photo behind it shows each change.
                    if (vm.frame == FrameMode.MADE) PxChip(false, { vm.sfx(Sfx.CLICK); onEditBorder() }, { Text("Edit border") })
                }
                if (p.deleted) {
                    Text("Deleted on the camera, but still there until you take new pictures.", style = MaterialTheme.typography.bodySmall)
                    if (p.slot >= 0) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(shape = btnShape(), enabled = vm.readerPresent && vm.busy == null, onClick = onRecover) { GbIcon(Icons.Default.Restore); Text("Recover") }
                        OutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.readerPresent && vm.busy == null, onClick = onForget,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete forever…") }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(shape = btnShape(), onClick = { vm.savePhoto(p) }) { GbIcon(Icons.Default.Download); Text("Save") }
                    OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = {
                        val f = Storage.shareFile(context, vm.exportBitmap(p), p.fileStem)
                        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
                        context.startActivity(Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                    }) { GbIcon(Icons.Default.Share); Text("Share") }
                    OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onPrint) { GbIcon(Icons.Default.Print); Text("Print") }
                    TextButton(shape = btnShape(), onClick = onDismiss) { Text("Close") }
                }
                val sc = if (vm.lcd.enabled) maxOf(vm.scale, LcdSpec.MIN_SCALE) else vm.scale
                Text("Saves at $sc×, ${if (vm.frame == FrameMode.NONE || p.index == CameraSave.LAST_SEEN) "no frame" else vm.frame.label}${if (vm.lcd.enabled) ", Game Boy screen" else ""}.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ColorDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    var r by remember { mutableFloatStateOf(((initial shr 16) and 0xFF).toFloat()) }
    var g by remember { mutableFloatStateOf(((initial shr 8) and 0xFF).toFloat()) }
    var b by remember { mutableFloatStateOf((initial and 0xFF).toFloat()) }
    val rgb = (r.toInt() shl 16) or (g.toInt() shl 8) or b.toInt()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom color") },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(48.dp).clip(pxShape(8.dp)).background(Color(0xFF000000 or rgb.toLong())))
                Text("#%06X".format(rgb), Modifier.padding(vertical = 8.dp))
                listOf(Triple("R", r) { v: Float -> r = v }, Triple("G", g) { v: Float -> g = v }, Triple("B", b) { v: Float -> b = v })
                    .forEach { (label, value, set) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.width(20.dp))
                            Slider(value, set, valueRange = 0f..255f, modifier = Modifier.weight(1f))
                        }
                    }
                Text("Saved as your Custom palette.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(shape = btnShape(), onClick = { onPick(rgb) }) { Text("Use") } },
        dismissButton = { TextButton(shape = btnShape(), onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Make your own 160×144 border: background, pattern, outline and pixel text above and below the photo. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BorderEditor(vm: CamViewModel, onDismiss: () -> Unit) {
    var spec by remember { mutableStateOf(vm.frameSpec) }
    val focus = LocalFocusManager.current
    val sample = remember(vm.save) {
        vm.save?.photos?.firstOrNull { !it.deleted && !it.empty } ?: vm.save?.gameFace
    }
    val preview = remember(spec, vm.palette, sample) {
        val frame = PhotoRenderer.madeFrame(spec, vm.palette)
        if (sample != null) PhotoRenderer.export(sample, vm.palette, 1, FrameMode.MADE, null, null, spec) else frame.also {
            // No photo loaded: show the window as a mid-grey checker so the border is easy to judge.
            for (y in 16 until 128) for (x in 16 until 144) it.setPixel(x, y, vm.palette.argb(if (((x / 8) + (y / 8)) % 2 == 0) 1 else 2))
        }
    }.asImageBitmap()

    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Card(Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.92f)) {
            Column(Modifier.padding(16.dp)) {
                Text("My border", style = MaterialTheme.typography.titleLarge)
                Image(
                    preview, "Border preview",
                    modifier = Modifier.padding(vertical = 8.dp).fillMaxWidth(0.62f).align(Alignment.CenterHorizontally).aspectRatio(160f / 144f),
                    contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None,
                )
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val max = FrameSpec.maxChars(spec.bigText)
                    OutlinedTextField(
                        spec.top, { spec = spec.copy(top = it.replace("\n", "").take(max)) },
                        label = { Text("Text above the photo") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }), modifier = Modifier.fillMaxWidth(),
                        supportingText = { Text("${spec.top.length}/$max") },
                    )
                    OutlinedTextField(
                        spec.bottom, { spec = spec.copy(bottom = it.replace("\n", "").take(max)) },
                        label = { Text("Text below the photo") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }), modifier = Modifier.fillMaxWidth(),
                        supportingText = { Text("${spec.bottom.length}/$max") },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Add:", style = MaterialTheme.typography.bodySmall)
                        PixelFont.symbols.forEach { c ->
                            TextButton(shape = btnShape(), onClick = { if (spec.bottom.length < max) spec = spec.copy(bottom = spec.bottom + c) }) { Text("$c below") }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PxSwitch(spec.bigText, { big ->
                            val m = FrameSpec.maxChars(big)
                            spec = spec.copy(bigText = big, top = spec.top.take(m), bottom = spec.bottom.take(m))
                        })
                        Text("Big text", Modifier.padding(start = 8.dp))
                    }
                    SlotPicker("Text color", spec.textColor, vm.palette) { spec = spec.copy(textColor = it) }
                    SlotPicker("Border color", spec.border, vm.palette) { spec = spec.copy(border = it) }
                    Text("Pattern", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FramePattern.entries.forEach { p ->
                            PxChip(spec.pattern == p, { spec = spec.copy(pattern = p) }, label = { Text(p.label) })
                        }
                    }
                    if (spec.pattern != FramePattern.NONE) {
                        SlotPicker("Pattern color", spec.patternColor, vm.palette) { spec = spec.copy(patternColor = it) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PxSwitch(spec.outline, { spec = spec.copy(outline = it) })
                        Text("Line around the photo", Modifier.padding(start = 8.dp))
                    }
                    if (spec.outline) SlotPicker("Line color", spec.outlineColor, vm.palette) { spec = spec.copy(outlineColor = it) }
                    Text("Colors come from the palette you pick, so the border changes with it.", style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(shape = btnShape(), onClick = { spec = FrameSpec() }) { Text("Reset") }
                    Spacer(Modifier.weight(1f))
                    TextButton(shape = btnShape(), onClick = onDismiss) { Text("Cancel") }
                    Button(shape = btnShape(), onClick = { vm.updateFrameSpec(spec); onDismiss() }) { Text("Use border") }
                }
            }
        }
    }
}

@Composable
private fun SlotPicker(label: String, selected: Int, palette: Palette, onPick: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(110.dp))
        palette.colors.forEachIndexed { i, c ->
            Box(
                Modifier.padding(end = 8.dp).size(36.dp).clip(pxShape(8.dp))
                    .background(Color(0xFF000000 or c.toLong()))
                    .border(
                        if (i == selected) 3.dp else 1.dp,
                        if (i == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        pxShape(8.dp),
                    )
                    .clickable { onPick(i) },
            )
        }
    }
}

/** The app name drawn with the pixel font, for the Game Boy look. */
@Composable
private fun PixelTitle(text: String, palette: Palette) {
    val bmp = remember(text, palette) {
        val w = PixelFont.width(text, 1) + 2
        val px = IntArray(w * 9)
        PixelFont.draw(text, 1, 1, 1) { x, y -> px[y * w + x] = palette.argb(0) }
        android.graphics.Bitmap.createBitmap(px, w, 9, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Image(bmp, text, Modifier.height(27.dp).aspectRatio(bmp.width / 9f), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None)
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrintDialog(vm: CamViewModel, photos: List<CameraSave.Photo>, onManage: () -> Unit, onDismiss: () -> Unit) {
    var chosen by remember { mutableStateOf(vm.printers.firstOrNull()?.id) }
    var pickSize by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.sfx(Sfx.OPEN) }
    val printer = vm.printers.firstOrNull { it.id == chosen } ?: vm.printers.firstOrNull()
    val first = photos.firstOrNull()
    // Ask the printer what's loaded and select it, so the size is right without picking it by hand.
    var detecting by remember { mutableStateOf(false) }
    var detected by remember { mutableStateOf<MediaDetect.Result?>(null) }
    LaunchedEffect(printer?.id) {
        detected = null
        val p = printer ?: return@LaunchedEffect
        if (p.model == PrinterModel.EPSON) return@LaunchedEffect
        detecting = true
        val r = vm.detectMedia(p)
        detecting = false
        detected = r
        if (r?.media != null) vm.sfx(Sfx.DETECTED)
        r?.media?.let { m -> vm.printers.firstOrNull { it.id == p.id }?.takeIf { it.mediaId != m.id }?.let { vm.savePrinter(it.copy(mediaId = m.id)) } }
    }
    val preview by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, first, printer?.media, vm.printDarkness, vm.printGrid, vm.printFill, vm.printSmooth, vm.lcd, vm.frame, vm.frameSpec, vm.customFrame) {
        value = if (first == null || printer == null) null else withContext(Dispatchers.Default) { dotsBitmap(vm.printPreview(first, printer.media)) }
    }
    AlertDialog(
        onDismissRequest = { vm.sfx(Sfx.CLOSE); onDismiss() },
        title = { Text(if (photos.size == 1) "Print ${photos[0].title}" else "Print ${photos.size} photos") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (vm.printers.isEmpty()) {
                    Text("No printer yet. Add your Brother label printer or Epson receipt printer first, on Wi-Fi or plugged in by USB.")
                    OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onManage) { Text("Find printers…") }
                    return@Column
                }
                // One line per choice; the full lists only open when asked for.
                if (vm.printers.size == 1) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(printer?.let { printerName(vm, it) } ?: "", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    TextButton(shape = btnShape(), onClick = onManage) { Text("Printers…") }
                } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.printers.forEach { p -> PxChip(p.id == printer?.id, { chosen = p.id }, { Text(printerName(vm, p)) }) }
                    AssistChip(onClick = onManage, label = { Text("Printers…") }, border = if (LocalGbLook.current) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else AssistChipDefaults.assistChipBorder(true))
                }
                if (printer != null) {
                    val d = detected
                    val epson = printer.model == PrinterModel.EPSON
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(printer.media.label, style = MaterialTheme.typography.titleSmall)
                            if (!epson) Text(
                                when {
                                    detecting -> "Checking the printer…"
                                    d == null -> "Couldn't check the printer"
                                    d.media?.id == printer.media.id -> "Detected in the printer"
                                    d.media != null -> "Printer has ${d.media.label}"
                                    else -> "Printer has \"${d.reported}\": pick the closest size"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(shape = btnShape(), onClick = { pickSize = !pickSize }) { Text(if (pickSize) "Done" else "Change") }
                    }
                    if (pickSize) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        printer.model.media.forEach { m ->
                            PxChip(m.id == printer.media.id, { vm.sfx(Sfx.CLICK); vm.savePrinter(printer.copy(mediaId = m.id)); pickSize = false }, { Text(m.label) })
                        }
                    }
                    val b = preview
                    Box(Modifier.fillMaxWidth().background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline).padding(8.dp), contentAlignment = Alignment.Center) {
                        if (b == null) Box(Modifier.fillMaxWidth(0.6f).height(40.dp), contentAlignment = Alignment.Center) { PxProgress(null) }
                        else ZoomImage(b, "Print preview. Pinch or double-tap to zoom.", Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height))
                    }
                    Text("Darkness", style = MaterialTheme.typography.titleSmall)
                    PxSteps(vm.printDarkness, PrintJobs.DARKNESS_STEPS) { vm.updatePrintDarkness(it) }
                    Text("Labels print a bit darker than the preview: go lighter if the middle shades fill in.", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Smooth", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        PxSwitch(vm.printSmooth, { vm.updatePrintSmooth(it) })
                    }
                    Text(if (vm.printSmooth) "Prints the Game Boy screen look in fine dots. Shadow prints darker, so try a lower darkness."
                        else "Each pixel as a block of dots, like the Game Boy Printer.", style = MaterialTheme.typography.bodySmall)
                    // The same effect switches as the photo viewer; the print preview above follows them.
                    if (vm.printSmooth) {
                        val l = vm.lcd
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            PxChip(l.shadow > 0, { vm.updateLcd(l.copy(enabled = true, shadow = (l.shadow + 1) % 3)) },
                                { Text(listOf("No shadow", "Soft shadow", "Strong shadow")[l.shadow]) })
                            PxChip(l.boldGrid, { vm.updateLcd(l.copy(enabled = true, boldGrid = !l.boldGrid)) }, { Text("Bold grid") })
                            PxChip(l.grain, { vm.updateLcd(l.copy(enabled = true, grain = !l.grain)) }, { Text("Grain") })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Fill width", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        PxSwitch(vm.printFill, { vm.updatePrintFill(it) })
                    }
                    Text(if (vm.printSmooth) "Crops the empty white at the sides so the picture reaches the edge the printer can print."
                        else "Bigger even pixels to the edge the printer can reach, trimming the outer edge of the border. Needs a frame.", style = MaterialTheme.typography.bodySmall)
                    if (!vm.printSmooth && PrintJobs.gridFits(printer.media)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Grid", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            PxSwitch(vm.printGrid, { vm.updatePrintGrid(it) })
                        }
                        Text("White lines between pixels, like the Game Boy screen.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            Button(shape = btnShape(), enabled = printer != null && vm.busy == null, onClick = { printer?.let { vm.print(photos, it) }; onDismiss() }) { Text("Print") }
        },
        dismissButton = { TextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onDismiss() }) { Text("Cancel") } },
    )
}

private fun printerName(vm: CamViewModel, p: SavedPrinter): String = when {
    vm.printers.count { it.model == p.model } <= 1 -> p.model.label
    p.isUsb -> "${p.model.label} (USB)"
    else -> "${p.model.label} (${p.serviceName ?: p.host})"
}

private fun dotsBitmap(d: Dots): androidx.compose.ui.graphics.ImageBitmap {
    val px = IntArray(d.w * d.h) { if (d.ink[it]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return android.graphics.Bitmap.createBitmap(px, d.w, d.h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrintersDialog(vm: CamViewModel, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { vm.sfx(Sfx.OPEN) }
    DisposableEffect(Unit) { vm.startDiscovery(); onDispose { vm.stopDiscovery() } }
    var manualHost by remember { mutableStateOf("") }
    var manualModel by remember { mutableStateOf(PrinterModel.QL) }
    val focus = LocalFocusManager.current
    AlertDialog(
        onDismissRequest = { vm.sfx(Sfx.CLOSE); onDismiss() },
        title = { Text("Printers") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (vm.printers.isNotEmpty()) {
                    Text("Added", style = MaterialTheme.typography.titleSmall)
                    vm.printers.forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.model.label)
                                Text(when {
                                    p.isUsb -> "USB"
                                    p.serviceName != null -> "Found by name, last at ${p.host}"
                                    else -> "${p.host}:${p.port}"
                                }, style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(shape = btnShape(), onClick = { vm.removePrinter(p) }) { Text("Remove") }
                        }
                    }
                    HorizontalDivider()
                }
                val context = LocalContext.current
                var usbList by remember { mutableStateOf(UsbPrinter.connected(context)) }
                LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); usbList = UsbPrinter.connected(context) } }
                val freshUsb = usbList.filter { (d, _) -> vm.printers.none { it.serviceName == UsbPrinter.key(d) } }
                if (freshUsb.isNotEmpty()) {
                    Text("Plugged in by USB", style = MaterialTheme.typography.titleSmall)
                    freshUsb.forEach { (d, m) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m?.label ?: UsbPrinter.name(d))
                                Text(if (m == null) "Not a printer CamDump knows" else "USB", style = MaterialTheme.typography.bodySmall)
                            }
                            m?.let { model ->
                                Button(shape = btnShape(), onClick = { vm.addPrinter(SavedPrinter(model, UsbPrinter.key(d), "usb", 0, model.media.first().id)) }) { Text("Add") }
                            }
                        }
                    }
                    HorizontalDivider()
                }
                Text("On this Wi-Fi", style = MaterialTheme.typography.titleSmall)
                val fresh = vm.found.filter { f -> vm.printers.none { it.serviceName == f.serviceName } }
                if (fresh.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.width(80.dp)) { PxProgress(null) }
                    Text("Looking for printers…", style = MaterialTheme.typography.bodySmall)
                }
                fresh.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.model?.label ?: f.serviceName)
                            Text(if (f.model == null) "Not a printer CamDump knows" else f.host, style = MaterialTheme.typography.bodySmall)
                        }
                        f.model?.let { m ->
                            Button(shape = btnShape(), onClick = { vm.addPrinter(SavedPrinter(m, f.serviceName, f.host, f.port, m.media.first().id)) }) { Text("Add") }
                        }
                    }
                }
                HorizontalDivider()
                Text("Add by address", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrinterModel.entries.forEach { m -> PxChip(manualModel == m, { manualModel = m }, { Text(m.label) }) }
                }
                OutlinedTextField(
                    manualHost, { manualHost = it.trim() }, label = { Text("IP address") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = manualHost.isNotBlank(), onClick = {
                    val (h, port) = manualHost.split(":").let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 9100) }
                    vm.addPrinter(SavedPrinter(manualModel, null, h, port, manualModel.media.first().id)); manualHost = ""
                }) { Text("Add printer") }
                Text("Printers found on the Wi-Fi are remembered by name, so they keep working when their IP address changes.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onDismiss() }) { Text("Done") } },
    )
}


@Composable
private fun UpdateCard(r: Release, progress: Float?, onUpdate: () -> Unit, onLater: () -> Unit) {
    AppCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("New version ${r.version}", style = MaterialTheme.typography.titleMedium)
            if (r.notes.isNotBlank()) Text(r.notes, style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (progress != null) PxProgress(progress)
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(shape = btnShape(), onClick = onUpdate) { GbIcon(Icons.Default.SystemUpdate); Text("Update") }
                TextButton(shape = btnShape(), onClick = onLater) { Text("Later") }
            }
        }
    }
}

/**
 * An image you can pinch or double-tap to zoom and drag around when zoomed. One finger at 1x is left alone, so a
 * scrolling dialog around it still scrolls. Pixel-sharp once zoomed past 1 bitmap pixel per screen pixel.
 */
@Composable
private fun ZoomImage(b: androidx.compose.ui.graphics.ImageBitmap, description: String, modifier: Modifier, key: Any? = null, onSwipe: ((Int) -> Unit)? = null) {
    var zoom by remember(key, b.width, b.height) { mutableStateOf(1f) }
    var pan by remember(key, b.width, b.height) { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(modifier.clipToBounds()) {
        val boxW = constraints.maxWidth.toFloat(); val boxH = constraints.maxHeight.toFloat()
        fun clampPan(o: Offset, z: Float) = Offset(
            o.x.coerceIn(-boxW * (z - 1) / 2, boxW * (z - 1) / 2),
            o.y.coerceIn(-boxH * (z - 1) / 2, boxH * (z - 1) / 2))
        Image(
            b, description,
            modifier = Modifier.fillMaxSize()
                .pointerInput(key) { detectTapGestures(onDoubleTap = { zoom = if (zoom > 1f) 1f else 3f; pan = Offset.Zero }) }
                .pointerInput(key) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        // Not zoomed in: a sideways swipe goes to the next or previous photo.
                        var swipe = 0f; var pinched = false
                        do {
                            val event = awaitPointerEvent()
                            val pinching = event.changes.count { it.pressed } >= 2
                            if (pinching) pinched = true
                            if (pinching || zoom > 1f) {
                                zoom = (zoom * event.calculateZoom()).coerceIn(1f, 8f)
                                pan = clampPan(pan + event.calculatePan(), zoom)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else swipe += event.calculatePan().x
                        } while (event.changes.any { it.pressed })
                        if (onSwipe != null && !pinched && zoom <= 1f && abs(swipe) > boxW * 0.2f) onSwipe(if (swipe < 0) 1 else -1)
                    }
                }
                .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y },
            contentScale = ContentScale.FillBounds,
            filterQuality = if (zoom * boxW >= b.width) FilterQuality.None else FilterQuality.Medium,
        )
    }
}

/** One shockwave going out from a hit photo. */
private class Wave(val center: Offset, val start: Long, val strength: Float)
private const val WAVE_LIFE_NS = 1_100_000_000L
/** How fast a shockwave crosses the grid, in dp per second. */
private const val WAVE_SPEED_DP = 2200f

/**
 * One album slot while the camera is being read: an empty frame until the photo has come off the cart, then the
 * chosen entrance. Pixels lays the tiles down in the order the data arrived, Tetris drops the tile rows onto a
 * stack from the bottom up, Shuffle slides scattered tiles home, Pop springs the whole photo in.
 */
@Composable
private fun LiveThumb(index: Int, p: CameraSave.Photo?, palette: Palette, effect: LoadEffect, sound: (Sfx?, Float) -> Unit, onOpen: (CameraSave.Photo) -> Unit = {}) {
    var landed by remember(index) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().aspectRatio(128f / 112f).clip(pxShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
        .then(if (p != null && landed) Modifier.clickable { onOpen(p) } else Modifier)) {
        if (p != null) {
            val bmp = remember(p, palette) { PhotoRenderer.render(p, palette).asImageBitmap() }
            val a = remember(index) { androidx.compose.animation.core.Animatable(0f) }
            val scatter = remember(index) {
                val r = java.util.Random(index * 104729L)
                FloatArray(224 * 3) { if (it % 3 == 2) r.nextFloat() * 0.4f else r.nextFloat() }
            }
            LaunchedEffect(index) {
                var step = -1
                a.animateTo(1f, androidx.compose.animation.core.tween(LOAD_FX_MS.toInt(), easing = androidx.compose.animation.core.LinearEasing)) {
                    when (effect) {
                        // A tick per tile row, climbing as the photo fills in.
                        LoadEffect.PIXELS -> { val row = (value * 14).toInt(); if (row != step && row < 14) { step = row; sound(null, row / 13f) } }
                        // A thunk each time a row lands.
                        LoadEffect.TETRIS -> { val landed = (0 until 14).count { k -> tetrisFall(value, k) >= 1f }; if (landed != step && landed > 0) { step = landed; sound(Sfx.LAND, 0f) } }
                        LoadEffect.SHUFFLE -> if (step < 0) { step = 0; sound(Sfx.SWISH, 0f) }
                        LoadEffect.OFF -> {}
                    }
                }
                sound(Sfx.POP, 0f)
                landed = true
            }
            Canvas(Modifier.matchParentSize()) {
                val v = a.value
                val cw = size.width / 16f; val ch = size.height / 14f
                fun tile(tx: Int, ty: Int, x: Float, y: Float) {
                    val x0 = x.roundToInt(); val y0 = y.roundToInt()
                    drawImage(bmp, IntOffset(tx * 8, ty * 8), IntSize(8, 8), IntOffset(x0, y0),
                        IntSize((x + cw).roundToInt() - x0, (y + ch).roundToInt() - y0), filterQuality = FilterQuality.None)
                }
                when (effect) {
                    LoadEffect.PIXELS -> {
                        val shown = (v * 224).toInt().coerceAtMost(224)
                        for (i in 0 until shown) tile(i % 16, i / 16, i % 16 * cw, i / 16 * ch)
                        // The newest tiles glow for a moment, and a bright cursor sits where the next one goes.
                        for (i in maxOf(0, shown - 16) until shown) {
                            drawRect(Color.White.copy(alpha = 0.5f * (1f - (shown - i) / 16f)), Offset(i % 16 * cw, i / 16 * ch), Size(cw, ch))
                        }
                        if (shown < 224) drawRect(Color.White, Offset(shown % 16 * cw, shown / 16 * ch), Size(cw, ch))
                    }
                    LoadEffect.TETRIS -> for (k in 0 until 14) {
                        val f = tetrisFall(v, k)
                        if (f <= 0f) continue
                        val row = 13 - k
                        val y = row * ch - (1f - f * f) * (row * ch + ch)
                        for (tx in 0 until 16) tile(tx, row, tx * cw, y)
                    }
                    LoadEffect.SHUFFLE -> for (i in 0 until 224) {
                        val q = ((v - scatter[i * 3 + 2]) / 0.6f).coerceIn(0f, 1f)
                        val e = 1f - (1f - q) * (1f - q) * (1f - q)
                        val tx = i % 16; val ty = i / 16
                        tile(tx, ty, (scatter[i * 3] * 15f + (tx - scatter[i * 3] * 15f) * e) * cw, (scatter[i * 3 + 1] * 13f + (ty - scatter[i * 3 + 1] * 13f) * e) * ch)
                    }
                    LoadEffect.OFF -> {
                        val t = (v * 2f).coerceAtMost(1f) - 1f
                        val s = 1f + 2.70158f * t * t * t + 1.70158f * t * t // spring past full size, then settle
                        scale(s.coerceAtLeast(0.01f), Offset(size.width / 2, size.height / 2)) {
                            drawImage(bmp, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.None)
                        }
                    }
                }
            }
        }
        Text("%02d".format(index + 1), color = Color.White, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomEnd).background(Color(0x99000000)).padding(horizontal = 4.dp))
    }
}

/** How far row [k] (0 = bottom row) has fallen at [v]: rows drop one after another and land, bottom first. */
private fun tetrisFall(v: Float, k: Int): Float {
    val fall = 0.22f
    return ((v - k * (1f - fall) / 13f) / fall).coerceIn(0f, 1f)
}
