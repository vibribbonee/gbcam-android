package dev.vibribbonee.camdump

import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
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
        surfaceContainerHigh = Color(0xFF182C40), surfaceContainerHighest = Color(0xFF1E344C),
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
        val w = 1.dp.toPx().coerceAtLeast(1f); val step = 3.dp.toPx()
        var y = step
        while (y < size.height - step * 2) { drawRect(Color(0xFF5A5E68).copy(alpha = 0.55f), Offset(0f, y), Size(size.width, w)); y += step }
        drawRect(Brush.horizontalGradient(listOf(Color(0xFFF0A0C8), Color(0xFFE8ECF4), Color(0xFFE8ECF4), Color(0xFF9CB0F8))), Offset(0f, size.height - w * 2), Size(size.width, w * 2))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0x5586CFF2))), Offset(0f, size.height - step * 3), Size(size.width, step * 3 - w * 2))
    }

    /**
     * A switch made of little lit cubes, like the console's sound and screen settings: a 9 × 3 field of small cubes and
     * one big cube that rolls over it, tipping over its bottom edge face by face (it rocks a little as it lands). On,
     * the small cubes it has rolled over light up lime; off they stay dark green.
     */
    @androidx.compose.runtime.Composable
    fun CubeSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
        val p by androidx.compose.animation.core.animateFloatAsState(if (checked) 2f else 0f,
            androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 220f), label = "roll")
        androidx.compose.foundation.Canvas(Modifier.size(62.dp, 24.dp)
            .toggleable(checked, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)) {
            val gap = 1.dp.toPx(); val c = (size.height - 4.dp.toPx() - 2 * gap) / 3; val s = 3 * c + 2 * gap
            val left = (size.width - 9 * c - 8 * gap) / 2; val bottom = size.height
            val lime = Color(0xFFB4F034); val dim = Color(0xFF1C4414)
            val lit = kotlin.math.round(p * 3f).toInt()
            for (r in 0 until 3) for (k in 0 until 9) {
                val o = Offset(left + k * (c + gap), bottom - s + r * (c + gap))
                drawRect(if (k < lit) lerpColor(dim, lime, 0.6f) else dim, o, Size(c, c))
                drawRect(Color.White.copy(alpha = 0.16f), o, Size(c, c * 0.3f))
            }
            // The big cube: rolled k faces, f of the way over the next edge (eased so it rests on each face).
            val q = p.coerceIn(-0.25f, 2.25f); val k = kotlin.math.floor(q).coerceIn(0f, 1f); val raw = q - k
            val f = raw - kotlin.math.sin(2 * Math.PI.toFloat() * raw) / (2 * Math.PI.toFloat())
            val x = left + k * (s + gap) + f * gap
            val face = if (p > 1f) lime else Color(0xFFA8B4C4)
            withTransform({ rotate(90f * f, Offset(x + s, bottom)) }) {
                drawRect(Color.Black.copy(alpha = 0.5f), Offset(x + 1.dp.toPx(), bottom - s + 1.dp.toPx()), Size(s, s))
                drawRect(Brush.verticalGradient(listOf(lerpColor(face, Color.White, 0.45f), face, lerpColor(face, Color.Black, 0.35f)), startY = bottom - s, endY = bottom), Offset(x, bottom - s), Size(s, s))
                val l = 1.5.dp.toPx()
                drawRect(Color.White.copy(alpha = 0.7f), Offset(x, bottom - s), Size(s, l))
                drawRect(Color.Black.copy(alpha = 0.35f), Offset(x, bottom - l), Size(s, l))
                drawRect(Color.Black.copy(alpha = 0.25f), Offset(x + s - l, bottom - s), Size(l, s))
            }
        }
    }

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
    @androidx.compose.runtime.Composable
    fun Modifier.cube(on: Boolean, seed: Int): Modifier {
        if (!on) return this
        // Each block turns a little on its own, slowly, out of step with its neighbours.
        val t by androidx.compose.animation.core.rememberInfiniteTransition(label = "tilt").animateFloat(0f, 1f,
            androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(7000, easing = androidx.compose.animation.core.LinearEasing)), label = "tilt")
        // Where the vanishing point is, from the tile's own middle (layout pixels); read only while drawing.
        val toCentre = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
        val k = 0.72f
        return this.onGloballyPositioned { c ->
            val root = c.findRootCoordinates().size
            val mid = c.positionInRoot() + Offset(c.size.width / 2f, c.size.height / 2f)
            toCentre.value = Offset(root.width / 2f, root.height / 2f) - mid
        }.graphicsLayer {
            scaleX = k; scaleY = k
            val a = (t + (seed * 0.37f) % 1f) * 2f * Math.PI.toFloat()
            rotationY = 9f * kotlin.math.sin(a); rotationX = 5f * kotlin.math.sin(a * 2f + seed); cameraDistance = 9f * density
        }.drawWithContent {
            val w = size.width; val h = size.height
            val vp = Offset(w / 2, h / 2) + toCentre.value / k
            val depth = 0.22f
            fun back(p: Offset, d: Float = depth) = p + (vp - p) * d
            val tl = Offset(0f, 0f); val tr = Offset(w, 0f); val br = Offset(w, h); val bl = Offset(0f, h)
            fun quad(a: Offset, b: Offset, c: Offset, d: Offset) = androidx.compose.ui.graphics.Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close() }
            val line = 1.dp.toPx()
            // The back of the block, then its four walls, all see-through blue.
            drawPath(quad(back(tl), back(tr), back(br), back(bl)), Brush.linearGradient(
                listOf(Color(0xFF1A34D0).copy(alpha = 0.55f), Color(0xFF060E70).copy(alpha = 0.7f)), back(tl), back(br)))
            // Each wall glass: light where it meets the front, deep blue at the back; lit from the top left.
            fun wall(a: Offset, b: Offset, light: Color) = quad(a, b, back(b), back(a)) to Brush.linearGradient(
                listOf(light.copy(alpha = 0.62f), Color(0xFF1430E0).copy(alpha = 0.5f), Color(0xFF040A60).copy(alpha = 0.7f)),
                (a + b) / 2f, (back(a) + back(b)) / 2f)
            val walls = listOf(
                wall(tl, tr, Color(0xFFA8C0FF)),   // top
                wall(bl, br, Color(0xFF3050E8)),   // bottom
                wall(tl, bl, Color(0xFF7C9CFF)),   // left
                wall(tr, br, Color(0xFF4868F0)),   // right
            )
            for ((path, brush) in walls) drawPath(path, brush)
            // The photo, just behind the front glass, filling most of it.
            withTransform({ scale(1f - depth * 0.2f, 1f - depth * 0.2f, vp); scale(0.88f, 0.88f, Offset(w / 2, h / 2)) }) {
                this@drawWithContent.drawContent()
            }
            // The edges where the walls meet, catching the light.
            for ((path, _) in walls) drawPath(path, Color(0xFF8CA8FF).copy(alpha = 0.55f), style = Stroke(line))
            // The front glass: a faint blue, a reflection across its top left, a bright rim.
            drawRect(Color(0xFF2848FF).copy(alpha = 0.10f))
            drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(0f, 0f); lineTo(w * 0.62f, 0f); lineTo(0f, h * 0.62f); close() },
                Brush.linearGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.05f)), Offset.Zero, Offset(w * 0.31f, h * 0.31f)))
            // A soft band of light sweeping across the whole block.
            drawRect(Brush.linearGradient(0f to Color.Transparent, 0.42f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.10f), 0.58f to Color.Transparent,
                start = Offset(0f, 0f), end = Offset(w, h)))
            drawRoundRect(Brush.linearGradient(listOf(Color(0xFFC8D8FF), Color(0xFF5878FF), Color(0xFF2840E0)), Offset.Zero, Offset(w, h)),
                cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(line * 2.5f))
        }
    }
}
