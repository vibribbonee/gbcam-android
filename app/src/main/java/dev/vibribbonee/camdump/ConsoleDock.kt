package dev.vibribbonee.camdump

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Super and Player themes keep their menu at the bottom, like the consoles did: a row of the pages, the one you're on
 * picked, and the menu (for everything that isn't a page) at the start.
 * Super: tan tiles with a bevel and a dark outline on a wooden strip, in whole cells; the page you're on is white.
 * Player: round dark buttons with a glowing cyan ring on black; the page you're on is bigger with its name above it.
 */
fun dockFor(kind: IntroStyle?, gbMode: Boolean): Boolean = gbMode && (kind == IntroStyle.SGB || kind == IntroStyle.GBP || kind == IntroStyle.CTR)

@Composable
fun ConsoleDock(kind: IntroStyle, page: Page, onGo: (Page) -> Unit, placed: (Page, androidx.compose.ui.layout.LayoutCoordinates) -> Unit = { _, _ -> }, bump: Pair<Page, Int> = Page.LIBRARY to 0, onMenu: () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalDockBump provides bump) {
        when (kind) { IntroStyle.GBP -> PlayerDock(page, onGo, placed, onMenu); IntroStyle.CTR -> CtrDock(page, onGo, placed, onMenu); else -> SuperDock(page, onGo, placed, onMenu) }
    }
}

private fun Modifier.tap(label: String, picked: Boolean, onClick: () -> Unit) = this
    .semantics { contentDescription = label; selected = picked }
    .clickable(null, null, role = Role.Tab, onClick = onClick)

/** The Super dock's own 11 × 11 drawings, one cell per pixel. */
private val superIcons = mapOf(
    "Menu" to "........... ########### ########### ........... ........... ########### ########### ........... ........... ########### ###########",
    Page.ALBUM.name to "#########.. #.......##. #.#####..#. #.#...#..#. #.#...#..#. #.#####..#. #........#. #........#. #.#.#.#..#. #.#.#.#..#. ##########.",
    Page.LIBRARY.name to "....####### ....#.....# ..#######.# ..#.....#.# #######.#.# #.....#.#.# #.###.#.### #.###.#.#.. #.###.###.. #.....#.... #######....",
    Page.FRAMES.name to ".#########. #.#######.# ##.#####.## ###.....### ###.....### ###.....### ###.....### ###.....### ##.#####.## #.#######.# .#########.",
    Page.SONGS.name to "...######## ...######## ...#......# ...#......# ...#......# ...#......# .###....### ####...#### ####...#### .##.....##. ...........",
    Page.STEREO.name to "...######## ..#......## .#......#.# ########..# #......#..# #......#..# #......#..# #......#.#. #......##.. ########... ...........",
    Page.CAMERA.name to "..###...... ########### #.........# #...###...# #..#...#..# #..#.#.#..# #..#...#..# #...###...# #.........# ########### ...........",
    Page.SETTINGS.name to "....###.... .##.###.##. .#########. ..#######.. ####...#### ####...#### ####...#### ..#######.. .#########. .##.###.##. ....###....",
).mapValues { (_, v) -> v.split(' ').joinToString("").map { it == '#' } }

/** Each page's own bright tile colour on the Super dock. */
private fun superTint(p: Page) = when (p) {
    Page.ALBUM -> Color(0xFFF8F070); Page.LIBRARY -> Color(0xFFB0B0F8); Page.FRAMES -> Color(0xFFF0A098)
    Page.CAMERA -> Color(0xFF98E890); Page.SETTINGS -> Color(0xFFA8E0F0); Page.SONGS -> Color(0xFFF0B8E8); Page.STEREO -> Color(0xFFF8C890)
}

@Composable
private fun SuperDock(page: Page, onGo: (Page) -> Unit, placed: (Page, androidx.compose.ui.layout.LayoutCoordinates) -> Unit, onMenu: () -> Unit) {
    val cellPx = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    val cell = with(LocalDensity.current) { cellPx.toDp() }
    Row(
        Modifier.fillMaxWidth()
            .drawWithCache {
                // Wavy light grain over tan wood, in whole cells; a groove (dark, then light) one cell inside the edge.
                val grain = Path()
                val cols = (size.width / cellPx).toInt() + 1; val rows = (size.height / cellPx).toInt() + 1
                for (y in 0 until rows) for (x in 0 until cols) {
                    val v = kotlin.math.sin(x * 0.32f + kotlin.math.sin(y * 0.8f + x * 0.05f) * 2.2f + y * 0.45f)
                    if (v > 0.55f) grain.addRect(androidx.compose.ui.geometry.Rect(x * cellPx, y * cellPx, (x + 1) * cellPx, (y + 1) * cellPx))
                }
                onDrawBehind {
                    drawRect(Color(0xFF5A3C18))
                    drawRect(Color(0xFFC89858), Offset(0f, cellPx), Size(size.width, size.height - cellPx))
                    drawPath(grain, Color(0xFFE2B878))
                    val g = Size(size.width - 2 * cellPx, size.height - 3 * cellPx)
                    drawRect(Color(0xFF8A6430), Offset(cellPx, 2 * cellPx), g, style = Stroke(cellPx))
                    drawRect(Color(0xFFF4DCA8), Offset(2 * cellPx, 3 * cellPx), Size(g.width - 2 * cellPx, g.height - 2 * cellPx), style = Stroke(cellPx))
                }
            }
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = cell * 5, end = cell * 5, top = cell * 6, bottom = cell * 5),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        SuperTile("Menu", "Menu", null, false, cell, cellPx) { onMenu() }
        MenuPages.shown.forEach { p -> Box(Modifier.onGloballyPositioned { placed(p, it) }.knocked(p)) { SuperTile(p.name, p.label, superTint(p), p == page.home, cell, cellPx) { onGo(p) } } }
    }
}

