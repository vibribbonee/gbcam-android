package dev.vibribbonee.camdump

import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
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
internal class FrameChoice(val label: String, val mode: FrameMode, val spec: FrameSpec? = null, val mine: KeptFrame? = null) {
    fun picked(vm: CamViewModel) = vm.frame == mode && (spec == null || spec == vm.frameSpec) && (mine == null || mine.id == vm.myFrame)
    fun pick(vm: CamViewModel) {
        if (spec != null) vm.updateFrameSpec(spec)
        else if (mine != null) vm.pickMyFrame(mine.id) else vm.updateFrame(mode)
    }
}

/** Every frame to pick from: no frame, the built-in ones, the border being edited, every saved border, and the kept ones. */
internal fun frameChoices(vm: CamViewModel): List<FrameChoice> = buildList {
    val saved = vm.savedBorders
    add(FrameChoice("No frame", FrameMode.NONE))
    if (vm.flashgbxFrame != null) add(FrameChoice(FrameMode.FLASHGBX.label, FrameMode.FLASHGBX))
    // The border being edited, when it isn't one of the saved ones.
    if (saved.none { it.spec == vm.frameSpec }) add(FrameChoice(FrameMode.MADE.label, FrameMode.MADE, vm.frameSpec))
    saved.forEach { add(FrameChoice(it.name, FrameMode.MADE, it.spec)) }
    vm.myFrames.forEach { add(FrameChoice(it.name, FrameMode.CUSTOM, mine = it)) }
}

/** A tile in a row of frames: its picture with the name under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FrameTile(label: String, sel: Boolean, picture: ImageBitmap?, ratio: Float, onClick: () -> Unit, modifier: Modifier = Modifier,
                       size: Modifier = Modifier.width(88.dp), onHold: (() -> Unit)? = null, marked: Boolean = false) { val hop = rememberHop(label, marked)
    // Player: a picked block comes toward you, as photos do.
    val near = androidx.compose.animation.core.animateFloatAsState(if (marked && LocalPlayerLook.current) 1f else 0f, androidx.compose.animation.core.spring(dampingRatio = 0.5f, stiffness = 300f), label = "near")
    val cell = LocalScreenGrid.current?.cellPx ?: 4; val plain = !LocalGbLook.current && !LocalCtrLook.current && !LocalPlayerLook.current
    Column(
    // Picked to do something with ([marked]): as a photo in the library, it hops, shrinks a little (plain) and gets the check.
    Modifier.zIndex(if (near.value > 0.01f) 2f else 0f).graphicsLayer { translationY = -kotlin.math.round(hop() * 3f) * cell; if (marked && plain) { scaleX = 0.86f; scaleY = 0.86f } }.then(
    // Player: no outline; the picture sits in a glass block like the photos, the chosen one named in gold.
    // 3DS: no outline either; the picture sits in a print frame like the photos (picked = its frame turns blue).
    (if (LocalPlayerLook.current || LocalCtrLook.current) Modifier else Modifier.clip(pxShape(10.dp))
        .border(if (sel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), pxShape(10.dp))))
        .combinedClickable(onLongClick = onHold, onClick = onClick).padding(6.dp).then(size),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Box(Modifier.then(if (LocalCtrLook.current) with(CtrControls) { Modifier.padding(4.dp).print(sel, film = false) } else Modifier)
        .fillMaxWidth().aspectRatio(ratio).then(with(PlayerLook) { Modifier.cube(LocalPlayerLook.current, label.hashCode()) { near.value } }).then(modifier), contentAlignment = Alignment.Center) {
        picture?.let { Image(it, null, (it.width.toFloat() / it.height).let { r -> if (r < ratio * 0.9f) Modifier.fillMaxHeight().aspectRatio(r, matchHeightConstraintsFirst = true) else Modifier.fillMaxWidth().aspectRatio(r) }.noGrid(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low) }
        if (marked) PickedMark(ring = false)
    }
    Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2, minLines = 2, color = if (sel && LocalPlayerLook.current) Color(0xFFF0D030) else Color.Unspecified, softWrap = ' ' in label, overflow = TextOverflow.Visible,
        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp).graphicsLayer { alpha = (1f - near.value).coerceIn(0f, 1f) })
} }

/** Where frame [id] lands when it was just read ([FramesOutOverlay]); it's not there until then. */
@Composable
internal fun landing(vm: CamViewModel, id: Long?): Modifier {
    if (id == null) return Modifier
    DisposableEffect(id) { onDispose { vm.frameSpots.remove(id) } }
    return Modifier.onGloballyPositioned { vm.frameSpots[id] = it }.graphicsLayer { alpha = if (vm.frameComing(id)) 0f else 1f }
}

