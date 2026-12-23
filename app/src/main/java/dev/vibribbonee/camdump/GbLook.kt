package dev.vibribbonee.camdump

import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateValue
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** True while the "Game Boy look" is on: pixel font, square corners, no icons or shadows. */
/** Plays a click when sound effects are on (set by MainActivity). */
val LocalClick = staticCompositionLocalOf<() -> Unit> { {} }

val LocalGbLook = staticCompositionLocalOf { false }

/** The pixel font; its bold is a real pixel bold (tools/make_pixel_font.py --bold), never Android's smeared fake one. */
val PixelFamily = FontFamily(Font(R.font.pixel5x7), Font(R.font.pixel5x7_bold, androidx.compose.ui.text.font.FontWeight.Bold))

/** Every style in the pixel font, at sizes that are whole multiples of its 8-pixel em. */
/**
 * [unitSp]: with the screen grid on, one font pixel is exactly one grid cell (a whole number of screen pixels), and
 * every size is a whole number of cells per font pixel, so the grid splits letters cleanly into their pixels.
 * Null: the plain sizes.
 */
fun pixelTypography(unitSp: Float? = null, family: FontFamily = PixelFamily): Typography {
    // The font's em is 8 font pixels. Every text style is 1 cell per font pixel: bigger titles would mean bigger pixels
    // next to smaller ones (mixels). Titles stand out by the pixel bold, their place and colour instead.
    fun snap(size: Int): Float = if (unitSp == null) 16f else 8f * unitSp
    // Trim.None: keep the full line box on the first and last line too, so stacked texts never touch.
    fun s(size: Int) = TextStyle(
        fontFamily = family, fontSize = snap(size).sp, lineHeight = (snap(size) * 1.5f).sp, letterSpacing = 0.em,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
    return Typography(
        displayLarge = s(48), displayMedium = s(40), displaySmall = s(32),
        headlineLarge = s(32), headlineMedium = s(32), headlineSmall = s(24),
        // Titles are bold, everything under them regular.
        titleLarge = s(24).copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
        titleMedium = s(16).copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
        titleSmall = s(16).copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
        bodyLarge = s(16), bodyMedium = s(16), bodySmall = s(16),
        labelLarge = s(16), labelMedium = s(16), labelSmall = s(16),
    )
}

private val Sq = RoundedCornerShape(0.dp)
val SquareShapes = Shapes(extraSmall = Sq, small = Sq, medium = Sq, large = Sq, extraLarge = Sq)

/** Rounded normally, square in the Game Boy look. */
@Composable fun pxShape(radius: Dp): Shape = if (LocalGbLook.current) RectangleShape else RoundedCornerShape(radius)
@Composable fun pxCircle(): Shape = if (LocalGbLook.current) RectangleShape else CircleShape
@Composable fun btnShape(): Shape = if (LocalGbLook.current) RectangleShape else if (LocalPlayerLook.current) RoundedCornerShape(3.dp) else ButtonDefaults.shape

/** A filter chip whose selected state shows on any palette colour: solid dark when on, outlined when off. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
/** [action] when held, instead of the tap: watches before the control does and eats the rest of a long press. */
fun Modifier.onHold(action: () -> Unit): Modifier = pointerInput(action) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
        val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            waitForUpOrCancellation(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
        }
        if (up != null) return@awaitEachGesture
        action()
        do { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
    }
}

@Composable fun PxChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, icon: ImageVector? = null,
                       modifier: Modifier = Modifier, enabled: Boolean = true) {
    if (LocalCtrLook.current) { CtrControls.Chip(selected, onClick, label, icon, modifier.chosen(selected), enabled); return }
    val lead: (@Composable () -> Unit)? = icon?.let { { SmallIcon(it) } }
    if (!LocalGbLook.current) { androidx.compose.material3.FilterChip(selected, onClick, label, modifier.chosen(selected), enabled, leadingIcon = lead); return }
    val c = MaterialTheme.colorScheme
    androidx.compose.material3.FilterChip(
        selected, onClick, label, modifier.chosen(selected), enabled, leadingIcon = lead,
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
            selectedContainerColor = c.primary, selectedLabelColor = c.onPrimary, labelColor = c.primary,
            iconColor = c.primary, selectedLeadingIconColor = c.onPrimary,
        ),
        border = BorderStroke(2.dp, c.primary),
    )
}

