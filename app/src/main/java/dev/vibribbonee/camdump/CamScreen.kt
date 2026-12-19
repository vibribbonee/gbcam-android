package dev.vibribbonee.camdump

import android.content.Intent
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
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val updater = remember { Updater.get(context) }
    val update by updater.status.collectAsState()
    var updateLater by remember { mutableStateOf(false) }
    LaunchedEffect(update.message) { update.message?.let { snackbar.showSnackbar(it, withDismissAction = true) } }

    val openSav = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openSaveFile) }
    val restoreSav = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { confirm = ConfirmAction.Restore(it) }
    }
    val pickFrame = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { it?.let(vm::setCustomFrame) }

    LaunchedEffect(vm.message) {
        vm.message?.let { snackbar.showSnackbar(it, withDismissAction = true); vm.message = null }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { if (vm.gbTheme) PixelTitle("CamDump", vm.palette) else Text("CamDump") },
                colors = if (vm.gbTheme) TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary, actionIconContentColor = MaterialTheme.colorScheme.onPrimary)
                    else TopAppBarDefaults.topAppBarColors(),
                actions = {
                    if (LocalGbLook.current) TextButton(shape = btnShape(), onClick = { menu = true }) { Text("MENU", color = MaterialTheme.colorScheme.onPrimary) }
                    else IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Open .sav file…") }, { menu = false; openSav.launch(arrayOf("*/*")) },
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.FolderOpen, null) }))
                        DropdownMenuItem({ Text("Save .sav file") }, { menu = false; vm.exportSav() }, enabled = vm.save != null,
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.SaveAlt, null) }))
                        DropdownMenuItem({ Text("Print all photos…") }, { menu = false; printing = vm.bulkPhotos() }, enabled = vm.save != null,
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.Print, null) }))
                        DropdownMenuItem({ Text("Printers…") }, { menu = false; managePrinters = true },
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.Settings, null) }))
                        DropdownMenuItem({ Text("Check for updates (v${updater.installed})") }, { menu = false; updater.check() },
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.SystemUpdate, null) }))
                        HorizontalDivider()
                        DropdownMenuItem({ Text("Delete all photos on camera…") }, { menu = false; confirm = ConfirmAction.DeletePhotos },
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.DeleteSweep, null) }))
                        DropdownMenuItem({ Text("Erase all save data…") }, { menu = false; confirm = ConfirmAction.EraseAll },
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.DeleteForever, null) }))
                        DropdownMenuItem({ Text("Write .sav to camera…") }, { menu = false; restoreSav.launch(arrayOf("*/*")) },
                            leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.Upload, null) }))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        val save = vm.save
        val shown = save?.photos?.filter { vm.showDeleted || !it.deleted } ?: emptyList()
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
            item(span = { GridItemSpan(maxLineSpan) }) { OptionsCard(vm, onEditColor = { editColor = it }, onPickFrame = { pickFrame.launch("image/*") }, onEditBorder = { editBorder = true }) }

            if (save != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Album", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            Text("${save.activeCount}/30 · ${vm.saveSource}", style = MaterialTheme.typography.bodySmall)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PxCheckbox(vm.showDeleted, { vm.toggleShowDeleted() })
                            Text("Show deleted photos", Modifier.clickable { vm.toggleShowDeleted() })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilledTonalButton(shape = btnShape(), border = pxBorder(), onClick = vm::saveAll, enabled = vm.busy == null) {
                                GbIcon(Icons.Default.Collections); Text("Save all")
                            }
                            Spacer(Modifier.width(6.dp))
                            FilledTonalButton(shape = btnShape(), border = pxBorder(), onClick = {
                                scope.launch {
                                    val uris = vm.shareAllUris() ?: return@launch
                                    context.startActivity(Intent.createChooser(
                                        Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/png")
                                            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                                }
                            }, enabled = vm.busy == null) { GbIcon(Icons.Default.Share); Text("Share all") }
                        }
                    }
                }
                if (shown.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("No photos on the camera.", Modifier.padding(vertical = 24.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                items(shown, key = { it.index }) { p ->
                    val canDelete = !p.deleted && p.slot >= 0 && vm.readerPresent && vm.busy == null
                    Thumb(p, vm.palette, onLongClick = if (canDelete) ({ vm.sfx(Sfx.CLICK); confirm = ConfirmAction.DeleteOne(p) }) else null) {
                        vm.sfx(Sfx.CLICK); viewing = p
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { viewing = save.gameFace }) { Text("Game Face") }
                        OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { viewing = save.lastSeen }) { Text("Last Seen Image") }
                    }
                }
            }
        }
    }

    viewing?.let { PhotoDialog(vm, it, onPrint = { printing = listOf(it) }) { viewing = null } }
    printing?.let { list -> PrintDialog(vm, list, onManage = { managePrinters = true }) { printing = null } }
    if (managePrinters) PrintersDialog(vm) { managePrinters = false }
    if (editBorder) BorderEditor(vm) { editBorder = false }
    editColor?.let { slot -> ColorDialog(vm.palette.colors[slot], onDismiss = { editColor = null }) { vm.setCustomColor(slot, it); editColor = null } }
    confirm?.let { action ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            icon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.Warning, null) }),
            title = { Text(action.title) },
            text = { Text(action.text) },
            confirmButton = {
                Button(shape = btnShape(), onClick = {
                    confirm = null
                    when (action) {
                        ConfirmAction.DeletePhotos -> vm.deleteAllPhotos()
                        is ConfirmAction.DeleteOne -> vm.deletePhoto(action.photo)
                        ConfirmAction.EraseAll -> vm.eraseEverything()
                        is ConfirmAction.Restore -> vm.restoreSave(action.uri)
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(action.button) }
            },
            dismissButton = { TextButton(shape = btnShape(), onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

private sealed class ConfirmAction(val title: String, val text: String, val button: String) {
    data object DeletePhotos : ConfirmAction(
        "Delete all photos?",
        "All 30 photo slots on the camera are marked free, so you can take new pictures. Your Game Face and settings stay.\n\nCamDump saves a full backup to Download/CamDump first.",
        "Delete photos",
    )
    class DeleteOne(val photo: CameraSave.Photo) : ConfirmAction(
        "Delete ${photo.title}?",
        "It's removed from the camera, like deleting it on the camera itself, and the photos after it move up one.\n\nCamDump saves a full backup to Download/CamDump first.",
        "Delete",
    )
    data object EraseAll : ConfirmAction(
        "Erase all save data?",
        "Everything on the camera is wiped: photos, Game Face, settings and scores, like FlashGBX's \"Erase cartridge save data\".\n\nCamDump saves a full backup to Download/CamDump first.",
        "Erase everything",
    )
    class Restore(val uri: android.net.Uri) : ConfirmAction(
        "Write this save to the camera?",
        "The camera's current save is replaced with the file you picked. CamDump backs the current one up to Download/CamDump first.",
        "Write",
    )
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
            val busy = vm.busy
            if (busy != null) {
                Text(busy, fontWeight = FontWeight.Medium)
                val p = vm.progress
                PxProgress(p)
            } else {
                Button(shape = btnShape(), onClick = vm::readCamera, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    GbIcon(Icons.Default.PhotoCamera); Text("Read photos from camera")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OptionsCard(vm: CamViewModel, onEditColor: (Int) -> Unit, onPickFrame: () -> Unit, onEditBorder: () -> Unit) {
    val context = LocalContext.current
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Color palette", style = MaterialTheme.typography.titleSmall)
            Text("${vm.palettes.size} palettes, swipe for more", style = MaterialTheme.typography.bodySmall)
            // Two rows that scroll sideways together.
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              vm.palettes.withIndex().chunked(2).forEach { pair ->
               Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (i, pal) ->
                    val sel = i == vm.paletteIndex
                    Column(
                        Modifier
                            .clip(pxShape(10.dp))
                            .border(if (sel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), pxShape(10.dp))
                            .clickable { vm.sfx(Sfx.CLICK); vm.selectPalette(i) }
                            .padding(8.dp)
                            .width(92.dp),
                    ) {
                        // Outlined so a swatch the same colour as the background still shows.
                        Row(Modifier.fillMaxWidth().height(22.dp).clip(pxShape(4.dp)).border(1.dp, MaterialTheme.colorScheme.outline, pxShape(4.dp))) {
                            pal.colors.forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF000000 or c.toLong()))) }
                        }
                        Text(if (LocalGbLook.current) pal.short else pal.name, style = MaterialTheme.typography.labelSmall, maxLines = 2, minLines = 2, modifier = Modifier.padding(top = 4.dp))
                    }
                }
               }
              }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Edit colors:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 8.dp))
                vm.palette.colors.forEachIndexed { slot, c ->
                    Box(
                        Modifier.padding(end = 6.dp).size(32.dp).clip(pxShape(6.dp))
                            .background(Color(0xFF000000 or c.toLong()))
                            .border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp))
                            .clickable { onEditColor(slot) },
                    )
                }
            }

            Text("Saved picture scaling: ${vm.scale}× (${128 * vm.scale}×${112 * vm.scale})", style = MaterialTheme.typography.titleSmall)
            PxSteps(vm.scale, 10) { vm.updateScale(it) }

            LcdOptions(vm)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Game Boy look", style = MaterialTheme.typography.titleSmall)
                    Text("Colors the whole app with this palette", style = MaterialTheme.typography.bodySmall)
                }
                PxSwitch(vm.gbTheme, { vm.toggleGbTheme() })
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sound effects", style = MaterialTheme.typography.titleSmall)
                    Text("Little chiptune blips for taps, loading, saving and printing", style = MaterialTheme.typography.bodySmall)
                }
                PxSwitch(vm.sounds, { vm.toggleSounds() })
            }

            val updater = remember { Updater.get(context) }
            val auto by updater.automatic.collectAsState()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Look for updates", style = MaterialTheme.typography.titleSmall)
                    Text("Checks GitHub for a new version when you open CamDump", style = MaterialTheme.typography.bodySmall)
                }
                PxSwitch(auto, { updater.setAutomatic(it) })
            }

            Text("Frame", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FrameMode.entries.forEach { f ->
                    PxChip(vm.frame == f, { vm.sfx(Sfx.CLICK); if (f == FrameMode.CUSTOM && vm.customFrame == null) onPickFrame() else vm.updateFrame(f) },
                        label = { Text(f.label) },
                    )
                }
                if (vm.frame == FrameMode.CUSTOM) AssistChip(onClick = onPickFrame, label = { Text("Change…") }, border = if (LocalGbLook.current) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else AssistChipDefaults.assistChipBorder(true))
                if (vm.frame == FrameMode.MADE) AssistChip(onClick = onEditBorder, label = { Text("Edit border…") }, border = if (LocalGbLook.current) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else AssistChipDefaults.assistChipBorder(true),
                    leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.Edit, null, Modifier.size(18.dp)) }))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LcdOptions(vm: CamViewModel) {
    val l = vm.lcd
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Game Boy screen", style = MaterialTheme.typography.titleSmall)
            Text("Saved pictures look like the original Game Boy's screen: dot grid, shadow, grain", style = MaterialTheme.typography.bodySmall)
        }
        PxSwitch(l.enabled, { vm.updateLcd(l.copy(enabled = it)) })
    }
    if (!l.enabled) return
    if (vm.scale < LcdSpec.MIN_SCALE) Text("Saves at ${LcdSpec.MIN_SCALE}× or more so the dot grid shows.", style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("No shadow", "Soft shadow", "Strong shadow").forEachIndexed { i, name ->
            PxChip(l.shadow == i, { vm.updateLcd(l.copy(shadow = i)) }, { Text(name) })
        }
        PxChip(l.boldGrid, { vm.updateLcd(l.copy(boldGrid = !l.boldGrid)) }, { Text("Bold grid") })
        PxChip(l.grain, { vm.updateLcd(l.copy(grain = !l.grain)) }, { Text("Grain") })
        PxChip(l.bezel, { vm.updateLcd(l.copy(bezel = !l.bezel)) }, { Text("Edge shade") })
    }
}

