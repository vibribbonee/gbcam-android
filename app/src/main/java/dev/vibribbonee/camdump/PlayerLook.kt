package dev.vibribbonee.camdump

import androidx.compose.runtime.setValue

import kotlinx.coroutines.flow.collectLatest

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.height
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

/**
 * Retro mode with the Player theme is not pixels: it looks like the Player's own console menus. A black page with a
 * fine grey grid, panels in a teal-to-indigo gradient with a thin silver bevel, a violet strip for notes, white widely
 * spaced lettering with light-blue headings, the chosen button in gold. Controls are the plain ones ([LocalGbLook] is
 * off), in these colours; Retro mode's sounds and effects stay.
 */
val LocalPlayerLook = staticCompositionLocalOf { false }

object PlayerLook {
    val gold = Color(0xFFE8C838)
    val sky = Color(0xFF86CFF2)
    val violet = Color(0xFF4A2FC0)
    val silver = Color(0xFFA8B0C0)
    private val teal = Color(0xFF123C44)
    private val indigo = Color(0xFF241C64)

    /** Always dark, like the console's menus. The page itself is see-through: [backdrop] is drawn behind it. */
    fun scheme() = darkColorScheme(
        primary = gold, onPrimary = Color(0xFF1C1600), primaryContainer = violet, onPrimaryContainer = Color.White,
        secondary = sky, onSecondary = Color(0xFF06202C), secondaryContainer = gold, onSecondaryContainer = Color(0xFF1C1600),
        tertiary = Color(0xFF8AE048), onTertiary = Color(0xFF0C2000),
        background = Color.Transparent, onBackground = Color.White,
        surface = Color(0xFF0C1620), onSurface = Color.White, surfaceVariant = Color(0xFF1A2A3A), onSurfaceVariant = Color(0xFFC4CCDA),
        surfaceContainerLowest = Color(0xFF060A10), surfaceContainerLow = Color(0xFF0E1C28), surfaceContainer = Color(0xFF122232),
        // Windows and cards are glass panels drawn behind them ([window]), so their own fill stays clear.
        surfaceContainerHigh = Color.Transparent, surfaceContainerHighest = Color.Transparent,
        outline = silver, outlineVariant = Color(0xFF465064), inverseSurface = violet, inverseOnSurface = Color.White, inversePrimary = gold,
    )

    /** A clean sans with the console's wide letter spacing; headings a little heavier. */
    fun typography(): Typography {
        val base = Typography()
        // White, wide-set letters with a blue glow round them, like the console's own dialogs.
        val glow = androidx.compose.ui.graphics.Shadow(Color(0xFF2848FF), blurRadius = 7f)
        fun TextStyle.wide(heavy: Boolean = false) = copy(fontFamily = FontFamily.SansSerif, letterSpacing = 0.13.em,
            fontWeight = if (heavy) FontWeight.Medium else FontWeight.Normal, shadow = glow)
        return base.copy(
            displayLarge = base.displayLarge.wide(), displayMedium = base.displayMedium.wide(), displaySmall = base.displaySmall.wide(),
            headlineLarge = base.headlineLarge.wide(true), headlineMedium = base.headlineMedium.wide(true), headlineSmall = base.headlineSmall.wide(true),
            titleLarge = base.titleLarge.wide(true), titleMedium = base.titleMedium.wide(true), titleSmall = base.titleSmall.wide(true),
            bodyLarge = base.bodyLarge.wide(), bodyMedium = base.bodyMedium.wide(), bodySmall = base.bodySmall.wide(),
            labelLarge = base.labelLarge.wide(true), labelMedium = base.labelMedium.wide(), labelSmall = base.labelSmall.wide(),
        )
    }

    /** Small, even corners, like its panels and buttons. */
    val shapes = Shapes(extraSmall = RoundedCornerShape(2.dp), small = RoundedCornerShape(3.dp), medium = RoundedCornerShape(4.dp),
        large = RoundedCornerShape(5.dp), extraLarge = RoundedCornerShape(6.dp))

