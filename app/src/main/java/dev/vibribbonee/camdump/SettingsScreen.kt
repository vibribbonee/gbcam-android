package dev.vibribbonee.camdump

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One sideways-scrolling row of palettes; tapping one recolors the album right away. */
@Composable
fun PaletteStrip(vm: CamViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Palette: ${vm.palette.name}", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            vm.palettes.forEachIndexed { i, pal ->
                val sel = i == vm.paletteIndex
                Column(
                    Modifier
                        .clip(pxShape(10.dp))
                        .border(if (sel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), pxShape(10.dp))
                        .clickable { vm.sfx(Sfx.CLICK); vm.selectPalette(i) }
                        .padding(6.dp)
                        .width(76.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Outlined so a swatch the same colour as the background still shows.
                    Row(Modifier.fillMaxWidth().height(18.dp).clip(pxShape(4.dp)).border(1.dp, MaterialTheme.colorScheme.outline, pxShape(4.dp))) {
                        pal.colors.forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF000000 or c.toLong()))) }
                    }
                    Text(pal.short, style = MaterialTheme.typography.labelSmall, maxLines = 2, minLines = 2,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

/**
 * Everything that is set once: how saved pictures look, printing, the app itself, and the operations that change
 * the camera's save. The saved-picture preview stays at the top so every change shows right away.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsScreen(
    vm: CamViewModel,
    onBack: () -> Unit,
    onEditColor: (Int) -> Unit,
    onPickFrame: () -> Unit,
    onEditBorder: () -> Unit,
    onPrinters: () -> Unit,
    onConfirm: (ConfirmAction) -> Unit,
    onWriteSav: () -> Unit,
) {
    val context = LocalContext.current
    val updater = remember { Updater.get(context) }
    val auto by updater.automatic.collectAsState()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = if (vm.gbTheme) TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary, navigationIconContentColor = MaterialTheme.colorScheme.onPrimary)
                    else TopAppBarDefaults.topAppBarColors(),
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            SavedPreview(vm)
            HorizontalDivider()
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Section("Saved pictures")
                PaletteStrip(vm)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Edit colors:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 8.dp))
                    vm.palette.colors.forEachIndexed { slot, c ->
                        Box(
                            Modifier.padding(end = 6.dp).size(32.dp).clip(pxShape(6.dp))
                                .background(Color(0xFF000000 or c.toLong()))
                                .border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp))
                                .clickable { onEditColor(slot) },
                        )
                    }
                }
                Text("Size: ${vm.scale}× (${128 * vm.scale}×${112 * vm.scale})", style = MaterialTheme.typography.titleSmall)
                PxSteps(vm.scale, 10) { vm.updateScale(it) }

                Text("Frame", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FrameMode.entries.forEach { f ->
                        PxChip(vm.frame == f, { vm.sfx(Sfx.CLICK); if (f == FrameMode.CUSTOM && vm.customFrame == null) onPickFrame() else vm.updateFrame(f) },
                            label = { Text(f.label) })
                    }
                    if (vm.frame == FrameMode.CUSTOM) AssistChip(onClick = onPickFrame, label = { Text("Change…") }, border = chipBorder())
                    if (vm.frame == FrameMode.MADE) AssistChip(onClick = onEditBorder, label = { Text("Edit border…") }, border = chipBorder(),
                        leadingIcon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.Edit, null, Modifier.size(18.dp)) }))
                }

                LcdOptions(vm)

                Section("Printing")
                SettingRow("Printers", "Your Brother label printers and Epson receipt printer, on Wi-Fi or USB") {
                    OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onPrinters) { Text("Manage…") }
                }
                Text("Darkness", style = MaterialTheme.typography.titleSmall)
                PxSteps(vm.printDarkness, PrintJobs.DARKNESS_STEPS) { vm.updatePrintDarkness(it) }

                Section("App")
                SettingRow("Game Boy look", "Colors the whole app with the palette") { PxSwitch(vm.gbTheme, { vm.toggleGbTheme() }) }
                SettingRow("Sound effects", "Little chiptune blips for taps, loading, saving and printing") { PxSwitch(vm.sounds, { vm.toggleSounds() }) }
                SettingRow("Look for updates", "Checks GitHub for a new version when you open CamDump") { PxSwitch(auto, { updater.setAutomatic(it) }) }
                SettingRow("Version ${updater.installed}", null) {
                    OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { updater.check() }) { Text("Check now") }
                }

                Section("Camera cartridge")
                Text("These change what's on the camera. CamDump saves a full backup to Download/CamDump first.", style = MaterialTheme.typography.bodySmall)
                val danger = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                OutlinedButton(shape = btnShape(), border = outlineBorder(), colors = danger, enabled = vm.busy == null,
                    onClick = { onConfirm(ConfirmAction.DeletePhotos) }, modifier = Modifier.fillMaxWidth()) { Text("Delete all photos on camera…") }
                OutlinedButton(shape = btnShape(), border = outlineBorder(), colors = danger, enabled = vm.busy == null,
                    onClick = onWriteSav, modifier = Modifier.fillMaxWidth()) { Text("Write .sav file to camera…") }
                OutlinedButton(shape = btnShape(), border = outlineBorder(), colors = danger, enabled = vm.busy == null,
                    onClick = { onConfirm(ConfirmAction.EraseAll) }, modifier = Modifier.fillMaxWidth()) { Text("Erase all save data…") }
            }
        }
    }
}

/** A photo exactly as it would be saved with the current settings, at the top of the settings. */
@Composable
private fun SavedPreview(vm: CamViewModel) {
    val photo = remember(vm.save) { vm.save?.photos?.firstOrNull { !it.deleted && !it.empty } ?: vm.save?.gameFace }
    val bmp by produceState<ImageBitmap?>(null, photo, vm.palette, vm.scale, vm.frame, vm.frameSpec, vm.customFrame, vm.lcd) {
        value = photo?.let { p -> withContext(Dispatchers.Default) { vm.exportBitmap(p).asImageBitmap() } }
    }
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).clip(RectangleShape).padding(12.dp), contentAlignment = Alignment.Center) {
        val b = bmp
        when {
            photo == null -> Text("Read photos from the camera to preview how saved pictures look.", style = MaterialTheme.typography.bodySmall)
            b == null -> Box(Modifier.height(200.dp), contentAlignment = Alignment.Center) { PxProgress(null) }
            else -> Image(
                b, "Preview of a saved picture",
                Modifier.fillMaxWidth().height(220.dp),
                contentScale = ContentScale.Fit,
                // Smooth only when shrinking a big save; pixel-sharp when enlarging.
                filterQuality = FilterQuality.Medium,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LcdOptions(vm: CamViewModel) {
    val l = vm.lcd
    SettingRow("Game Boy screen", "Dot grid, shadow and grain like the original Game Boy's screen") {
        PxSwitch(l.enabled, { vm.updateLcd(l.copy(enabled = it)) })
    }
    if (!l.enabled) return
    if (vm.scale < LcdSpec.MIN_SCALE) Text("Saves at ${LcdSpec.MIN_SCALE}× or more so the dot grid shows.", style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("No shadow", "Soft shadow", "Strong shadow").forEachIndexed { i, name ->
            PxChip(l.shadow == i, { vm.updateLcd(l.copy(shadow = i)) }, { Text(name) })
        }
        PxChip(l.boldGrid, { vm.updateLcd(l.copy(boldGrid = !l.boldGrid)) }, { Text("Bold grid") })
        PxChip(l.grain, { vm.updateLcd(l.copy(grain = !l.grain)) }, { Text("Grain") })
        PxChip(l.bezel, { vm.updateLcd(l.copy(bezel = !l.bezel)) }, { Text("Edge shade") })
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun SettingRow(title: String, subtitle: String?, control: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        control()
    }
}

@Composable
private fun chipBorder() = if (LocalGbLook.current) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else AssistChipDefaults.assistChipBorder(true)
