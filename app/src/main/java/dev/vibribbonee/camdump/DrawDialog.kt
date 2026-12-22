package dev.vibribbonee.camdump

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp

/**
 * Draw on a grey photo or a border ([Draw.Job]): pen, fill, stamps, mirror; undo and redo. A border shows a photo
 * where the screen goes, and nothing is drawn there.
 */
@Composable
fun DrawDialog(vm: CamViewModel, job: Draw.Job, onDismiss: () -> Unit) {
    val w = job.w; val h = job.h; val hole = job.hole
    var px by remember(job) { mutableStateOf(job.px.copyOf()) }
    val undo = remember(job) { ArrayList<ByteArray>() }; val redo = remember(job) { ArrayList<ByteArray>() }
    var steps by remember { mutableIntStateOf(0) }
    var tool by remember { mutableStateOf(Draw.Tool.PEN) }
    var shade by remember { mutableIntStateOf(3) }
    var pen by remember { mutableIntStateOf(1) }
    var picked by remember { mutableIntStateOf(0) }
    var words by remember { mutableStateOf("") }
    var outline by remember { mutableStateOf(true) }
    // The camera's own lettering, once read off a cartridge or ROM file.
    // Ours, then each of the camera's fonts read so far (its main one, handwritten, italic).
    val fonts = remember(vm.cameraFontData, vm.cameraMoreFonts) {
        listOf<Pair<String, Map<Int, PxGlyph>?>>("GBCam" to null) +
            listOfNotNull(vm.cameraFontData?.let { d -> CartFont.glyphs(d)?.let { "Camera" to it } }) +
            vm.cameraMoreFonts.mapNotNull { (n, d) -> CartFont.glyphs(d)?.let { n to it } }
    }
    var font by remember { mutableIntStateOf(0) }
    val letters = fonts.getOrNull(font)?.second
    val wordStamp = remember(words, shade, outline, letters) { Draw.textStamp(words, shade, outline, letters) }
    val stamps = vm.stamps
    val pal = vm.palette
    // Read through [steps], so the buttons follow the lists.
    val canUndo = steps >= 0 && undo.isNotEmpty(); val canRedo = steps >= 0 && redo.isNotEmpty()
    fun push() { undo += px.copyOf(); if (undo.size > 50) undo.removeAt(0); redo.clear(); steps++ }
    val sample = remember(hole, pal) { hole?.let { PhotoRenderer.render(vm.effectPhoto, pal) } }
    val bmp = remember(px, pal) {
        val b = PhotoRenderer.render(CameraSave.Photo(97, -1, w, h, px, deleted = false, empty = false), pal).copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        if (hole != null && sample != null) android.graphics.Canvas(b).drawBitmap(sample, hole.exactCenterX() - sample.width / 2f, hole.exactCenterY() - sample.height / 2f, null)
        evenPixels(b).asImageBitmap()
    }
    AlertDialog(
        modifier = Modifier.popOpen().screenGrid(),
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text(job.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(bmp, "Drawing", Modifier.fillMaxWidth().pictureSize(w / h.toFloat()).noGrid()
                    .onGloballyPositioned { vm.drawAt = it.boundsInRoot() }
                    .pointerInput(tool, shade, pen, picked, stamps.size, wordStamp) {
                        awaitEachGesture {
                            val down = awaitFirstDown(); down.consume()
                            fun at(o: Offset) = (o.x / size.width * w).toInt().coerceIn(0, w - 1) to (o.y / size.height * h).toInt().coerceIn(0, h - 1)
                            push(); val base = px.copyOf()
                            var (lx, ly) = at(down.position)
                            fun put(x: Int, y: Int) {
                                px = when (tool) {
                                    Draw.Tool.PEN -> Draw.line(px.copyOf(), w, h, lx, ly, x, y, pen, shade)
                                    Draw.Tool.FILL -> Draw.fill(base.copyOf(), w, h, x, y, shade)
                                    Draw.Tool.STAMP -> stamps.getOrNull(picked)?.let { Draw.stamp(base.copyOf(), w, h, it, x, y, pen) } ?: px
                                    Draw.Tool.TEXT -> wordStamp?.let { Draw.stamp(base.copyOf(), w, h, it, x, y, pen) } ?: px
                                }.let { Draw.clear(it, w, hole) }
                                lx = x; ly = y
                            }
                            put(lx, ly); vm.sfx(Sfx.CLICK)
                            // A pen draws along; a stamp moves with the finger until let go.
                            if (tool != Draw.Tool.FILL) while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                c.consume(); val (x, y) = at(c.position); if (x != lx || y != ly) put(x, y)
                            }
                            if (tool == Draw.Tool.STAMP || tool == Draw.Tool.TEXT) vm.sfx(Sfx.LAND)
                        }
                    }, filterQuality = FilterQuality.Low)
                ChipRow {
                    Draw.Tool.entries.forEach { t ->
                        PxChip(tool == t, { vm.sfx(Sfx.CLICK); tool = t }, { Text(t.label) }, icon = when (t) {
                            Draw.Tool.PEN -> Icons.Default.Brush; Draw.Tool.FILL -> Icons.Default.FormatColorFill; Draw.Tool.STAMP -> Icons.Default.EmojiEmotions; Draw.Tool.TEXT -> Icons.Default.TextFields })
                    }
                }
                // The four shades of the photo's palette.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (0..3).forEach { s ->
                        Box(Modifier.size(40.dp, 28.dp).background(Color(pal.argb(s))).noGrid()
                            .border(if (shade == s) 3.dp else 1.dp, MaterialTheme.colorScheme.primary)
                            .clickable { vm.sfx(Sfx.CLICK); shade = s })
                    }
                }
                if (tool != Draw.Tool.FILL) ChipRow {
                    (1..3).forEach { n -> PxChip(pen == n, { vm.sfx(Sfx.CLICK); pen = n }, { Text(if (tool == Draw.Tool.PEN) "$n px" else "×$n") }) }
                    if (tool == Draw.Tool.TEXT) PxChip(outline, { vm.sfx(Sfx.CLICK); outline = !outline }, { Text("Outline") })
                }
                if (tool == Draw.Tool.TEXT && fonts.size > 1) ChipRow {
                    fonts.forEachIndexed { k, (n, _) -> PxChip(font == k, { vm.sfx(Sfx.CLICK); font = k }, { Text(n) }) }
                }
                // Type, then tap or drag on the picture to place it.
                if (tool == Draw.Tool.TEXT) androidx.compose.material3.OutlinedTextField(words, { words = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Text") })
                if (tool == Draw.Tool.STAMP) ScrollRow(gap = 6.dp) {
                    stamps.forEachIndexed { i, s ->
                        val thumb = remember(s, pal) {
                            evenPixels(android.graphics.Bitmap.createBitmap(IntArray(s.w * s.h) { k -> s.px[k].let { if (it < 0) 0 else pal.argb(it) } }, s.w, s.h, android.graphics.Bitmap.Config.ARGB_8888)).asImageBitmap()
                        }
                        Box(Modifier.size(48.dp).border(if (picked == i) 3.dp else 1.dp, MaterialTheme.colorScheme.primary).clickable { vm.sfx(Sfx.CLICK); picked = i }) {
                            Image(thumb, "Stamp ${i + 1}", Modifier.fillMaxWidth().aspectRatio(s.w / s.h.toFloat()).noGrid(), filterQuality = FilterQuality.Low)
                        }
                    }
                }
                ChipRow {
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = canUndo, onClick = {
                        vm.sfx(Sfx.CLICK); redo += px; px = undo.removeAt(undo.size - 1); steps++ }) { GbIcon(Icons.AutoMirrored.Default.Undo); Text("Undo") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = canRedo, onClick = {
                        vm.sfx(Sfx.CLICK); undo += px; px = redo.removeAt(redo.size - 1); steps++ }) { GbIcon(Icons.AutoMirrored.Default.Redo); Text("Redo") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.SWISH); push(); px = Draw.clear(Draw.mirror(px.copyOf(), w, h, true), w, hole) }) {
                        GbIcon(Icons.Default.Flip); Text("Mirror")
                    }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.SWISH); push(); px = Draw.clear(Draw.mirror(px.copyOf(), w, h, false), w, hole) }) {
                        GbIcon(Icons.Default.Flip); Text("Mirror down")
                    }
                }
            }
        },
        confirmButton = { AppButton(shape = btnShape(), enabled = canUndo, onClick = { job.keep(px); onDismiss() }) { Text(job.keepLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

