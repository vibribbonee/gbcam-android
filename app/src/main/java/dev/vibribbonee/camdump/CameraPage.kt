package dev.vibribbonee.camdump

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Grain
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.VideogameAsset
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
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * The Camera page: Live View through the GBxCart RW (the camera cartridge's own sensor, clocked by the reader, no
 * Game Boy needed) or the phone's own camera with the Game Boy Camera's limits. Both use the same viewfinder, levels
 * and Take picture; the picture you like goes to the library.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(vm: CamViewModel, onMenu: () -> Unit) {
    // Leaving the page stops the camera and turns the light off.
    DisposableEffect(Unit) { onDispose { vm.stopLive(); vm.lightOff() } }
    Scaffold(topBar = {
        TopAppBar(
            title = { BarTitle(vm, Page.CAMERA.label) },
            navigationIcon = { if (!vm.menuRight) NavButton(vm, onMenu) },
            actions = { if (vm.menuRight) NavButton(vm, onMenu) },
            modifier = Modifier.gridCover().barEdge(),
            colors = gbBarColors(vm.gbTheme),
        )
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val askCamera = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
                if (ok) vm.startPhone() else vm.onPhoneError("Needs camera permission.")
            }
            fun start() {
                if (!vm.phoneSource) { vm.startLive(); return }
                if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED) vm.startPhone()
                else askCamera.launch(android.Manifest.permission.CAMERA)
            }
            PhoneCameraFeed(vm.phoneOn, vm.phoneFront, vm::onPhoneFrame, vm::onPhoneCamera, vm::onPhoneError, unprocessed = vm.phoneRaw) { ns, iso -> vm.phoneExposure = ns to iso }
            // Which camera looks: the cartridge or the phone (only once the phone camera is turned on in Settings).
            // 3D: found with the first 3DS photo, then there in every look.
            val in3d = vm.camera3d && vm.has3d
            if (vm.phoneCamera || vm.has3d) ChipRow {
                PxChip(!vm.phoneSource && !in3d, { vm.pickSource(false) }, { Text("Camera cart") }, icon = Icons.Default.VideogameAsset)
                if (vm.phoneCamera) PxChip(vm.phoneSource && !in3d, { vm.pickSource(true) }, { Text("Phone camera") }, icon = Icons.Default.PhotoCamera)
                if (vm.has3d) PxChip(in3d, { vm.pick3d() }, { Text("3D") }, icon = Icons.Default.ViewInAr)
            }
            if (in3d) {
                StereoShootPanel(vm)
                vm.stereoOpen?.let { f -> StereoDialog(vm, f) { vm.stereoOpen = null } }
                return@Column
            }
            Viewfinder(vm)
            val canStart = !vm.liveStarting && (vm.phoneSource || (vm.readerPresent && vm.busy == null))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.liveRunning || vm.liveStarting) AppTonalButton(shape = btnShape(), border = pxBorder(), onClick = { vm.stopLive() }) {
                    GbIcon(Icons.Default.Stop); Text("Stop")
                } else AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = canStart, onClick = { start() }) {
                    GbIcon(Icons.Default.PlayArrow); Text("Start")
                }
                AppButton(shape = btnShape(), enabled = vm.liveRunning, onClick = { vm.snapLive() }) {
                    GbIcon(Icons.Default.PhotoCamera); Text("Take picture")
                }
            }
            LevelLabel("Brightness ${vm.liveBrightness}", vm.liveBrightness != GbPicture.DEFAULT_BRIGHTNESS) { vm.sfx(Sfx.CLICK); vm.updateLiveBrightness(GbPicture.DEFAULT_BRIGHTNESS) }
            Level(vm.liveBrightness) { vm.updateLiveBrightness(it) }
            LevelLabel("Contrast ${vm.liveContrast}", vm.liveContrast != GbPicture.DEFAULT_CONTRAST) { vm.sfx(Sfx.CLICK); vm.updateLiveContrast(GbPicture.DEFAULT_CONTRAST) }
            Level(vm.liveContrast) { vm.updateLiveContrast(it) }
            if (vm.phoneSource) SettingRow("Front camera", icon = Icons.Default.Cameraswitch, subtitle = null) {
                PxSwitch(vm.phoneFront, { vm.flipPhone() })
            }
            if (vm.phoneSource) SettingRow("Unprocessed", icon = Icons.Default.Grain, subtitle = null) {
                PxSwitch(vm.phoneRaw, { vm.togglePhoneRaw() })
            }
            if (vm.phoneSource) {
                // As fast as the real camera (slower in the dark), twice that, or as fast as the phone goes.
                GroupLabel("Speed")
                ChipRow { GbSpeed.entries.forEach { s -> PxChip(vm.phoneSpeed == s, { vm.pickPhoneSpeed(s) }, { Text(s.label) }) } }
                GroupLabel("Color")
                ChipRow { ColorStyle.entries.forEach { s -> PxChip(vm.colorStyle == s, { vm.pickColorStyle(s) }, { Text(s.label) }) } }
            } else SettingRow("Color", icon = Icons.Default.Palette, subtitle = "Three shots: red, green, blue filter") {
                PxSwitch(vm.liveColorMode, { vm.toggleLiveColor() })
            }
            if (vm.guided) {
                // Which shot is next sits on the viewfinder (ShotBlocks); here only a way to start over.
                if (vm.rgbShots.isNotEmpty()) AppTextButton(shape = btnShape(), onClick = { vm.restartShots() }) { Text("Start over") }
                SettingRow("Brightness shot", icon = Icons.Default.Tune, subtitle = null) { PxSwitch(vm.brightShot, { vm.toggleBrightShot() }) }
            }
            SettingRow("Stream", icon = Icons.Default.Tv, subtitle = vm.streamUrl ?: "Use it as a camera on a computer") {
                PxSwitch(vm.streamUrl != null, { vm.toggleStream() })
            }
            // Keeps the screen on while streaming, so the camera keeps running.
            val view = androidx.compose.ui.platform.LocalView.current
            // Also while the camera runs, so the phone doesn't go to sleep mid-shot.
            val awake = vm.streamUrl != null || vm.liveRunning || vm.liveStarting
            androidx.compose.runtime.DisposableEffect(awake) { view.keepScreenOn = awake; onDispose { view.keepScreenOn = false } }
            // The volume keys take a picture while this page is open.
            androidx.compose.runtime.DisposableEffect(Unit) { vm.cameraPageOpen = true; onDispose { vm.cameraPageOpen = false } }
            SettingRow("Sharpen", icon = Icons.Default.AutoAwesome, subtitle = null) { PxSwitch(vm.liveSharpen, { vm.toggleLiveSharpen() }) }
            if (vm.hasLight) SettingRow(if (vm.screenLight) "Screen light" else "Phone light", icon = Icons.Default.FlashOn, subtitle = null) {
                PxSwitch(vm.light, { vm.toggleLight() })
            }
            // The front camera's light: the whole screen white, at full brightness, while the shot is taken.
            if (vm.screenFlash) {
                val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
                androidx.compose.ui.window.Dialog(onDismissRequest = {}, properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                    val w = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
                    androidx.compose.runtime.DisposableEffect(Unit) {
                        fun bright(win: android.view.Window?, v: Float) { win?.attributes = win?.attributes?.also { it.screenBrightness = v } }
                        w?.setDimAmount(0f); bright(w, 1f); bright(activity?.window, 1f)
                        onDispose { bright(activity?.window, android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) }
                    }
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.White))
                }
            }
            Text(
                if (vm.phoneSource) "Pictures go to the library."
                else "Needs a GBxCart RW v1.4+ with firmware L16+. Pictures go to the library.",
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
/** A slider's name, with Reset beside it once it's been moved off its default. */
@Composable
internal fun LevelLabel(text: String, moved: Boolean, onReset: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { GroupLabel(text) }
        if (moved) AppTextButton(shape = btnShape(), onClick = onReset, contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp, 0.dp), modifier = Modifier.height(32.dp)) { Text("Reset") }
    }
}

