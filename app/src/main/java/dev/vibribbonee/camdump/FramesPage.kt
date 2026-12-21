package dev.vibribbonee.camdump

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CropOriginal
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The photos to try a look on: the cartridge's, else the library's, else the made-up one. */
@Composable
internal fun previewPhotos(vm: CamViewModel): List<CameraSave.Photo> = remember(vm.save, vm.libraryPhotos) { vm.tryPhotos }

/** A photo exactly as it would be saved now; tap it for the next one. */
@Composable
internal fun SavedPreview(vm: CamViewModel) {
    val choices = previewPhotos(vm)
    val at = vm.previewPhoto.mod(choices.size)
    val photo = choices[at]
    fun step(d: Int) { vm.sfx(Sfx.CLICK); vm.previewPhoto = at + d }
    val bmp by produceState<ImageBitmap?>(null, photo, vm.lookKey) { value = withContext(Dispatchers.Default) { vm.exportBitmap(photo).asImageBitmap() } }
    val tall = (LocalConfiguration.current.screenHeightDp * 0.3f).coerceIn(110f, 240f).dp
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).clipToBounds().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(shape = btnShape(), onClick = { step(-1) }, enabled = choices.size > 1) { Text("<", style = MaterialTheme.typography.titleLarge) }
        Box(Modifier.weight(1f).height(tall), contentAlignment = Alignment.Center) {
            val b = bmp
            if (b == null) PxProgress(null)
            // Smooth only when shrinking a big save.
            else Image(b, "Preview of a saved picture. Tap for the next photo.", Modifier.fillMaxSize().noGrid().clickable(enabled = choices.size > 1) { step(1) },
                contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium)
        }
        TextButton(shape = btnShape(), onClick = { step(1) }, enabled = choices.size > 1) { Text(">", style = MaterialTheme.typography.titleLarge) }
    }
}

/** One thing on the page: a heading, or a frame or border to pick ([frame] / [border]). */
private class Spot(val key: String, val title: String? = null, val frame: FrameChoice? = null, val border: KeptFrame? = null) {
    val kept get() = border ?: frame?.mine
}

