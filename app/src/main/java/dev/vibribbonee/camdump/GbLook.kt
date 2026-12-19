package dev.vibribbonee.camdump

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
import androidx.compose.ui.graphics.Color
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

val PixelFamily = FontFamily(Font(R.font.pixel5x7))

/** Every style in the pixel font, at sizes that are whole multiples of its 8-pixel em. */
fun pixelTypography(): Typography {
    // Trim.None: keep the full line box on the first and last line too, so stacked texts never touch.
    fun s(size: Int) = TextStyle(
        fontFamily = PixelFamily, fontSize = size.sp, lineHeight = (size * 1.5).sp, letterSpacing = 0.em,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
    return Typography(
        displayLarge = s(48), displayMedium = s(40), displaySmall = s(32),
        headlineLarge = s(32), headlineMedium = s(32), headlineSmall = s(24),
        titleLarge = s(24), titleMedium = s(16), titleSmall = s(16),
        bodyLarge = s(16), bodyMedium = s(16), bodySmall = s(16),
        labelLarge = s(16), labelMedium = s(16), labelSmall = s(16),
    )
}

private val Sq = RoundedCornerShape(0.dp)
val SquareShapes = Shapes(extraSmall = Sq, small = Sq, medium = Sq, large = Sq, extraLarge = Sq)

/** Rounded normally, square in the Game Boy look. */
@Composable fun pxShape(radius: Dp): Shape = if (LocalGbLook.current) RectangleShape else RoundedCornerShape(radius)
@Composable fun pxCircle(): Shape = if (LocalGbLook.current) RectangleShape else CircleShape
@Composable fun btnShape(): Shape = if (LocalGbLook.current) RectangleShape else ButtonDefaults.shape

/** A filter chip whose selected state shows on any palette colour: solid dark when on, outlined when off. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable fun PxChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit) {
    if (!LocalGbLook.current) { androidx.compose.material3.FilterChip(selected, onClick, label); return }
    val c = MaterialTheme.colorScheme
    androidx.compose.material3.FilterChip(
        selected, onClick, label,
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
            selectedContainerColor = c.primary, selectedLabelColor = c.onPrimary, labelColor = c.primary,
        ),
        border = BorderStroke(2.dp, c.primary),
    )
}

/** Outlined-button border that stays visible on palette-coloured dialogs. */
@Composable fun outlineBorder(): BorderStroke = pxBorder() ?: ButtonDefaults.outlinedButtonBorder(enabled = true)

/** Thick outline for buttons in the Game Boy look. */
@Composable fun pxBorder(): BorderStroke? =
    if (LocalGbLook.current) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null

/** An icon with a gap after it; left out in the Game Boy look (smooth vector icons spoil the pixels). */
@Composable fun GbIcon(icon: ImageVector, gap: Boolean = true) {
    if (LocalGbLook.current) return
    Icon(icon, null)
    if (gap) Spacer(Modifier.width(6.dp))
}

@Composable fun AppCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (LocalGbLook.current) OutlinedCard(modifier, border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary), content = content)
    else ElevatedCard(modifier, content = content)
}

/** A switch; in the Game Boy look a square [ON]/[OFF] box. */
@Composable fun PxSwitch(checked: Boolean, onChanged: (Boolean) -> Unit) {
    val click = LocalClick.current
    val onChange: (Boolean) -> Unit = { click(); onChanged(it) }
    if (!LocalGbLook.current) { Switch(checked, onChange); return }
    val c = MaterialTheme.colorScheme
    Box(
        Modifier.border(2.dp, c.primary).background(if (checked) c.primary else c.surface)
            .clickable { onChange(!checked) }.padding(horizontal = 10.dp, vertical = 6.dp),
    ) { Text(if (checked) "ON " else "OFF", color = if (checked) c.onPrimary else c.primary) }
}

/** A checkbox; in the Game Boy look a square box with a pixel X. */
@Composable fun PxCheckbox(checked: Boolean, onChanged: (Boolean) -> Unit, enabled: Boolean = true) {
    val click = LocalClick.current
    val onChange: (Boolean) -> Unit = { click(); onChanged(it) }
    if (!LocalGbLook.current) { Checkbox(checked, onChange, enabled = enabled); return }
    val c = MaterialTheme.colorScheme
    val ink = if (enabled) c.primary else c.primary.copy(alpha = 0.38f)
    Box(
        Modifier.padding(12.dp).size(24.dp).border(2.dp, ink).clickable(enabled = enabled) { onChange(!checked) },
        contentAlignment = Alignment.Center,
    ) { if (checked) Text("×", color = ink) }
}

/** A 1..[max] picker; in the Game Boy look a row of numbered squares instead of a smooth slider. */
@Composable fun PxSteps(value: Int, max: Int, onChanged: (Int) -> Unit) {
    val click = LocalClick.current
    val onChange: (Int) -> Unit = { if (it != value) { click(); onChanged(it) } }
    if (!LocalGbLook.current) {
        Slider(value.toFloat(), { onChange(it.toInt()) }, valueRange = 1f..max.toFloat(), steps = max - 2)
        return
    }
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
    val container = if (dark) lerp(shades[3], bg, 0.35f) else lerp(shades[0], bg, 0.35f)
    return if (dark) androidx.compose.material3.darkColorScheme(primary = primary, onPrimary = on(primary), secondary = secondary, onSecondary = on(secondary),
        primaryContainer = container, onPrimaryContainer = on(container), secondaryContainer = container, onSecondaryContainer = on(container))
    else androidx.compose.material3.lightColorScheme(primary = primary, onPrimary = on(primary), secondary = secondary, onSecondary = on(secondary),
        primaryContainer = container, onPrimaryContainer = on(container), secondaryContainer = container, onSecondaryContainer = on(container))
}

private fun saturation(c: Color): Float { val mx = maxOf(c.red, c.green, c.blue); val mn = minOf(c.red, c.green, c.blue); return if (mx <= 0f) 0f else (mx - mn) / mx }