    /** The page: black, a fine grey grid, darker towards the corners. */
    fun Modifier.backdrop(): Modifier = drawBehind {
        drawRect(Color.Black)
        val step = 22.dp.toPx(); val line = Color(0xFF262A30); val t = 1.dp.toPx().coerceAtLeast(1f)
        var x = (size.width % step) / 2; while (x < size.width) { drawRect(line, Offset(x, 0f), Size(t, size.height)); x += step }
        var y = (size.height % step) / 2; while (y < size.height) { drawRect(line, Offset(0f, y), Size(size.width, t)); y += step }
        drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)), center = center, radius = size.maxDimension * 0.75f))
    }

    /**
     * A glass panel: teal at the top to indigo at the bottom, a gloss over its upper part, an edge of light that shifts
     * pink, silver, cyan and green round it (the menu cube's glass), and a dark line just inside.
     */
    fun DrawScope.panel(radius: Float, strip: Boolean = false) {
        val r = CornerRadius(radius); val w = 1.dp.toPx().coerceAtLeast(1f)
        // A soft light glowing round the glass.
        for (k in 3 downTo 1) drawRoundRect(Color(0xFFB8D4FF).copy(alpha = 0.05f * (4 - k)), Offset(-k * w * 1.5f, -k * w * 1.5f),
            Size(size.width + k * w * 3, size.height + k * w * 3), CornerRadius(radius + k * w * 1.5f), style = Stroke(w * 1.5f))
        // The glass: lighter teal at the top left, deep at the bottom right (violet-blue for the info strip), the grid
        // behind just showing through.
        val fill = if (strip) listOf(Color(0xFF6A50F0), Color(0xFF3C22C8), Color(0xFF24108C))
            else listOf(Color(0xFF3E6E72), Color(0xFF1A3A44), Color(0xFF0C1C26))
        drawRoundRect(Brush.linearGradient(fill.map { it.copy(alpha = 0.93f) }, Offset.Zero, Offset(size.width * 0.6f, size.height)), cornerRadius = r)
        drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.Transparent), endY = minOf(size.height * 0.4f, 60.dp.toPx())),
            size = Size(size.width, minOf(size.height * 0.4f, 60.dp.toPx())), cornerRadius = r)
        // Light glowing inward from the edges, fading toward the middle.
        val glowIn = if (strip) Color(0xFFC0B4FF) else Color(0xFFA8D8F0)
        for (k in 1..8) {
            val inset = k * w * 1.6f
            drawRoundRect(glowIn.copy(alpha = 0.10f * (9 - k) / 8f), Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset),
                CornerRadius(maxOf(0f, radius - inset / 2)), style = Stroke(w * 1.6f))
        }
        // The silver bevel: bright edge, lit along the top and left just inside, shaded along the bottom and right.
        drawRoundRect(Brush.linearGradient(listOf(Color(0xFFF4F8FF), Color(0xFFB4C0D0), Color(0xFF8C98B0)), Offset.Zero, Offset(size.width, size.height)),
            cornerRadius = r, style = Stroke(w * 2f))
        drawLine(Color.White.copy(alpha = 0.45f), Offset(radius, w * 2.5f), Offset(size.width - radius, w * 2.5f), w)
        drawLine(Color.White.copy(alpha = 0.30f), Offset(w * 2.5f, radius), Offset(w * 2.5f, size.height - radius), w)
        drawLine(Color.Black.copy(alpha = 0.45f), Offset(radius, size.height - w * 2.5f), Offset(size.width - radius, size.height - w * 2.5f), w)
    }

    /** A heading as on the console's dialogs: light blue, over a line that fades out to the right. */
    fun Modifier.heading(): Modifier = drawBehind {
        val w = 1.5.dp.toPx()
        drawRect(Brush.horizontalGradient(listOf(Color(0xFFE8F0FF), Color(0xFF8090B0).copy(alpha = 0.6f), Color.Transparent)), Offset(0f, size.height - w), Size(size.width, w))
    }

    fun Modifier.panel(radius: androidx.compose.ui.unit.Dp = 4.dp, strip: Boolean = false): Modifier = drawBehind { panel(radius.toPx(), strip) }

    /** The top bar, like the Player's own frame: black with fine grey lines, a silver edge glowing pink and blue at its ends. */
    internal fun DrawScope.bar() {
        drawRect(Color.Black)
        val w = size.width; val h = size.height; val l = 1.dp.toPx(); val step = 3.dp.toPx(); val bend = 26.dp.toPx(); val lift = 9.dp.toPx()
        // The bezel: a silver line along the bottom that bends down at both sides; fine lines above it, pink on the
        // left to lavender on the right, fainter in the middle behind the title.
        val bezel = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, h); quadraticTo(0f, h - lift, bend, h - lift); lineTo(w - bend, h - lift); quadraticTo(w, h - lift, w, h)
        }
        val above = androidx.compose.ui.graphics.Path().apply { addPath(bezel); lineTo(w, 0f); lineTo(0f, 0f); close() }
        clipPath(above) {
            val lines = Brush.horizontalGradient(0f to Color(0xFFE48CB0), 0.3f to Color(0xFFB090A8).copy(alpha = 0.45f), 0.7f to Color(0xFF98A0C8).copy(alpha = 0.45f), 1f to Color(0xFF9CA8F4))
            var y = step
            while (y < h) { drawRect(lines, Offset(0f, y), Size(w, l), alpha = 0.7f); y += step }
        }
        drawPath(bezel, Brush.horizontalGradient(listOf(Color(0xFFF0A0C8), Color(0xFFF4F6FA), Color(0xFFF4F6FA), Color(0xFF9CB0F8))), style = Stroke(2.dp.toPx()))
        drawPath(bezel, Color(0xFF86CFF2).copy(alpha = 0.25f), style = Stroke(6.dp.toPx()))
    }

    /**
     * A cube seen from straight above, resting on the ground over x0..x0+s, y0..y0+s, tipped [theta] (0..90°, radians) over
     * its right bottom edge toward the next spot. At rest only its top shows, a flat square; while it tips, that edge
     * stays down, the rest rises toward the viewer (perspective from just above its middle) and the left side comes up.
     */
    internal fun DrawScope.topCube(x0: Float, y0: Float, s: Float, theta: Float, face: Color) {
        val cs = kotlin.math.cos(theta); val sn = kotlin.math.sin(theta); val pivot = x0 + s
        val d = 4f * s                                 // the eye's height above the ground
        fun rot(x: Float, z: Float): Pair<Float, Float> { val dx = x - pivot; return (pivot + dx * cs + z * sn) to (-dx * sn + z * cs) }
        val (cx, cz) = rot(x0 + s / 2f, s / 2f); val cy = y0 + s / 2f
        // Scaled so the top at rest is exactly the cube's size.
        fun at(x: Float, y: Float, z: Float): Offset { val (rx, rz) = rot(x, z); val k = (d - s) / (d - rz); return Offset(cx + (rx - cx) * k, cy + (y - cy) * k) }
        val faces = listOf(
            floatArrayOf(0f, 0f, 1f) to listOf(Triple(x0, y0, s), Triple(x0 + s, y0, s), Triple(x0 + s, y0 + s, s), Triple(x0, y0 + s, s)),
            floatArrayOf(-1f, 0f, 0f) to listOf(Triple(x0, y0, 0f), Triple(x0, y0, s), Triple(x0, y0 + s, s), Triple(x0, y0 + s, 0f)),
            floatArrayOf(1f, 0f, 0f) to listOf(Triple(x0 + s, y0, 0f), Triple(x0 + s, y0, s), Triple(x0 + s, y0 + s, s), Triple(x0 + s, y0 + s, 0f)),
            floatArrayOf(0f, -1f, 0f) to listOf(Triple(x0, y0, 0f), Triple(x0 + s, y0, 0f), Triple(x0 + s, y0, s), Triple(x0, y0, s)),
            floatArrayOf(0f, 1f, 0f) to listOf(Triple(x0, y0 + s, 0f), Triple(x0 + s, y0 + s, 0f), Triple(x0 + s, y0 + s, s), Triple(x0, y0 + s, s)),
        )
        val line = 1.dp.toPx()
        // Back to front: faces turned up most are drawn last.
        faces.map { (n, q) -> (-n[0] * sn + n[2] * cs) to (n to q) }.filter { it.first > 0.02f }.sortedBy { it.first }.forEach { (up, f) ->
            val (n, q) = f
            val pts = q.map { (x, y, z) -> at(x, y, z) }
            val nx = n[0] * cs + n[2] * sn
            val light = (0.55f + 0.45f * up - 0.12f * nx - 0.1f * n[1]).coerceIn(0.3f, 1.05f)
            val col = if (light > 1f) lerpColor(face, Color.White, (light - 1f) * 4f) else lerpColor(Color.Black, face, light)
            val path = androidx.compose.ui.graphics.Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close() }
            drawPath(path, col)
            drawPath(path, Color.White.copy(alpha = 0.3f), style = Stroke(line))
        }
    }

    /** The field of small lit / unlit squares the cubes roll over: [rows] high, lit up to x = [litTo]. */
    private fun DrawScope.cubeField(left: Float, top: Float, c: Float, gap: Float, cols: Int, rows: Int, litTo: Float) {
        val lime = Color(0xFFB4F034); val dim = Color(0xFF1C4414)
        for (r in 0 until rows) for (k in 0 until cols) {
            val o = Offset(left + k * (c + gap), top + r * (c + gap))
            drawRect(if (o.x + c / 2 < litTo) lerpColor(dim, lime, 0.6f) else dim, o, Size(c, c))
            drawRect(Color.White.copy(alpha = 0.16f), o, Size(c, c * 0.3f))
        }
    }

    @androidx.compose.runtime.Composable
    fun CubeSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
        val p by androidx.compose.animation.core.animateFloatAsState(if (checked) 1f else 0f,
            androidx.compose.animation.core.tween(380, easing = androidx.compose.animation.core.LinearEasing), label = "roll")
        androidx.compose.foundation.Canvas(Modifier.size(50.dp, 24.dp)
            .toggleable(checked, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)) {
            // Seen from above: a 6 × 3 path of small squares and a cube over three of them, rolling over once to the
            // other end, lighting the squares it passes. Flat at rest.
            val gap = 1.dp.toPx(); val c = (size.height - 2 * gap) / 3; val s = 3 * c + 2 * gap
            val left = (size.width - 6 * c - 5 * gap) / 2; val top = size.height - s
            val f = p - kotlin.math.sin(2 * Math.PI.toFloat() * p) / (2 * Math.PI.toFloat())   // eases on and off its faces
            cubeField(left, top, c, gap, 6, 3, left + s * f)
            topCube(left, top, s, Math.PI.toFloat() / 2 * f, if (f > 0.5f) Color(0xFFB4F034) else Color(0xFFB0BCCC))
        }
    }

    /**
     * The Player look's slider: the same path of squares and a cube on it. The cube rolls toward the finger square by
     * square (a quarter turn per cube width, [ROLL_MS] each), never jumping; it settles flat where it stops. [steps] as
     * in Material's Slider.
     */
    @androidx.compose.runtime.Composable
    fun CubeSlider(value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float>, steps: Int, modifier: Modifier = Modifier) {
        val dragging = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        val span = (range.endInclusive - range.start).takeIf { it > 0f } ?: 1f
        val cube = androidx.compose.runtime.remember { CubeRoll(((value - range.start) / span).coerceIn(0f, 1f)) }
        val widths = androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(8f) }
        val wanted = androidx.compose.runtime.rememberUpdatedState(((value - range.start) / span).coerceIn(0f, 1f))
        // Redrawn every frame while it rolls.
        val drawn = androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(0L) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            androidx.compose.runtime.snapshotFlow { Triple(wanted.value, widths.floatValue, dragging.value) }.collectLatest {
                var was = androidx.compose.runtime.withFrameNanos { it }
                while (true) { val now = androidx.compose.runtime.withFrameNanos { it }
                    val more = cube.step(wanted.value, widths.floatValue, ((now - was) / 1e6f).coerceIn(1f, 50f), dragging.value); was = now; drawn.longValue++
                    if (!more) break }
            }
        }
        val click = LocalClick.current
        val last = androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(value) }
        fun pick(x: Float, w: Float, s: Float) {
            var t = ((x - s / 2) / (w - s)).coerceIn(0f, 1f)
            if (steps > 0) t = kotlin.math.round(t * (steps + 1)) / (steps + 1)
            val v = range.start + t * span
            if (steps > 0 && v != last.floatValue) click()
            last.floatValue = v
            onChange(v)
        }
        androidx.compose.foundation.Canvas(modifier.fillMaxWidth().height(32.dp)
            .progressSemantics(value, range, steps)
            .pointerInput(range, steps) {
                detectTapGestures { if (steps == 0) click(); pick(it.x, size.width.toFloat(), size.height * 0.75f) }
            }
            .pointerInput(range, steps) {
                detectHorizontalDragGestures(onDragStart = { dragging.value = true; if (steps == 0) click(); pick(it.x, size.width.toFloat(), size.height * 0.75f) },
                    onDragEnd = { dragging.value = false; if (steps == 0) click() }, onDragCancel = { dragging.value = false }) { ch, _ -> pick(ch.position.x, size.width.toFloat(), size.height * 0.75f) }
            }) {
            val gap = 1.dp.toPx(); val s = size.height * 0.75f; val c = (s - 2 * gap) / 3
            val cols = ((size.width + gap) / (c + gap)).toInt(); val left = (size.width - cols * c - (cols - 1) * gap) / 2
            val top = (size.height - s) / 2
            widths.floatValue = ((size.width - 2 * left - s) / s).coerceAtLeast(1f)
            drawn.longValue
            val x = left + cube.pos * (size.width - 2 * left - s)
            cubeField(left, top, c, gap, cols, 3, x + s / 2)
            val f = cube.turn - kotlin.math.floor(cube.turn)
            topCube(x - f * s, top, s, Math.PI.toFloat() / 2 * f, Color(0xFFB4F034))
        }
    }

    /**
     * A cube rolling along a track: [pos] is where it is (0..1), [turn] how many quarter turns it has made (whole = it
     * lies flat). It rolls without slipping, a quarter turn per cube width, always the way it's going: also the last
     * bit to lie flat again (until 0.3.18 it rolled back to flat, so every stop looked like a roll to the left).
     */
    internal class CubeRoll(var pos: Float) {
        var turn = 0f; private set
        private var dir = 1f
        /** [ms] on toward [target], on a track [widths] cubes long; [held] = under a finger, so it may stop on an edge. False once it's there and still. */
        fun step(target: Float, widths: Float, ms: Float, held: Boolean): Boolean {
            val left = (target - pos) * widths; val far = kotlin.math.abs(left); val go = ms / ROLL_MS
            if (far > 1e-3f) {
                dir = if (left > 0) 1f else -1f
                // Not under a finger: turned just fast enough to arrive flat.
                val rate = if (held || far < 0.3f) 1f else rest(far) / far
                val d = minOf(go, far); pos = if (d >= far) target else pos + dir * d / widths; turn += dir * d * rate
                snap(); return true
            }
            pos = target
            val r = rest(0f); if (held || r < 1e-3f) { if (!held) snap(); return false }
            turn += dir * minOf(go, r); snap(); return true
        }
        /** Quarter turns from here to lying flat, going [dir], at least [least]. */
        private fun rest(least: Float): Float { val to = if (dir > 0) kotlin.math.ceil(turn + least - 1e-3f) else kotlin.math.floor(turn - least + 1e-3f); return kotlin.math.abs(to - turn) }
        private fun snap() { val w = kotlin.math.round(turn); if (kotlin.math.abs(turn - w) < 1e-3f) turn = w }
    }

    private const val ROLL_MS = 70f

    private fun lerpColor(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)

    /**
     * The Player look's icons: glossy white (lit at the top, cooler at the bottom) with a soft cyan glow and a small
     * shadow, like the Player's own menu icons. On a light button ([color] dark) just the shape in that colour.
     */
    @androidx.compose.runtime.Composable
    fun Icon(icon: androidx.compose.ui.graphics.vector.ImageVector, side: androidx.compose.ui.unit.Dp = 22.dp, color: Color = androidx.compose.material3.LocalContentColor.current) {
        if (color.luminance() < 0.45f) { androidx.compose.material3.Icon(icon, null, Modifier.size(side), tint = color); return }
        androidx.compose.foundation.layout.Box(Modifier.size(side)) {
            androidx.compose.material3.Icon(icon, null, Modifier.size(side).blur(3.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded), tint = Color(0xFF34D8F4).copy(alpha = 0.7f))
            androidx.compose.material3.Icon(icon, null, Modifier.size(side).graphicsLayer { translationY = 1.dp.toPx() }, tint = Color.Black.copy(alpha = 0.55f))
            androidx.compose.material3.Icon(icon, null, Modifier.size(side)
                .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                .drawWithContent { drawContent(); drawRect(Brush.verticalGradient(listOf(Color.White, Color(0xFFE4F4FF), Color(0xFF8CC4EC))), blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop) },
                tint = Color.White)
        }
    }

    /**
     * A photo tile as one of the Player's save blocks: a see-through blue glass cube with the photo floating inside it,
     * halfway back, like the save icons. All cubes share one perspective whose centre is the middle of the screen: the
     * back of each cube is its front pulled toward that point, so cubes below it show their tops, cubes to its left
     * their right sides, and the walls on the near side are seen through the front glass. Scrolling moves them through it.
     */
    internal const val CUBE_K = 0.84f      // the block's size in its tile
    /** How far back in its block the photo sits: 0 at the front glass .. 1 at the back. In the middle, as on the console. */
    internal const val PHOTO_DEPTH = 0.4f
    internal const val PHOTO_K = 1.0f     // the photo's size in the block
    /** How big the photo looks in its tile: block, glass band and depth together. */
    internal const val PHOTO_SHOWN = CUBE_K * PHOTO_K * (1f - 0.1f * PHOTO_DEPTH)
    /** The depth of a block at [at] (-1..1 across and down from the screen's middle), for a block [w] wide. */
    private fun depthShift(at: Offset, w: Float) = Offset(at.x.coerceIn(-1f, 1f), at.y.coerceIn(-1f, 1f)) * (w * 0.17f)

    /**
     * Where the photo shows inside the glass block that a tile at [tile] (root coordinates) becomes, on a screen [root]
     * big: for things flying onto a photo ([FlyIn], [Parcel]) so they land in the block, not on the bare tile.
     */
    fun photoSpot(tile: androidx.compose.ui.geometry.Rect, root: androidx.compose.ui.geometry.Size): androidx.compose.ui.geometry.Rect {
        val c = tile.center
        val at = Offset((root.width / 2f - c.x) / (root.width / 2f), (root.height / 2f - c.y) / (root.height / 2f))
        val s = depthShift(at, tile.width) * (PHOTO_DEPTH * CUBE_K)
        val k = CUBE_K * PHOTO_K * (1f - 0.1f * PHOTO_DEPTH)
        return androidx.compose.ui.geometry.Rect(c + s - Offset(tile.width * k / 2f, tile.height * k / 2f), androidx.compose.ui.geometry.Size(tile.width * k, tile.height * k))
    }

    /**
     * What there is of a block that's being built or broken: glass and all, so no whole one stands behind the pieces.
     * [cells]: which of its 8 × 7 pieces ([FlyIn.COLS] × [FlyIn.ROWS], in reading order) are in place; or the band [from]..[to]
     * down it; or all of it, [alpha] there. [photo]: the picture goes with it (false: it draws its own pieces).
     * [slot]: how plain the thin outline of its place is.
     */
    internal class BlockPart(val cells: ((Int) -> Boolean)? = null, val from: Float = 0f, val to: Float = 1f, val alpha: Float = 1f, val photo: Boolean = true, val slot: Float = 0f) {
        /** Its shape round the photo at [spot]; the outer pieces take the rim, sides and glow with them. null: all of it. */
        fun shape(spot: androidx.compose.ui.geometry.Rect, more: Float): androidx.compose.ui.graphics.Path? {
            if (cells == null && from <= 0f && to >= 1f) return null
            val path = androidx.compose.ui.graphics.Path(); val cw = spot.width / FlyIn.COLS; val ch = spot.height / FlyIn.ROWS
            if (cells == null) { if (to > from) path.addRect(androidx.compose.ui.geometry.Rect(spot.left - more, if (from <= 0f) spot.top - more else spot.top + from * spot.height,
                spot.right + more, if (to >= 1f) spot.bottom + more else spot.top + to * spot.height)); return path }
            for (k in 0 until FlyIn.N) if (cells.invoke(k)) { val x = k % FlyIn.COLS; val y = k / FlyIn.COLS
                path.addRect(androidx.compose.ui.geometry.Rect(if (x == 0) spot.left - more else spot.left + x * cw, if (y == 0) spot.top - more else spot.top + y * ch,
                    if (x == FlyIn.COLS - 1) spot.right + more else spot.left + (x + 1) * cw, if (y == FlyIn.ROWS - 1) spot.bottom + more else spot.top + (y + 1) * ch)) }
            return path
        }
    }

    /** [draw], only inside [shape] (null: everywhere) and [alpha] there. */
    private inline fun androidx.compose.ui.graphics.drawscope.DrawScope.only(shape: androidx.compose.ui.graphics.Path?, alpha: Float, draw: () -> Unit) {
        if (alpha <= 0.01f) return
        val c = drawContext.canvas; c.save()
        if (shape != null) c.clipPath(shape)
        if (alpha < 1f) c.saveLayer(androidx.compose.ui.geometry.Rect(-size.width, -size.height, size.width * 2f, size.height * 2f), androidx.compose.ui.graphics.Paint().also { it.alpha = alpha })
        draw()
        if (alpha < 1f) c.restore()
        c.restore()
    }

    /** Settings → Glass front: the photo blocks shut by one even pane, no bright rim (more like the console, less bold). */
    internal var closedFront by androidx.compose.runtime.mutableStateOf(false)
    /**
     * [near] (0..1, read while drawing): the block comes toward you, as the console's picked save does: bigger, swaying
     * further and quicker, lit up light blue.
     */
    @androidx.compose.runtime.Composable
    internal fun Modifier.cube(on: Boolean, seed: Int, part: () -> BlockPart? = { null }, near: () -> Float = { 0f }): Modifier {
        if (!on) return this
        // A clock to redraw picked blocks by, every frame they move; still ones don't read it.
        val t by androidx.compose.animation.core.rememberInfiniteTransition(label = "tilt").animateFloat(0f, 1f,
            androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(7000, easing = androidx.compose.animation.core.LinearEasing)), label = "tilt")
        // Where the tile is on screen: -1..1 across and down from the middle; read only while drawing.
        val toCentre = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
        val k = CUBE_K
        return this.onGloballyPositioned { c ->
            val root = c.findRootCoordinates().size
            val mid = c.positionInRoot() + Offset(c.size.width / 2f, c.size.height / 2f)
            toCentre.value = Offset((root.width / 2f - mid.x) / (root.width / 2f), (root.height / 2f - mid.y) / (root.height / 2f))
        }.graphicsLayer {
            val n = near()
            scaleX = k * (1f + 0.5f * n); scaleY = scaleX
            // Still, as on the console, until picked: then it rocks as the console's picked save does, about ±7° in its own
            // plane while turning a little on its upright, once every 1.6 s; all picked ones on one shared clock, each a
            // beat behind the one before it, so the motion flows through them as a wave.
            if (n > 0.01f) {
                t
                val a = rock(seed)
                rotationZ = n * 7f * kotlin.math.sin(a)
                rotationY = n * 12f * kotlin.math.sin(a + 1.2f)
                rotationX = n * 4f * kotlin.math.sin(a * 2f); cameraDistance = 12f * density
                translationX = n * size.width * 0.015f * kotlin.math.sin(a + 0.5f)
                translationY = n * size.height * 0.02f * kotlin.math.sin(a * 2f + 0.7f)
            }
        }.drawWithContent {
            val w = size.width; val h = size.height
            // The back is the front shrunk a little and shifted toward the screen's middle: evenly more the further the
            // block is from it, as deep as the console's (about a sixth of its width) only at the screen's edges, so the
            // sides turn slowly and steadily while scrolling instead of flipping near the middle.
            val c0 = Offset(w / 2, h / 2); val at = toCentre.value
            // Picked, the grid's perspective lets go of it: its walls show only as it turns itself.
            val n0 = near(); val turn = if (n0 > 0.01f) { t; rock(seed) } else 0f
            val shift = depthShift(at, w) * (1f - n0) + Offset(-w * 0.16f * kotlin.math.sin(turn + 1.2f), h * 0.06f * kotlin.math.sin(turn * 2f)) * n0
            fun back(p: Offset, d: Float = 1f) = p + ((c0 + (p - c0) * 0.9f + shift) - p) * d
            val tl = Offset(0f, 0f); val tr = Offset(w, 0f); val br = Offset(w, h); val bl = Offset(0f, h)
            fun quad(a: Offset, b: Offset, c: Offset, d: Offset) = androidx.compose.ui.graphics.Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close() }
            val line = 1.dp.toPx()
            val pk = PHOTO_K * (1f - 0.1f * PHOTO_DEPTH)
            val some = part(); val there = some?.alpha ?: 1f
            val shape = some?.shape(androidx.compose.ui.geometry.Rect(c0 + shift * PHOTO_DEPTH - Offset(w, h) * (pk / 2f), Size(w * pk, h * pk)), w * 0.5f)
            if (some != null && some.slot > 0f) drawRoundRect(Color(0xFFA8C4FF).copy(alpha = 0.45f * some.slot), cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(line))
            only(shape, there) {
            // A soft blue glow round the block, as the console's glass gives off.
            for (g in 3 downTo 1) drawRoundRect(androidx.compose.ui.graphics.lerp(Color(0xFF2458FF), Color(0xFF5CD0FF), n0).copy(alpha = 0.07f * (4 - g)), Offset(-g * line * 2.5f, -g * line * 2.5f),
                Size(w + g * line * 5f, h + g * line * 5f), CornerRadius(3.dp.toPx() + g * line * 2.5f))
            // The back of the block, then its four walls: saturated blue glass.
            drawPath(quad(back(tl), back(tr), back(br), back(bl)), Brush.linearGradient(
                listOf(androidx.compose.ui.graphics.lerp(Color(0xFF1C40F0), Color(0xFF7CD8FF), n0).copy(alpha = 0.42f - 0.22f * n0), androidx.compose.ui.graphics.lerp(Color(0xFF0A18A0), Color(0xFF3CA8E8), n0).copy(alpha = 0.55f - 0.3f * n0)), back(tl), back(br)))
            }
            // Each wall glass: light where it meets the front, deep blue at the back; lit from the top left.
            // Picked, the glass (not the photo) turns light cyan.
            fun wall(a: Offset, b: Offset, light: Color) = Triple(quad(a, b, back(b, 0.5f), back(a, 0.5f)), quad(back(a, 0.5f), back(b, 0.5f), back(b), back(a)), Brush.linearGradient(
                listOf(androidx.compose.ui.graphics.lerp(light, Color(0xFFC8F4FF), n0).copy(alpha = 0.5f - 0.15f * n0),
                    androidx.compose.ui.graphics.lerp(Color(0xFF2048FF), Color(0xFF6CD0F8), n0).copy(alpha = 0.32f - 0.12f * n0), androidx.compose.ui.graphics.lerp(Color(0xFF0C1CB0), Color(0xFF3CA8E8), n0).copy(alpha = 0.45f - 0.2f * n0)),
                (a + b) / 2f, (back(a) + back(b)) / 2f))
            val walls = listOf(
                wall(tl, tr, Color(0xFF8CB0FF)),   // top
                wall(bl, br, Color(0xFF2448F8)),   // bottom
                wall(tl, bl, Color(0xFF5C84FF)),   // left
                wall(tr, br, Color(0xFF3860FF)),   // right
            )
            // The walls' back halves, behind the photo.
            only(shape, there) { for ((_, rear, brush) in walls) drawPath(rear, brush) }
            // The photo, in the middle of the block (shrunk and shifted halfway to the back), filling most of it; picked, a little more.
            only(if (some?.photo != false) shape else null, if (some?.photo != false) there else 1f) { withTransform({ translate(shift.x * PHOTO_DEPTH, shift.y * PHOTO_DEPTH); scale(pk, pk, c0) }) {
                this@drawWithContent.drawContent()
            } }
            only(shape, there) {
            // The walls' front halves, over the photo's edges and see-through: it sits inside the glass, not on it.
            for ((front, _, brush) in walls) drawPath(front, brush, alpha = 0.4f)
            // The edges where the walls meet, catching the light.
            // Only the real edges: each corner from front to back, and round the back. (Each wall is drawn in two halves,
            // round the photo; outlining the halves drew a ring halfway back that isn't an edge.)
            for (c in listOf(tl, tr, br, bl)) {
                drawLine(Color(0xFFA8C4FF).copy(alpha = 0.7f), c, back(c, 0.5f), line)
                drawLine(Color(0xFFA8C4FF).copy(alpha = 0.5f), back(c, 0.5f), back(c), line)
            }
            // Closed, the back's outline goes too: seen through a side wall it read as a line down its middle.
            if (!closedFront) drawPath(quad(back(tl), back(tr), back(br), back(bl)), Color(0xFFA8C4FF).copy(alpha = 0.5f), style = Stroke(line))
            // The front glass: a faint blue pane with its thickness showing as a lighter band round its edge, so the block
            // has a front you can see, then a bright rim.
            drawRect(Color(0xFF2848FF).copy(alpha = if (closedFront) 0.13f else 0.06f))
            if (closedFront) {
                // The pane catching the light: a soft sheen from the top left corner, and one thin streak across it.
                drawPath(quad(tl, Offset(w * 0.62f, 0f), Offset(w * 0.2f, h), Offset(0f, h)), Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.05f), Color.Transparent), tl, Offset(w * 0.5f, h * 0.6f)))
                drawLine(Brush.linearGradient(listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0f)), Offset(w * 0.72f, 0f), Offset(w * 0.3f, h)),
                    Offset(w * 0.72f, 0f), Offset(w * 0.3f, h), line * 1.5f)
            }
            val slab = minOf(w, h) * 0.06f
            if (!closedFront) drawPath(androidx.compose.ui.graphics.Path().apply { fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                addRect(androidx.compose.ui.geometry.Rect(0f, 0f, w, h)); addRect(androidx.compose.ui.geometry.Rect(slab, slab, w - slab, h - slab)) },
                androidx.compose.ui.graphics.lerp(Color(0xFF8CB4FF), Color(0xFFC8F4FF), n0).copy(alpha = 0.28f))
            if (!closedFront) drawRect(androidx.compose.ui.graphics.lerp(Color(0xFFB8D0FF), Color(0xFFE8FCFF), n0).copy(alpha = 0.55f), Offset(slab, slab), Size(w - 2 * slab, h - 2 * slab), style = Stroke(line))
            // The rim: a soft wide blue glow inside a bright edge.
            if (!closedFront) drawRoundRect(Color(0xFF4878FF).copy(alpha = 0.45f), cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(line * 5f))
            if (!closedFront) drawRoundRect(Brush.linearGradient(listOf(Color(0xFFD8E6FF), Color(0xFF6C90FF), Color(0xFF3058FF)), Offset.Zero, Offset(w, h)),
                cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(line * 2f))
            // Picked: a light cyan rim and a faint cyan front, the photo still clear through it.
            if (n0 > 0.01f) {
                drawRect(Color(0xFF8CE0FF).copy(alpha = (if (closedFront) 0.14f else 0.06f) * n0))
                if (!closedFront) drawRoundRect(Brush.linearGradient(listOf(Color(0xFFE8FCFF), Color(0xFF8CE0FF), Color(0xFF48A8E8)), Offset.Zero, Offset(w, h)), alpha = n0,
                    cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(line * 2.5f))
            }
            }
        }
    }

    /** Where a picked block is in its rocking (radians): one shared clock, once every 1.6 s, block [seed] a beat behind the one before. */
    private fun rock(seed: Int) = ((android.os.SystemClock.uptimeMillis() % 1600L) / 1600f - seed * 0.08f) * 2f * Math.PI.toFloat()

    /** A free slot: an empty, dimmer glass block, as on the console's card screen. */
    @androidx.compose.runtime.Composable
    fun EmptyCube(seed: Int) = androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().aspectRatio(128f / 112f), contentAlignment = androidx.compose.ui.Alignment.Center) {
        // About two thirds of a full one, dark and mostly see-through: it mustn't call for attention like a photo.
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(0.66f).aspectRatio(128f / 112f).graphicsLayer { alpha = 0.42f }.cube(true, seed)) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0A1648), Color(0xFF040A24)))))
        }
    }

    /** A window (dialog, message): a glass panel that fades in, as the console's do. */
    @androidx.compose.runtime.Composable
    fun Modifier.window(animate: Boolean, quiet: Boolean = false): Modifier {
        if (!quiet) androidx.compose.runtime.DisposableEffect(Unit) { onDispose { UiSfx.play(Sfx.CLOSE) } }
        val f = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(if (animate) 0f else 1f) }
        androidx.compose.runtime.LaunchedEffect(Unit) { f.animateTo(1f, androidx.compose.animation.core.tween(220, easing = androidx.compose.animation.core.LinearOutSlowInEasing)) }
        return graphicsLayer {
            val g = f.value
            alpha = g
        }.panel(6.dp)
    }

    /** Progress: a row of dark glass cubes, those in [from]..[to] lit lime like a ticked box's. */
    fun androidx.compose.ui.graphics.drawscope.DrawScope.cubes(from: Float, to: Float) {
        val n = 20; val gap = 2.dp.toPx(); val w = (size.width - gap * (n - 1)) / n; val lime = Color(0xFFB4F034)
        for (i in 0 until n) { val o = Offset(i * (w + gap), 0f); val s = Size(w, size.height); val lit = (i + 0.5f) / n in from..to
            drawRect(if (lit) Brush.verticalGradient(listOf(lerpColor(lime, Color.White, 0.45f), lime, lerpColor(lime, Color.Black, 0.3f))) else Brush.verticalGradient(listOf(Color(0xB32A4A9C), Color(0xCC0A1440))), o, s)
            drawRect(Color.White.copy(alpha = if (lit) 0.6f else 0.18f), o, Size(w, 1.dp.toPx())) }
    }

    /** A checkbox as a small glass box; ticked, a lime cube sits in it. */
    @androidx.compose.runtime.Composable
    fun CubeCheck(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
        val on by androidx.compose.animation.core.animateFloatAsState(if (checked) 1f else 0f,
            androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 500f), label = "tick")
        androidx.compose.foundation.Canvas(Modifier.padding(12.dp).size(22.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .toggleable(checked, enabled = enabled, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = onChange)) {
            val r = CornerRadius(3.dp.toPx()); val l = 1.dp.toPx()
            drawRoundRect(Brush.linearGradient(listOf(Color(0xFF2A4A9C).copy(alpha = 0.7f), Color(0xFF0A1440).copy(alpha = 0.8f)), Offset.Zero, Offset(size.width, size.height)), cornerRadius = r)
            drawRoundRect(Brush.linearGradient(listOf(Color(0xFFE8F0FF), Color(0xFF8C98B0))), cornerRadius = r, style = Stroke(l * 1.5f))
            if (on > 0.01f) {
                val side = size.width * 0.56f * on; val o = Offset((size.width - side) / 2, (size.height - side) / 2)
                val lime = Color(0xFFB4F034)
                drawRect(Brush.verticalGradient(listOf(lerpColor(lime, Color.White, 0.45f), lime, lerpColor(lime, Color.Black, 0.3f)), o.y, o.y + side), o, Size(side, side))
                drawRect(Color.White.copy(alpha = 0.6f), o, Size(side, l))
            }
        }
    }

    /** A silver edge for outlined buttons, like the console's metal ones. */
    val silverEdge = androidx.compose.foundation.BorderStroke(1.dp, Brush.verticalGradient(listOf(Color(0xFFF0F4FF), Color(0xFF8C98B0), Color(0xFF5A6478))))
}
