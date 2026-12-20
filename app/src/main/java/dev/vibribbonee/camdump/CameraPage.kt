package dev.vibribbonee.camdump

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * The Camera page: Live View through the GBxCart RW. The camera cartridge's own sensor takes the pictures, clocked
 * by the reader (no Game Boy needed); the picture you like can be kept in the library.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(vm: CamViewModel, onMenu: () -> Unit) {
    // Leaving the page stops the camera and turns the light off.
    DisposableEffect(Unit) { onDispose { vm.stopLive(); vm.lightOff() } }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Camera") },
            navigationIcon = { if (!LocalGbLook.current) NavButton(vm, onMenu) },
            actions = { if (LocalGbLook.current) NavButton(vm, onMenu) },
            colors = gbBarColors(vm.gbTheme),
        )
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Viewfinder(vm)
            val canStart = vm.readerPresent && vm.busy == null && !vm.liveStarting
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.liveRunning || vm.liveStarting) FilledTonalButton(shape = btnShape(), border = pxBorder(), onClick = { vm.stopLive() }) {
                    GbIcon(Icons.Default.Stop); Text("Stop")
                } else FilledTonalButton(shape = btnShape(), border = pxBorder(), enabled = canStart, onClick = { vm.startLive() }) {
                    GbIcon(Icons.Default.PlayArrow); Text("Start")
                }
                Button(shape = btnShape(), enabled = vm.liveRunning, onClick = { vm.snapLive() }) {
                    GbIcon(Icons.Default.PhotoCamera); Text("Take picture")
                }
            }
            GroupLabel("Brightness ${vm.liveBrightness}")
            Level(vm.liveBrightness) { vm.updateLiveBrightness(it) }
            GroupLabel("Contrast ${vm.liveContrast}")
            Level(vm.liveContrast) { vm.updateLiveContrast(it) }
            SettingRow("Sharpen", icon = Icons.Default.AutoAwesome, subtitle = "The camera's edge boost, up and down as well as sideways") { PxSwitch(vm.liveSharpen, { vm.toggleLiveSharpen() }) }
            if (vm.hasLight) SettingRow("Phone light", icon = Icons.Default.FlashOn, subtitle = "Lights up what the camera looks at when it's dark") {
                PxSwitch(vm.light, { vm.toggleLight() })
            }
            Text(
                "The camera cartridge takes the pictures itself, through the reader, with no Game Boy. " +
                    "Needs a GBxCart RW v1.4 or newer (or a Mini) with firmware L16 or newer. Pictures you take go to the library.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun Float.roundToInt() = kotlin.math.round(this).toInt()

/**
 * A 1..16 setting. In GB mode a bar of 16 blocks like a Game Boy volume bar (tap or slide along it); otherwise the
 * usual slider.
 */
@Composable
internal fun Level(value: Int, onChange: (Int) -> Unit) {
    if (!LocalGbLook.current) {
        Slider(value.toFloat(), { onChange(it.roundToInt()) }, valueRange = 1f..16f, steps = 14)
        return
    }
    val on = MaterialTheme.colorScheme.primary
    // Unlit blocks in the text colour, faint, so they show on any background (pages and dialogs).
    val off = LocalContentColor.current.copy(alpha = 0.28f)
    fun pick(x: Float, w: Float) = (x / w * 16f).toInt().coerceIn(0, 15) + 1
    androidx.compose.foundation.Canvas(
        Modifier.fillMaxWidth().height(28.dp)
            .pointerInput(Unit) { detectTapGestures { onChange(pick(it.x, size.width.toFloat())) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> onChange(pick(change.position.x, size.width.toFloat())) } },
    ) {
        val gap = size.width / 16f * 0.25f
        val w = (size.width - gap * 15) / 16f
        for (i in 0 until 16) {
            val x = i * (w + gap)
            // Blocks grow a little taller to the right, like a volume bar.
            val h = size.height * (0.45f + 0.55f * i / 15f)
            drawRect(if (i < value) on else off, androidx.compose.ui.geometry.Offset(x, size.height - h), androidx.compose.ui.geometry.Size(w, h))
        }
    }
}

@Composable
private fun Viewfinder(vm: CamViewModel) {
    val frame = vm.liveFrame
    // A quick white flash each time a picture is taken.
    val flash = remember { Animatable(0f) }
    LaunchedEffect(vm.liveShots) { if (vm.liveShots > 0) { flash.snapTo(1f); flash.animateTo(0f, tween(260)) } }
    val dark = Color(0xFF000000 or vm.palette.colors[3].toLong())
    Box(
        Modifier.fillMaxWidth().aspectRatio(128f / 112f).noGrid().clip(pxShape(6.dp)).background(dark)
            .border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (frame != null) {
            val bmp = remember(frame, vm.palette) {
                evenPixels(PhotoRenderer.render(CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, frame, deleted = false, empty = false), vm.palette)).asImageBitmap()
            }
            Image(bmp, "What the camera sees", Modifier.fillMaxSize().graphicsLayer { alpha = if (vm.liveRunning) 1f else 0.5f },
                contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low)
        }
        if (!vm.liveRunning) Text(
            when {
                !vm.readerPresent -> "Plug in the GBxCart RW with the Game Boy Camera in it."
                vm.liveStarting -> "Waking the camera…"
                vm.busy != null -> "Busy: ${vm.busy}"
                else -> "Tap Start to look through the camera."
            },
            color = Color(0xFF000000 or vm.palette.colors[0].toLong()), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(24.dp),
        )
        if (vm.liveRunning) Text("%.1f per second".format(vm.liveFps), color = Color.White, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomEnd).background(Color(0x99000000)).padding(horizontal = 4.dp))
        if (flash.value > 0f) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = flash.value)))
    }
}
