package dev.vibribbonee.camdump

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.graphics.vector.ImageVector

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.foundation.layout.height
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
        val order = vm.paletteOrder
        PaletteTiles(order.map { vm.palettes[it].let { p -> p.short to p.colors } }, order.indexOf(vm.paletteIndex)) { vm.sfx(Sfx.CLICK); vm.washPalette(order[it]) }
    }
}

/** A sideways row of palettes by name; one without colours (Own colors, Same as photo) is just its name. */
@Composable
internal fun PaletteTiles(items: List<Pair<String, List<Int>?>>, picked: Int, onPick: (Int) -> Unit) {
    ScrollRow(gap = 8.dp) {
        items.forEachIndexed { i, (name, colors) ->
            val sel = i == picked
            Column(
                Modifier.chosen(sel)
                    .clip(pxShape(10.dp))
                    .border(if (sel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), pxShape(10.dp))
                    .clickable { onPick(i) }
                    .padding(6.dp)
                    .width(76.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Outlined so a swatch the same colour as the background still shows.
                if (colors != null) Row(Modifier.fillMaxWidth().height(18.dp).clip(pxShape(4.dp)).border(1.dp, MaterialTheme.colorScheme.outline, pxShape(4.dp))) {
                    colors.forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF000000 or c.toLong()))) }
                } else Box(Modifier.height(18.dp))
                Text(name, style = MaterialTheme.typography.labelSmall, maxLines = 2, minLines = 2,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

private enum class SettingsPage(val title: String, val summary: String, val icon: ImageVector) {
    LOOK("Look", "Theme, intro, menu", Icons.Default.VideogameAsset),
    SOUND("Sound & feel", "Sounds and haptics", Icons.Default.MusicNote),
    EFFECTS("Effects", "What every action looks like", Icons.Default.AutoAwesome),
    PICTURES("Palettes", "Make your own colors", Icons.Default.Palette),
    /** Not a page: opens printer setup straight away. */
    PRINTERS("Printers", "Set up printers", Icons.Default.Print),
    CARTRIDGE("Cartridge", "Reading and backups", Icons.Default.Usb),
    /** The phone camera, and what was found (songs, 3D) once it is. */
    EXTRAS("Extras", "Phone camera, songs, 3D", Icons.Default.ViewInAr),
    ABOUT("Updates & about", "Version and credits", Icons.Default.Info);
    /** Its colour in the 3DS theme: the list's icons and the page's rows, as its settings screens colour each part. */
    val ctrTint get() = when (this) {
        LOOK -> Color(0xFFF59A23); SOUND -> Color(0xFFD45AB0); EFFECTS -> Color(0xFF8AC43A); PICTURES -> Color(0xFFE8504A)
        PRINTERS -> Color(0xFF2AA6E0); CARTRIDGE -> Color(0xFF3DB8A8); EXTRAS -> Color(0xFF8A6FE0); ABOUT -> Color(0xFF7A86A0)
    }
}

/** The colour a settings row's icon takes (3DS theme: its page's; else the text colour). */
private val LocalRowTint = androidx.compose.runtime.compositionLocalOf<Color?> { null }

/** Set-once options, grouped by what they affect. Things you see change (palette, frame, print darkness, camera levels) stay where you see them. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SettingsScreen(
    vm: CamViewModel,
    /** Where effect previews start from (the root's tile centres, as the grids fill them). */
    centers: MutableMap<Int, androidx.compose.ui.geometry.Offset>,
    onMenu: () -> Unit,
    onEditColor: (Int) -> Unit,
    onPrinters: () -> Unit,
    onConfirm: (ConfirmAction) -> Unit,
    onWriteSav: () -> Unit,
) {
    val askNotify = rememberAskNotify()
    val page = vm.settingsPage?.let { n -> SettingsPage.entries.firstOrNull { it.name == n } }
    androidx.activity.compose.BackHandler(page != null) { vm.openSettings(null) }
    val context = LocalContext.current
    val updater = remember { Updater.get(context) }
    val auto by updater.automatic.collectAsState()
    val update by updater.status.collectAsState()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { BarTitle(vm, page?.title ?: Page.SETTINGS.label, mirror = page == null) },
                // The main page has the menu like every other page; a back arrow only inside a settings page.
                navigationIcon = {
                    if (page != null && !LocalCtrLook.current) AppIconButton(onClick = { vm.openSettings(null) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    else if (!vm.menuRight) NavButton(vm, onMenu)
                },
                actions = { if (page == null && vm.menuRight) NavButton(vm, onMenu) },
                modifier = Modifier.gridCover().barEdge(),
                colors = gbBarColors(vm.gbTheme),
            )
        },
        // 3DS: back is a grey tab in the bottom-left corner instead of the arrow.
        bottomBar = { if (LocalCtrLook.current) CtrControls.BackTab(page != null, vm::sfx) { vm.openSettings(null) } },
    ) { pad -> androidx.compose.runtime.CompositionLocalProvider(LocalRowTint provides page?.ctrTint?.takeIf { LocalCtrLook.current }) {
        Column(Modifier.padding(pad).fillMaxSize()) {
            val current = page
            if (current == null) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    // 3DS: each a big pill on the grey page, as its System Settings lists them.
                    val ctr = LocalCtrLook.current
                    if (ctr) androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
                    SettingsPage.entries.forEach { pg ->
                        fun go() { vm.sfx(Sfx.CLICK); if (pg == SettingsPage.PRINTERS) onPrinters() else vm.openSettings(pg.name) }
                        Row(
                            Modifier.fillMaxWidth().then(if (ctr) with(CtrControls) { Modifier.padding(horizontal = 14.dp, vertical = 5.dp).buildBounce().pressPill(false) { go() } } else Modifier.clickable { go() }).padding(horizontal = 16.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.runtime.CompositionLocalProvider(LocalRowTint provides if (ctr) pg.ctrTint else null) { RowIcon(pg.icon) }
                            Column(Modifier.weight(1f)) {
                                Text(pg.title, style = MaterialTheme.typography.titleMedium)
                                Text(pg.summary, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(">", style = MaterialTheme.typography.titleMedium)
                        }
                        if (!ctr) HorizontalDivider()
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
                        Text("Colors of ${vm.palette.name}", style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            vm.palette.colors.forEachIndexed { slot, c ->
                                Box(
                                    Modifier.padding(end = 6.dp).size(32.dp).clip(pxShape(6.dp))
                                        .background(Color(0xFF000000 or c.toLong()))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp))
                                        .clickable(onClickLabel = "Change color ${slot + 1}") { onEditColor(slot) }.semantics { contentDescription = "Color ${slot + 1}" },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!vm.isSaved(vm.palette)) PxChip(false, { vm.saveCurrentPalette() }, { Text("Keep as my palette") })
                            else PxChip(false, { vm.sfx(Sfx.CLICK); vm.deleteSavedPalette(vm.palette) }, { Text("Remove ${vm.palette.name}") })
                        }
                        PaletteStrip(vm)
                    }
                    SettingsPage.PRINTERS -> {}
                    SettingsPage.LOOK -> {
                        Group("Look", Icons.Default.Palette) {
                            if (vm.retroShown) Spot(vm, "retro") { SettingRow("Retro mode", icon = Icons.Default.VideogameAsset, subtitle = null) { PxSwitch(vm.gbMode, { vm.switchGbMode() }) } }
                            // Each unlocked console's colours; Game Boy = the palette.
                            if (vm.unlocked.size > 1 || vm.unlocked.any { it != IntroStyle.DMG }) Spot(vm, "theme") {
                                Column {
                                    SettingRow("Theme", icon = Icons.Default.Palette, subtitle = null) {}
                                    ChipRow { (listOf(IntroStyle.DMG) + vm.unlocked.filter { it != IntroStyle.DMG }.sortedBy { it.ordinal }).forEach { t ->
                                        PxChip(vm.theme == t, { vm.pickTheme(t) }, label = { Text(t.label) }, modifier = Modifier.chosen(vm.theme == t)) } }
                                }
                            }
                            if (vm.ctrLook) Column {
                                SettingRow("Dark mode", icon = Icons.Default.DarkMode, subtitle = null) {}
                                ChipRow { CtrDark.entries.forEach { d -> PxChip(vm.ctrDark == d, { vm.pickCtrDark(d) }, label = { Text(d.label) }, modifier = Modifier.chosen(vm.ctrDark == d)) } }
                            }
                            if (vm.playerLook) SettingRow("Glass front", icon = Icons.Default.ViewInAr, subtitle = null) { PxSwitch(vm.glassFront, { vm.pickGlassFront(!vm.glassFront) }) }
                            // Only the pixel themes draw the grid; Player and 3DS have their own page.
                            if (vm.gbMode && !vm.playerLook && !vm.ctrLook) SettingRow("Screen grid", icon = Icons.Default.GridOn, subtitle = null) { PxSwitch(vm.gbGrid, { vm.toggleGbGrid() }) }
                            // The Player's TV: one of the screen patterns the other looks already have (consoleGrid).
                            if (vm.playerLook) Column {
                                SettingRow("CRT", icon = Icons.Default.Tv, subtitle = null) {}
                                ChipRow { TvScreen.entries.forEach { s -> PxChip(vm.tvScreen == s, { vm.pickTvScreen(s) }, label = { Text(s.label) }, modifier = Modifier.chosen(vm.tvScreen == s)) } }
                            }
                            // The camera's own lettering, once read off a cartridge or ROM file.
                            if (vm.gbMode && vm.cameraFonts.isNotEmpty()) Column {
                                SettingRow("Font", icon = Icons.Default.TextFields, subtitle = "Camera fonts: experimental") {}
                                ChipRow {
                                    PxChip(vm.cameraFont == null, { vm.pickCameraFont(null) }, label = { Text("Theme") }, modifier = Modifier.chosen(vm.cameraFont == null))
                                    vm.cameraFonts.forEach { (n, _) -> PxChip(vm.cameraFont == n, { vm.pickCameraFont(n) }, label = { Text(n) }, modifier = Modifier.chosen(vm.cameraFont == n)) }
                                }
                            }
                            // Super and Player have their menu along the bottom: no side to pick.
                            if (!vm.docked) SettingRow("Menu on the right", icon = Icons.Default.Menu, subtitle = null) { PxSwitch(vm.menuRight, { vm.toggleMenuSide() }) }
                        }
                        Group("Intro", Icons.Default.PlayCircle) {
                            // One switch in both modes: Retro mode plays the theme's console's intro, plain mode its own splash.
                            val introOn = if (vm.gbMode) vm.introWanted else vm.plainIntro
                            SettingRow("Intro", icon = Icons.Default.Movie, subtitle = if (vm.gbMode) vm.theme.label else null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (introOn) AppTextButton(shape = btnShape(), onClick = { vm.playIntro() }) { Text("Play") }
                                    PxSwitch(introOn, { if (vm.gbMode) vm.toggleIntro() else vm.togglePlainIntro() })
                                }
                            }
                            if (vm.gbMode && vm.introStyle != IntroStyle.OFF) SettingRow("Height", icon = Icons.Default.UnfoldMore, subtitle = null) {}
                            if (vm.gbMode && vm.introStyle != IntroStyle.OFF) ChipRow { IntroPlace.entries.forEach { p -> PxChip(vm.introPlace == p, { vm.pickIntroPlace(p) }, label = { Text(p.label) }) } }
                            if (vm.gbMode && vm.introStyle == IntroStyle.DMG) SettingRow("Intro in palette colors", icon = Icons.Default.Palette, subtitle = null) {
                                PxSwitch(vm.introPalette, { vm.toggleIntroPalette() })
                            }
                            if (vm.gbMode && vm.introStyle != IntroStyle.OFF) AppTextField(
                                value = vm.introText, onValueChange = { vm.updateIntroText(it) }, singleLine = true,
                                label = { Text("Name in the intro") }, supportingText = { Text("Up to 16 letters") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (vm.gbMode && vm.introStyle != IntroStyle.OFF) AppTextField(
                                value = vm.introSub, onValueChange = { vm.updateIntroSub(it) }, singleLine = true,
                                label = { Text("Small line below (optional)") }, modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    SettingsPage.SOUND -> {
                        if (vm.gbMode) Group("Sounds", Icons.Default.MusicNote) {
                            if (vm.gbMode) SettingRow("Sounds", icon = androidx.compose.material.icons.Icons.Default.MusicNote, subtitle = null) { PxSwitch(vm.gbSounds, { vm.toggleGbSounds() }) }
                            if (vm.gbMode && vm.gbSounds && (vm.playerOpen || IntroStyle.CTR in vm.unlocked)) SettingRow("Menu music", icon = Icons.Default.MusicNote, subtitle = "Player and 3DS themes") {
                                PxSwitch(vm.menuMusic, { vm.toggleMenuMusic() })
                            }
                            if (vm.gbMode && vm.gbSounds) SettingRow("Sounds in silent mode", icon = Icons.Default.MusicNote, subtitle = null) {
                                PxSwitch(vm.soundsInSilent, { vm.toggleSoundsInSilent() })
                            }
                            if (vm.gbMode && vm.gbSounds) SettingRow("Game Boy channels", icon = Icons.Default.MusicNote, subtitle = null) {
                                PxSwitch(vm.gbChannels, { vm.toggleGbChannels() })
                            }
                        }
                        Group("Feel", Icons.Default.Vibration) {
                            SettingRow("Haptics", icon = Icons.Default.Vibration, subtitle = null) { PxSwitch(vm.haptics, { vm.toggleHaptics() }) }
                        }
                    }
                    SettingsPage.EFFECTS -> {
                        if (vm.gbMode && vm.fxPicked) PxChip(false, { vm.clearFxPicks() }, { Text("Use ${vm.theme.label} for all") })
                        Group("Cartridge", Icons.Default.SdCard) {
                            var plugs by remember { mutableIntStateOf(0) }
                            Text("Plugging in", style = MaterialTheme.typography.titleSmall)
                            if (vm.gbMode) FxRow(vm, vm.plugFx, PlugLook.shown, { it.label }) { vm.pickPlugLook(it); plugs++ }
                            else ChipRow {
                                PlugLook.shown.filter { !it.overlay }.forEach { l ->
                                    PxChip(vm.plugLook == l || (l == PlugLook.BUMP && vm.plugLook.overlay), { vm.pickPlugLook(l); plugs++ }, { Text(l.label) })
                                }
                            }
                            if (plugs > 0 && vm.plugLook != PlugLook.OFF) androidx.compose.runtime.key(plugs) { PlugPreview(vm) }
                            if (vm.gbMode) Text("Photos appear while reading", style = MaterialTheme.typography.titleSmall)
                            var replay by remember { mutableIntStateOf(0) }
                            var trying by remember { androidx.compose.runtime.mutableStateOf<LoadEffect?>(null) }
                            if (vm.gbMode) FxRow(vm, vm.loadFx, LoadEffect.choicesFor(vm.playerLook, vm.ctrLook), { it.label }) { vm.pickLoadEffect(it); trying = vm.loadEffect; replay++ }
                            if (vm.gbMode) Text("Opening a backup", style = MaterialTheme.typography.titleSmall)
                            if (vm.gbMode) ChipRow {
                                (listOf(-1 to "Same", -2 to "Off") + LoadEffect.choicesFor(vm.playerLook, vm.ctrLook).map { it.ordinal to it.label }).forEach { (n, l) ->
                                    PxChip(vm.backupEffectNow == n, { vm.pickBackupEffect(n); trying = when (n) { -1 -> vm.loadEffect; -2 -> null; else -> LoadEffect.entries.getOrNull(n) }; replay++ }, { Text(l) })
                                }
                            }
                            // A preview of what was picked last, on your photo (see [CamViewModel.effectPhoto]).
                            val sample = remember(replay) { vm.effectPhoto }
                            val picked = trying
                            if (vm.gbMode && picked != null) {
                                // Random modes show a different effect each time, and say which one it was.
                                val shown = remember(replay) { if (picked.random) LoadEffect.playableFor(vm.playerLook, vm.ctrLook).random() else picked }
                                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(0.33f).clickable { replay++ }) {
                                    androidx.compose.runtime.key(replay) { LiveThumb(sample.index, sample, vm.palette, shown, vm::loadSound) }
                                }
                                Text(if (picked.random) "${shown.label}. Tap the photo for another." else "Tap the photo to play it again.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (vm.gbMode) Group("Deleting", Icons.Default.Delete) {
                            // Your photo goes (or comes back) the way that was picked last.
                            var plays by remember { mutableIntStateOf(0) }
                            var last by remember { androidx.compose.runtime.mutableStateOf<(() -> Unit)?>(null) }
                            fun play(off: Boolean, show: () -> Unit) { vm.sfx(Sfx.CLICK); last = if (off) null else show; plays++ }
                            val at = CameraSave.ERASE_PREVIEW
                            Text("Deleting photos", style = MaterialTheme.typography.titleSmall)
                            FxRow(vm, vm.deleteFx, DeleteLook.shownIn(!vm.playerLook && !vm.ctrLook), { it.label }) { vm.pickDeleteLook(it); play(vm.deleteLook == DeleteLook.OFF) { vm.previewDelete(at) } }
                            Text("Deleting forever", style = MaterialTheme.typography.titleSmall)
                            FxRow(vm, vm.eraseFx, EraseLook.shown, { it.label }) { vm.pickEraseLook(it); play(vm.eraseLook == EraseLook.OFF) { vm.previewErase(at) } }
                            Text("Recovering", style = MaterialTheme.typography.titleSmall)
                            FxRow(vm, vm.reviveFx, ReviveLook.entries, { it.label }) { vm.pickReviveLook(it); play(vm.reviveLook == ReviveLook.OFF) { vm.previewRevive(at) } }
                            if (last != null) {
                                val sample = remember { vm.effectPhoto.let { CameraSave.Photo(at, -1, it.width, it.height, it.pixels, deleted = false, empty = false, color = it.color) } }
                                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(0.33f)) {
                                    GridThumb(vm, sample, false, { androidx.compose.ui.geometry.Offset.Zero }, { centers.place(at, it) }, null) { plays++ }
                                }
                                LaunchedEffect(plays) { kotlinx.coroutines.delay(500); last?.invoke() }
                            }
                        }
                        var moveAt by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
                        var sendAt by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                        if (vm.gbMode) Group("Library", Icons.Default.PhotoLibrary) {
                            if (vm.gbMode) Text("Sending photos", style = MaterialTheme.typography.titleSmall)
                            // Picking an effect plays it on your photo, starting from the row you tapped.
                            if (vm.gbMode) FxRow(vm, vm.sendFx, SendLook.shownIn(vm.playerLook), { it.labelIn(vm.playerLook) }, Modifier.onGloballyPositioned { sendAt = it.boundsInRoot().center }) {
                                vm.pickSendLook(it); centers[CameraSave.PREVIEW] = sendAt - androidx.compose.ui.geometry.Offset(vm.pageShift, 0f); vm.previewSend()
                            }
                            if (vm.sendLookNow == SendLook.FULL || vm.sendLookNow == SendLook.SHORT) {
                                Text("Several at once", style = MaterialTheme.typography.titleSmall)
                                FxRow(vm, vm.bundleFx, BundleLook.entries, { it.label }) {
                                    vm.pickBundleLook(it); centers[CameraSave.PREVIEW] = sendAt - androidx.compose.ui.geometry.Offset(vm.pageShift, 0f); vm.previewBundle()
                                }
                            }
                            if (vm.gbMode && (vm.sendLookNow == SendLook.FULL || vm.sendLookNow == SendLook.SHORT)) SettingRow("Hops into the cartridge", icon = Icons.Default.Mail, subtitle = null) {
                                PxSwitch(vm.sendHop, { vm.toggleSendHop(); centers[CameraSave.PREVIEW] = sendAt - androidx.compose.ui.geometry.Offset(vm.pageShift, 0f); vm.previewCart() })
                            }
                            fun playMove() {
                                for (k in 0 until 4) centers[CameraSave.PREVIEW - k] = androidx.compose.ui.geometry.Offset(moveAt.left + moveAt.width * (k * 2 + 1) / 8f, moveAt.top)
                                vm.previewMove()
                            }
                            run { Text("Move all", style = MaterialTheme.typography.titleSmall)
                            ChipRow(Modifier.onGloballyPositioned { moveAt = it.boundsInRoot() }) {
                                listOf(true to "Truck", false to "Same as sending").forEach { (on, l) -> PxChip(vm.moveTruck == on, {
                                    vm.sfx(Sfx.CLICK); vm.pickMoveTruck(on)
                                    playMove()
                                }, { Text(l) }) }
                            }
                            if (vm.moveTruck) {
                                Text("Truck sign", style = MaterialTheme.typography.titleSmall)
                                ChipRow(Modifier.onGloballyPositioned { moveAt = it.boundsInRoot() }) {
                                    TruckSign.entries.forEach { l -> PxChip(vm.truckSign == l, { vm.sfx(Sfx.CLICK); vm.pickTruckSign(l); playMove() }, { Text(l.label) }) }
                                }
                            } }
                            // Sending, combining and merging to the library all open the menu and land on Library (or fly out the side).
                            // With a dock things always land on its button; the side menu's options don't apply.
                            if (vm.gbMode && !vm.docked) SettingRow("Land on Library", icon = Icons.Default.Menu, subtitle = null) {
                                PxSwitch(vm.peekMenu, { vm.togglePeekMenu(); if (vm.peekMenu) { centers[CameraSave.PREVIEW] = sendAt - androidx.compose.ui.geometry.Offset(vm.pageShift, 0f); vm.previewLanding() } })
                            }
                            // How they land, right under the switch it belongs to.
                            if (vm.gbMode && vm.peekMenu && !vm.docked) Text("How they land", style = MaterialTheme.typography.titleSmall)
                            if (vm.gbMode && vm.peekMenu && !vm.docked) FxRow(vm, vm.hitFx, LibraryHit.entries, { it.label }) {
                                vm.pickHitLook(it); centers[CameraSave.PREVIEW] = sendAt - androidx.compose.ui.geometry.Offset(vm.pageShift, 0f); vm.previewLanding()
                            }
                            if (vm.gbMode && vm.sendLookNow != SendLook.OFF) SettingRow("Stay wrapped", icon = Icons.Default.Mail, subtitle = "Until you open the Library") {
                                PxSwitch(vm.stayWrapped, { vm.toggleStayWrapped() })
                            }
                            if (vm.gbMode) Text("Combining colors", style = MaterialTheme.typography.titleSmall)
                            var combineAt by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
                            if (vm.gbMode) FxRow(vm, vm.combineFx, CombineLook.shownIn(vm.playerLook, vm.ctrLook), { it.label }, Modifier.onGloballyPositioned { combineAt = it.boundsInRoot() }) {
                                vm.pickCombineLook(it)
                                // Three shots side by side above the row, as if picked in a grid.
                                for (k in 0 until 3) centers[CameraSave.PREVIEW - k] = androidx.compose.ui.geometry.Offset(
                                    combineAt.left + combineAt.width * (k * 2 + 1) / 6f, combineAt.top - combineAt.width / 6f)
                                vm.previewCombine()
                            }
                        }
                        if (vm.gbMode) Group("Pages and photos", Icons.Default.PhotoLibrary) {
                            // Player moves between pages with its dock only, as on the console; the 3DS has its own bounce
                            // (CamViewModel.turnPage): neither offers a choice that wouldn't do anything.
                            if (!vm.playerLook && !vm.ctrLook) Text("Switching pages", style = MaterialTheme.typography.titleSmall)
                            if (!vm.playerLook && !vm.ctrLook) FxRow(vm, vm.pageFx, PageLook.shown, { it.label }) { vm.pickPageLook(it); if (vm.pageLook == PageLook.OFF) vm.sfx(Sfx.CLICK) }
                            Text("Taking a picture", style = MaterialTheme.typography.titleSmall)
                            var shotAt by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
                            ChipRow(Modifier.onGloballyPositioned { shotAt = it.boundsInRoot().let { r -> androidx.compose.ui.geometry.Rect(r.center, r.width / 6f) } }) {
                                PxChip(vm.shotLook, { vm.pickShotLook(true); vm.previewShot(shotAt) }, { Text("Print") })
                                PxChip(!vm.shotLook, { vm.sfx(Sfx.CLICK); vm.pickShotLook(false) }, { Text("Off") })
                            }
                            var growAt by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                            Text("Opening a photo", style = MaterialTheme.typography.titleSmall)
                            ChipRow(Modifier.onGloballyPositioned { growAt = it.boundsInRoot().center }) {
                                PxChip(vm.growPhotos, { vm.sfx(Sfx.OPEN); vm.pickGrowPhotos(true); vm.previewGrow(growAt) }, { Text("Grow") })
                                PxChip(!vm.growPhotos, { vm.sfx(Sfx.CLICK); vm.pickGrowPhotos(false) }, { Text("Off") })
                            }
                            if (vm.gbMode) Text("Saving", style = MaterialTheme.typography.titleSmall)
                            if (vm.gbMode) FxRow(vm, vm.saveFx, SaveStyle.shownIn(vm.playerLook), { it.labelIn(vm.playerLook) }) { vm.pickSaveStyle(it); if (vm.saveLook) vm.previewSave() }
                            Text("Printing", style = MaterialTheme.typography.titleSmall)
                            ChipRow {
                                PxChip(vm.printLook, { vm.pickPrintLook(true); vm.previewPrint() }, { Text("Paper") })
                                PxChip(!vm.printLook, { vm.sfx(Sfx.CLICK); vm.pickPrintLook(false) }, { Text("Off") })
                            }
                        }
                        if (vm.gbMode) Group("Small touches", Icons.Default.AutoAwesome) {
                            Text("Sharing, film rolls, windows, switches, palettes", style = MaterialTheme.typography.titleSmall)
                            ChipRow {
                                PxChip(vm.extraFx, { vm.pickExtraFx(true) }, { Text("On") })
                                PxChip(!vm.extraFx, { vm.sfx(Sfx.CLICK); vm.pickExtraFx(false) }, { Text("Off") })
                            }
                        }
                        if (!vm.gbMode) Text("More effects in Retro mode.", style = MaterialTheme.typography.bodySmall)
                    }
                    SettingsPage.EXTRAS -> ExtrasSettings(vm)
                    SettingsPage.ABOUT -> {
                        Group("Updates", Icons.Default.SystemUpdate) {
                            SettingRow("Look for updates", icon = Icons.Default.SystemUpdate, subtitle = "When GBCam opens") { PxSwitch(auto, { updater.setAutomatic(it) }) }
                            SettingRow("Version ${updater.installed}", icon = Icons.Default.Info, subtitle = null) {
                                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = !update.checking, onClick = { updater.check() }) {
                                    Text(if (update.checking) "Checking…" else "Check now")
                                }
                            }
                            // What Check now found, right here (the same card as on the Cartridge page).
                            update.newer?.let { r -> UpdateCard(vm, r, update.progress, onUpdate = updater::install) }
                        }
                        Text("Credits", style = MaterialTheme.typography.titleSmall)
                        Text("Based on FlashGBX by Lesserkuma (GPL-3.0). Brother printing follows brother_ql and ptouch.",
                            style = MaterialTheme.typography.bodySmall)
                        Text("Not affiliated with Nintendo, insideGadgets or Lesserkuma.", style = MaterialTheme.typography.bodySmall)
                        val links = androidx.compose.ui.platform.LocalUriHandler.current
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { links.openUri("https://github.com/vibribbonee/gbcam-android") }) {
                            Text("Source code and license")
                        }
                    }
                    SettingsPage.CARTRIDGE -> {
                        Group("Reading", Icons.Default.Download) {
                            SettingRow("Read when plugged in", icon = Icons.Default.Usb, subtitle = null) { PxSwitch(vm.autoRead, { vm.toggleAutoRead() }) }
                            if (vm.autoRead) SettingRow("Move all when plugged in", icon = Icons.Default.MoveToInbox,
                                subtitle = "Then frees the cartridge") {
                                PxSwitch(vm.autoDump, { askNotify { vm.toggleAutoDump() } })
                            }
                        }
                        Group("Color sets", Icons.Default.Palette) {
                            SettingRow("Find color sets", icon = Icons.Default.Palette, subtitle = "Filter shots that go together") {
                                PxSwitch(vm.findSets, { vm.toggleFindSets() })
                            }
                        }
                        Group("Reader", Icons.Default.Usb) {
                            SettingRow("Fast reading", icon = Icons.Default.Speed, subtitle = "Turn off if reads act up") {
                                PxSwitch(vm.fastReads, { vm.toggleFastReads() })
                            }
                        }
                        Group("Keeping photos", Icons.Default.Collections) {
                            SettingRow("Overwritten photos", icon = Icons.Default.Restore, subtitle = null) {}
                            ChipRow {
                                listOf(0 to "Off", 1 to "1 read", 3 to "3 reads", -1 to "Until closed").forEach { (n, l) ->
                                    PxChip(vm.lostReads == n, { vm.pickLostReads(n) }, label = { Text(l) })
                                }
                            }
                            SettingRow("Bin", icon = Icons.Default.Delete, subtitle = null) {}
                            ChipRow {
                                Library.BIN_HOURS.forEach { h -> PxChip(vm.binHours == h, { vm.pickBinHours(h) }, label = { Text(binLabel(h)) }) }
                            }
                            if (vm.binHours == 0) Text("Removed photos are gone at once, no Undo.", color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.readerPresent && vm.busy == null, onClick = { vm.readRolls() }) {
                            GbIcon(Icons.Default.PhotoLibrary); Text("Photo! rolls to the library")
                        }
                        // Kept apart from the switches above, in a box marked as risky, so nobody taps one by accident.
                        val err = MaterialTheme.colorScheme.error
                        androidx.compose.material3.OutlinedCard(Modifier.fillMaxWidth().padding(top = 16.dp), shape = pxShape(12.dp),
                            border = BorderStroke(2.dp, err)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SmallIcon(Icons.Default.Warning, err)
                                    Text("Changes what's on the cartridge", style = MaterialTheme.typography.titleSmall, color = err, modifier = Modifier.padding(start = 8.dp))
                                }
                                Text("Each one asks first.",
                                    style = MaterialTheme.typography.bodySmall)
                                val danger = ButtonDefaults.outlinedButtonColors(contentColor = err)
                                val dangerBorder = BorderStroke(2.dp, err)
                                AppOutlinedButton(shape = btnShape(), border = dangerBorder, colors = danger, enabled = vm.busy == null,
                                    onClick = onWriteSav, modifier = Modifier.fillMaxWidth()) { GbIcon(Icons.Default.Download); Text("Restore a backup…") }
                                // The one that can't be undone gets the strongest look.
                                AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = err, contentColor = MaterialTheme.colorScheme.onError),
                                    enabled = vm.busy == null, onClick = { onConfirm(ConfirmAction.EraseAll) }, modifier = Modifier.fillMaxWidth()) { GbIcon(Icons.Default.Warning); Text("Erase all save data…") }
                            }
                        }
                    }
                }
            }
        }
    } }
}

