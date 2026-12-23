package dev.vibribbonee.camdump

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.round

/** The smaller effects of GB mode, all under one switch (Settings → Effects → The rest: [CamViewModel.extraFx]). */
class Extra(val kind: Kind, val photos: List<CameraSave.Photo>, val at: Offset? = null) {
    enum class Kind(val ms: Float) { /** Sharing: into an envelope, off the top. */ POST(1150f), /** Photo! rolls: a strip of film runs past. */ FILM(1700f), /** Opening a photo, for its preview in Settings. */ GROW(1250f) }
    val done = CompletableDeferred<Unit>()
}

private const val FRAMES = 8
/** How long a deleted photo takes to turn over. */
internal const val TURN_MS = 240

@Composable
fun ExtraOverlay(vm: CamViewModel) {
    val s = vm.extra ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val pal = vm.palette
    val shades = vm.fxShades
    val pics = remember(s, pal) { s.photos.take(if (s.kind == Extra.Kind.FILM) FRAMES else POSTED).map { evenPixels(PhotoRenderer.render(it, pal)).asImageBitmap() } }
    var t by remember(s) { mutableFloatStateOf(0f) }
    LaunchedEffect(s) {
        val start = withFrameNanos { it }; var cue = 0
        vm.sfx(Sfx.SWISH)
        while (t < s.kind.ms) {
            t = (withFrameNanos { it } - start) / 1e6f
            if (s.kind == Extra.Kind.POST) {
                if (cue == 0 && t >= POST_IN) { cue = 1; vm.sendHit() }
                else if (cue == 1 && t >= POST_GO) { cue = 2; vm.sfx(Sfx.SWISH) }
            // The film ticks through, a hole at a time.
            } else if (s.kind == Extra.Kind.FILM) while (cue < t / 90f) { cue++; vm.sendTick(if (cue % 2 == 0) 0.35f else 0.2f) }
        }
        s.done.complete(Unit)
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.drawBehind { when (s.kind) {
        Extra.Kind.POST -> post(pics, s.photos.size, shades, cell, t)
        Extra.Kind.FILM -> film(pics, shades, cell, t / s.kind.ms)
        Extra.Kind.GROW -> grow(pics.first(), (s.at ?: Offset.Zero) - origin, shades, cell, t)
    } })
}

/** Several shared: up to this many drop in, one after another. */
private const val POSTED = 3
private const val POST_NEXT = 110f
/** A photo's card opening out of [from] in eight steps, and back into it. */
private fun DrawScope.grow(pic: ImageBitmap, from: Offset, shades: List<Color>, cell: Float, t: Float) {
    fun snap(v: Float) = fxSnap(v, cell)
    val g = round((if (t < 220f) t / 220f else if (t > 1050f) 1f - (t - 1050f) / 180f else 1f).coerceIn(0f, 1f) * 8f) / 8f
    val side = TileSize.on(size); val pw = snap(side + (minOf(size.width, size.height) * 0.8f - side) * g); val ph = snap(pw * pic.height / pic.width)
    val c = from + (Offset(size.width / 2f, size.height * 0.4f) - from) * g
    val x = snap(c.x - pw / 2f); val y = snap(c.y - ph / 2f); val b = snap(5 * cell * g); val low = snap(26 * cell * g)
    if (g > 0f) { fxRect(shades[3], Offset(x - b - cell, y - b - cell), Size(pw + 2 * b + 2 * cell, ph + 2 * b + low + 2 * cell), cell); fxRect(shades[0], Offset(x - b, y - b), Size(pw + 2 * b, ph + 2 * b + low), cell) }
    drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(x.toInt(), y.toInt()), IntSize(pw.toInt(), ph.toInt()), filterQuality = FilterQuality.Low)
    // The controls under it.
    if (g >= 1f) for (k in 0 until 3) fxRect(shades[2], Offset(x + k * snap(pw * 0.32f), y + ph + 8 * cell), Size(snap(pw * 0.27f), 9 * cell), cell)
}

private const val POST_UP = 220f
private const val POST_IN = 520f
private const val POST_GO = 800f

