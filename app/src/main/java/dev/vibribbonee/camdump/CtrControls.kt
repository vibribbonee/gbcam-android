package dev.vibribbonee.camdump

import androidx.compose.foundation.Canvas
import androidx.compose.ui.composed
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloat
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.unit.dp

/**
 * The 3DS theme's own controls, after its System Settings (pictures the owner sent): white pill buttons, the picked
 * thing a blue pill, two-choice On / Off white pills (both pressable) with the breathing cursor round the chosen one instead of switches,
 * settings in white panels under a small grey title, a grey page, a grey Back tab in the bottom-left corner. All of it
 * in charcoal when [CtrLook.dark].
 * The shared controls ([PxChip], [PxSwitch], [PxCheckbox], [AppButton]…, [AppCard]) hand over to these when
 * [LocalCtrLook] is on. Our own drawing, never the console's art.
 */
object CtrControls {
    /** The cursor's breathing, read while drawing (not in composition, so a page of them doesn't recompose 60 times a second). */
    @Composable fun beat(): State<Float> {
        val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "ctrCursor")
        return t.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.LinearEasing)), label = "beat")
    }

    /** A pill: [main] = blue with white letters, else white with grey; drawn by [CtrLook.button]. */
    fun Modifier.pill(main: Boolean, enabled: Boolean = true): Modifier = drawBehind { with(CtrLook) { button(main, enabled, corner(size.height - LIP.toPx())) } }

    @Composable
    fun Button(onClick: () -> Unit, modifier: Modifier, enabled: Boolean, main: Boolean, contentPadding: PaddingValues, content: @Composable RowScope.() -> Unit) {
        val ink = when { !enabled -> CtrLook.faint; main -> Color.White; else -> CtrLook.ink }
        Row(modifier.buildBounce().defaultMinSize(minHeight = 42.dp).pill(main, enabled).clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(bottom = CtrLook.LIP).padding(contentPadding),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            CompositionLocalProvider(LocalContentColor provides ink, androidx.compose.material3.LocalTextStyle provides MaterialTheme.typography.labelLarge) { content() }
        }
    }

    /** The press area of a pill, matching its drawn corners. */
    val shape = RoundedCornerShape(CtrLook.CORNER)

    /** A chip: the picked one is the blue pill, the rest white. */
    @Composable
    fun Chip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, icon: ImageVector?, modifier: Modifier) {
        Button(onClick, modifier, true, selected, PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            if (icon != null) { androidx.compose.material3.Icon(icon, null, Modifier.size(18.dp)); androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp)) }
            label()
        }
    }

    /** A slider: a sunken rounded track filled in the page's colour, the knob a small white button with its lip. */
    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Composable
    fun Slider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier, valueRange: ClosedFloatingPointRange<Float>, steps: Int) {
        androidx.compose.material3.Slider(value, onValueChange, modifier, valueRange = valueRange, steps = steps,
            thumb = { Box(Modifier.size(width = 30.dp, height = 28.dp).drawBehind { with(CtrLook) { button(false, true, 9.dp.toPx()) } }) },
            track = { st ->
                val f = ((st.value - st.valueRange.start) / (st.valueRange.endInclusive - st.valueRange.start).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
                Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(CtrLook.groove, cornerRadius = r)
                    drawRoundRect(Color.Black.copy(alpha = 0.10f), Offset.Zero, Size(size.width, size.height * 0.45f), r)
                    if (f > 0f) drawRoundRect(Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(CtrLook.accent, Color.White, 0.3f), CtrLook.accent)),
                        size = Size(maxOf(size.height, size.width * f), size.height), cornerRadius = r)
                }
            })
    }

    /** A switch as two pills, On and Off: the chosen one blue, the other white. No cursor round it (the owner: too noisy). */
    @Composable
    fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit) {
        Row(Modifier.padding(start = 6.dp).semantics(mergeDescendants = true) {
            role = Role.Switch; toggleableState = androidx.compose.ui.state.ToggleableState(checked)
            onClick { onChange(!checked); true } }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(true to "On", false to "Off").forEach { (v, name) ->
                val chosen = v == checked
                Box(Modifier.defaultMinSize(minWidth = 52.dp, minHeight = 32.dp)
                    .drawWithContent {
                        // The chosen one is the blue pill, as a picked chip; the other a white pill you can press.
                        with(CtrLook) { button(chosen, true, corner(size.height - LIP.toPx())) }
                        drawContent()
                    }.clip(shape).clickable { if (!chosen) onChange(v) }.padding(bottom = CtrLook.LIP).padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    Text(name, style = MaterialTheme.typography.labelLarge, color = if (chosen) Color.White else CtrLook.ink)
                }
            }
        }
    }

    /** A checkbox: a rounded white box, blue with a white tick when on. */
    @Composable
    fun Check(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
        Box(Modifier.padding(10.dp).size(26.dp).drawBehind { with(CtrLook) { button(checked, enabled, 7.dp.toPx()) } }.clip(RoundedCornerShape(7.dp))
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange), contentAlignment = Alignment.Center) {
            if (checked) androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Check, null, Modifier.size(18.dp), tint = Color.White)
        }
    }

    /**
     * A photo tile as a print, as its album shows them: a white frame round the picture with a soft shadow; [picked]
     * puts a red rounded frame round it; [film] (an animation) gets black sprocket strips down both sides instead.
     */
    fun Modifier.print(picked: Boolean, film: Boolean): Modifier = drawBehind {
        val m = 4.dp.toPx()
        if (picked) {
            val o = 3.dp.toPx(); val r = CornerRadius(7.dp.toPx())
            drawRoundRect(Color(0xFFD8343C), Offset(-o, -o), Size(size.width + 2 * o, size.height + 2 * o), r)
            drawRect(Color.White, Offset(-o + 3.dp.toPx(), -o + 3.dp.toPx()), Size(size.width + 2 * o - 6.dp.toPx(), size.height + 2 * o - 6.dp.toPx()))
        } else {
            // Square, like a print.
            drawRect(Color.Black.copy(alpha = 0.14f), Offset(0f, 1.5.dp.toPx()), size)
            drawRect(Color.White, size = size)
            drawRect(Color(0xFFD6D6D6), size = size, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
        }
        if (film) {
            val band = m * 2.2f
            for (x in listOf(-band + m, size.width - m)) {
                drawRect(Color(0xFF1E1E1E), Offset(x, 0f), Size(band, size.height))
                val hole = band * 0.42f; var y = hole * 0.8f
                while (y + hole < size.height) { drawRoundRect(Color.White, Offset(x + (band - hole) / 2, y), Size(hole, hole * 0.8f), CornerRadius(1.dp.toPx())); y += hole * 1.9f }
            }
        }
    }.padding(4.dp)

    /** A white panel: cards and settings groups. */
    fun Modifier.panel(): Modifier = drawBehind { with(CtrLook) { panel(16.dp.toPx()) } }

    /** A settings group: a white panel with its title in a blue pill. */
    @Composable
    fun Group(title: String, modifier: Modifier, icon: ImageVector? = null, content: @Composable ColumnScope.() -> Unit) {
        Column(modifier.buildBounce().panel().padding(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // As on the 3DS: a small grey icon and grey words, never a pill (only buttons have depth).
            Row(Modifier.padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                icon?.let { androidx.compose.material3.Icon(it, null, Modifier.size(16.dp), tint = CtrLook.soft) }
                Text(title, style = MaterialTheme.typography.titleSmall, color = CtrLook.soft, modifier = Modifier.padding(start = if (icon != null) 5.dp else 0.dp))
            }
            content()
        }
    }

    /** The grey Back tab in the bottom-left corner, rounded on its top right, as on its settings screens. */
    @Composable
    fun BackTab(modifier: Modifier, onBack: () -> Unit) {
        Box(modifier.drawBehind {
            val r = 22.dp.toPx()
            drawRoundRect(Color.Black.copy(alpha = 0.12f), Offset(0f, -2.dp.toPx()), Size(size.width + 1.dp.toPx(), size.height + r), CornerRadius(r))
            drawRoundRect(Brush.verticalGradient(if (CtrLook.dark) listOf(Color(0xFF3C3E41), Color(0xFF26272A)) else listOf(Color(0xFF9C9C9C), Color(0xFF7A7A7A))), Offset(-r, 0f), Size(size.width + r, size.height + r), CornerRadius(r))
            drawRect(Color.White.copy(alpha = 0.25f), Offset(0f, 1.dp.toPx()), Size(size.width - r / 2, 1.dp.toPx()))
        }.clickable(onClick = onBack).padding(start = 18.dp, end = 26.dp, top = 12.dp, bottom = 12.dp)) {
            Text("Back", style = MaterialTheme.typography.titleMedium, color = Color.White)
        }
    }

    /**
     * The page behind it all: a set of big soft rounded squares scrolling slowly up and to the left over the page's
     * own pale colour (each page its dock tile's colour; Settings grey), over a fainter set of the same ones
     * standing still. In the dark, charcoal squares on near-black. Still with effects off.
     */
    @Composable
    fun Backdrop(page: Page, moving: Boolean) {
        // Its own frame clock, not an animation: the system's "remove animations" setting would otherwise stop it.
        val t = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        if (moving) androidx.compose.runtime.LaunchedEffect(Unit) {
            val start = androidx.compose.runtime.withFrameMillis { it } - (t.floatValue * 60_000f).toLong()
            while (true) androidx.compose.runtime.withFrameMillis { now -> t.floatValue = ((now - start) % 60_000L) / 60_000f }
        }
        val base = androidx.compose.animation.animateColorAsState(pageColor(page), androidx.compose.animation.core.tween(500), label = "page")
        val wall = remember { Wall() }
        Canvas(Modifier.fillMaxSize()) { drift(wall, base.value, t.floatValue) }
    }

    /** Each page's colour behind it: a hint of its dock tile's (Settings' is grey). */
    fun pageColor(p: Page): Color = androidx.compose.ui.graphics.lerp(CtrLook.tint(p.home), CtrLook.page, if (CtrLook.dark) 0.93f else 0.84f)

    private fun DrawScope.drift(wall: Wall, base: Color, t: Float) {
        val dark = CtrLook.dark
        drawRect(Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(base, if (dark) Color.Black else Color.White, if (dark) 0.25f else 0.5f), base)))
        // Two sets of the same squares (the owner: exactly the same size): one still, one scrolling up and to the left
        // over it, a step every 10 s. Both start in the same places, so they line up in x and y at once each time
        // round (owner), and whole steps a round make it go on without a jump.
        with(wall) {
            layer(alpha = if (dark) 0.05f else 0.30f, scroll = 0f)
            layer(alpha = if (dark) 0.085f else 0.50f, scroll = 6 * t)
        }
    }

    /**
     * Rounded squares on the inside of a round wall, seen from its middle (after the owner's picture of the console):
     * straight ahead they are smallest, toward the sides nearer, so wider and taller, the rows fanning out. One square
     * is a repeating picture stretched over a small mesh, so a whole wall is one cheap draw.
     */
    private class Wall {
        private val cols = 24; private val rows = 16
        private val at = FloatArray((cols + 1) * (rows + 1) * 2); private val tex = FloatArray(at.size)
        private val order = ShortArray(cols * rows * 6).also { o -> var i = 0
            for (y in 0 until rows) for (x in 0 until cols) { val a = y * (cols + 1) + x; val c = a + cols + 1
                for (v in intArrayOf(a, a + 1, c, a + 1, c + 1, c)) o[i++] = v.toShort() } }
        private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        private var tile = 0

        /** The square: a paler rim round a fainter middle, with room round it. */
        private fun paintTile(side: Int) {
            tile = side
            val b = android.graphics.Bitmap.createBitmap(side, side, android.graphics.Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b)
            val gap = side * 0.08f; val rim = side * 0.075f; val r = side * 0.2f
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt() }
            c.drawRoundRect(gap, gap, side - gap, side - gap, r, r, p)
            p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = rim; p.color = 0x66FFFFFF
            c.drawRoundRect(gap + rim / 2, gap + rim / 2, side - gap - rim / 2, side - gap - rim / 2, r - rim / 2, r - rim / 2, p)
            paint.shader = android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
        }

        fun DrawScope.layer(alpha: Float, scroll: Float) {
            // Along the wall a point is at angle θ; on the screen that's f·tan θ, and everything there is 1/cos θ as tall.
            val f = size.width / 2 / kotlin.math.tan(EDGE); val arc = f * EDGE
            // About 124 dp a square straight ahead, spaced so the outermost one on each side is half past the screen's
            // edge at rest (owner): the edge falls through a square's middle, with a square or a gap in the centre.
            val n = (kotlin.math.round(arc / 124.dp.toPx() * 2) / 2).coerceAtLeast(1f); val step = arc / n
            val shift = if (n % 1f == 0f) 0.5f else 0f
            val side = kotlin.math.ceil(step).toInt().coerceIn(8, 1024); if (side != tile) paintTile(side)
            var i = 0
            for (y in 0..rows) for (x in 0..cols) {
                val th = EDGE * (2f * x / cols - 1); val h = size.height * (y / rows.toFloat() - 0.5f)
                at[i] = size.width / 2 + f * kotlin.math.tan(th); at[i + 1] = size.height / 2 + h / kotlin.math.cos(th)
                tex[i] = (f * th / step + shift + scroll) * side; tex[i + 1] = (h / step + 0.5f + scroll) * side
                i += 2
            }
            paint.alpha = (alpha * 255).toInt()
            drawContext.canvas.nativeCanvas.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, at.size, at, 0, tex, 0, null, 0, order, 0, order.size, paint)
        }
        private companion object { /** The angle at the screen's sides: how strong the curve is (gentle: squares there 1.08 times as wide; the owner found 1.2 too strong). */ const val EDGE = 0.28f }
    }
}