@Composable
private fun Thumb(p: CameraSave.Photo, palette: Palette, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val bmp = remember(p, palette) { PhotoRenderer.render(p, palette).asImageBitmap() }
    Box(Modifier.clip(pxShape(6.dp)).border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp))
        .combinedClickable(onLongClickLabel = onLongClick?.let { "Delete from camera" }, onLongClick = onLongClick, onClick = onClick)) {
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoDialog(vm: CamViewModel, p: CameraSave.Photo, onPrint: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // The LCD look takes a moment to draw, so the preview is made off the main thread.
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, p, vm.palette, vm.frame, vm.customFrame, vm.frameSpec, vm.lcd) {
        value = withContext(Dispatchers.Default) {
            PhotoRenderer.export(p, vm.palette, 1, vm.frame, vm.customFrame, vm.flashgbxFrame, vm.frameSpec, vm.lcd).asImageBitmap()
        }
    }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Card(Modifier.fillMaxWidth(0.94f)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(p.title + if (p.deleted) " (deleted)" else "", style = MaterialTheme.typography.titleMedium)
                val b = bmp
                if (b == null) Box(Modifier.fillMaxWidth().aspectRatio(160f / 144f), contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxWidth(0.6f)) { PxProgress(null) }
                } else Image(
                    b, p.title,
                    modifier = Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height),
                    contentScale = ContentScale.FillBounds,
                    // The LCD look is already drawn at screen resolution; smooth scaling keeps its grid even.
                    filterQuality = if (vm.lcd.enabled) FilterQuality.Medium else FilterQuality.None,
                )
                if (p.deleted) Text("Marked deleted on the camera; it gets overwritten when you take new pictures.", style = MaterialTheme.typography.bodySmall)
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
        r?.media?.let { m -> vm.printers.firstOrNull { it.id == p.id }?.takeIf { it.mediaId != m.id }?.let { vm.savePrinter(it.copy(mediaId = m.id)) } }
    }
    val preview by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, first, printer?.media, vm.printDarkness, vm.frame, vm.frameSpec, vm.customFrame) {
        value = if (first == null || printer == null) null else withContext(Dispatchers.Default) { dotsBitmap(vm.printPreview(first, printer.media)) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (photos.size == 1) "Print ${photos[0].title}" else "Print ${photos.size} photos") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (vm.printers.isEmpty()) {
                    Text("No printer yet. Add your Brother label printer or Epson receipt printer first, on Wi-Fi or plugged in by USB.")
                    OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onManage) { Text("Find printers…") }
                    return@Column
                }
                Text("Printer", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.printers.forEach { p -> PxChip(p.id == printer?.id, { chosen = p.id }, { Text(printerName(vm, p)) }) }
                    AssistChip(onClick = onManage, label = { Text("Printers…") }, border = if (LocalGbLook.current) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else AssistChipDefaults.assistChipBorder(true))
                }
                if (printer != null) {
                    Text(if (printer.model == PrinterModel.EPSON) "Paper" else "Loaded in the printer", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        printer.model.media.forEach { m ->
                            PxChip(m.id == printer.media.id, { vm.savePrinter(printer.copy(mediaId = m.id)) }, { Text(m.label) })
                        }
                    }
                    val d = detected
                    if (printer.model != PrinterModel.EPSON) Text(
                        when {
                            detecting -> "Asking the printer what's loaded…"
                            d == null -> "Couldn't ask the printer what's loaded, so check the size above."
                            d.media != null -> "Detected in the printer: ${d.reported}"
                            else -> "The printer has \"${d.reported}\" loaded, which CamDump has no layout for. Pick the closest size."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    val b = preview
                    Box(Modifier.fillMaxWidth().background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline).padding(8.dp), contentAlignment = Alignment.Center) {
                        if (b == null) Box(Modifier.fillMaxWidth(0.6f).height(40.dp), contentAlignment = Alignment.Center) { PxProgress(null) }
                        else Image(b, "Print preview", Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height).heightIn(max = 360.dp),
                            contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium)
                    }
                    Text("Darkness", style = MaterialTheme.typography.titleSmall)
                    PxSteps(vm.printDarkness, PrintJobs.DARKNESS_STEPS) { vm.updatePrintDarkness(it) }
                    Text("Prints in black dots like the Game Boy Printer: each shade becomes a dot pattern. Labels print a bit darker than the preview, so go lighter if the middle shades fill in.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(shape = btnShape(), enabled = printer != null && vm.busy == null, onClick = { printer?.let { vm.print(photos, it) }; onDismiss() }) { Text("Print") }
        },
        dismissButton = { TextButton(shape = btnShape(), onClick = onDismiss) { Text("Cancel") } },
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
    DisposableEffect(Unit) { vm.startDiscovery(); onDispose { vm.stopDiscovery() } }
    var manualHost by remember { mutableStateOf("") }
    var manualModel by remember { mutableStateOf(PrinterModel.QL) }
    val focus = LocalFocusManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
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
                                Button(shape = btnShape(), onClick = { vm.savePrinter(SavedPrinter(model, UsbPrinter.key(d), "usb", 0, model.media.first().id)) }) { Text("Add") }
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
                            Button(shape = btnShape(), onClick = { vm.savePrinter(SavedPrinter(m, f.serviceName, f.host, f.port, m.media.first().id)) }) { Text("Add") }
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
                    vm.savePrinter(SavedPrinter(manualModel, null, h, port, manualModel.media.first().id)); manualHost = ""
                }) { Text("Add printer") }
                Text("Printers found on the Wi-Fi are remembered by name, so they keep working when their IP address changes.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(shape = btnShape(), onClick = onDismiss) { Text("Done") } },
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
