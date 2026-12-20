package dev.vibribbonee.camdump

import androidx.compose.ui.graphics.vector.ImageVector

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
import androidx.compose.runtime.saveable.rememberSaveable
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

private enum class SettingsPage(val title: String, val summary: String, val icon: ImageVector) {
    LOOK("Look & sound", "GB mode, sounds, haptics, intro and how photos appear", Icons.Default.VideogameAsset),
    PICTURES("Palettes & frames", "Your own palette colors and frame image", Icons.Default.Palette),
    /** Not a page: opens printer setup straight away. */
    PRINTERS("Printers", "Set up label and receipt printers", Icons.Default.Print),
    CARTRIDGE("Camera cartridge", "Reading, write or erase the save", Icons.Default.Usb),
    ABOUT("Updates & about", "Version, updates and credits", Icons.Default.Info),
}

/** Set-once options, grouped by what they affect. Things you see change (palette, frame, print darkness, camera levels) stay where you see them. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsScreen(
    vm: CamViewModel,
    onMenu: () -> Unit,
    onEditColor: (Int) -> Unit,
    onPickFrame: () -> Unit,
    onEditBorder: () -> Unit,
    onPrinters: () -> Unit,
    onConfirm: (ConfirmAction) -> Unit,
    onWriteSav: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    androidx.activity.compose.BackHandler(page != null) { page = null }
    val context = LocalContext.current
    val updater = remember { Updater.get(context) }
    val auto by updater.automatic.collectAsState()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(page?.title ?: "Settings") },
                // The main page has the menu like every other page; a back arrow only inside a settings page.
                navigationIcon = {
                    if (page != null) IconButton(onClick = { page = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    else if (!LocalGbLook.current) NavButton(vm, onMenu)
                },
                actions = { if (page == null && LocalGbLook.current) NavButton(vm, onMenu) },
                colors = gbBarColors(vm.gbTheme),
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            val current = page
            if (current == null) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SettingsPage.entries.forEach { pg ->
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.sfx(Sfx.CLICK); if (pg == SettingsPage.PRINTERS) onPrinters() else page = pg }.padding(horizontal = 16.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RowIcon(pg.icon)
                            Column(Modifier.weight(1f)) {
                                Text(pg.title, style = MaterialTheme.typography.titleMedium)
                                Text(pg.summary, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(">", style = MaterialTheme.typography.titleMedium)
                        }
                        HorizontalDivider()
                    }
                }
                return@Column
            }
            if (current == SettingsPage.PICTURES) { SavedPreview(vm); HorizontalDivider() }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (current) {
                    SettingsPage.PICTURES -> {
                        Text("Palette, frame, size and the Game Boy screen look are picked in the photo viewer, where you see them change. Here you make your own.",
                            style = MaterialTheme.typography.bodySmall)
                        Text("Colors of ${vm.palette.name}", style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            vm.palette.colors.forEachIndexed { slot, c ->
                                Box(
                                    Modifier.padding(end = 6.dp).size(32.dp).clip(pxShape(6.dp))
                                        .background(Color(0xFF000000 or c.toLong()))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp))
                                        .clickable { onEditColor(slot) },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!vm.isSaved(vm.palette)) AssistChip(onClick = { vm.saveCurrentPalette() }, border = chipBorder(),
                                label = { Text("Save as my palette") })
                            else AssistChip(onClick = { vm.sfx(Sfx.CLICK); vm.deleteSavedPalette(vm.palette) }, border = chipBorder(),
                                label = { Text("Remove ${vm.palette.name}") })
                        }
                        Text("Your own frame image", style = MaterialTheme.typography.titleSmall)
                        Text("A picture at least 160 × 144. A see-through middle puts the photo underneath it.", style = MaterialTheme.typography.bodySmall)
                        // Picking one switches the frame to it; after that it's one of the frames in the viewer.
                        AssistChip(onClick = onPickFrame, label = { Text(if (vm.customFrame == null) "Pick a picture…" else "Change…") }, border = chipBorder())
                    }
                    SettingsPage.PRINTERS -> {}
                    SettingsPage.LOOK -> {
                        SettingRow("GB mode", icon = Icons.Default.VideogameAsset, subtitle = "Game Boy colors from the palette, chiptune sounds and a start-up intro") { PxSwitch(vm.gbMode, { vm.toggleGbMode() }) }
                        if (vm.gbMode) SettingRow("Screen grid", icon = Icons.Default.GridOn, subtitle = "The little gaps between pixels of a Game Boy screen, over the whole app") { PxSwitch(vm.gbGrid, { vm.toggleGbGrid() }) }
                        if (vm.gbMode) SettingRow("Sounds", icon = Icons.Default.MusicNote, subtitle = "Chiptune blips for taps, loading, saving and printing, and the intro's chime") { PxSwitch(vm.gbSounds, { vm.toggleGbSounds() }) }
                        // One Intro setting in both modes: plain mode has its one sleek splash (Off / On), GB mode the styles.
                        val introOn = if (vm.gbMode) vm.introStyle != IntroStyle.OFF else vm.plainIntro
                        SettingRow("Intro", icon = Icons.Default.Movie, subtitle = if (vm.gbMode) "Plays when GBCam opens. Tap it to skip." else "A short splash with the app's name when GBCam opens. Tap it to skip.") {
                            if (introOn) TextButton(shape = btnShape(), onClick = { vm.playIntro() }) { Text("Play") }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (vm.gbMode) IntroStyle.entries.forEach { st -> PxChip(vm.introStyle == st, { vm.pickIntro(st) }, label = { Text(st.label) }) }
                            else listOf(false, true).forEach { on ->
                                PxChip(vm.plainIntro == on, { if (vm.plainIntro != on) vm.togglePlainIntro() }, label = { Text(if (on) "On" else "Off") })
                            }
                        }
                        if (vm.gbMode && vm.introStyle == IntroStyle.DMG) SettingRow("Intro in palette colors", icon = Icons.Default.Palette, subtitle = "Draws the Game Boy intro in the picked palette instead of its green") {
                            PxSwitch(vm.introPalette, { vm.toggleIntroPalette() })
                        }
                        if (vm.gbMode && vm.introStyle != IntroStyle.OFF) androidx.compose.material3.OutlinedTextField(
                            value = vm.introText, onValueChange = { vm.updateIntroText(it) }, singleLine = true,
                            label = { Text("Name in the intro") }, supportingText = { Text("Up to 16 letters. Tap the intro to skip it.") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (vm.gbMode && vm.introStyle != IntroStyle.OFF) androidx.compose.material3.OutlinedTextField(
                            value = vm.introSub, onValueChange = { vm.updateIntroSub(it) }, singleLine = true,
                            label = { Text("Small line below (optional)") }, modifier = Modifier.fillMaxWidth(),
                        )
                        SettingRow("Haptics", icon = Icons.Default.Vibration, subtitle = "A little buzz with taps, saves, prints and warnings") { PxSwitch(vm.haptics, { vm.toggleHaptics() }) }
                        if (vm.gbMode) Text("Photos appear while reading", style = MaterialTheme.typography.bodyLarge)
                        var replay by remember { mutableIntStateOf(0) }
                        if (vm.gbMode) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            LoadEffect.choices.forEach { e -> PxChip(vm.loadEffect == e, { vm.pickLoadEffect(e); replay++ }, { Text(e.label) }) }
                        }
                        // A preview of the picked effect on a photo from the last read (or the Game Face).
                        val sample = vm.save?.photos?.firstOrNull { !it.deleted && !it.empty } ?: vm.save?.gameFace
                        if (vm.gbMode && sample != null && replay > 0) {
                            // Random modes show a different effect each time, and say which one it was.
                            val shown = remember(replay, vm.loadEffect) { if (vm.loadEffect.random) LoadEffect.playable.random() else vm.loadEffect }
                            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(0.5f).clickable { replay++ }) {
                                androidx.compose.runtime.key(replay, vm.loadEffect) { LiveThumb(sample.index, sample, vm.palette, shown, vm::loadSound) }
                            }
                            Text(if (vm.loadEffect.random) "${shown.label}. Tap the photo for another." else "Tap the photo to play it again.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    SettingsPage.ABOUT -> {
                        SettingRow("Look for updates", icon = Icons.Default.SystemUpdate, subtitle = "Checks GitHub for a new version when you open GBCam") { PxSwitch(auto, { updater.setAutomatic(it) }) }
                        SettingRow("Version ${updater.installed}", icon = Icons.Default.Info, subtitle = null) {
                            OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { updater.check() }) { Text("Check now") }
                        }
                        Text("Credits", style = MaterialTheme.typography.titleSmall)
                        Text("The cart reader protocol, save layout, palettes and the FlashGBX frame come from FlashGBX by Lesserkuma, so GBCam is free software under the GPL-3.0 like it. Brother printing follows brother_ql and ptouch. Sounds and the Game Boy screen look are GBCam's own.",
                            style = MaterialTheme.typography.bodySmall)
                        Text("Not affiliated with Nintendo, insideGadgets or Lesserkuma.", style = MaterialTheme.typography.bodySmall)
                        val links = androidx.compose.ui.platform.LocalUriHandler.current
                        OutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { links.openUri("https://github.com/vibribbonee/gbcam-android") }) {
                            Text("Source code and license")
                        }
                    }
                    SettingsPage.CARTRIDGE -> {
                        SettingRow("Read when plugged in", icon = Icons.Default.Usb, subtitle = "Reads the photos as soon as a reader with a camera is plugged in, or is there when GBCam opens") { PxSwitch(vm.autoRead, { vm.toggleAutoRead() }) }
                        if (vm.autoRead) SettingRow("QuickDump when plugged in", icon = Icons.Default.FlashOn,
                            subtitle = "Instead of just reading: keeps every photo in the library, then frees the camera's album so you can keep shooting. Undo and Show deleted still work until you take new pictures") {
                            PxSwitch(vm.autoDump, { vm.toggleAutoDump() })
                        }
                        SettingRow("Fast reading", icon = Icons.Default.Speed, subtitle = "Reads in bigger pieces, a little faster. If the reader drops data it slows down by itself; turn this off if reads still act up") {
                            PxSwitch(vm.fastReads, { vm.toggleFastReads() })
                        }
                        // Kept apart from the switches above, in a box marked as risky, so nobody taps one by accident.
                        val err = MaterialTheme.colorScheme.error
                        androidx.compose.material3.OutlinedCard(Modifier.fillMaxWidth().padding(top = 16.dp), shape = pxShape(12.dp),
                            border = BorderStroke(2.dp, err)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SmallIcon(Icons.Default.Warning, err)
                                    Text("Changes what's on the camera", style = MaterialTheme.typography.titleSmall, color = err, modifier = Modifier.padding(start = 8.dp))
                                }
                                Text("Each one asks first. Writing a .sav saves a full backup to Download/GBCam first, and erasing can. Deleted photos stay recoverable until you take new ones.",
                                    style = MaterialTheme.typography.bodySmall)
                                val danger = ButtonDefaults.outlinedButtonColors(contentColor = err)
                                val dangerBorder = BorderStroke(2.dp, err)
                                OutlinedButton(shape = btnShape(), border = dangerBorder, colors = danger, enabled = vm.busy == null,
                                    onClick = onWriteSav, modifier = Modifier.fillMaxWidth()) { GbIcon(Icons.Default.Download); Text("Write .sav file to camera…") }
                                // The one that can't be undone gets the strongest look.
                                Button(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = err, contentColor = MaterialTheme.colorScheme.onError),
                                    enabled = vm.busy == null, onClick = { onConfirm(ConfirmAction.EraseAll) }, modifier = Modifier.fillMaxWidth()) { GbIcon(Icons.Default.Warning); Text("Erase all save data…") }
                            }
                        }
                    }
                }
            }
        }
    }
}


/** A photo exactly as it would be saved with the current settings, at the top of the settings. */
@Composable
private fun SavedPreview(vm: CamViewModel) {
    // Every photo can be the test picture: the album, then Game Face and Last Seen. Shared by the sheet and the page.
    val choices = remember(vm.save) { vm.save?.let { s -> s.photos.filter { !it.deleted && !it.empty } + listOfNotNull(s.gameFace, s.lastSeen) } ?: emptyList() }
    val at = if (choices.isEmpty()) 0 else vm.previewPhoto.mod(choices.size)
    val photo = choices.getOrNull(at)
    fun step(d: Int) { vm.sfx(Sfx.CLICK); vm.previewPhoto = at + d }
    val bmp by produceState<ImageBitmap?>(null, photo, vm.palette, vm.scale, vm.frame, vm.frameSpec, vm.customFrame, vm.lcd) {
        value = photo?.let { p -> withContext(Dispatchers.Default) { vm.exportBitmap(p).asImageBitmap() } }
    }
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).clip(RectangleShape).padding(12.dp), contentAlignment = Alignment.Center) {
        val b = bmp
        when {
            photo == null -> Text("Read photos from the camera to preview how saved pictures look.", style = MaterialTheme.typography.bodySmall)
            b == null -> Box(Modifier.height(200.dp), contentAlignment = Alignment.Center) { PxProgress(null) }
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(shape = btnShape(), onClick = { step(-1) }, enabled = choices.size > 1) { Text("<", style = MaterialTheme.typography.titleLarge) }
                    Image(
                        b, "Preview of a saved picture. Tap for the next photo.",
                        Modifier.weight(1f).height(220.dp).noGrid().clickable(enabled = choices.size > 1) { step(1) },
                        contentScale = ContentScale.Fit,
                        // Smooth only when shrinking a big save; pixel-sharp when enlarging.
                        filterQuality = FilterQuality.Medium,
                    )
                    TextButton(shape = btnShape(), onClick = { step(1) }, enabled = choices.size > 1) { Text(">", style = MaterialTheme.typography.titleLarge) }
                }
                Text("${photo?.title} · ${at + 1} of ${choices.size}", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}


@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
}

@Composable
internal fun SettingRow(title: String, icon: ImageVector?, subtitle: String?, control: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // A small picture of what each setting does, so the rows don't all look alike.
        RowIcon(icon)
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        control()
    }
}

/** The icon column every settings row shares, so titles line up. */
@Composable
private fun RowIcon(icon: ImageVector?) {
    if (icon != null) androidx.compose.foundation.layout.Box(Modifier.padding(end = 12.dp).width(22.dp), contentAlignment = Alignment.Center) { SmallIcon(icon) }
}


@Composable
private fun chipBorder() = if (LocalGbLook.current) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else AssistChipDefaults.assistChipBorder(true)
