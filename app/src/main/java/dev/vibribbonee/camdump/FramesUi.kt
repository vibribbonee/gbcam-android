package dev.vibribbonee.camdump

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The picked frame's name, and the picked border's. */
internal fun frameName(vm: CamViewModel): String = when (vm.frame) {
    FrameMode.MADE -> vm.savedBorders.firstOrNull { it.spec == vm.frameSpec }?.name ?: vm.frame.label
    FrameMode.CUSTOM -> vm.myFrames.firstOrNull { it.id == vm.myFrame }?.name ?: "No frame"
    else -> vm.frame.label
}
internal fun aroundName(vm: CamViewModel): String = vm.borders.firstOrNull { it.id == vm.around }?.name ?: "None"
/** Both in one line, for the sizes and summaries. */
internal fun frameLine(vm: CamViewModel): String = frameName(vm).lowercase() + if (vm.borders.any { it.id == vm.around }) " + ${aroundName(vm)}" else ""

/** One frame to pick: [mode], and which one of that kind. */
internal class FrameChoice(val label: String, val mode: FrameMode, val spec: FrameSpec? = null, val cart: Int? = null, val mine: KeptFrame? = null) {
    fun picked(vm: CamViewModel) = cart != -1 && vm.frame == mode && (spec == null || spec == vm.frameSpec) && (cart == null || cart == vm.cartFrame) && (mine == null || mine.id == vm.myFrame)
    fun pick(vm: CamViewModel) {
        if (cart == -1) vm.readCartFrames() else if (cart != null) vm.pickCartFrame(cart) else if (spec != null) vm.updateFrameSpec(spec)
        else if (mine != null) vm.pickMyFrame(mine.id) else vm.updateFrame(mode)
    }
}

/** Every frame to pick from: no frame, the built-in ones, the border being edited, every saved border, your own pictures, the cartridge's. */
internal fun frameChoices(vm: CamViewModel): List<FrameChoice> = buildList {
    val saved = vm.savedBorders
    add(FrameChoice("No frame", FrameMode.NONE))
    if (vm.flashgbxFrame != null) add(FrameChoice(FrameMode.FLASHGBX.label, FrameMode.FLASHGBX))
    // The border being edited, when it isn't one of the saved ones.
    if (saved.none { it.spec == vm.frameSpec }) add(FrameChoice(FrameMode.MADE.label, FrameMode.MADE, vm.frameSpec))
    saved.forEach { add(FrameChoice(it.name, FrameMode.MADE, it.spec)) }
    vm.myFrames.forEach { add(FrameChoice(it.name, FrameMode.CUSTOM, mine = it)) }
    // The cartridge's own frames, once read (Settings → Cartridge).
    vm.cartFrameNumbers.forEach { add(FrameChoice("Cartridge ${it + 1}", FrameMode.CART, cart = it)) }
    // Not read yet: one tile that fetches them (with the reader plugged in).
    if (vm.cartFramesRom == null) add(FrameChoice("Cartridge frames…", FrameMode.CART, cart = -1))
}

/** A tile in a row of frames: its picture with the name under it. */
@Composable
private fun FrameTile(label: String, sel: Boolean, picture: ImageBitmap?, ratio: Float, onClick: () -> Unit, modifier: Modifier = Modifier) = Column(
    Modifier.clip(pxShape(10.dp))
        .border(if (sel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), pxShape(10.dp))
        .clickable(onClick = onClick).padding(6.dp).width(88.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Box(Modifier.fillMaxWidth().aspectRatio(ratio).then(modifier), contentAlignment = Alignment.Center) {
        picture?.let { Image(it, null, (it.width.toFloat() / it.height).let { r -> if (r < ratio * 0.9f) Modifier.fillMaxHeight().aspectRatio(r, matchHeightConstraintsFirst = true) else Modifier.fillMaxWidth().aspectRatio(r) }.noGrid(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low) }
    }
    Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2, minLines = 2, softWrap = ' ' in label, overflow = TextOverflow.Visible,
        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp))
}

