package dev.vibribbonee.camdump

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/** Game Boy buttons as [MiniGb.held] bits. */
internal object Pad {
    const val A = 1; const val B = 2; const val SELECT = 4; const val START = 8
    const val RIGHT = 0x10; const val LEFT = 0x20; const val UP = 0x40; const val DOWN = 0x80

    /** Where the buttons sit in a [w] × [h] area: the cross left, B and A right, Select and Start below. */
    class Layout(val w: Float, val h: Float) {
        val r = minOf(w * 0.17f, h * 0.30f)
        val cross = Offset(w * 0.24f, h * 0.42f)
        val a = Offset(w * 0.86f, h * 0.34f)
        val b = Offset(w * 0.66f, h * 0.50f)
        val ab = r * 0.52f
        val select = Offset(w * 0.37f, h * 0.84f)
        val start = Offset(w * 0.63f, h * 0.84f)
        val pill = Size(r * 1.0f, r * 0.34f)

        /**
         * The buttons a finger at [p] holds. The cross gives one direction at a time (LSDj has no use for two, and a
         * thumb a little off would move both ways). A finger that already held something ([was]) stays with that part
         * of the pad, wherever it slides: it can turn on the cross and roll between B and A, but not let go by accident.
         */
        fun at(p: Offset, was: Int = 0): Int {
            val d = p - cross; val far = d.getDistance()
            if (was and 0xF0 != 0 || was == 0 && far < r * 1.6f && far > r * 0.12f) {
                if (far < r * 0.12f) return was
                val x = kotlin.math.abs(d.x); val y = kotlin.math.abs(d.y)
                // Near a diagonal it keeps the way it had.
                val across = if (was and (LEFT or RIGHT) != 0) x > y * 0.7f else if (was and (UP or DOWN) != 0) x > y * 1.4f else x > y
                return if (across) { if (d.x > 0) RIGHT else LEFT } else if (d.y > 0) DOWN else UP
            }
            // Between A and B: both (LSDj's B+A).
            val da = (p - a).getDistance(); val db = (p - b).getDistance()
            if (da < ab * 1.5f || db < ab * 1.5f) { if (was == 0 || was and (A or B) != 0) return if (kotlin.math.abs(da - db) < ab * 0.5f) A or B else if (da < db) A else B }
            if (was != 0) return was
            fun inPill(c: Offset) = kotlin.math.abs(p.x - c.x) < pill.width * 0.75f && kotlin.math.abs(p.y - c.y) < pill.height * 2.2f
            if (inPill(select)) return SELECT
            if (inPill(start)) return START
            return 0
        }
    }

    /** Every finger on the pad, by its number: what each holds, and all of them together. */
    class Fingers {
        private val on = HashMap<Long, Int>()
        fun move(l: Layout, down: List<Pair<Long, Offset>>): Int {
            on.keys.retainAll(down.map { it.first }.toSet())
            down.forEach { (id, p) -> on[id] = l.at(p, on[id] ?: 0) }
            return on.values.fold(0) { m, b -> m or b }
        }
    }
}