@Composable
internal fun Level(value: Int, onChange: (Int) -> Unit) {
    if (!LocalGbLook.current) {
        AppSlider(value.toFloat(), { onChange(it.roundToInt()) }, valueRange = 1f..16f, steps = 14)
        return
    }
    val on = MaterialTheme.colorScheme.primary
    // Unlit blocks in the text colour, faint, so they show on any background (pages and dialogs).
    val off = LocalContentColor.current.copy(alpha = 0.28f)
    fun pick(x: Float, w: Float) = (x / w * 16f).toInt().coerceIn(0, 15) + 1
    // The gesture handlers live across recompositions; always call the latest onChange.
    val latest = androidx.compose.runtime.rememberUpdatedState(onChange)
    androidx.compose.foundation.Canvas(
        Modifier.fillMaxWidth().height(28.dp).stepsSemantics(value, 16, onChange)
            .pointerInput(Unit) { detectTapGestures { latest.value(pick(it.x, size.width.toFloat())) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> latest.value(pick(change.position.x, size.width.toFloat())) } },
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
    // GB mode: turned on, the screen lights up blank, then the picture comes up in steps, like a Game Boy's.
    val power = remember { Animatable(1f) }
    val live = vm.liveRunning && frame != null
    LaunchedEffect(live) { if (live && vm.extrasOn) { power.snapTo(0f); vm.sendTick(0.3f); power.animateTo(1f, tween(480, easing = androidx.compose.animation.core.LinearEasing)) } else power.snapTo(1f) }
    val dark = Color(0xFF000000 or vm.palette.colors[3].toLong())
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.finder = null } }
    Box(
        Modifier.onGloballyPositioned { vm.finder = it.boundsInRoot() }.pictureSize(128f / 112f).noGrid().clip(pxShape(6.dp)).background(dark)
            .border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val color = vm.liveColor?.takeIf { vm.liveColorMode && vm.phoneSource }
        if (frame != null) {
            val bmp = remember(frame, color, vm.palette) {
                if (color != null) evenPixels(android.graphics.Bitmap.createBitmap(color.argb(), GbPicture.W, GbPicture.H, android.graphics.Bitmap.Config.ARGB_8888)).asImageBitmap()
                else evenPixels(PhotoRenderer.render(CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, frame, deleted = false, empty = false), vm.palette)).asImageBitmap()
            }
            Image(bmp, "What the camera sees", Modifier.fillMaxSize().graphicsLayer { alpha = if (vm.liveRunning) 1f else 0.5f },
                contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low)
        }
        // Four steps, as many as it has shades; a flicker in between.
        if (power.value < 1f) { val k = (power.value * 6f).toInt(); val a = floatArrayOf(1f, 0.85f, 1f, 0.66f, 0.45f, 0.2f)[k.coerceIn(0, 5)]
            Box(Modifier.fillMaxSize().background(Color(0xFF000000 or vm.palette.colors[0].toLong()).copy(alpha = a))) }
        if (!vm.liveRunning) Text(
            when {
                vm.liveStarting -> "Waking the camera…"
                vm.phoneSource -> "Tap Start to look through the phone's camera."
                !vm.readerPresent -> "Plug in the reader with the cartridge."
                vm.busy != null -> "Busy: ${vm.busy}"
                else -> "Tap Start to look through the camera."
            },
            color = Color(0xFF000000 or vm.palette.colors[0].toLong()), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(24.dp),
        )
        if (vm.liveRunning) Text("%.1f per second".format(vm.liveFps), color = Color.White, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomEnd).background(Color(0x99000000)).padding(horizontal = 4.dp))
        if (vm.guided) ShotBlocks(vm, Modifier.align(Alignment.TopStart).padding(6.dp))
        // GB mode: the shutter snaps shut and open again, in steps.
        if (flash.value > 0f && vm.gbMode) {
            val shut = (1f - kotlin.math.abs(flash.value - 0.6f) / 0.4f).coerceIn(0f, 1f).let { kotlin.math.ceil(it * 6f) / 6f }
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(shut / 2f).background(dark))
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(shut / 2f).background(dark))
        } else if (flash.value > 0f) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = flash.value)))
    }
}

/** The colour shots' slots on the viewfinder's corner: each shot in its colour once it's in, a thick edge on the next one. */
@Composable
private fun ShotBlocks(vm: CamViewModel, modifier: Modifier) {
    val tints = listOf(Color(0xFFE53935), Color(0xFF43A047), Color(0xFF1E88E5), Color.White)
    Row(modifier.background(Color(0x99000000)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (k in 0 until vm.shotsNeeded) {
            val px = vm.rgbShots.getOrNull(k)?.takeIf { vm.shots.none { s -> s.slot == k } }; val next = k == vm.rgbShots.size
            Box(Modifier.size(32.dp, 28.dp).onGloballyPositioned { vm.slotSpots[k] = it.boundsInRoot() }.border(if (next) 4.dp else 2.dp, tints[k]), contentAlignment = Alignment.Center) {
                if (px != null) {
                    val pic = remember(px) { PhotoRenderer.render(CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, px, deleted = false, empty = false), CamViewModel.PRINT_GRAYS).asImageBitmap() }
                    androidx.compose.foundation.Image(pic, null, Modifier.fillMaxSize().padding(2.dp), contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tints[k], androidx.compose.ui.graphics.BlendMode.Modulate))
                }
            }
        }
    }
}