/** A tile: black outline, white rim, its colour, a hard shadow down-right. [tint] null = pressed into the wood. Picked = pushed down onto its shadow. */
@Composable
private fun SuperTile(icon: String, label: String, tint: Color?, picked: Boolean, cell: Dp, c: Float, onClick: () -> Unit) {
    val down by animateFloatAsState(if (picked) 1f else 0f, spring(dampingRatio = 0.4f, stiffness = 900f), label = "tile")
    val side = 17
    Box(Modifier.size(cell * (side + 2)).tap(label, picked, onClick)) {
        val push = kotlin.math.round(down * 2f) * c
        Box(Modifier.size(cell * side)
            .graphicsLayer { translationX = push; translationY = push }
            .drawBehind {
                val w = size.width
                // The shadow, left behind as the tile goes down.
                if (push < 2 * c) drawRect(Color(0xFF2A1A08), Offset(2 * c - push, 2 * c - push), Size(w, w))
                if (tint == null) {
                    drawRect(Color(0xFF9C7840)); drawRect(Color(0xFFB08A50), Offset(c, c), Size(w - 2 * c, w - 2 * c))
                    drawRect(Color(0xFF7A5A2C), Offset(2 * c, 2 * c), Size(w - 4 * c, w - 4 * c), style = Stroke(c))
                } else {
                    drawRect(Color(0xFF101010))
                    drawRect(Color.White, Offset(c, c), Size(w - 2 * c, w - 2 * c))
                    drawRect(if (picked) Color.White else tint, Offset(2 * c, 2 * c), Size(w - 4 * c, w - 4 * c))
                    if (picked) drawRect(tint, Offset(3 * c, 3 * c), Size(w - 6 * c, w - 6 * c), style = Stroke(c))
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            val bits = superIcons[icon]
            val ink = if (tint == null) Color(0xFF6A4A20) else Color(0xFF101010)
            if (bits != null) androidx.compose.foundation.Canvas(Modifier.size(cell * 11)) {
                for (i in bits.indices) if (bits[i]) drawRect(ink, Offset((i % 11) * c, (i / 11) * c), Size(c, c))
            }
        }
    }
}

/** The Player dock's top edge: [EDGE_TOP] down in the middle, [EDGE_DIP] higher at the sides (a curve). */
internal val EDGE_TOP = 30.dp
internal val EDGE_DIP = 12.dp

/** The page above the Player dock, cut along the dock's curve (its bottom edge [EDGE_DIP] higher at the sides). */
internal object AboveCurve : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Outline {
        val d = with(density) { EDGE_DIP.toPx() }; val w = size.width; val h = size.height
        return androidx.compose.ui.graphics.Outline.Generic(Path().apply {
            moveTo(0f, 0f); lineTo(w, 0f); lineTo(w, h - d); quadraticTo(w / 2, h + d, 0f, h - d); close() })
    }
}

@Composable
private fun PlayerDock(page: Page, go: (Page) -> Unit, placed: (Page, androidx.compose.ui.layout.LayoutCoordinates) -> Unit, onMenu: () -> Unit) {
    val cyan = Color(0xFF34D8F4)
    // Page changes have no turn (and so no sound) in the Player: the ball clicks.
    val click = LocalClick.current
    val onGo: (Page) -> Unit = { click(); go(it) }
    Box(Modifier.fillMaxWidth().drawBehind {
        // Fine lines, pink on the left to lavender on the right, under a silver edge that dips in the middle.
        val top = EDGE_TOP.toPx(); val dip = EDGE_DIP.toPx()
        val edge = Path().apply { moveTo(0f, top - dip); quadraticTo(size.width / 2, top + dip, size.width, top - dip); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(edge, Color.Black)
        clipPath(edge) {
            val step = 3.dp.toPx(); val l = 1.dp.toPx(); var y = top - dip
            val lines = Brush.horizontalGradient(listOf(Color(0xFFE090B0), Color(0xFF8C8C9C).copy(alpha = 0.5f), Color(0xFF9CA8F0)))
            while (y < size.height) { drawRect(lines, Offset(0f, y), Size(size.width, l), alpha = 0.55f); y += step }
        }
        val line = Path().apply { moveTo(0f, top - dip); quadraticTo(size.width / 2, top + dip, size.width, top - dip) }
        drawPath(line, Brush.horizontalGradient(listOf(Color(0xFFF0A0C8), Color(0xFFF4F6FA), Color(0xFF9CB0F8))), style = Stroke(2.dp.toPx()))
    }.windowInsetsPadding(WindowInsets.navigationBars).padding(top = 4.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
            PlayerButton(Icons.Default.Menu, "Menu", false, cyan, onMenu)
            MenuPages.shown.forEach { p -> Box(Modifier.onGloballyPositioned { placed(p, it) }.knocked(p)) { PlayerButton(p.icon, p.label, p == page.home, cyan) { onGo(p) } } }
        }
    }
}

/**
 * A round button: a dark glassy ball with a soft cyan glow round its rim. The picked one is a big ball with its name
 * above it, sending cyan rings out that spread and fade, its halo blinking a little dimmer about every half second.
 */
@Composable
private fun PlayerButton(icon: ImageVector, label: String, picked: Boolean, cyan: Color, onClick: () -> Unit) {
    val grow by animateFloatAsState(if (picked) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 420f), label = "button")
    val side = 42.dp + 18.dp * grow
    val beat = androidx.compose.animation.core.rememberInfiniteTransition(label = "rings")
    val spread by beat.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1500, easing = androidx.compose.animation.core.LinearEasing)), label = "spread")
    // The picked one's name sits above its ball, as on the console.
    androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.tap(label, picked, onClick)) {
    if (grow > 0.05f) Text(label, color = Color.White, maxLines = 1, softWrap = false,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified),
        modifier = Modifier.graphicsLayer { alpha = grow }.wrapContentWidth(unbounded = true))
    Box(Modifier.size(side), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(side)) {
            val r = size.minDimension / 2
            // The picked one: rings spreading out from its rim and fading, three at a time; the halo blinks dimmer twice a beat.
            if (grow > 0.01f) {
                val blink = if ((spread * 3f).toInt() % 2 == 0) 1f else 0.72f
                drawCircle(Brush.radialGradient(listOf(cyan.copy(alpha = 0.5f * grow * blink), cyan.copy(alpha = 0.16f * grow * blink), Color.Transparent), center, r * 1.25f), r * 1.25f)
                for (k in 0 until 3) {
                    val f = (spread + k / 3f) % 1f
                    drawCircle(cyan.copy(alpha = (1f - f) * 0.7f * grow * blink), r * (0.95f + 0.3f * f), style = Stroke((2.dp - 1.dp * f).toPx()))
                }
            }
            // The others: only a soft glow round the rim.
            drawCircle(Brush.radialGradient(0.7f to Color.Transparent, 0.86f to cyan.copy(alpha = 0.45f * (1f - grow)), 1f to Color.Transparent, center = center, radius = r * 1.12f), r * 1.12f)
            // The ball: dark navy glass, lit at the top, a thin cyan rim.
            drawCircle(Brush.verticalGradient(listOf(Color(0xFF1C2C3C), Color(0xFF060A10)), center.y - r, center.y + r), r * 0.9f)
            drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), center.y - r, center.y), r * 0.56f, Offset(center.x, center.y - r * 0.3f))
            drawCircle(cyan.copy(alpha = 0.85f), r * 0.9f, style = Stroke(1.5.dp.toPx()))
        }
            PlayerLook.Icon(icon, 20.dp + 6.dp * grow, Color.White)
    }
    }
}

/** Which dock button something just landed on, and a count that goes up with each landing. */
private val LocalDockBump = androidx.compose.runtime.compositionLocalOf { Page.LIBRARY to 0 }

/** The button a photo lands on is knocked down into the dock and springs back. */
@Composable
internal fun Modifier.knocked(p: Page): Modifier {
    val (page, n) = LocalDockBump.current
    val knock = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    val seen = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(n) }
    androidx.compose.runtime.LaunchedEffect(n) {
        if (n != seen.intValue && page == p) { knock.snapTo(1f); knock.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.3f, stiffness = 600f)) }
        seen.intValue = n
    }
    return graphicsLayer { translationY = knock.value * 6.dp.toPx(); val s = 1f - 0.12f * knock.value; scaleX = 1f + 0.12f * knock.value; scaleY = s }
}