/** Outlined-button border that stays visible on palette-coloured dialogs. */
@Composable fun outlineBorder(): BorderStroke = pxBorder() ?: if (LocalPlayerLook.current) PlayerLook.silverEdge else ButtonDefaults.outlinedButtonBorder(enabled = true)

/** Thick outline for buttons in the Game Boy look. */
@Composable fun pxBorder(): BorderStroke? =
    if (LocalGbLook.current) BorderStroke(LocalScreenGrid.current?.unit?.let { with(androidx.compose.ui.platform.LocalDensity.current) { it.toDp() } } ?: 2.dp,
        MaterialTheme.colorScheme.primary) else null

@Composable fun AppCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (LocalPlayerLook.current) Column(with(PlayerLook) { modifier.panel() }, content = content)
    else if (LocalCtrLook.current) Column(with(CtrControls) { modifier.panel() }, content = content)
    else if (LocalGbLook.current) {
        // Color, Advance and Super draw their own box (consoleFrame); Game Boy keeps the plain outline.
        if ((LocalSuper.current?.kind ?: IntroStyle.DMG) != IntroStyle.DMG) Column(modifier.consoleFrame(Modifier), content = content)
        else OutlinedCard(modifier, border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary), content = content)
    }
    else ElevatedCard(modifier, content = content)
}

/** Lets TalkBack read and set a 1..[max] picker drawn as blocks, like a slider. */
fun Modifier.stepsSemantics(value: Int, max: Int, onChange: (Int) -> Unit): Modifier = semantics(mergeDescendants = true) {
    progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(value.toFloat(), 1f..max.toFloat(), max - 2)
    setProgress { v -> onChange(kotlin.math.round(v).toInt().coerceIn(1, max)); true }
}