/** An envelope comes up, the photo drops in, the flap shuts, and it's off over the top. */
private fun DrawScope.post(pics: List<ImageBitmap>, count: Int, shades: List<Color>, cell: Float, t: Float) {
    fun snap(v: Float) = fxSnap(v, cell)
    val kind = Bundle.of(count)
    val side = minOf(size.width, size.height) * 0.3f
    val pw = snap(side); val ph = snap(side * 112f / 128f)
    val w = snap(pw * kind.wide); val h = snap(ph * kind.high)
    val up = (t / POST_UP).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) }
    val go = ((t - POST_GO) / (Extra.Kind.POST.ms - POST_GO)).coerceIn(0f, 1f)
    val rest = size.height * 0.55f
    // Dips a little before it goes.
    val y = snap(size.height + h * 0.6f + (rest - size.height - h * 0.6f) * up - (go * go * 1.15f - go * 0.15f) * (rest + h * 1.6f))
    val x = snap(size.width / 2f - w / 2f)
    // The last one is in at POST_IN, the others before it.
    val first = POST_UP * 0.5f; val fall = POST_IN - first - POST_NEXT * (pics.size - 1)
    fun drop(k: Int) = ((t - first - POST_NEXT * k) / fall).coerceIn(0f, 1f)
    val shut = ((t - POST_IN) / (POST_GO - POST_IN - 60f)).coerceIn(0f, 1f)
    val px = snap(size.width / 2f - pw / 2f)
    fun photo(pic: ImageBitmap, f: Float) {
        val py = snap(-ph - 3 * cell + (y + cell * 6 + ph) * f * f)
        if (FxLook.soft) { softPrint(pic, Offset(px, py), Size(pw, ph)); return }
        drawRect(shades[3], Offset(px - 2 * cell, py - 2 * cell), Size(pw + 4 * cell, ph + 4 * cell)); drawRect(shades[0], Offset(px - cell, py - cell), Size(pw + 2 * cell, ph + 2 * cell))
        drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(px.toInt(), py.toInt()), IntSize(pw.toInt(), ph.toInt()), filterQuality = FilterQuality.Low)
    }
    drawBundle(kind, shades, Offset(x, y), w, h, cell, open = 1f - shut, down = false, full = Bundle.stuffed(count), built = up) {
        for (k in pics.indices.reversed()) if (drop(k) < 1f) photo(pics[k], drop(k))
    }
}

/** A strip of negatives runs past from right to left, sprocket holes and all: [f] 0..1. */
private fun DrawScope.film(pics: List<ImageBitmap>, shades: List<Color>, cell: Float, f: Float) {
    if (pics.isEmpty()) return
    fun snap(v: Float) = fxSnap(v, cell)
    val pw = snap(minOf(size.width, size.height) * 0.36f); val ph = snap(pw * 112f / 128f); val gap = 4 * cell; val edge = 9 * cell
    val long = pics.size * (pw + gap) + gap; val h = ph + 2 * edge
    val x = snap(size.width - (size.width + long) * f); val y = snap(size.height * 0.4f - h / 2f)
    drawRect(shades[3], Offset(x, y), Size(long, h))
    var k = x + 3 * cell
    while (k < x + long - 3 * cell) {
        if (k > -4 * cell && k < size.width) { fxRect(shades[0], Offset(k, y + 3 * cell), Size(4 * cell, 3 * cell), cell); fxRect(shades[0], Offset(k, y + h - 6 * cell), Size(4 * cell, 3 * cell), cell) }
        k += 8 * cell
    }
    pics.forEachIndexed { i, p ->
        val px = x + gap + i * (pw + gap)
        if (px < size.width && px + pw > 0f) drawImage(p, IntOffset.Zero, IntSize(p.width, p.height), IntOffset(px.toInt(), (y + edge).toInt()), IntSize(pw.toInt(), ph.toInt()), filterQuality = FilterQuality.Low)
    }
}

/** A deleted photo turning up or away as Show deleted is switched: it opens out from its middle, like a card turned over. */
@Composable
internal fun Modifier.turnsUp(vm: CamViewModel, p: CameraSave.Photo): Modifier {
    if (!p.deleted || !vm.gbMode) return this
    val open = remember(p.index) { Animatable(if (vm.deletedTurn > 0) 0f else 1f) }
    // Only its direction counts: starting again at the end would hold up the last ones.
    val away = vm.deletedTurn < 0
    LaunchedEffect(away) {
        if (away) open.animateTo(0f, tween(TURN_MS)) else if (open.value < 1f) open.animateTo(1f, tween(TURN_MS, delayMillis = 60 * (p.index.coerceAtLeast(0) % 3)))
    }
    val back = vm.fxShades[if (FxLook.soft) 1 else 2]; val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    return drawWithContent {
        val f = open.value
        if (f >= 1f) { drawContent(); return@drawWithContent }
        // First half: the back of the card, narrowing; second half: the photo, widening. Whole cells, never squeezed.
        val half = round(size.width / 2f * kotlin.math.abs(f * 2f - 1f) / cell) * cell
        clipRect(left = size.width / 2f - half, right = size.width / 2f + half) { if (f < 0.5f) drawRect(back) else this@drawWithContent.drawContent() }
    }
}

