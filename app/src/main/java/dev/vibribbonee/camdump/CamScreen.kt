package dev.vibribbonee.camdump

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import kotlinx.coroutines.launch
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
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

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
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Open .sav file…") }, { menu = false; openSav.launch(arrayOf("*/*")) },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, null) })
                        DropdownMenuItem({ Text("Save .sav file") }, { menu = false; vm.exportSav() }, enabled = vm.save != null,
                            leadingIcon = { Icon(Icons.Default.SaveAlt, null) })
                        HorizontalDivider()
                        DropdownMenuItem({ Text("Delete all photos on camera…") }, { menu = false; confirm = ConfirmAction.DeletePhotos },
                            leadingIcon = { Icon(Icons.Default.DeleteSweep, null) })
                        DropdownMenuItem({ Text("Erase all save data…") }, { menu = false; confirm = ConfirmAction.EraseAll },
                            leadingIcon = { Icon(Icons.Default.DeleteForever, null) })
                        DropdownMenuItem({ Text("Write .sav to camera…") }, { menu = false; restoreSav.launch(arrayOf("*/*")) },
                            leadingIcon = { Icon(Icons.Default.Upload, null) })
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
                            Checkbox(vm.showDeleted, { vm.toggleShowDeleted() })
                            Text("Show deleted photos", Modifier.clickable { vm.toggleShowDeleted() })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilledTonalButton(onClick = vm::saveAll, enabled = vm.busy == null) {
                                Icon(Icons.Default.Collections, null); Spacer(Modifier.width(6.dp)); Text("Save all")
                            }
                            Spacer(Modifier.width(6.dp))
                            FilledTonalButton(onClick = {
                                scope.launch {
                                    val uris = vm.shareAllUris() ?: return@launch
                                    context.startActivity(Intent.createChooser(
                                        Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/png")
                                            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                                }
                            }, enabled = vm.busy == null) { Icon(Icons.Default.Share, null); Spacer(Modifier.width(6.dp)); Text("Share all") }
                        }
                    }
                }
                if (shown.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("No photos on the camera.", Modifier.padding(vertical = 24.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                items(shown, key = { it.index }) { p -> Thumb(p, vm.palette) { viewing = p } }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        OutlinedButton(onClick = { viewing = save.gameFace }) { Text("Game Face") }
                        OutlinedButton(onClick = { viewing = save.lastSeen }) { Text("Last Seen Image") }
                    }
                }
            }
        }
    }

    viewing?.let { PhotoDialog(vm, it) { viewing = null } }
    if (editBorder) BorderEditor(vm) { editBorder = false }
    editColor?.let { slot -> ColorDialog(vm.palette.colors[slot], onDismiss = { editColor = null }) { vm.setCustomColor(slot, it); editColor = null } }
    confirm?.let { action ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            icon = { Icon(Icons.Default.Warning, null) },
            title = { Text(action.title) },
            text = { Text(action.text) },
            confirmButton = {
                Button(onClick = {
                    confirm = null
                    when (action) {
                        ConfirmAction.DeletePhotos -> vm.deleteAllPhotos()
                        ConfirmAction.EraseAll -> vm.eraseEverything()
                        is ConfirmAction.Restore -> vm.restoreSave(action.uri)
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(action.button) }
            },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } },
        )
    }
}