/** A finished picture is on screen (viewer, 3D photo, combine): the 3DS music plays its whole band while it is. */
@Composable
fun ShowingPicture(vm: CamViewModel) {
    androidx.compose.runtime.DisposableEffect(Unit) { vm.showingPicture++; onDispose { vm.showingPicture-- } }
}

/**
 * The app building itself up after the 3DS intro (owner's idea): the dock pops up, its tiles fly in from the right
 * one by one, then the page fades in and its panels, buttons and pictures bounce in with squash and stretch, top
 * to bottom. [LocalBuild] gives the ms since it began (read while drawing only), or -1 when it isn't on.
 */
val LocalBuild = androidx.compose.runtime.staticCompositionLocalOf<() -> Long> { { -1L } }
const val BUILD_MS = 2300L
private const val BUILD_PAGE = 900f

/** Overshoots a little past 1 and comes back: a pop. */
private fun backOut(q: Float): Float { val c = 1.8f; val x = q - 1f; return 1f + (c + 1f) * x * x * x + c * x * x }

fun Modifier.buildDock(): Modifier = composed {
    val b = LocalBuild.current
    graphicsLayer { val e = b(); if (e >= 0) translationY = (1f - backOut((e / 420f).coerceIn(0f, 1f))) * size.height }
}

fun Modifier.buildTile(i: Int): Modifier = composed {
    val b = LocalBuild.current
    graphicsLayer { val e = b(); if (e >= 0) {
        val q = ((e - 300f - i * 90f) / 440f).coerceIn(0f, 1f)
        alpha = if (q <= 0f) 0f else 1f
        translationX = (1f - backOut(q)) * 360.dp.toPx(); rotationZ = (1f - q) * 18f
    } }
}

