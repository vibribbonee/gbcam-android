package dev.vibribbonee.camdump

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import kotlin.math.max
import kotlin.math.round

/*
 * Retro mode per console: the screen grid ([screenGrid]) and the top bar's face ([barEdge]) in each console's own
 * style, always in whole cells. The Game Boy keeps the plain grid and a flat bar.
 */

/**
 * The screen's grid for [kind], over a surface whose window position is [o]:
 * Game Boy = gaps all round; Color = finer, fainter gaps (a sharper screen); Advance = columns with faint red, green and
 * blue stripes in each cell (its LCD's subpixels); Super = dark scan lines (a TV); Player = a TV's slot mask (red,
 * green and blue phosphor stripes in each cell, the slots staggered from one cell to the next), faint.
 */
internal fun DrawScope.consoleGrid(kind: IntroStyle, o: Offset, cell: Float, dark: Boolean, gap: Color, g: Float) {
    val x0 = -(((o.x % cell) + cell) % cell)
    val y0 = -(((o.y % cell) + cell) % cell)
    fun columns(c: Color, t: Float) { var x = x0; while (x < size.width) { if (x + t > 0) drawRect(c, Offset(x, 0f), Size(t, size.height)); x += cell } }
    fun rows(c: Color, t: Float, at: Float = 0f) { var y = y0 + at; while (y < size.height) { if (y + t > 0) drawRect(c, Offset(0f, y), Size(size.width, t)); y += cell } }
    when (kind) {
        IntroStyle.GBC -> { val t = max(1f, round(cell * 0.08f)); val c = gap.copy(alpha = gap.alpha * 0.7f); columns(c, t); rows(c, t) }
        IntroStyle.GBA -> {
            // Three stripes per cell, each a third wide (whole device pixels), then the gaps.
            val third = max(1f, round(cell / 3f))
            val tints = listOf(Color(0xFFFF2020), Color(0xFF20FF40), Color(0xFF3040FF)).map { it.copy(alpha = if (dark) 0.12f else 0.09f) }
            var x = x0
            while (x < size.width) {
                tints.forEachIndexed { i, c -> val l = x + i * third; val r = if (i == 2) x + cell else l + third
                    if (r > 0) drawRect(c, Offset(l, 0f), Size(r - l, size.height)) }
                x += cell
            }
            columns(gap, g); rows(gap.copy(alpha = gap.alpha * 0.8f), g)
        }
        IntroStyle.GBP -> {
            val tile = Phosphor.tile(cell.toInt().coerceAtLeast(3), dark)
            drawContext.canvas.save(); drawContext.canvas.translate(x0, y0)
            drawRect(androidx.compose.ui.graphics.ShaderBrush(androidx.compose.ui.graphics.ImageShader(tile, androidx.compose.ui.graphics.TileMode.Repeated, androidx.compose.ui.graphics.TileMode.Repeated)),
                Offset.Zero, Size(size.width - x0 + cell, size.height - y0 + cell))
            drawContext.canvas.restore()
        }
        IntroStyle.SGB -> {
            val t = max(1f, round(cell * 0.3f))
            rows(Color.Black.copy(alpha = if (dark) 0.30f else 0.13f), t, cell - t)
        }
        else -> { columns(gap, g); rows(gap, g) }
    }
}

/**
 * The top bar's face in its console's style, behind its title and buttons, above the edge [barEdge] draws (3 cells):
 * Color = a dithered band fading into its edge; Advance = a stepped gradient, lighter towards the top; Super = the red
 * and blue lines of its frame. (Player isn't pixels: [PlayerLook.bar].)
 */