/** A switch; in the Game Boy look a square [ON]/[OFF] box. */
@Composable fun PxSwitch(checked: Boolean, onChanged: (Boolean) -> Unit) {
    val click = LocalClick.current
    val onChange: (Boolean) -> Unit = { click(); onChanged(it) }
    if (LocalPlayerLook.current) { PlayerLook.CubeSwitch(checked, onChange); return }
    if (LocalCtrLook.current) { CtrControls.Toggle(checked, onChange); return }
    if (!LocalGbLook.current) { Switch(checked, onChange); return }
    val c = MaterialTheme.colorScheme
    // It fills up from the left, in eight steps.
    val on by androidx.compose.animation.core.animateFloatAsState(if (checked) 1f else 0f, tween(if (LocalExtras.current) 130 else 0), label = "on")
    Box(
        Modifier.border(2.dp, c.primary).background(c.surface).drawBehind { drawRect(c.primary, size = androidx.compose.ui.geometry.Size(size.width * kotlin.math.round(on * 8f) / 8f, size.height)) }
            .toggleable(checked, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) { Text(if (checked) "ON " else "OFF", color = if (on >= 0.5f) c.onPrimary else c.primary) }
}

/** A checkbox; in the Game Boy look a square box with a pixel X. */
@Composable fun PxCheckbox(checked: Boolean, onChanged: (Boolean) -> Unit, enabled: Boolean = true) {
    val click = LocalClick.current
    val onChange: (Boolean) -> Unit = { click(); onChanged(it) }
    if (LocalPlayerLook.current) { PlayerLook.CubeCheck(checked, enabled, onChange); return }
    // 3DS: no checkboxes on it, its settings are On / Off pills (owner).
    if (LocalCtrLook.current) { CtrControls.Toggle(checked, { if (enabled) onChange(it) }); return }
    if (!LocalGbLook.current) { Checkbox(checked, onChange, enabled = enabled); return }
    val c = MaterialTheme.colorScheme
    val ink = if (enabled) c.primary else c.primary.copy(alpha = 0.38f)
    // On the screen grid: an 11-cell box with a one-cell line and the pixel tick in the middle.
    val spec = LocalScreenGrid.current
    val cell = with(androidx.compose.ui.platform.LocalDensity.current) { (spec?.cellPx ?: 4).toDp() }
    Box(
        Modifier.padding(12.dp).size(cell * 11 * (if (spec?.fine == true) 2 else 1)).border(cell, ink)
            .toggleable(checked, enabled = enabled, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = onChange),
        contentAlignment = Alignment.Center,
    ) { if (checked) CheckMark(ink) }
}

/** A 1..[max] picker; in the Game Boy look a row of numbered squares instead of a smooth slider. */
@Composable fun PxSteps(value: Int, max: Int, onChanged: (Int) -> Unit) {
    val click = LocalClick.current
    // The Player's slider clicks for itself on every step.
    val own = LocalPlayerLook.current
    val onChange: (Int) -> Unit = { if (it != value) { if (!own) click(); onChanged(it) } }
    if (!LocalGbLook.current) {
        AppSlider(value.toFloat(), { onChange(it.toInt()) }, valueRange = 1f..max.toFloat(), steps = max - 2)
        return
    }
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().stepsSemantics(value, max, onChange), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (i in 1..max) {
            val on = i <= value
            Box(
                Modifier.weight(1f).height(32.dp).border(2.dp, c.primary).background(if (on) c.primary else c.surface)
                    .clickable { onChange(i) },
                contentAlignment = Alignment.Center,
            ) { Text("$i", color = if (on) c.onPrimary else c.primary, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
        }
    }
}

/** Progress bar; in the Game Boy look chunky blocks. [progress] null = busy without a known amount. */
@Composable fun PxProgress(progress: Float?) {
    if (LocalCtrLook.current || LocalPlayerLook.current) {
        val t by rememberInfiniteTransition(label = "busy").animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "slide")
        val ctr = LocalCtrLook.current
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            // Busy without a known amount: a third of it slides across.
            val from = if (progress == null) t * 1.33f - 0.33f else 0f; val to = if (progress == null) from + 0.33f else progress
            if (ctr) with(CtrControls) { track(from.coerceIn(0f, 1f), to.coerceIn(0f, 1f)) } else with(PlayerLook) { cubes(from, to) }
        }
        return
    }
    if (!LocalGbLook.current) {
        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        return
    }
    val c = MaterialTheme.colorScheme
    val blocks = 20
    val filled = if (progress == null) -1 else (progress * blocks).toInt()
    val t by rememberInfiniteTransition(label = "busy").animateValue(
        0, blocks, Int.VectorConverter, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "block",
    )
    Row(Modifier.fillMaxWidth().border(2.dp, c.primary).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in 0 until blocks) {
            val on = if (progress == null) i == t || i == (t + 1) % blocks else i < filled
            Box(Modifier.weight(1f).height(12.dp).background(if (on) c.primary else c.surface))
        }
    }
}

/**
 * The plain (non-GB mode) theme with its accents taken from [palette]: buttons, switches and highlights get the
 * palette shade that reads best on the background, with black or white text on top, whichever is clearer.
 */
