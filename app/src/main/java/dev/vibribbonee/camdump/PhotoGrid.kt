package dev.vibribbonee.camdump

import androidx.compose.ui.draw.clip
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.material.icons.filled.Layers
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.HdrOn
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// The pieces the Album and the Library share, so both pages look and work the same: the header with Save all /
// Share all, the selection bar (Save, Share, Print, plus each page's own actions) and sharing itself.

/** Opens the share sheet with [photos] rendered the way they'd be saved. */
/** Shares [photos]; [posted]: an envelope takes them first (not from a photo opened big, which would hide it). */
fun sharePhotos(context: Context, scope: CoroutineScope, vm: CamViewModel, photos: List<CameraSave.Photo>, posted: Boolean = true) = scope.launch {
    // One animation: shared as its GIF.
    photos.singleOrNull()?.takeIf { it.frames != null }?.let { a ->
        vm.gifUri(a.stills, a.frameMs)?.let { shareUris(context, arrayListOf(it), "image/gif") }; return@launch
    }
    val uris = vm.shareAllUris(photos) ?: return@launch
    if (posted) vm.playExtra(Extra.Kind.POST, photos)
    shareUris(context, uris)
}

/** Shares 3D photos and videos as files (one as itself, several as one .zip), so the second eye isn't lost. */
suspend fun shareStereo(context: Context, vm: CamViewModel, photos: List<CameraSave.Photo>) {
    vm.stereoShareUris(photos).takeIf { it.isNotEmpty() }?.let { shareUris(context, it, vm.stereoShareMime(it)) }
}

/** The one place GBCam opens the share sheet: PNGs already prepared through the FileProvider. */
fun shareUris(context: Context, uris: ArrayList<android.net.Uri>, type: String = "image/png") {
    if (uris.isEmpty()) return
    val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    context.startActivity(Intent.createChooser(send.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}

/** Adds [k] to the set or takes it out. */
fun <K> Set<K>.toggled(k: K): Set<K> = if (k in this) this - k else this + k

/**
 * A page's title block. A null action shows its control greyed out, so the layout stays the same while reading.
 * [showDeleted] null leaves the "Show deleted photos" box out (the Library has no deleted photos). [title] null when
 * the top bar already says it.
 */
@Composable
fun PhotosHeader(
    title: String?, line: String, onSaveAll: (() -> Unit)?, onShareAll: (() -> Unit)?, hint: String? = null, showAll: Boolean = true,
    showDeleted: Boolean? = null, onShowDeleted: (() -> Unit)? = null, more: (@Composable () -> Unit)? = null,
    /** Photos that look like one color picture: which ones, and what opens them. They take the hint's place, so nothing moves. */
    /** Found sets: their label (with an HDR one's icon) and what tapping does. */
    sets: List<Pair<String, () -> Unit>> = emptyList(),
) {
    Column {
        if (title != null) Text(title, style = MaterialTheme.typography.titleLarge)
        // Two lines reserved, so the big pixel font fits and nothing below moves when the text changes.
        Text(line, style = MaterialTheme.typography.bodySmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (showDeleted != null) CheckRow(showDeleted, { onShowDeleted?.invoke() }, "Show deleted photos", enabled = onShowDeleted != null)
        if (showAll) Row(verticalAlignment = Alignment.CenterVertically) {
            AppTonalButton(shape = btnShape(), border = pxBorder(), onClick = { onSaveAll?.invoke() }, enabled = onSaveAll != null) {
                GbIcon(Icons.Default.Collections); Text("Save all")
            }
            Spacer(Modifier.width(6.dp))
            AppTonalButton(shape = btnShape(), border = pxBorder(), onClick = { onShareAll?.invoke() }, enabled = onShareAll != null) {
                GbIcon(Icons.Default.Share); Text("Share all")
            }
        }
        // The 3DS and Player buttons fill their height: a gap, or the two rows touch.
        if (more != null && showAll && (LocalCtrLook.current || LocalPlayerLook.current)) Spacer(Modifier.height(6.dp))
        more?.invoke()
        if (hint != "") Row(Modifier.height(32.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (sets.isEmpty()) Text(hint ?: "Hold a photo to select.", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sets.forEach { (which, open) ->
                Row(Modifier.fillMaxHeight().clickable(onClick = open).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    GbIcon(if (which.startsWith("HDR")) Icons.Default.HdrOn else Icons.Default.Palette); Text(if (which.startsWith("HDR")) which else "Color set $which", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
                }
            }
        }
    }
}

/**
 * Shown instead of the header while photos are selected: the count, All / Cancel, and the actions for just those
 * photos. Save, Share and Print are the same everywhere; [extra] adds the page's own (Recover / Delete on the
 * Album, Remove in the Library).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SelectionBar(
    /** [all]: every photo on the page is picked, so All says None. */
    vm: CamViewModel, photos: List<CameraSave.Photo>, all: Boolean, onAll: () -> Unit, onCancel: () -> Unit,
    onShare: () -> Unit, onPrint: (() -> Unit)?, onCombine: (() -> Unit)? = null,
    /** Save for photos that aren't drawn from pixels (3D photos: their files); else Save all's window. */
    onSave: (() -> Unit)? = null,
    /** The page's main action, first in the row (the Cartridge's Keep), so it never needs scrolling to. */
    lead: @Composable RowScope.() -> Unit = {},
    extra: @Composable RowScope.() -> Unit = {},
) {
    PickBar(vm, photos.size, all, onAll, onCancel) {
        // What opens a pop-up keeps the photos picked until it's really done ([CamViewModel.pickDone]), so Cancel there
        // loses nothing.
            val ready = vm.busy == null
            lead()
            AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = ready,
                onClick = { onSave?.invoke() ?: vm.askSaveAll(photos) }) { GbIcon(Icons.Default.Download); Text("Save") }
            AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = ready, onClick = { onShare(); onCancel() }) { GbIcon(Icons.Default.Share); Text("Share") }
            if (onPrint != null) AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = ready, onClick = { onPrint() }) { GbIcon(Icons.Default.Print); Text("Print") }
            // Three photos through red, green and blue filters (and maybe one without) make one colour picture.
            if (onCombine != null && photos.size in 3..4 && photos.all { it.width == photos[0].width && it.height == photos[0].height })
                AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = ready, onClick = { onCombine() }) { GbIcon(Icons.Default.Palette); Text("Combine colors") }
            // Double exposure, HDR, panorama or an animation from two or more.
            if (photos.size >= 2 && photos.none { it.stereo != null }) AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = ready,
                onClick = { vm.merging = photos }) { GbIcon(Icons.Default.Layers); Text("Merge…") }
            extra()
    }
}