/** LSDj full screen: its picture over the buttons. Leaving asks what to do with changes. */
@Composable
fun LsdjDialog(vm: CamViewModel) {
    val m = vm.lsdjMachine ?: return
    var asking by remember { mutableStateOf(false) }; var tuning by remember { mutableStateOf(false) }
    fun leave() { if (vm.lsdjChanged()) asking = true else vm.closeLsdj(false) }
    // Runs only while GBCam is on screen; stops for the question.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(m, owner, asking) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) { m.stop(); vm.parkLsdj() } else if (e == Lifecycle.Event.ON_START && !asking) m.start() }
        owner.lifecycle.addObserver(obs)
        if (!asking && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) m.start()
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    Dialog(onDismissRequest = { leave() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // The phone going to sleep would stop the song.
        val view = androidx.compose.ui.platform.LocalView.current
        DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
        val bg = MaterialTheme.colorScheme.surface; val ink = MaterialTheme.colorScheme.onSurface
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = bg, contentColor = ink) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { leave() }, modifier = Modifier.semantics { contentDescription = "Close LSDj" }) { SmallIcon(Icons.Default.Close) }
                Text(vm.machineSong?.name?.ifBlank { null } ?: "LSDj", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.sfx(Sfx.CLICK); tuning = !tuning }, modifier = Modifier.semantics { contentDescription = "Screen and sound" }) { SmallIcon(Icons.Default.Tune, if (tuning) MaterialTheme.colorScheme.primary else ink) }
                if (vm.recording) Text("%d:%02d".format(vm.recordedSecs.toInt() / 60, vm.recordedSecs.toInt() % 60), style = MaterialTheme.typography.bodyMedium)
                IconButton(onClick = { vm.toggleRecord() }, modifier = Modifier.semantics { contentDescription = if (vm.recording) "Stop recording" else "Record" }) {
                    SmallIcon(if (vm.recording) Icons.Default.StopCircle else Icons.Default.FiberManualRecord, if (vm.recording) MaterialTheme.colorScheme.error else ink)
                }
            }
            if (tuning) Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ScreenChips(vm, vm.lsdjLcd) { vm.pickLsdjLcd(it) }
                ChipRow {
                    // "Console", so it isn't mistaken for the Color screen above.
                    MenuChip("Console: " + if (m.color) "Color" else "Game Boy", Icons.Default.VideogameAsset, listOf("Game Boy", "Color"), if (m.color) 1 else 0) { if ((it == 1) != m.color) vm.toggleLsdjColor() }
                    PxChip(vm.songHum, { vm.sfx(Sfx.CLICK); vm.toggleSongHum() }, { Text("Hum") }, icon = Icons.Default.MusicNote)
                    if (vm.borders.isNotEmpty()) MenuChip("Border: ${vm.lsdjBorder?.name ?: "None"}", Icons.Default.Tv, listOf("None") + vm.borders.map { it.name }, vm.borders.indexOfFirst { it.id == vm.lsdjBorder?.id } + 1) { i ->
                        vm.pickLsdjBorder(if (i == 0) 0L else vm.borders[i - 1].id) }
                }
            }
            if (m.failed) Text("LSDj stopped. Is it the right game file?", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            // On a wide window the picture leaves room for the buttons.
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val border = vm.lsdjBorder; val shape = border?.let(::borderRatio) ?: (160f / 144f)
                val high = minOf((if (border != null) maxWidth else maxWidth - 16.dp) / shape, maxHeight * 0.6f)
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    LsdjPicture(vm, m, border, Modifier.size(high * shape, high))
                    PadArea(m, ink, Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
        }
    }
    if (asking) {
        val alone = vm.machineSong != null
        AlertDialog(modifier = Modifier.popOpen().screenGrid(), onDismissRequest = { asking = false },
            title = { Text("Keep your changes?") },
            text = { Text(when { alone -> "Kept in GBCam."; vm.songsUri != null -> "Written to the backup."; else -> "Written to the cartridge." }) },
            confirmButton = { AppButton(shape = btnShape(), onClick = { asking = false; vm.closeLsdj(true) }) { Text(if (alone) "Keep" else "Write") } },
            dismissButton = { Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AppTextButton(shape = btnShape(), onClick = { asking = false; vm.closeLsdj(false) }) { Text("Throw away") }
                AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); asking = false }) { Text("Back") }
            } })
    }
}

/** The picture, in whole pixels as big as fits, on the picked screen and in its border ([LiveScreen]). */
@Composable
private fun LsdjPicture(vm: CamViewModel, m: LsdjMachine, border: KeptFrame?, modifier: Modifier) {
    val w = if (border?.player == true) PlayerBorders.W else if (border != null) SgbBorder.W else 160
    val h = if (border != null) SgbBorder.H else 144
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val k = maxOf(1, minOf(constraints.maxWidth / w, constraints.maxHeight / h))
        val lcd = vm.lsdjLcd; val colors = vm.palette.colors
        // Plain until the screen is worked out.
        val live by androidx.compose.runtime.produceState<LiveScreen?>(null, lcd, border, colors, m.color, k) {
            val b = border?.let { vm.keptPicture(it) }?.takeIf { it.width == w && it.height == h }
            if (value == null) value = withContext(Dispatchers.Default) { LiveScreen.make(LcdSpec(), b, colors, m.color, k) }
            if (lcd.enabled) value = withContext(Dispatchers.Default) { LiveScreen.make(lcd, b, colors, m.color, k) } else value = withContext(Dispatchers.Default) { LiveScreen.make(LcdSpec(), b, colors, m.color, k) }
        }
        Canvas(Modifier.fillMaxSize()) {
            val s = live ?: return@Canvas
            s.take(m, m.frames)
            translate(kotlin.math.floor((size.width - s.width * k) / 2), kotlin.math.floor((size.height - s.height * k) / 2)) { drawIntoCanvas { s.draw(it.nativeCanvas) } }
        }
    }
}