/** The picture before a change of palette or frame, wiped off [now]: a line goes down it. Nothing for the first one, or a change of photo ([key]). */
@Composable
internal fun WipedOff(vm: CamViewModel, now: ImageBitmap, key: Any?, paper: Color) {
    var last by remember(key) { mutableStateOf(now) }
    var old by remember(key) { mutableStateOf<ImageBitmap?>(null) }
    val f = remember(key) { Animatable(1f) }
    LaunchedEffect(now, key) {
        if (now === last) return@LaunchedEffect
        val was = last; last = now
        if (!vm.extrasOn) return@LaunchedEffect
        old = was; f.snapTo(0f)
        try { f.animateTo(1f, tween(260, easing = LinearEasing)) } finally { old = null }
    }
    val o = old ?: return
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat(); val ink = vm.fxShades[3]
    Canvas(Modifier.fillMaxSize()) {
        val y = round(size.height * f.value / cell) * cell
        clipRect(top = y) {
            drawRect(paper)
            val k = minOf(size.width / o.width, size.height / o.height); val w = o.width * k; val h = o.height * k
            drawImage(o, IntOffset.Zero, IntSize(o.width, o.height), IntOffset(((size.width - w) / 2f).toInt(), ((size.height - h) / 2f).toInt()), IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.Low)
        }
        drawRect(ink, Offset(0f, y), Size(size.width, cell))
    }
}

/** The last picture a printer emulator sent ([n]th), fed up out of a slot line by line. */
@Composable
internal fun PaperFeed(vm: CamViewModel, p: CameraSave.Photo, n: Int) {
    val pal = vm.palette
    val pic = remember(p, pal) { evenPixels(PhotoRenderer.render(p, pal)).asImageBitmap() }
    val out = remember { Animatable(0f) }
    LaunchedEffect(n) { if (vm.extrasOn) { out.snapTo(0f); vm.sfx(Sfx.PRINT); out.animateTo(1f, tween(900, easing = LinearEasing)) } else out.snapTo(1f) }
    val cell = (LocalScreenGrid.current?.cellPx ?: with(LocalDensity.current) { 2.dp.roundToPx() }).toFloat()
    val shades = vm.fxShades
    Canvas(Modifier.fillMaxWidth().height(132.dp)) {
        fun snap(v: Float) = fxSnap(v, cell)
        val slot = snap(size.height) - 3 * cell; val room = slot - 2 * cell
        val h = snap(minOf(room - 2 * cell, size.width * 0.7f * p.height / p.width)); val w = snap(h * p.width / p.height)
        val x = snap(size.width / 2f - w / 2f); val lines = 14
        val up = snap((h + 2 * cell) * (out.value * lines).toInt() / lines)
        clipRect(bottom = slot) {
            if (FxLook.soft) softPaper(Offset(x - 2 * cell, slot - up), Size(w + 4 * cell, h + 4 * cell)) else {
            drawRect(shades[3], Offset(x - 3 * cell, slot - up - cell), Size(w + 6 * cell, h + 4 * cell)); drawRect(shades[0], Offset(x - 2 * cell, slot - up), Size(w + 4 * cell, h + 4 * cell)) }
            drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(x.toInt(), (slot - up + cell).toInt()), IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.Low)
        }
        fxRect(shades[3], Offset(x - 6 * cell, slot), Size(w + 12 * cell, 3 * cell), cell); fxRect(shades[2], Offset(x - 5 * cell, slot + cell), Size(w + 10 * cell, cell), cell)
    }
}

