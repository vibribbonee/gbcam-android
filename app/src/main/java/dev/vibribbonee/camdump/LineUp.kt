package dev.vibribbonee.camdump

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Lining up photos of the same thing (Combine colors, Merge…): the camera moved a little between the shots. Each photo
 * has a shift in whole pixels; [moving] is the one that goes along when the picture is dragged.
 */
class LineUp(count: Int) {
    var shifts by mutableStateOf(List(count) { 0 to 0 })
    var moving by mutableStateOf<Int?>(null)
    fun of(i: Int) = shifts.getOrElse(i) { 0 to 0 }
    fun apply(photos: List<CameraSave.Photo>): List<CameraSave.Photo> = photos.mapIndexed { i, p ->
        val (dx, dy) = of(i)
        if (dx == 0 && dy == 0) p else CameraSave.Photo(p.index, p.slot, p.width, p.height, ColorCombine.shift(p.pixels, p.width, p.height, dx, dy), deleted = false, empty = false, label = p.label,
            color = p.color?.let { c -> ColorCombine.Layers(c.width, c.height, c.layers.map { l -> l?.let { ColorCombine.shift(it, c.width, c.height, dx, dy) } }, c.gains) })
    }
    companion object { const val FAR = 16 }
}

/** Dragging the picture ([w] pixels wide) moves the picked photo. */
internal fun Modifier.dragsLineUp(vm: CamViewModel, line: LineUp, w: Int): Modifier = line.moving?.let { k -> pointerInput(line, k, w) {
    var acc = Offset.Zero; var base = 0 to 0
    detectDragGestures(onDragStart = { acc = Offset.Zero; base = line.of(k) }) { change, d ->
        change.consume(); acc += d
        val cell = size.width / w.toFloat()
        val next = (base.first + (acc.x / cell).roundToInt()).coerceIn(-LineUp.FAR, LineUp.FAR) to (base.second + (acc.y / cell).roundToInt()).coerceIn(-LineUp.FAR, LineUp.FAR)
        if (next != line.of(k)) { vm.sfx(Sfx.CLICK); line.shifts = line.shifts.mapIndexed { i, s -> if (i == k) next else s } }
    }
} } ?: this

/** "Line up" with Auto (every photo to photo [ref]) and Reset, and right under it which photo the picture drags. */
@Composable
internal fun LineUpControls(vm: CamViewModel, line: LineUp, photos: List<CameraSave.Photo>, names: List<String>, ref: Int) {
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Line up", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            AppTextButton(shape = btnShape(), onClick = {
                vm.sfx(Sfx.CLICK)
                scope.launch {
                    val r = photos[ref]
                    line.shifts = withContext(Dispatchers.Default) { photos.map { if (it === r) 0 to 0 else ColorCombine.bestShift(it.pixels, r.pixels, r.width, r.height) } }
                    vm.sfx(Sfx.SAVED)
                }
            }) { Text("Auto") }
            if (line.shifts.any { it != 0 to 0 }) AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); line.shifts = List(photos.size) { 0 to 0 } }) { Text("Reset") }
        }
        ChipRow { photos.indices.forEach { k -> PxChip(line.moving == k, { vm.sfx(Sfx.CLICK); line.moving = if (line.moving == k) null else k }, { Text(names[k]) }) } }
        if (line.moving != null) Text("Drag the picture to move it.", style = MaterialTheme.typography.bodySmall)
    }
}