/** Settings → Extras: what was unlocked, each with a switch that only hides it, and a way to delete what it keeps on the phone. */
@Composable
private fun ExtrasSettings(vm: CamViewModel) {
    var wipe by remember { mutableStateOf<String?>(null) }
    var counts by remember { mutableStateOf(0 to 0) }; var songs by remember { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(vm.stereoFiles, wipe) { counts = vm.stereoCounts(); songs = vm.keptCount() }
    val err = MaterialTheme.colorScheme.error
    @Composable fun wipeButton(what: String) = AppOutlinedButton(shape = btnShape(), border = BorderStroke(2.dp, err), colors = ButtonDefaults.outlinedButtonColors(contentColor = err),
        onClick = { vm.sfx(Sfx.WARNING); wipe = what }) { GbIcon(Icons.Default.Delete); Text(if (what == "songs") "Delete Songs' data…" else "Delete 3D photos' data…") }
    // The phone's own camera and pictures: an extra like the others, not part of the cartridge.
    Group("Phone camera", Icons.Default.PhotoCamera) {
        SettingRow("Phone features", icon = Icons.Default.PhotoCamera, subtitle = "Phone camera and pictures") { PxSwitch(vm.phoneCamera, { vm.togglePhoneCamera() }) }
    }
    if (vm.songsUnlocked) Group("Songs", Icons.Default.MusicNote) {
        SettingRow("Show Songs", icon = Icons.Default.MusicNote, subtitle = null) { PxSwitch(vm.songsOn, { vm.turnSongs(!vm.songsOn) }) }
        val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.useLsdjRom(u) }
        SettingRow("LSDj game file", icon = Icons.Default.VideogameAsset, subtitle = vm.lsdjRomName ?: "To play songs") {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); pick.launch(arrayOf("*/*")) }) { Text(if (vm.lsdjRomName == null) "Add…" else "Change…") }
        }
        wipeButton("songs")
    }
    if (vm.stereoUnlocked) Group("3D", Icons.Default.ViewInAr) {
        SettingRow("Show 3D", icon = Icons.Default.ViewInAr, subtitle = "3D camera and 3D photos") { PxSwitch(vm.stereoOn, { vm.turnStereo(!vm.stereoOn) }) }
        if (vm.stereoOn) SettingRow("Wiggle 3D tiles", icon = Icons.Default.ViewInAr, subtitle = "Both eyes in turn") { PxSwitch(vm.stereoWiggle, { vm.turnStereoWiggle(!vm.stereoWiggle) }) }
        if (vm.stereoOn) SettingRow("Play 3D video tiles", icon = Icons.Default.Videocam, subtitle = "A few moments of each") { PxSwitch(vm.stereoPlay, { vm.turnStereoPlay(!vm.stereoPlay) }) }
        if (vm.stereoOn) SettingRow("Read from the SD card", icon = Icons.Default.SdCard, subtitle = "Newest first") {}
        if (vm.stereoOn) ChipRow { listOf(100 to "100", 500 to "500", 0 to "All").forEach { (n, l) -> PxChip(vm.cardLimit == n, { vm.pickCardLimit(n) }, { Text(l) }) } }
        if (counts != 0 to 0 || vm.stereoTree != null) wipeButton("3d")
    }
    fun n(k: Int, one: String, many: String = one + "s") = if (k == 1) "1 $one" else "$k $many"
    wipe?.let { w ->
        var taken by remember { mutableStateOf(false) }
        AppDialog(onDismissRequest = { wipe = null },
            title = { Text(if (w == "songs") "Delete Songs' data?" else "Delete 3D photos' data?") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (w == "songs") { Text(listOfNotNull(songs.takeIf { it > 0 }?.let { n(it, "song") + " kept in GBCam" }, "LSDj's game file").joinToString(" and ").replaceFirstChar { it.uppercase() } + ". This can't be undone.")
                    Text("Your cartridge and Download/GBCam stay.", style = MaterialTheme.typography.bodySmall) }
                else { Text((if (counts.second > 0) n(counts.second, "opened photo") + " kept in GBCam" else "The link to the SD card") + ". This can't be undone.")
                    if (counts.first > 0) CheckRow(taken, { taken = it }, "Also " + (if (counts.first == 1) "the 3D photo I took" else "the ${counts.first} 3D photos I took"))
                    Text("The SD card stays as it is.", style = MaterialTheme.typography.bodySmall) }
            } },
            confirmButton = { AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = err, contentColor = MaterialTheme.colorScheme.onError),
                onClick = { wipe = null; if (w == "songs") vm.wipeSongs() else vm.wipeStereo(taken) }) { Text("Delete") } },
            dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); wipe = null }) { Text("Cancel") } })
    }
}