/**
 * The bar at the bottom while picking, on every page that picks (photos, 3D photos, frames): the count, All (None once
 * everything is), Cancel, and [actions] in one row that scrolls sideways.
 */
@Composable
internal fun PickBar(vm: CamViewModel, count: Int, all: Boolean, onAll: () -> Unit, onCancel: () -> Unit, actions: @Composable RowScope.() -> Unit) =
    InColors(LocalSuper.current?.picked) {
        // Pinned at the bottom of the page while selecting, so it's there however far down you are.
        val c = MaterialTheme.colorScheme
        Column(Modifier.fillMaxWidth().gridCover().background(c.surface).drawBehind { drawRect(c.primary, size = androidx.compose.ui.geometry.Size(size.width, 2.dp.toPx())) }
            // Above the system gesture area too, or a sideways swipe on the buttons switches apps instead of scrolling.
            .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.navigationBars
                .union(androidx.compose.foundation.layout.WindowInsets.mandatorySystemGestures)
                .only(androidx.compose.foundation.layout.WindowInsetsSides.Bottom))
            // The Player's dock has its picked page's name standing out above it.
            .padding(16.dp, 8.dp, 16.dp, if (LocalPlayerLook.current) 24.dp else 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$count selected", style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
                AppTextButton(shape = btnShape(), onClick = { vm.sfx(if (all) Sfx.CLOSE else Sfx.CLICK); if (all) onCancel() else onAll() }) { Text(if (all) "None" else "All") }
                AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onCancel() }) { Text("Cancel") }
            }
            Text("Tap to add or remove.", style = MaterialTheme.typography.bodySmall)
            ScrollRow(Modifier.fillMaxWidth(), 6.dp, content = actions)
        }
    }

/** On a picked tile: a ring (unless its frame or glass says it, [ring]) and a check badge, in the theme's colours. */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.PickedMark(ring: Boolean) {
    val c = MaterialTheme.colorScheme
    if (ring) Box(Modifier.matchParentSize().border(3.dp, c.primary, pxShape(6.dp)))
    Box(Modifier.align(Alignment.TopStart).padding(4.dp).size(22.dp).clip(pxShape(11.dp)).background(c.primary).border(2.dp, c.onPrimary, pxShape(11.dp)),
        contentAlignment = Alignment.Center) { CheckMark(c.onPrimary) }
}

/** A tile's hop (1..0): when it's picked, and when a copy of it has gone off ([sent]). In cells, up: [hopUp]. */
@Composable
internal fun rememberHop(key: Any?, picked: Boolean, sent: Boolean = false): () -> Float {
    val extras = LocalExtras.current
    val hop = remember(key) { androidx.compose.animation.core.Animatable(0f) }
    val spring = remember { androidx.compose.animation.core.spring<Float>(dampingRatio = 0.35f, stiffness = 900f) }
    var was by remember(key) { mutableStateOf(picked) }
    LaunchedEffect(picked) { if (picked != was) { was = picked; if (picked && extras) { hop.snapTo(1f); hop.animateTo(0f, spring) } } }
    var wasSent by remember(key) { mutableStateOf(false) }
    LaunchedEffect(sent) { if (!sent && wasSent) { hop.snapTo(1f); hop.animateTo(0f, spring) }; wasSent = sent }
    return { hop.value }
}
