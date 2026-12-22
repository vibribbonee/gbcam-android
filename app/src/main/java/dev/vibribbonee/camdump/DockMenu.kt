package dev.vibribbonee.camdump

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * The menu of the themes with a dock (Super, Player): what isn't a page ([NavAction]) on a panel that rises out of
 * the dock, in the theme's own style, instead of the Game Boy's side menu. Super: a stepped box that pops up in
 * whole cells and settles with a bounce; Player: a glass panel that fades in. A tap outside or on an item closes it.
 */
@Composable
fun DockMenu(kind: IntroStyle, open: Boolean, actions: List<NavAction>, onClose: () -> Unit) {
    // Kept in composition while it closes, so it can go back down.
    var shown by remember { mutableStateOf(open) }
    val rise = remember { Animatable(if (open) 1f else 0f) }
    var was by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        if (open != was) { UiSfx.play(if (open) Sfx.OPEN else Sfx.CLOSE); was = open }
        if (open) { shown = true; rise.animateTo(1f, if (kind == IntroStyle.GBP) tween(260) else if (kind == IntroStyle.CTR) spring(dampingRatio = 0.5f, stiffness = 520f) else spring(dampingRatio = 0.55f, stiffness = 500f)) }
        else { if (kind == IntroStyle.CTR) rise.animateTo(1.06f, tween(60)); rise.animateTo(0f, tween(if (kind == IntroStyle.CTR) 130 else 160)); shown = false }
    }
    if (!shown) return
    val player = kind == IntroStyle.GBP; val ctr = kind == IntroStyle.CTR
    val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
    Box(Modifier.fillMaxSize()
        .background(Color.Black.copy(alpha = 0.35f * rise.value.coerceIn(0f, 1f)))
        .clickable(remember { MutableInteractionSource() }, null) { onClose() },
        contentAlignment = Alignment.BottomCenter) {
        val panel = if (player) with(PlayerLook) { Modifier.panel(6.dp) } else if (ctr) Modifier.drawBehind { with(CtrLook) { panel(14.dp.toPx()) } } else Modifier.consoleFrame(Modifier.background(MaterialTheme.colorScheme.surface))
        Column(Modifier.padding(12.dp).widthIn(max = 420.dp).fillMaxWidth()
            .graphicsLayer {
                val r = rise.value
                if (ctr) {
                    // Pops up from the dock, a little springy.
                    translationY = (1f - r) * size.height * 0.4f; alpha = r.coerceIn(0f, 1f)
                } else if (player) {
                    // Fades in, like the Player's windows.
                    alpha = r.coerceIn(0f, 1f)
                } else {
                    // Out of the dock in whole cells.
                    translationY = kotlin.math.round((1f - r) * size.height / cell) * cell
                }
            }
            .clickable(remember { MutableInteractionSource() }, null) {}
            .then(panel)
            .verticalScroll(rememberScrollState())
            .padding(8.dp)) {
            val ink = if (player) Color.White else MaterialTheme.colorScheme.onSurface
            actions.forEach { a ->
                CompositionLocalProvider(LocalContentColor provides if (a.enabled) ink else ink.copy(alpha = 0.38f)) {
                    Row(Modifier.fillMaxWidth().clickable(enabled = a.enabled) { onClose(); a.onClick() }.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        GbIcon(a.icon)
                        Text(a.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