fun paletteAccentScheme(palette: Palette, dark: Boolean): androidx.compose.material3.ColorScheme {
    val shades = List(4) { Color(palette.argb(it)) }
    fun contrast(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f; val lb = b.luminance() + 0.05f
        return maxOf(la, lb) / minOf(la, lb)
    }
    fun on(c: Color) = if (contrast(c, Color.Black) >= contrast(c, Color.White)) Color.Black else Color.White
    val bg = if (dark) Color(0xFF141218) else Color(0xFFFEF7FF)
    // The most readable shade on the background, preferring the more colourful ones when they're close.
    fun pick(from: List<Color>) = from.maxBy { c -> minOf(contrast(c, bg), 4.5f) * 10 + saturation(c) }
    val primary = pick(if (dark) shades.take(3) else shades.drop(1))
    val secondary = pick((if (dark) shades.take(3) else shades.drop(1)) - primary).let { if (contrast(it, bg) < 2f) primary else it }
    // Picked chips and soft buttons: a clear tint of the accent, never lost in the background (the lightest shade often was).
    val container = lerp(bg, primary, if (dark) 0.36f else 0.24f)
    return if (dark) androidx.compose.material3.darkColorScheme(primary = primary, onPrimary = on(primary), secondary = secondary, onSecondary = on(secondary),
        primaryContainer = container, onPrimaryContainer = on(container), secondaryContainer = container, onSecondaryContainer = on(container))
    else androidx.compose.material3.lightColorScheme(primary = primary, onPrimary = on(primary), secondary = secondary, onSecondary = on(secondary),
        primaryContainer = container, onPrimaryContainer = on(container), secondaryContainer = container, onSecondaryContainer = on(container))
}

private fun saturation(c: Color): Float { val mx = maxOf(c.red, c.green, c.blue); val mn = minOf(c.red, c.green, c.blue); return if (mx <= 0f) 0f else (mx - mn) / mx }

/** Screen pixels per grid cell: one font pixel of body text, rounded to whole screen pixels. */
fun gridCellPx(density: Float, fontScale: Float): Int = kotlin.math.max(2, kotlin.math.round(2f * density * fontScale).toInt())

/**
 * GB mode's pixel size: one cell is one font pixel, in whole screen pixels, and everything pixel-drawn (text, icons, the
 * menu's movement) uses it, so no two pixel sizes ever mix. [show]: whether the screen grid is drawn over it.
 */
data class GridSpec(val cellPx: Int, val dark: Boolean, val show: Boolean = true, val fine: Boolean = false,
                    /** Another console's screen pattern instead of the look's own (the Player's CRT choice, [TvScreen]). */
                    val pattern: IntroStyle? = null) {
    /** One font pixel of the 5×7 drawings: two cells on Advance's finer screen ([fine]), where those are drawn Scale2x. */
    val unit get() = if (fine) cellPx * 2 else cellPx
}
/**
 * The Player look's TV: which of the screen patterns [consoleGrid] draws goes over it. Nothing of its own: the Player's
 * phosphor slots, the Super's scanlines, the Advance's colour stripes. Stored by ordinal: add at the end.
 */
enum class TvScreen(val label: String, val pattern: IntroStyle?) {
    OFF("Off", null), PHOSPHOR("Phosphor", IntroStyle.GBP), SCANLINES("Scanlines", IntroStyle.SGB), STRIPES("Stripes", IntroStyle.GBA)
}

val LocalScreenGrid = androidx.compose.runtime.staticCompositionLocalOf<GridSpec?> { null }

/** Photos on screen, by window: the grid leaves them alone so pictures always show exactly as they'll be saved. */
// Keyed to the window's own layout root: a pop-up's LocalView can be the main screen's, so the view can't tell them apart
// (the main screen's photos were cut out of every pop-up's grid, shifted).
private object GridHoles {
    val rects = androidx.compose.runtime.mutableStateMapOf<Any, Pair<Any, androidx.compose.ui.geometry.Rect>>()
    /** Bars drawn over photos (top bar, selection bar, messages): photos under them keep the grid there. */
    val covers = androidx.compose.runtime.mutableStateMapOf<Any, Pair<Any, androidx.compose.ui.geometry.Rect>>()
}