private sealed class ConfirmAction(val title: String, val text: String, val button: String) {
    data object DeletePhotos : ConfirmAction(
        "Delete all photos?",
        "All 30 photo slots on the camera are marked free, so you can take new pictures. Your Game Face and settings stay.\n\nCamDump saves a full backup to Download/CamDump first.",
        "Delete photos",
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
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (vm.readerPresent) Color(0xFF4CAF50) else Color(0xFF9E9E9E)))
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
                if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            } else {
                Button(onClick = vm::readCamera, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(Icons.Default.PhotoCamera, null); Spacer(Modifier.width(8.dp)); Text("Read photos from camera")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OptionsCard(vm: CamViewModel, onEditColor: (Int) -> Unit, onPickFrame: () -> Unit, onEditBorder: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Color palette", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                vm.palettes.forEachIndexed { i, pal ->
                    val sel = i == vm.paletteIndex
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .border(if (sel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(10.dp))
                            .clickable { vm.selectPalette(i) }
                            .padding(8.dp)
                            .width(92.dp),
                    ) {
                        Row(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(4.dp))) {
                            pal.colors.forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF000000 or c.toLong()))) }
                        }
                        Text(pal.name, style = MaterialTheme.typography.labelSmall, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Edit colors:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 8.dp))
                vm.palette.colors.forEachIndexed { slot, c ->
                    Box(
                        Modifier.padding(end = 6.dp).size(32.dp).clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF000000 or c.toLong()))
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                            .clickable { onEditColor(slot) },
                    )
                }
            }

            Text("Saved picture scaling: ${vm.scale}× (${128 * vm.scale}×${112 * vm.scale})", style = MaterialTheme.typography.titleSmall)
            Slider(value = vm.scale.toFloat(), onValueChange = { vm.updateScale(it.toInt()) }, valueRange = 1f..10f, steps = 8)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Game Boy look", style = MaterialTheme.typography.titleSmall)
                    Text("Colors the whole app with this palette", style = MaterialTheme.typography.bodySmall)
                }
                Switch(vm.gbTheme, { vm.toggleGbTheme() })
            }

            Text("Frame", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FrameMode.entries.forEach { f ->
                    FilterChip(
                        selected = vm.frame == f,
                        onClick = { if (f == FrameMode.CUSTOM && vm.customFrame == null) onPickFrame() else vm.updateFrame(f) },
                        label = { Text(f.label) },
                    )
                }
                if (vm.frame == FrameMode.CUSTOM) AssistChip(onClick = onPickFrame, label = { Text("Change…") })
                if (vm.frame == FrameMode.MADE) AssistChip(onClick = onEditBorder, label = { Text("Edit border…") },
                    leadingIcon = { Icon(Icons.Default.Edit, null, Modifier.size(18.dp)) })
            }
        }
    }
}

@Composable
private fun Thumb(p: CameraSave.Photo, palette: Palette, onClick: () -> Unit) {
    val bmp = remember(p, palette) { PhotoRenderer.render(p, palette).asImageBitmap() }
    Box(Modifier.clip(RoundedCornerShape(6.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)).clickable(onClick = onClick)) {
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

@Composable
private fun PhotoDialog(vm: CamViewModel, p: CameraSave.Photo, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val bmp = remember(p, vm.palette, vm.frame, vm.customFrame, vm.frameSpec) {
        PhotoRenderer.export(p, vm.palette, 1, vm.frame, vm.customFrame, vm.flashgbxFrame, vm.frameSpec).asImageBitmap()
    }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Card(Modifier.fillMaxWidth(0.94f)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(p.title + if (p.deleted) " (deleted)" else "", style = MaterialTheme.typography.titleMedium)
                Image(
                    bmp, p.title,
                    modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height),
                    contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None,
                )
                if (p.deleted) Text("Marked deleted on the camera; it gets overwritten when you take new pictures.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.savePhoto(p) }) { Icon(Icons.Default.Download, null); Spacer(Modifier.width(6.dp)); Text("Save") }
                    OutlinedButton(onClick = {
                        val f = Storage.shareFile(context, vm.exportBitmap(p), p.fileStem)
                        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
                        context.startActivity(Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                    }) { Icon(Icons.Default.Share, null); Spacer(Modifier.width(6.dp)); Text("Share") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onDismiss) { Text("Close") }
                }
                Text("Saves at ${vm.scale}×, ${if (vm.frame == FrameMode.NONE || p.index == CameraSave.LAST_SEEN) "no frame" else vm.frame.label}.", style = MaterialTheme.typography.bodySmall)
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
                Box(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF000000 or rgb.toLong())))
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
        confirmButton = { Button({ onPick(rgb) }) { Text("Use") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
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
                            TextButton({ if (spec.bottom.length < max) spec = spec.copy(bottom = spec.bottom + c) }) { Text("$c below") }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(spec.bigText, { big ->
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
                            FilterChip(spec.pattern == p, { spec = spec.copy(pattern = p) }, label = { Text(p.label) })
                        }
                    }
                    if (spec.pattern != FramePattern.NONE) {
                        SlotPicker("Pattern color", spec.patternColor, vm.palette) { spec = spec.copy(patternColor = it) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(spec.outline, { spec = spec.copy(outline = it) })
                        Text("Line around the photo", Modifier.padding(start = 8.dp))
                    }
                    if (spec.outline) SlotPicker("Line color", spec.outlineColor, vm.palette) { spec = spec.copy(outlineColor = it) }
                    Text("Colors come from the palette you pick, so the border changes with it.", style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton({ spec = FrameSpec() }) { Text("Reset") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onDismiss) { Text("Cancel") }
                    Button({ vm.updateFrameSpec(spec); onDismiss() }) { Text("Use border") }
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
                Modifier.padding(end = 8.dp).size(36.dp).clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF000000 or c.toLong()))
                    .border(
                        if (i == selected) 3.dp else 1.dp,
                        if (i == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        RoundedCornerShape(8.dp),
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