/**
 * Every frame and border on this phone. Tap one: it goes around the photo above, and around everything you save. Hold
 * to pick several. New ones off a cartridge or out of a file land here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FramesScreen(vm: CamViewModel, onMenu: () -> Unit, onEditBorder: () -> Unit) {
    val picture = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { it?.let(vm::setCustomFrame) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.openGames(it) }
    var held by remember { mutableStateOf(setOf<Long>()) }
    LaunchedEffect(vm.kept) { held = held.filter { id -> vm.kept.any { it.id == id } }.toSet() }
    BackHandler(held.isNotEmpty()) { held = emptySet() }
    var last by remember { mutableStateOf<Long?>(null) }
    var editing by remember { mutableStateOf(false) }
    // What the buttons under the photo are for: the one tapped last, else the one that's picked.
    val frame = vm.myFrames.firstOrNull { it.id == vm.myFrame && vm.frame == FrameMode.CUSTOM }
    val border = vm.borders.firstOrNull { it.id == vm.around }
    val shown = listOfNotNull(border, frame).let { l -> l.firstOrNull { it.id == last } ?: l.firstOrNull() }.takeIf { !(vm.frame == FrameMode.MADE && last == null) }
    val spots = remember(vm.kept, vm.savedBorders, vm.frameSpec, vm.flashgbxFrame) {
        buildList {
            fun part(title: String, l: List<Spot>) { if (l.isNotEmpty()) { add(Spot("t$title", title)); addAll(l) } }
            val all = frameChoices(vm)
            val sgb = vm.borders.filter { !it.player && !it.own }; val gbp = vm.borders.filter { it.player && !it.own }
            if (vm.borders.isNotEmpty()) part(when { sgb.isNotEmpty() -> "Super Game Boy borders"; gbp.isNotEmpty() -> "Game Boy Player borders"; else -> "Borders" }, listOf(Spot("no border")) + sgb.map { Spot("${it.id}", border = it) })
            if (sgb.isNotEmpty() && gbp.isNotEmpty()) part("Game Boy Player borders", gbp.map { Spot("${it.id}", border = it) }) else if (sgb.isEmpty()) addAll(gbp.map { Spot("${it.id}", border = it) })
            part("Frames", all.filter { it.mine == null }.mapIndexed { i, c -> Spot("f$i", frame = c) })
            part("Off a cartridge", all.filter { it.mine?.shades == true }.map { Spot("${it.mine!!.id}", frame = it) })
            part("My pictures", all.filter { it.mine?.shades == false }.map { Spot("${it.mine!!.id}", frame = it) } + vm.borders.filter { it.own }.map { Spot("${it.id}", border = it) })
        }
    }
    val choices = previewPhotos(vm); val photo = choices[vm.previewPhoto.mod(choices.size)]
    val grid = rememberLazyGridState()
    // New ones: their tiles come into view before they land.
    LaunchedEffect(vm.framesDue) { spots.indexOfFirst { it.kept?.id in vm.framesDue }.takeIf { it > 0 }?.let { grid.scrollToItem(it) } }
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle(vm, Page.FRAMES.label) }, navigationIcon = { if (!vm.menuRight) NavButton(vm, onMenu) },
            actions = { if (vm.menuRight) NavButton(vm, onMenu) }, modifier = Modifier.gridCover().barEdge(), colors = gbBarColors(vm.gbTheme))
    }, bottomBar = {
        if (held.isNotEmpty()) InColors(LocalSuper.current?.picked) {
            Column(Modifier.fillMaxWidth().gridCover().background(MaterialTheme.colorScheme.surface)) {
                HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
                Column(Modifier.navigationBarsPadding().padding(16.dp, 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${held.size} selected", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); held = vm.kept.map { it.id }.toSet() }) { Text("All") }
                        TextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); held = emptySet() }) { Text("Cancel") }
                    }
                    ChipRow {
                        val l = vm.kept.filter { it.id in held }
                        AppButton(shape = btnShape(), onClick = { held = emptySet(); vm.saveKept(l) }) { GbIcon(Icons.Default.Download); Text("Save") }
                        AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), onClick = { held = emptySet(); vm.deleteKept(l) }) { GbIcon(Icons.Default.Delete); Text("Delete") }
                    }
                }
            }
        }
    }) { pad ->
        Column(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize()) {
            SavedPreview(vm)
            // The picked one: its name, and what can be done with it.
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(shown?.name ?: frameName(vm), style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
                    @Composable fun act(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) =
                        IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = label }) { SmallIcon(icon) }
                    if (shown != null) {
                        act("Edit ${shown.name}", Icons.Default.Edit) { vm.sfx(Sfx.CLICK); editing = !editing }
                        if (shown.around) act("Draw on ${shown.name}", Icons.Default.Brush) { vm.drawBorder(shown) }
                        act("Save ${shown.name}", Icons.Default.Download) { vm.saveKept(listOf(shown)) }
                        act("Delete ${shown.name}", Icons.Default.Delete) { editing = false; vm.deleteKept(listOf(shown)) }
                    } else if (vm.frame == FrameMode.MADE) act("Edit border", Icons.Default.Edit) { vm.sfx(Sfx.CLICK); onEditBorder() }
                }
                if (shown != null && editing) {
                    var name by remember(shown.id) { mutableStateOf(shown.name) }
                    OutlinedTextField(name, { name = it.take(20); vm.renameKept(shown.id, name) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (shown.id == vm.myFrame || shown.own) FrameImageControls(vm, shown)
                }
                if (shown?.player == true) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Stretch", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    PxSwitch(vm.playerStretch, { vm.togglePlayerStretch() })
                }
            }
            HorizontalDivider()
            LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.weight(1f), grid, PaddingValues(16.dp, 8.dp, 16.dp, pad.calculateBottomPadding() + 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "add") {
                    ChipRow {
                        @Composable fun add(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean = true, onClick: () -> Unit) =
                            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = on, onClick = { vm.sfx(Sfx.CLICK); onClick() }) { GbIcon(icon); Text(label) }
                        add("Cartridge", Icons.Default.SdCard, vm.busy == null) { vm.readBorder() }
                        add("Game files…", Icons.Default.FolderOpen, vm.busy == null) { files.launch(arrayOf("*/*")) }
                        add("Picture…", Icons.Default.Image) { picture.launch("image/*") }
                        add("Draw a border", Icons.Default.Brush) { vm.drawBorder() }
                        add("My border", Icons.Default.CropOriginal) { last = null; vm.updateFrameSpec(vm.frameSpec); onEditBorder() }
                    }
                }
                spots.forEach { s ->
                    if (s.title != null) item(span = { GridItemSpan(maxLineSpan) }, key = s.key) { GroupLabel(s.title) }
                    else item(key = s.key) {
                        val c = s.frame; val id = s.kept?.id
                        val pic by produceState<ImageBitmap?>(null, photo, if (c == null) vm.lookKey else listOf(vm.palette, vm.frameInk), s.kept, c?.spec) {
                            value = withContext(Dispatchers.Default) {
                                if (c == null) evenPixels(vm.framed(photo, vm.paletteWith(s.border), border = s.border), 2).asImageBitmap()
                                else evenPixels(vm.framed(photo, mode = c.mode, spec = c.spec ?: vm.frameSpec, mine = c.mine, border = null)).asImageBitmap()
                            }
                        }
                        val on = if (held.isNotEmpty()) id in held else if (c != null) c.picked(vm) else (s.border?.id ?: 0L) == vm.around
                        FrameTile(c?.label ?: s.border?.name ?: "None", on, pic, if (c == null) borderRatio(s.border) else 160f / 144f, {
                            vm.sfx(Sfx.CLICK)
                            if (held.isNotEmpty()) { if (id != null) held = if (id in held) held - id else held + id }
                            else { editing = editing && id == last; last = id; if (c != null) c.pick(vm) else vm.pickAround(s.border?.id ?: 0L) }
                        }, landing(vm, id), Modifier.fillMaxWidth(), id?.let { { vm.sfx(Sfx.CLICK); held = held + it } })
                    }
                }
            }
        }
    }
}