/** One sideways row of frames, like the palettes: [frameChoices], this photo in each. */
@Composable
internal fun FrameStrip(vm: CamViewModel, p: CameraSave.Photo) {
    ScrollRow(gap = 8.dp) {
        frameChoices(vm).forEach { c ->
            val thumb by produceState<ImageBitmap?>(null, p, vm.palette, c.mode, c.spec, c.mine, vm.frameInk, c.cart) {
                value = withContext(Dispatchers.Default) { evenPixels(vm.framed(p, mode = c.mode, spec = c.spec ?: vm.frameSpec, mine = c.mine, cart = c.cart ?: -1, border = null)).asImageBitmap() }
            }
            // A cartridge frame just read lands here ([FramesOutOverlay]).
            val number = c.cart?.takeIf { it >= 0 }; val k = number?.let { vm.cartFrameNumbers.indexOf(it) } ?: -1
            if (number != null) DisposableEffect(number) { onDispose { vm.frameSpots.remove(number) } }
            val show = remember { BringIntoViewRequester() }
            if (k == 0 && vm.framesDue) LaunchedEffect(Unit) { show.bringIntoView() }
            FrameTile(c.label, c.picked(vm), thumb, 160f / 144f, { vm.sfx(Sfx.CLICK); c.pick(vm) }, (if (k == 0) Modifier.bringIntoViewRequester(show) else Modifier)
                .then(if (number != null) Modifier.onGloballyPositioned { vm.frameSpots[number] = it } else Modifier)
                .graphicsLayer { alpha = if (k >= 0 && (vm.framesDue || vm.framesOut?.let { it.spots != null && !it.landed(k) } == true)) 0f else 1f })
        }
    }
}

/** The Super Game Boy borders in a row, this photo in each; the last tile gets one off a cartridge. */
@Composable
internal fun AroundStrip(vm: CamViewModel, p: CameraSave.Photo) {
    ScrollRow(gap = 8.dp) {
        (listOf<KeptFrame?>(null) + vm.borders).forEach { f ->
            val thumb by produceState<ImageBitmap?>(null, p, vm.lookKey, f) {
                value = withContext(Dispatchers.Default) { evenPixels(vm.framed(p, border = f), 2).asImageBitmap() }
            }
            FrameTile(f?.name ?: "None", (f?.id ?: 0L) == vm.around, thumb, SgbBorder.W / SgbBorder.H.toFloat(), { vm.sfx(Sfx.CLICK); vm.pickAround(f?.id ?: 0L) })
        }
        FrameTile("From a cartridge…", false, null, SgbBorder.W / SgbBorder.H.toFloat(), { vm.sfx(Sfx.CLICK); vm.readBorder() })
    }
}

/** What the picked frame, or the border [around] it, can be coloured with: the usual way first, then every palette. */
internal class Inks(private val vm: CamViewModel, private val around: Boolean) {
    /** Game Boy frames are in the photo's palette by themselves; pictures and borders have colours of their own. */
    private val follows = !around && (vm.frame == FrameMode.MADE || vm.frame == FrameMode.CART || vm.myFrames.firstOrNull { it.id == vm.myFrame }?.shades == true && vm.frame == FrameMode.CUSTOM)
    private val names: List<String?> = (if (follows) listOf(null) else listOf(null, CamViewModel.FOLLOW)) + vm.palettes.map { it.name }
    val items: List<Pair<String, List<Int>?>> = (if (follows) listOf("As photo" to null) else listOf("Own colors" to null, "As photo" to null)) + vm.palettes.map { it.short to it.colors }
    val picked: Int = (if (around) vm.aroundInk else vm.frameInk).let { p -> if (follows && p == CamViewModel.FOLLOW) 0 else names.indexOf(p).coerceAtLeast(0) }
    fun pick(i: Int) { if (around) vm.pickAroundInk(names[i]) else vm.pickFrameInk(names[i]) }
}

/** GB mode: "Colors: …" under the frames (or borders), folding out the palettes. */
@Composable
internal fun InkStrip(vm: CamViewModel, around: Boolean) {
    var open by remember { mutableStateOf(false) }
    val inks = Inks(vm, around)
    PxChip(open, { vm.sfx(Sfx.CLICK); open = !open }, { Text("Colors: ${inks.items[inks.picked].first}") }, icon = Icons.Default.Palette)
    if (open) PaletteTiles(inks.items, inks.picked, inks::pick)
}