fun Modifier.buildPage(): Modifier = composed {
    val b = LocalBuild.current
    graphicsLayer { val e = b(); if (e >= 0) alpha = ((e - BUILD_PAGE) / 160f).coerceIn(0f, 1f) }
}

/** Drops in from a little above, stretched, lands squashed and wobbles still; later the further down it is. */
fun Modifier.buildBounce(): Modifier = composed {
    val b = LocalBuild.current
    var y by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    onGloballyPositioned { y = it.positionInRoot().y }.graphicsLayer {
        val e = b(); if (e < 0) return@graphicsLayer
        val u = (e - BUILD_PAGE - y / density / 4f) / 560f
        if (u >= 1f) return@graphicsLayer
        if (u <= 0f) { alpha = 0f; return@graphicsLayer }
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
        if (u < 0.3f) { val f = u / 0.3f
            translationY = -(1f - f * f) * 36.dp.toPx(); scaleY = 1.1f; scaleX = 0.93f; alpha = minOf(1f, f * 2.5f)
        } else { val f = (u - 0.3f) / 0.7f; val d = (1f - f) * (1f - f) * kotlin.math.cos(f * 3f * kotlin.math.PI.toFloat())
            scaleY = 1f - 0.16f * d; scaleX = 1f + 0.11f * d }
    }
}