/** One sideways row of frames, like the palettes: [frameChoices], this photo in each. */
@Composable
internal fun FrameStrip(vm: CamViewModel, p: CameraSave.Photo) {
    ScrollRow(gap = 8.dp) {
        frameChoices(vm).forEach { c ->
            val thumb by produceState<ImageBitmap?>(null, p, vm.palette, c.mode, c.spec, c.mine, vm.frameInk) {
                value = withContext(Dispatchers.Default) { evenPixels(vm.framed(p, mode = c.mode, spec = c.spec ?: vm.frameSpec, mine = c.mine, border = null)).asImageBitmap() }
            }
            // One just read lands here.
            val show = remember { BringIntoViewRequester() }
            val first = c.mine != null && c.mine.id == vm.framesDue.firstOrNull()
            if (first) LaunchedEffect(Unit) { show.bringIntoView() }
            FrameTile(c.label, c.picked(vm), thumb, 160f / 144f, { vm.sfx(Sfx.CLICK); c.pick(vm) }, (if (first) Modifier.bringIntoViewRequester(show) else Modifier).then(landing(vm, c.mine?.id)))
        }
    }
}

/** The Super Game Boy borders in a row, this photo in each. */
@Composable
internal fun AroundStrip(vm: CamViewModel, p: CameraSave.Photo) {
    ScrollRow(gap = 8.dp) {
        (listOf<KeptFrame?>(null) + vm.borders).forEach { f ->
            val thumb by produceState<ImageBitmap?>(null, p, vm.lookKey, f) {
                value = withContext(Dispatchers.Default) { evenPixels(vm.framed(p, vm.paletteWith(f), border = f), 2).asImageBitmap() }
            }
            FrameTile(f?.name ?: "None", (f?.id ?: 0L) == vm.around, thumb, borderRatio(f), { vm.sfx(Sfx.CLICK); vm.pickAround(f?.id ?: 0L) })
        }
    }
}

/** How wide a border's tile is for its height. */
internal fun borderRatio(f: KeptFrame?) = if (f?.player == true) PlayerBorders.W / PlayerBorders.H.toFloat() else SgbBorder.W / SgbBorder.H.toFloat()

/** What the picked frame, or the border [around] it, can be coloured with: the usual way first, then every palette. */
internal class Inks(private val vm: CamViewModel, private val around: Boolean) {
    /** Game Boy frames are in the photo's palette by themselves; pictures and borders have colours of their own. */
    private val follows = !around && (vm.frame == FrameMode.MADE || vm.myFrames.firstOrNull { it.id == vm.myFrame }?.shades == true && vm.frame == FrameMode.CUSTOM)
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

/**
 * Zoom and place for a picture of yours, and what it's used as (frame, border, Player border; a border can repeat
 * the picture all the way round). The picture above changes as you go.
 */
@Composable
internal fun FrameImageControls(vm: CamViewModel, given: KeptFrame? = null) {
    // A cartridge's frame already fits; a drawn border is drawn, not placed.
    val f = (given?.let { g -> vm.kept.firstOrNull { it.id == g.id } } ?: vm.myFrames.firstOrNull { it.id == vm.myFrame })?.takeIf { !it.shades && (!it.around || it.own) } ?: return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        ChipRow {
            val kind = if (!f.around) 0 else if (f.player) 2 else 1
            listOfNotNull("Frame", "Border", "Player border".takeIf { vm.playerOpen || f.player }).forEachIndexed { i, l -> PxChip(kind == i, { if (kind != i) vm.useAs(f, i) }, { Text(l) }) }
            if (f.around) PxChip(f.tiled, { vm.sfx(Sfx.CLICK); vm.placeMyFrame(f.copy(tiled = !f.tiled, x = 0, y = 0)) }, { Text("Repeat") })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Zoom ×${"%.1f".format(f.zoom)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(120.dp))
            AppSlider(f.zoom, { vm.placeMyFrame(f.copy(zoom = it)) }, valueRange = 1f..4f, modifier = Modifier.weight(1f))
        }
        val far = -KeptFrames.MOVE..KeptFrames.MOVE
        Nudge("Left / right", f.x, far) { x -> vm.kept.firstOrNull { it.id == f.id }?.let { vm.placeMyFrame(it.copy(x = x)) } }
        Nudge("Up / down", f.y, far) { y -> vm.kept.firstOrNull { it.id == f.id }?.let { vm.placeMyFrame(it.copy(y = y)) } }
    }
}