/** Marks a bar that photos scroll under, so the photos' [noGrid] cut-outs don't show through it. */
@Composable fun Modifier.gridCover(): Modifier {
    if (LocalScreenGrid.current?.show != true) return this
    val key = androidx.compose.runtime.remember { Any() }
    androidx.compose.runtime.DisposableEffect(key) { onDispose { GridHoles.covers.remove(key) } }
    return this.then(Modifier.onGloballyPositioned { GridHoles.covers[key] = it.findRootCoordinates() to it.boundsInWindow() })
}

/** Marks a photo (or anything else that must stay clean) so [screenGrid] leaves it out. */
@Composable fun Modifier.noGrid(there: Boolean = true): Modifier {
    if (LocalScreenGrid.current?.show != true) return this
    val key = androidx.compose.runtime.remember { Any() }
    // Where it is, also while it's not [there] (a photo being built, broken or sent): the lines run on through its empty place.
    val at = androidx.compose.runtime.remember { arrayOfNulls<Pair<Any, androidx.compose.ui.geometry.Rect>>(1) }
    val now = androidx.compose.runtime.rememberUpdatedState(there)
    androidx.compose.runtime.DisposableEffect(key, there) { if (there) at[0]?.let { GridHoles.rects[key] = it }; onDispose { GridHoles.rects.remove(key) } }
    return this.then(Modifier.onGloballyPositioned { val r = it.findRootCoordinates() to it.boundsInWindow(); at[0] = r; if (now.value) GridHoles.rects[key] = r })
}

/**
 * The GB mode screen grid: thin gaps between cells over this surface (the main screen, a pop-up, a sheet), lighter
 * than the screen like a reflective LCD (darker in dark mode), lined up with the window so every surface matches.
 * Photos marked with [noGrid] are cut out. It draws nothing else and takes no touches.
 */
@Composable fun Modifier.screenGrid(): Modifier {
    val spec = LocalScreenGrid.current?.takeIf { it.show } ?: return this
    val kind = spec.pattern ?: LocalSuper.current?.kind ?: IntroStyle.DMG
    val origin = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val root = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Any?>(null) }
    return this.onGloballyPositioned { origin.value = it.positionInWindow(); root.value = it.findRootCoordinates() }.drawWithContent {
        drawContent()
        val o = origin.value
        // Advance: the text is drawn in half cells, but its grid at the other themes' size: at a third of that its
        // stripes and gaps blend into a flat tint, and the screen looks smooth.
        val cell = (if (kind == IntroStyle.GBA) spec.unit else spec.cellPx).toFloat()
        val gap = if (spec.dark) Color.Black.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.32f)
        val g = kotlin.math.max(1f, kotlin.math.round(cell * 0.16f))
        val holes = androidx.compose.ui.graphics.Path()
        val mine = root.value
        GridHoles.rects.values.forEach { (w, r) -> if (w === mine) holes.addRect(r.translate(-o.x, -o.y)) }
        val covers = androidx.compose.ui.graphics.Path()
        GridHoles.covers.values.forEach { (w, r) -> if (w === mine) covers.addRect(r.translate(-o.x, -o.y)) }
        val cut = if (covers.isEmpty) holes else androidx.compose.ui.graphics.Path().apply {
            op(holes, covers, androidx.compose.ui.graphics.PathOperation.Difference)
        }
        clipPath(cut, androidx.compose.ui.graphics.ClipOp.Difference) { consoleGrid(kind, o, cell, spec.dark, gap, g) }
    }
}

/** The top bar's ink in GB mode: on the palette's darkest shade in light mode, the lightest on the dark bar in dark mode. */
@Composable fun gbBarInk(): Color = (LocalSuper.current?.bar ?: MaterialTheme.colorScheme).let { if (it.background.luminance() < 0.5f) it.onSurface else it.onPrimary }