/** Zoom and place for your own frame picture; the picture above changes as you go. */
@Composable
internal fun FrameImageControls(vm: CamViewModel) {
    // A cartridge's frame already fits.
    val f = vm.myFrames.firstOrNull { it.id == vm.myFrame }?.takeIf { !it.shades } ?: return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Zoom ×${"%.1f".format(f.zoom)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(120.dp))
            Slider(f.zoom, { vm.placeMyFrame(f.copy(zoom = it)) }, valueRange = 1f..4f, modifier = Modifier.weight(1f))
        }
        val far = -KeptFrames.MOVE..KeptFrames.MOVE
        Nudge("Left / right", f.x, far) { x -> vm.myFrames.firstOrNull { it.id == f.id }?.let { vm.placeMyFrame(it.copy(x = x)) } }
        Nudge("Up / down", f.y, far) { y -> vm.myFrames.firstOrNull { it.id == f.id }?.let { vm.placeMyFrame(it.copy(y = y)) } }
    }
}

/** Every kept frame and border: rename, save, delete, add. In the Library's Frames window and on Settings' Palettes & frames page. */
@Composable
internal fun FramesPanel(vm: CamViewModel, onLeave: () -> Unit = {}) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { it?.let(vm::setCustomFrame) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> onLeave(); vm.openSaveFile(uri) } }
    var open by remember { mutableStateOf<Long?>(null) }
    val shown = vm.kept.firstOrNull { it.id == open }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        @Composable fun row(title: String, list: List<KeptFrame>, ratio: Float) {
            if (list.isEmpty()) return
            GroupLabel(title)
            ScrollRow(gap = 8.dp) { list.forEach { f ->
                val pic by produceState<ImageBitmap?>(null, f, vm.palette) { value = withContext(Dispatchers.Default) { vm.keptPicture(f)?.let { evenPixels(it, 2).asImageBitmap() } } }
                FrameTile(f.name, f.id == open, pic, ratio, { vm.sfx(Sfx.CLICK); open = if (open == f.id) null else f.id })
            } }
        }
        if (vm.kept.isEmpty()) Text("No frames yet.", style = MaterialTheme.typography.bodyMedium)
        row("Super Game Boy", vm.borders, SgbBorder.W / SgbBorder.H.toFloat())
        row("Off a cartridge", vm.myFrames.filter { it.shades }, 160f / 144f)
        row("My pictures", vm.myFrames.filter { !it.shades }, 160f / 144f)
        if (shown != null) {
            var name by remember(shown.id) { mutableStateOf(shown.name) }
            OutlinedTextField(name, { name = it.take(20); vm.renameKept(shown.id, name) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            ChipRow {
                OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.saveKept(shown) }) { GbIcon(Icons.Default.Download); Text("Save") }
                OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { open = null; vm.deleteKept(shown) }) { GbIcon(Icons.Default.Delete); Text("Delete") }
            }
        }
        GroupLabel("Add")
        ChipRow {
            OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); pick.launch("image/*") }) { GbIcon(Icons.Default.FolderOpen); Text("Picture…") }
            OutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { onLeave(); vm.readBorder() }) { GbIcon(Icons.Default.Tv); Text("Cartridge") }
            OutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.CLICK); file.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.VideogameAsset); Text("Game file…") }
        }
    }
}

/** Library → Frames: every picture frame and Super Game Boy border on this phone. Tap one to rename, save or delete it. */
@Composable
internal fun FramesDialog(vm: CamViewModel, onDismiss: () -> Unit) {
    AlertDialog(
        modifier = Modifier.popOpen().screenGrid(),
        onDismissRequest = { vm.sfx(Sfx.CLOSE); onDismiss() },
        title = { Text("Frames") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) { FramesPanel(vm, onDismiss) }
        },
        confirmButton = { TextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onDismiss() }) { Text("Done") } },
    )
}
