package dev.vibribbonee.camdump

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.Share
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Merge…: two or more photos into one picture (Double exposure, HDR, Panorama → the library) or an animation
 * (a GIF, saved or shared). Modes that need same-size photos only show when they are.
 */
@Composable
fun MergeDialog(vm: CamViewModel, photos: List<CameraSave.Photo>, onDismiss: () -> Unit) {
    val same = photos.all { it.width == photos[0].width && it.height == photos[0].height }
    val modes = Merge.Mode.entries.filter { same || it == Merge.Mode.PANORAMA }
    var mode by remember { mutableStateOf(modes.first()) }
    var blend by remember { mutableStateOf(Merge.Blend.DARKEN) }
    var mix by remember { mutableIntStateOf(8) }
    var vertical by remember { mutableStateOf(false) }
    var speed by remember { mutableIntStateOf(1) }
    val delays = listOf(500, 250, 120)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val w = photos[0].width; val h = photos[0].height
    // Grey shots only (a colour picture merges as its grey version).
    val pics = photos.map { it.pixels }
    val result: Triple<ByteArray, Int, Int>? = remember(mode, blend, mix, vertical) {
        when (mode) {
            Merge.Mode.DOUBLE -> Triple(Merge.doubleExposure(pics, w, h, blend, mix / 16f), w, h)
            Merge.Mode.HDR -> Triple(Merge.hdr(pics, w, h), w, h)
            Merge.Mode.PANORAMA -> Merge.panorama(photos.map { Triple(it.pixels, it.width, it.height) }, vertical)
            Merge.Mode.ANIMATION -> null
        }
    }
    // The animation's preview plays the frames at the chosen speed.
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(mode, speed) { while (mode == Merge.Mode.ANIMATION) { delay(delays[speed].toLong()); frame = (frame + 1) % photos.size } }
    val shown = result?.let { (px, rw, rh) -> CameraSave.Photo(96, -1, rw, rh, px, deleted = false, empty = false) } ?: photos[frame % photos.size]
    val bmp = remember(shown, vm.palette) { evenPixels(PhotoRenderer.render(shown, vm.palette)).asImageBitmap() }
    AlertDialog(
        modifier = Modifier.screenGrid(),
        onDismissRequest = onDismiss,
        title = { Text("Merge ${photos.size} photos") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipRow { modes.forEach { m -> PxChip(mode == m, { vm.sfx(Sfx.CLICK); mode = m }, { Text(m.label) }) } }
                Image(bmp, mode.label, Modifier.fillMaxWidth().heightIn(max = 320.dp).aspectRatio(shown.width.toFloat() / shown.height).noGrid(),
                    filterQuality = FilterQuality.Low)
                when (mode) {
                    Merge.Mode.DOUBLE -> {
                        ChipRow { Merge.Blend.entries.forEach { b -> PxChip(blend == b, { vm.sfx(Sfx.CLICK); blend = b }, { Text(b.label) }) } }
                        if (blend == Merge.Blend.AVERAGE) Level(mix) { mix = it }
                    }
                    Merge.Mode.HDR -> Text("Same shot, different exposures.", style = MaterialTheme.typography.bodySmall)
                    Merge.Mode.PANORAMA -> ChipRow {
                        PxChip(!vertical, { vm.sfx(Sfx.CLICK); vertical = false }, { Text("Side by side") })
                        PxChip(vertical, { vm.sfx(Sfx.CLICK); vertical = true }, { Text("Stacked") })
                    }
                    Merge.Mode.ANIMATION -> ChipRow {
                        listOf("Slow", "Normal", "Fast").forEachIndexed { i, l -> PxChip(speed == i, { vm.sfx(Sfx.CLICK); speed = i }, { Text(l) }) }
                    }
                }
            }
        },
        confirmButton = {
            if (mode == Merge.Mode.ANIMATION) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = {
                    scope.launch { vm.gifUri(photos, delays[speed])?.let { shareUris(context, arrayListOf(it), "image/gif") } }
                }) { GbIcon(androidx.compose.material.icons.Icons.Default.Share); Text("Share") }
                Button(shape = btnShape(), onClick = { vm.saveGif(photos, delays[speed]); onDismiss() }) { Text("Save GIF") }
            } else Button(shape = btnShape(), enabled = result != null, onClick = {
                val (px, rw, rh) = result ?: return@Button
                onDismiss(); vm.keepMerged(px, rw, rh, mode.label, photos)
            }) { Text("Keep in library") }
        },
        dismissButton = { TextButton(shape = btnShape(), onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A row of chips that scrolls sideways instead of wrapping onto more lines. */
@Composable
fun ChipRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { content() }
}
