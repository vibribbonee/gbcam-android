package dev.vibribbonee.camdump

import androidx.compose.foundation.Canvas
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
 * settings in white panels under a blue title pill, a cream page, a grey Back tab in the bottom-left corner.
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
        val ink = when { !enabled -> Color(0xFFAAAAAA); main -> Color.White; else -> CtrLook.ink }
        Row(modifier.defaultMinSize(minHeight = 42.dp).pill(main, enabled).clip(shape)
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

    /** A switch as two pills, On and Off: the chosen one white and lit with the cursor round it, the other one flat grey. */
    @Composable
    fun Toggle(checked: Boolean, onChange: (Boolean) -> Unit) {
        val beat = beat()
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
                        if (chosen) with(CtrLook) { brackets(beat.value, CtrLook.orange, grow = 0.7f) }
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
    fun Group(title: String, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
        Column(modifier.panel().padding(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.pill(true).padding(bottom = CtrLook.LIP).padding(horizontal = 14.dp, vertical = 4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = Color.White)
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
            drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF9C9C9C), Color(0xFF7A7A7A))), Offset(-r, 0f), Size(size.width + r, size.height + r), CornerRadius(r))
            drawRect(Color.White.copy(alpha = 0.25f), Offset(0f, 1.dp.toPx()), Size(size.width - r / 2, 1.dp.toPx()))
        }.clickable(onClick = onBack).padding(start = 18.dp, end = 26.dp, top = 12.dp, bottom = 12.dp)) {
            Text("Back", style = MaterialTheme.typography.titleMedium, color = Color.White)
        }
    }

    /**
     * The page behind it all: a set of big soft rounded squares scrolling slowly up and to the left over the page's
     * own pale colour (each page its dock tile's colour; Settings cream, as its System Settings), with a second,
     * fainter set of bigger ones drifting the other way behind. Still with effects off.
     */
    @Composable
    fun Backdrop(page: Page, moving: Boolean) {
        val t = if (moving) androidx.compose.animation.core.rememberInfiniteTransition(label = "ctrDrift")
            .animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(60_000, easing = androidx.compose.animation.core.LinearEasing)), label = "drift")
            else null
        val base = androidx.compose.animation.animateColorAsState(pageColor(page), androidx.compose.animation.core.tween(500), label = "page")
        Canvas(Modifier.fillMaxSize()) { drift(base.value, t?.value ?: 0f) }
    }

    /** Each page's pale colour behind it. */
    fun pageColor(p: Page): Color = if (p.home == Page.SETTINGS) Color(0xFFF6EBBE)
        else androidx.compose.ui.graphics.lerp(CtrLook.tint(p.home), Color(0xFFEDEDED), 0.84f)

    private fun DrawScope.drift(base: Color, t: Float) {
        drawRect(Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(base, Color.White, 0.5f), base)))
        // Behind: huge squares, faint, drifting right; one step a minute.
        layer(step = 230.dp.toPx(), side = 190.dp.toPx(), alpha = 0.16f, dx = t, dy = t / 3)
        // In front: the big set, scrolling up-left, a step every 10 s.
        layer(step = 124.dp.toPx(), side = 104.dp.toPx(), alpha = 0.36f, dx = -6 * t, dy = -6 * t)
    }

    private fun DrawScope.layer(step: Float, side: Float, alpha: Float, dx: Float, dy: Float) {
        val ox = ((dx * step) % step + step) % step - step; val oy = ((dy * step) % step + step) % step - step
        val r = CornerRadius(side * 0.22f); val m = (step - side) / 2
        var y = oy
        while (y < size.height) { var x = ox
            while (x < size.width) { drawRoundRect(Color.White.copy(alpha = alpha), Offset(x + m, y + m), Size(side, side), r); x += step }
            y += step }
    }
}

/** A finished picture is on screen (viewer, 3D photo, combine): the 3DS music plays its whole band while it is. */
@Composable
fun ShowingPicture(vm: CamViewModel) {
    androidx.compose.runtime.DisposableEffect(Unit) { vm.showingPicture++; onDispose { vm.showingPicture-- } }
}