/** GB mode's top bar: the palette's darkest shade in light mode; in dark mode it stays dark (the screen's own colour). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable fun gbBarColors(gb: Boolean): androidx.compose.material3.TopAppBarColors {
    if (!gb) return androidx.compose.material3.TopAppBarDefaults.topAppBarColors()
    val c = LocalSuper.current?.bar ?: MaterialTheme.colorScheme
    val dark = c.background.luminance() < 0.5f
    val bar = if (dark) c.surfaceContainerHigh else c.primary
    val ink = gbBarInk()
    // A console theme paints the bar itself, with its own face ([barEdge]).
    val face = LocalSuper.current?.kind?.let { it != IntroStyle.DMG } == true && LocalScreenGrid.current != null
    return androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = if (face) Color.Transparent else bar,
        scrolledContainerColor = if (face) Color.Transparent else bar, titleContentColor = ink,
        actionIconContentColor = ink, navigationIconContentColor = ink)
}

/**
 * The top bar's bottom edge in its console's style, in whole cells: Color = its three shell colours side by side,
 * Advance = a lit line, Super = a checker in the game's colours, Player = a spice-orange line. Game Boy: none.
 */
@Composable fun Modifier.barEdge(): Modifier {
    val s = LocalSuper.current ?: return this
    val cell = LocalScreenGrid.current?.cellPx?.toFloat() ?: return this
    // Each set's middle shade: the one that reads as its colour.
    val a = s.bar.secondary; val b = s.menu.secondary; val c = s.picked.secondary; val light = s.picked.primaryContainer
    val fill = s.bar.let { if (it.background.luminance() < 0.5f) it.surfaceContainerHigh else it.primary }
    if (LocalPlayerLook.current) return drawWithContent { with(PlayerLook) { bar() }; drawContent() }
    return drawWithContent {
        if (s.kind != IntroStyle.DMG) barFace(s.kind, cell, fill, a, light)
        drawContent()
        val w = size.width; val h = 3 * cell; val y = size.height - h
        fun band(x0: Float, x1: Float, col: Color, yy: Float = y, hh: Float = h) = drawRect(col, androidx.compose.ui.geometry.Offset(x0, yy), androidx.compose.ui.geometry.Size(x1 - x0, hh))
        when (s.kind) {
            IntroStyle.GBC -> { val t = (w / 3f / cell).toInt() * cell; band(0f, t, a); band(t, 2 * t, b); band(2 * t, w, c) }
            IntroStyle.GBA -> { band(0f, w, light, y + cell, cell); band(0f, w, b, y + 2 * cell, cell) }
            IntroStyle.SGB -> { var x = 0f; var k = 0; while (x < w) { band(x, minOf(w, x + h), if (k % 2 == 0) b else c); x += h; k++ } }
            IntroStyle.GBP -> band(0f, w, b)
            else -> {}
        }
    }
}

/** Theme matching (GB mode): the bar, the menu and the bar for picked photos in the intro's own colours. */
val LocalSuper = staticCompositionLocalOf<SuperColors?> { null }