/** The buttons; every finger counts, so Select + a direction, A + a direction and B + A work as on the console. */
@Composable
private fun PadArea(m: LsdjMachine, ink: Color, modifier: Modifier) {
    val haptic = LocalHapticFeedback.current
    var shown by remember { mutableIntStateOf(0) }
    // Leaving mid-press lets go.
    DisposableEffect(m) { onDispose { m.press(0) } }
    Box(modifier
        // The phone's swipe back from the edge starts right beside the cross: not there.
        .systemGestureExclusion { c -> val l = Pad.Layout(c.size.width.toFloat(), c.size.height.toFloat()); androidx.compose.ui.geometry.Rect(0f, l.cross.y - l.r * 1.3f, l.cross.x, l.cross.y + l.r * 1.3f) }
        .pointerInput(m) {
        val fingers = Pad.Fingers()
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                val was = m.held
                val mask = fingers.move(Pad.Layout(size.width.toFloat(), size.height.toFloat()), e.changes.filter { it.pressed }.map { it.id.value to it.position })
                e.changes.forEach { it.consume() }
                if (mask != was) {
                    if (mask and was.inv() != 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    m.press(mask); shown = mask
                }
            }
        }
    }) {
        Canvas(Modifier.fillMaxSize()) { drawPad(Pad.Layout(size.width, size.height), shown, ink) }
    }
}

private fun DrawScope.drawPad(l: Pad.Layout, held: Int, ink: Color) {
    fun fill(on: Boolean) = if (on) ink else ink.copy(alpha = 0.22f)
    // The cross: four arms round a middle.
    val t = l.r * 0.36f
    val c = l.cross
    drawRoundRect(ink.copy(alpha = 0.22f), Offset(c.x - t, c.y - t), Size(t * 2, t * 2))
    listOf(Pad.UP to Offset(0f, -1f), Pad.DOWN to Offset(0f, 1f), Pad.LEFT to Offset(-1f, 0f), Pad.RIGHT to Offset(1f, 0f)).forEach { (bit, d) ->
        val tl = if (d.x != 0f) Offset(c.x + (if (d.x > 0) t else -l.r), c.y - t) else Offset(c.x - t, c.y + (if (d.y > 0) t else -l.r))
        val sz = if (d.x != 0f) Size(l.r - t, t * 2) else Size(t * 2, l.r - t)
        drawRoundRect(fill(held and bit != 0), tl, sz, CornerRadius(t * 0.3f))
        // A small arrow on each arm.
        val tip = c + d * (l.r * 0.82f); val back = c + d * (l.r * 0.56f); val side = Offset(-d.y, d.x) * (t * 0.45f)
        drawPath(Path().apply { moveTo(tip.x, tip.y); lineTo(back.x + side.x, back.y + side.y); lineTo(back.x - side.x, back.y - side.y); close() },
            if (held and bit != 0) Color.Black.copy(alpha = 0.35f) else ink.copy(alpha = 0.55f))
    }
    // B and A.
    listOf(Triple(Pad.B, l.b, "B"), Triple(Pad.A, l.a, "A")).forEach { (bit, p, _) ->
        drawCircle(fill(held and bit != 0), l.ab, p)
        drawCircle(ink.copy(alpha = 0.5f), l.ab, p, style = androidx.compose.ui.graphics.drawscope.Stroke(l.ab * 0.08f))
    }
    letter(l.b + Offset(0f, l.ab * 1.55f), 'B', ink, l.ab * 0.09f)
    letter(l.a + Offset(0f, l.ab * 1.55f), 'A', ink, l.ab * 0.09f)
    // Select and Start: tilted pills, as on the console.
    listOf(Pad.SELECT to l.select, Pad.START to l.start).forEach { (bit, p) ->
        drawRoundRect(fill(held and bit != 0), p - Offset(l.pill.width / 2, l.pill.height / 2), l.pill, CornerRadius(l.pill.height / 2))
    }
    // As wide as the pill at most, so the two never touch.
    val k = minOf(l.pill.height * 0.16f, l.pill.width / 36f)
    word(l.select + Offset(0f, l.pill.height * 0.6f + 6 * k), "SELECT", ink, k)
    word(l.start + Offset(0f, l.pill.height * 0.6f + 6 * k), "START", ink, k)
}

/** A label in the app's own 5×7 letters, centred on [at], [k] pixels per font pixel. */
private fun DrawScope.word(at: Offset, s: String, ink: Color, k: Float) {
    val w = s.length * 6 * k - k
    s.forEachIndexed { i, ch -> letter(Offset(at.x - w / 2 + i * 6 * k + 2.5f * k, at.y), ch, ink, k) }
}

private fun DrawScope.letter(at: Offset, ch: Char, ink: Color, k: Float) {
    val g = PixelFont.glyphs[ch.code] ?: return
    for (y in 0 until 7) for (x in 0 until 5) if (g[y * 5 + x]) drawRect(ink.copy(alpha = 0.7f), Offset(at.x + (x - 2.5f) * k, at.y + (y - 3.5f) * k), Size(k, k))
}