/** A cartridge filling up from the bottom: the update coming in ([f] 0..1). */
@Composable
internal fun FillingCart(vm: CamViewModel, f: Float) {
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat(); val shades = vm.fxShades
    val wide = with(LocalDensity.current) { (24 * cell).toDp() }; val high = with(LocalDensity.current) { (26 * cell).toDp() }
    Canvas(Modifier.size(wide, high)) {
        val w = 24 * cell; val h = 26 * cell
        fxRect(shades[3], Offset.Zero, Size(w, h), cell); fxRect(shades[0], Offset(cell, cell), Size(w - 2 * cell, h - 2 * cell), cell)
        val level = round((h - 2 * cell) * f.coerceIn(0f, 1f) / cell) * cell
        fxRect(shades[2], Offset(cell, h - cell - level), Size(w - 2 * cell, level), cell)
        // The label and the notch, over what's in it.
        fxRect(shades[3], Offset(4 * cell, 5 * cell), Size(w - 8 * cell, 11 * cell), cell); fxRect(shades[1], Offset(5 * cell, 6 * cell), Size(w - 10 * cell, 9 * cell), cell)
        fxRect(shades[3], Offset(w - 3 * cell, 0f), Size(3 * cell, 3 * cell), cell)
        for (k in 0 until 3) fxRect(shades[3], Offset((7 + 4 * k) * cell, 20 * cell), Size(2 * cell, 4 * cell), cell)
    }
}

/** The smaller effects are on ([CamViewModel.extrasOn]), for what has no view model at hand. */
val LocalExtras = androidx.compose.runtime.compositionLocalOf { false }

/** Nothing in the library: an open, empty envelope, and a moth flies out. Tap it for another. */
@Composable
internal fun EmptyEnvelope(vm: CamViewModel) {
    if (FxLook.glass) { BlockEmpty(vm); return }
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat(); val shades = vm.fxShades
    var n by remember { mutableStateOf(0) }; val t = remember { Animatable(0f) }
    LaunchedEffect(n) { t.snapTo(0f); kotlinx.coroutines.delay(500); if (n > 0) vm.sfx(Sfx.SWISH); t.animateTo(1f, tween(3200, easing = LinearEasing)) }
    // As big on the phone in every look: Advance's pixels are half the size, so it takes twice as many.
    val k = if (LocalScreenGrid.current?.fine == true) 2f else 1f
    val wide = with(LocalDensity.current) { (70 * k * cell).toDp() }; val high = with(LocalDensity.current) { (56 * k * cell).toDp() }
    Canvas(Modifier.size(wide, high).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClickLabel = "Again") { n++ }) {
        fun snap(v: Float) = fxSnap(v, cell)
        val w = snap(32 * k * cell); val h = snap(22 * k * cell); val at = Offset(snap((size.width - w) / 2f), snap(size.height) - h - cell)
        val f = t.value
        fun moth() {
            if (f <= 0f || f >= 1f) return
            val c = Offset(snap(size.width / 2f + kotlin.math.sin(f * 15f) * 22f * cell * f), snap(at.y + 8 * cell - f * (at.y + 14 * cell) + kotlin.math.sin(f * 40f) * 2f * cell))
            if (FxLook.soft) {
                // The 3DS look: a soft moth, its wings beating smoothly instead of in two pixel poses.
                val beat = kotlin.math.sin(f * 48f * 3.1416f); val body = Offset(size.width / 2f + kotlin.math.sin(f * 15f) * 22f * cell * f, c.y)
                for (side in intArrayOf(-1, 1)) {
                    val ww = 3.5f * cell * (0.35f + 0.65f * kotlin.math.abs(beat)); val wh = 2.6f * cell
                    drawOval(shades[2].copy(alpha = 0.85f), body + Offset(if (side < 0) -ww else 0f, -wh * 0.8f + beat * cell), Size(ww, wh))
                    drawOval(shades[2].copy(alpha = 0.6f), body + Offset(if (side < 0) -ww * 0.7f else 0f, wh * 0.05f), Size(ww * 0.7f, wh * 0.75f))
                }
                drawOval(shades[3], body - Offset(0.6f * cell, 1.5f * cell), Size(1.2f * cell, 3.4f * cell))
                return
            }
            val up = (f * 48f).toInt() % 2 == 0
            drawRect(shades[3], c, Size(cell, 3 * cell))
            for (side in intArrayOf(-1, 1)) for (k in 1..3) drawRect(shades[if (k == 3) 3 else 2], c + Offset(side * k * cell, if (up) -k * cell else (k - 1) * cell), Size(cell, 2 * cell))
        }
        drawBundle(Bundle.ENVELOPE, shades, at, w, h, cell, open = 1f, down = false, full = 0f) { if (f < 0.16f) moth() }
        if (f >= 0.16f) moth()
    }
}
