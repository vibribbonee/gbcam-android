package dev.vibribbonee.camdump

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

/** Whether a message tells of something going wrong, by its wording (messages carry no kind of their own). */
fun isTrouble(text: String): Boolean = TROUBLE.any { text.contains(it, ignoreCase = true) }
private val TROUBLE = listOf("couldn't", "could not", "failed", "error", "no room", "not found", "can't", "cannot", "isn't", "didn't", "wrong", "lost", "changed since")

/** Whether this theme draws its own message box ([ConsoleMessage]): Player and Super. */
@Composable
fun hasConsoleMessage(): Boolean = LocalPlayerLook.current || (LocalGbLook.current && LocalSuper.current?.kind == IntroStyle.SGB)

/**
 * A message in the console's own style. Player: a wide bar with a thin light frame, crimson for trouble, glass
 * otherwise, the letters spread out to fill it as on the console. Super: a label box from the era's paint program,
 * white (red for trouble) with a black outline and a hard shadow.
 */
@Composable
fun ConsoleMessage(data: SnackbarData) {
    val trouble = isTrouble(data.visuals.message)
    val player = LocalPlayerLook.current
    val box = if (player) {
        if (trouble) Modifier.drawBehind {
            drawRect(Brush.horizontalGradient(listOf(Color(0xFFA01434), Color(0xFF7A0A40), Color(0xFF8C0C3C))), alpha = 0.92f)
            drawRect(Color(0xFFF0D8E4), style = Stroke(1.5.dp.toPx()))
        } else with(PlayerLook) { Modifier.panel(3.dp) }
    } else {
        val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
        Modifier.drawBehind {
            drawRect(SuperLook.slate, Offset(2 * cell, 2 * cell), size)   // hard shadow
            drawRect(if (trouble) Color(0xFFE02030) else Color.White)
            drawRect(Color.Black, style = Stroke(cell))
        }
    }
    val ink = if (player || trouble) Color.White else Color.Black
    Row(Modifier.padding(12.dp).fillMaxWidth().then(box).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f).padding(vertical = 8.dp)) {
            val base = MaterialTheme.typography.bodyLarge.copy(color = ink)
            // Player: spread the letters out so one line fills the bar (as far as half a letter apart).
            val style = if (player) spread(data.visuals.message, base, constraints.maxWidth.toFloat()) else base
            Text(data.visuals.message, style = style)
        }
        data.visuals.actionLabel?.let { label ->
            TextButton(shape = btnShape(), onClick = { data.performAction() }) { Text(label, color = if (player) Color(0xFFF0D030) else ink, fontWeight = FontWeight.Bold) }
        }
        if (data.visuals.withDismissAction) IconButton(onClick = { data.dismiss() }) { SmallIcon(Icons.Default.Close, ink) }
    }
}

/** [base] with the letter spacing that makes [text] fill [width] on one line, up to 0.5 em; unchanged if it doesn't fit. */
@Composable
private fun spread(text: String, base: TextStyle, width: Float): TextStyle {
    val m = rememberTextMeasurer()
    val plain = m.measure(text, base, maxLines = 1, softWrap = false).size.width.toFloat()
    val gaps = (text.length - 1).coerceAtLeast(1)
    if (plain >= width) return base
    val px = (width * 0.96f - plain) / gaps
    val em = with(androidx.compose.ui.platform.LocalDensity.current) { px / base.fontSize.toPx() }
    return base.copy(letterSpacing = (base.letterSpacing.takeIf { it.isEm }?.value ?: 0f).plus(em).coerceAtMost(0.5f).em)
}