/** The page keeps the photos' palette; the top bar, the menu and the bar for picked photos each get their own. */
class SuperColors(val bar: androidx.compose.material3.ColorScheme, val menu: androidx.compose.material3.ColorScheme, val picked: androidx.compose.material3.ColorScheme,
                  /** Which console's: decides the bar's edge ([barEdge]). */ val kind: IntroStyle = IntroStyle.DMG) {
    companion object {
        // The Color's teal, grape and dandelion shells; the Advance's indigo, glacier and fuchsia. The darkest is the bar.
        private val color = listOf(listOf(0xE4FCF4, 0x78D8C8, 0x189890, 0x086060), listOf(0xF4ECFC, 0xC0A0E8, 0x7848B8, 0x401878), listOf(0xFFF6D0, 0xF8C838, 0xD04870, 0x901840))
        private val advance = listOf(listOf(0xECECFC, 0xA8A4E8, 0x5850C0, 0x282490), listOf(0xF0F8FC, 0xB4D0E8, 0x5878A8, 0x203868), listOf(0xFCF0F6, 0xF0A8C8, 0xC04888, 0x802058))
        // The Player: indigo, spice orange, jet and silver.
        private val player = listOf(listOf(0xECE8FC, 0xA898E8, 0x5840B8, 0x2C1870), listOf(0xFFF2E0, 0xF8B868, 0xD86818, 0x7A3008), listOf(0xF4F4F8, 0xB8BCC8, 0x585C70, 0x18181F))
        private val own = listOf(listOf(0xF8E8C8, 0xE0A050, 0xA83020, 0x301848), listOf(0xE8F0F8, 0x90B8E8, 0x3860A8, 0x101838), listOf(0xF0F8D8, 0xA8D060, 0x387840, 0x102818))
        private fun light(c: Int) = 299 * (c shr 16 and 255) + 587 * (c shr 8 and 255) + 114 * (c and 255)

        /** A Super Game Boy's: [game], the picked border's game's own colours, where text stays readable in them. */
        fun sets(game: List<List<Int>>): List<List<Int>> {
            val good = game.map { it.sortedByDescending(::light) }.filter { light(it.first()) - light(it.last()) > 140_000 }.distinct()
            return own.indices.map { if (good.isEmpty()) own[it] else good[it % good.size] }
        }
        /** Plain mode's accents from [theme]: its first set; null = the palette's. */
        fun accent(theme: IntroStyle, game: List<List<Int>>): Palette? = when (theme) {
            IntroStyle.GBC -> color[0]; IntroStyle.GBA -> advance[0]; IntroStyle.GBP -> player[0]; IntroStyle.SGB -> sets(game)[0]; else -> null
        }?.let { Palette("Theme", it) }
        /** Null: everything in the palette, like a Game Boy. */
        fun of(intro: IntroStyle, game: List<List<Int>>, dark: Boolean): SuperColors? = when (intro) {
            IntroStyle.GBC -> color; IntroStyle.GBA -> advance; IntroStyle.GBP -> player; IntroStyle.SGB -> sets(game); else -> null
        }?.map { gameBoyScheme(Palette("Theme", it), dark) }?.let { (a, b, c) -> SuperColors(a, b, c, intro) }
    }
}

/** [content] in [scheme]'s colours, text included; as it is when null. Those are four shades, so the page's own red for deleting stays, where it has one. */
@Composable fun InColors(scheme: androidx.compose.material3.ColorScheme?, content: @Composable () -> Unit) {
    val page = MaterialTheme.colorScheme
    if (scheme == null) content() else MaterialTheme(colorScheme = if (page.hasRed) scheme.copy(error = page.error, onError = page.onError) else scheme) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides scheme.onSurface, content = content)
    }
}

/** A red of its own for deleting: a Game Boy's four shades have none, there it's the ink. */
val androidx.compose.material3.ColorScheme.hasRed get() = error != onSurface && error != primary

/**
 * A checkbox with its words, the one way to show one: box then words, or in 3DS the words then its On / Off pills
 * (it has no checkboxes). Tapping the words toggles it too.
 */
@Composable fun CheckRow(checked: Boolean, onChanged: (Boolean) -> Unit, label: String, enabled: Boolean = true) {
    val text: @Composable () -> Unit = { Text(label, Modifier.clickable(enabled = enabled) { onChanged(!checked) },
        color = if (enabled) androidx.compose.ui.graphics.Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)) }
    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
        // The 3DS On / Off are buttons: room under them, or they touch the row below.
        if (LocalCtrLook.current) { androidx.compose.foundation.layout.Box(Modifier.weight(1f, fill = false)) { text() }; androidx.compose.foundation.layout.Box(Modifier.padding(bottom = 6.dp)) { PxCheckbox(checked, onChanged, enabled) } }
        else { androidx.compose.foundation.layout.Box(Modifier.semantics(mergeDescendants = true) { contentDescription = label }) { PxCheckbox(checked, onChanged, enabled) }; text() }
    }
}