/** A box of related settings with a short header, so a page reads as a few groups instead of one long list. */
@Composable
private fun Group(title: String, icon: ImageVector? = null, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    if (LocalCtrLook.current) { CtrControls.Group(title, Modifier.fillMaxWidth(), icon, content); return }
    val gb = LocalGbLook.current
    val shape = pxShape(16.dp)
    Column(
        Modifier.fillMaxWidth()
            .then(if (gb) Modifier.consoleFrame(Modifier.border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline), shape))
                else if (LocalPlayerLook.current) with(PlayerLook) { Modifier.panel() }
                else Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, shape))
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // GB mode: the header is a dark bar across the box, like a Game Boy menu title, so it can't pass for a setting.
        // Super: a white label box with a black outline, like the era's paint program.
        if (gb && LocalSuper.current?.kind == IntroStyle.SGB) androidx.compose.foundation.layout.Box(Modifier.background(Color.White).border(2.dp, Color(0xFF101010)).padding(horizontal = 8.dp, vertical = 3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Color(0xFF101010))
        } else if (gb) androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimary)
        } else if (LocalPlayerLook.current) Text(title, style = MaterialTheme.typography.titleMedium, color = PlayerLook.sky,
            modifier = with(PlayerLook) { Modifier.fillMaxWidth().heading().padding(bottom = 4.dp) })
        else Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        content()
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
}