internal fun DrawScope.barFace(kind: IntroStyle, cell: Float, fill: Color, accent: Color, light: Color) {
    drawRect(fill)
    val bottom = size.height - 3 * cell
    if (bottom <= cell) return
    val cols = (size.width / cell).toInt() + 1
    fun block(cx: Int, top: Float, w: Int, h: Int, c: Color) = drawRect(c, Offset(cx * cell, top), Size(w * cell, h * cell))
    when (kind) {
        IntroStyle.GBC -> {
            val soft = lerp(fill, accent, 0.55f)
            for (cx in 0 until cols) {
                if (cx % 2 == 0) block(cx, bottom - cell, 1, 1, soft)
                if (cx % 4 == 1) block(cx, bottom - 2 * cell, 1, 1, soft)
            }
        }
        IntroStyle.GBA -> {
            val n = (bottom / cell).toInt()
            val steps = 4
            for (k in 1 until steps) {
                val top = bottom - (n * (k + 1) / steps) * cell
                val bot = bottom - (n * k / steps) * cell
                drawRect(lerp(fill, light, 0.07f * k), Offset(0f, max(0f, top)), Size(size.width, bot - max(0f, top)))
            }
        }
        IntroStyle.SGB -> {
            // The Super Game Boy's frame: slate, a thin red line over a thin blue one.
            drawRect(SuperLook.slate)
            drawRect(Color(0xFFE02030), Offset(0f, bottom - 4 * cell), Size(size.width, cell))
            drawRect(Color(0xFF5048E0), Offset(0f, bottom - 2 * cell), Size(size.width, cell))
        }
        else -> {}
    }
}

/**
 * The Super theme's page, after the Super Game Boy's own screen: lavender around everything, slate for the bars and
 * text, white for what's picked. Photos keep their palette.
 */
object SuperLook {
    val lavender = Color(0xFFC8BCD8); val slate = Color(0xFF34343F)
    fun scheme(dark: Boolean): androidx.compose.material3.ColorScheme {
        val paper = if (dark) Color(0xFF2A2634) else lavender; val ink = if (dark) Color(0xFFE8E0F0) else Color(0xFF1C1C24)
        val raised = if (dark) Color(0xFF3C3648) else Color(0xFFDCD2E8); val deep = if (dark) Color(0xFF4C4660) else Color(0xFFB0A2C4)
        return androidx.compose.material3.lightColorScheme(
            primary = if (dark) Color(0xFFE8E0F0) else slate, onPrimary = if (dark) slate else Color(0xFFF8F8F8),
            primaryContainer = deep, onPrimaryContainer = ink, secondary = Color(0xFF5048E0), onSecondary = Color.White,
            secondaryContainer = raised, onSecondaryContainer = ink, tertiary = Color(0xFFE02030), onTertiary = Color.White,
            background = paper, onBackground = ink, surface = paper, onSurface = ink, surfaceVariant = raised, onSurfaceVariant = ink,
            outline = if (dark) Color(0xFFB0A2C4) else slate, outlineVariant = deep,
            surfaceContainerLowest = paper, surfaceContainerLow = paper, surfaceContainer = paper, surfaceContainerHigh = raised, surfaceContainerHighest = deep,
            inverseSurface = slate, inverseOnSurface = Color(0xFFF8F8F8), inversePrimary = lavender, error = Color(0xFFE02030), onError = Color.White,
        )
    }
}

/**
 * A box (a settings group, a card) in its console's style, a step richer each generation, in whole cells:
 * Game Boy = the plain outline; Color = the outline with a second colour just inside; Advance = a bevel, lit top and
 * left, shaded bottom and right, over a two-step gradient; Super = black outline, white rim and a hard shadow, like its
 * menu tiles. Null = draw the usual outline.
 */
internal fun DrawScope.consoleBox(kind: IntroStyle, cell: Float, line: Color, accent: Color, light: Color, fill: Color): Boolean {
    val w = size.width; val h = size.height; val c = cell
    fun frame(col: Color, inset: Float, t: Float = c) = drawRect(col, Offset(inset, inset), Size(w - 2 * inset, h - 2 * inset), style = androidx.compose.ui.graphics.drawscope.Stroke(t))
    when (kind) {
        IntroStyle.GBC -> { frame(line, c / 2); frame(accent, c * 1.5f) }
        IntroStyle.GBA -> {
            drawRect(lerp(fill, light, 0.35f), size = Size(w, h / 2)); drawRect(fill, Offset(0f, h / 2), Size(w, h / 2))
            drawRect(light, Offset(c, c), Size(w - 2 * c, c)); drawRect(light, Offset(c, c), Size(c, h - 2 * c))
            drawRect(lerp(line, fill, 0.35f), Offset(c, h - 2 * c), Size(w - 2 * c, c)); drawRect(lerp(line, fill, 0.35f), Offset(w - 2 * c, c), Size(c, h - 2 * c))
            frame(line, c / 2)
        }
        IntroStyle.SGB -> {
            // Like the era's paint program panels: corners stepped off a cell, a hard shadow, black outline, lit top and
            // left, shaded bottom and right.
            val k = Color(0xFF101010)
            fun stepped(o: Offset, col: Color) {
                drawRect(col, Offset(o.x + c, o.y), Size(w - 2 * c, h)); drawRect(col, Offset(o.x, o.y + c), Size(w, h - 2 * c))
            }
            stepped(Offset(2 * c, 2 * c), SuperLook.slate.copy(alpha = 0.85f))
            stepped(Offset.Zero, k)
            drawRect(fill, Offset(c, c), Size(w - 2 * c, h - 2 * c))
            drawRect(Color.White, Offset(2 * c, c), Size(w - 4 * c, c)); drawRect(Color.White, Offset(c, 2 * c), Size(c, h - 4 * c))
            drawRect(lerp(fill, k, 0.3f), Offset(2 * c, h - 2 * c), Size(w - 4 * c, c)); drawRect(lerp(fill, k, 0.3f), Offset(w - 2 * c, 2 * c), Size(c, h - 4 * c))
        }
        else -> return false
    }
    return true
}

/** [consoleBox] on this box in Retro mode's console theme; else [plain] (the usual outline). */
@androidx.compose.runtime.Composable
fun Modifier.consoleFrame(plain: Modifier): Modifier {
    val s = LocalSuper.current; val cell = LocalScreenGrid.current?.cellPx?.toFloat()
    if (s == null || cell == null || s.kind == IntroStyle.DMG) return this.then(plain)
    val m = androidx.compose.material3.MaterialTheme.colorScheme
    val line = m.outline; val accent = s.menu.secondary; val light = m.surfaceContainerHighest; val fill = m.surface
    val kind = s.kind
    return this.drawBehind { if (!consoleBox(kind, cell, line, accent, if (fill.luminance() > 0.5f) Color.White else light, fill)) drawRect(line, style = androidx.compose.ui.graphics.drawscope.Stroke(cell / 2)) }
}

/**
 * Color and Advance pages keep the photo palette, but their windows and raised parts take a light tint of the console's
 * own colour ([accent]) instead of the palette's second shade.
 */
internal fun consoleWindows(base: androidx.compose.material3.ColorScheme, accent: Color): androidx.compose.material3.ColorScheme {
    val bg = base.background
    val high = lerp(bg, accent, if (bg.luminance() > 0.5f) 0.10f else 0.22f); val higher = lerp(bg, accent, if (bg.luminance() > 0.5f) 0.18f else 0.32f)
    return base.copy(surfaceContainerHigh = high, surfaceContainerHighest = higher, surfaceVariant = high,
        secondaryContainer = lerp(bg, accent, if (bg.luminance() > 0.5f) 0.32f else 0.45f))
}

/**
 * The Player's slot mask as one small repeating picture (two cells wide, three tall), made once per cell size: each
 * cell a red, a green and a blue stripe with a dark line between cells, and a dark slot break across it, the second
 * cell's break halfway down from the first's, as on a TV's mask. Faint: it's felt more than seen.
 */
internal object Phosphor {
    private val made = HashMap<Pair<Int, Boolean>, androidx.compose.ui.graphics.ImageBitmap>()
    fun tile(cell: Int, dark: Boolean): androidx.compose.ui.graphics.ImageBitmap = made.getOrPut(cell to dark) {
        val px = pixels(cell, dark)
        android.graphics.Bitmap.createBitmap(px, 2 * cell, 3 * cell, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    /** The tile's ARGB pixels, row by row. */
    fun pixels(cell: Int, dark: Boolean): IntArray {
        val w = 2 * cell; val h = 3 * cell
        val stripe = if (dark) 0x24 else 0x14; val line = if (dark) 0x58 else 0x30
        val brk = maxOf(1, cell / 4)
        return IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val col = x / cell; val inCell = x % cell
            val slotAt = if (col == 0) 0 else h / 2
            when {
                inCell == cell - 1 -> line shl 24
                (y - slotAt + h) % h < brk -> line shl 24
                else -> (stripe shl 24) or when (inCell * 3 / (cell - 1)) { 0 -> 0xFF3030; 1 -> 0x30FF50; else -> 0x4050FF }
            }
        }
    }
}