/** Points out [key]'s row after an unlock ([CamViewModel.spotlight]): scrolled to, with a blinking box round it. */
@Composable
private fun Spot(vm: CamViewModel, key: String, content: @Composable () -> Unit) {
    val on = vm.spotlight == key
    val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var lit by remember { mutableStateOf(false) }
    LaunchedEffect(on) {
        if (!on) { lit = false; return@LaunchedEffect }
        runCatching { bring.bringIntoView() }
        // Blinks like a cursor: on and off, no fading.
        while (true) { lit = !lit; kotlinx.coroutines.delay(320) }
    }
    val edge = pxBorder() ?: androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    androidx.compose.foundation.layout.Box(Modifier.bringIntoViewRequester(bring)
        .then(if (lit) Modifier.border(androidx.compose.foundation.BorderStroke(edge.width, MaterialTheme.colorScheme.primary), MaterialTheme.shapes.small) else Modifier)
        .padding(4.dp)) { content() }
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
    if (icon != null) androidx.compose.foundation.layout.Box(Modifier.padding(end = 12.dp).width(22.dp), contentAlignment = Alignment.Center) {
        LocalRowTint.current?.let { SmallIcon(icon, it) } ?: SmallIcon(icon) }
}


/** The reader being plugged in, its cartridge going in, and out again: what [CamViewModel.plugLook] does to the card on the Cartridge page. */
@Composable
private fun PlugPreview(vm: CamViewModel) {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { for (ms in listOf(250L, 700L, 1200L, 350L)) { kotlinx.coroutines.delay(ms); step++ } }
    androidx.compose.foundation.layout.Box {
        ReaderCard(vm, {}, {}, present = step in 1..3, cartIn = step == 2)
        // Only to look at.
        androidx.compose.foundation.layout.Box(Modifier.matchParentSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { })
    }
}

/** An effect's choices: first the look's own, by its name (it follows the look), then each one. */
@Composable
private fun <T : Enum<T>> FxRow(vm: CamViewModel, fx: FxPick<T>, choices: List<T>, label: (T) -> String, modifier: Modifier = Modifier, pick: (T?) -> Unit) {
    val at = fx.pick
    androidx.compose.runtime.key(vm.fxCleared) { ChipRow(modifier) {
        PxChip(at == null, { pick(null) }, { Text(vm.theme.label) }, modifier = Modifier.chosen(at == null))
        choices.forEach { l -> PxChip(at == l, { pick(l) }, { Text(label(l)) }, modifier = Modifier.chosen(at == l)) }
    } }
}
