package dev.vibribbonee.camdump

import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import kotlin.math.abs
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CamScreen(vm: CamViewModel) {
    val snackbar = remember { SnackbarHostState() }
    var viewing by remember { mutableStateOf<CameraSave.Photo?>(null) }
    // The previews in Settings play on the photo opened last.
    LaunchedEffect(viewing) { viewing?.takeIf { it.stereo == null }?.let { vm.lastViewed = it } }
    // A 3D photo opened by itself (just taken, or opened as a file) opens in the same viewer.
    // A file made for sharing (a 3D video's export): the share sheet, once.
    val shareCtx = LocalContext.current
    LaunchedEffect(vm.shareFile) { vm.shareFile?.let { (u, mime) -> vm.shareFile = null; shareUris(shareCtx, arrayListOf(u), mime) } }
    // Pictures and videos to make 3D: what each looks like is picked, a wiggle shows it, picking another applies to all.
    vm.importAsk?.let { ask -> ImportAsk(vm, ask) }
    LaunchedEffect(vm.stereoOpen) { vm.stereoOpen?.let { f -> viewing = vm.stereoPhotoOf(f); vm.stereoOpen = null } }
    /** A photo opened before it was read (by index): the viewer waits, then plays it in. */
    var waiting by remember { mutableStateOf<Int?>(null) }
    var entering by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<ConfirmAction?>(null) }
    var editColor by remember { mutableStateOf<Int?>(null) }
    var editBorder by remember { mutableStateOf(false) }
    var printing by remember { mutableStateOf<List<CameraSave.Photo>?>(null) }
    // Photos being combined into one colour picture.
    var combining by remember { mutableStateOf<Combine?>(null) }
    var managePrinters by remember { mutableStateOf(false) }
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(Page.ALBUM) }
    var navOpen by remember { mutableStateOf(false) }
    // The pages you came through: back to the one before goes backwards, anywhere else is a step forward.
    var trail by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(arrayListOf<Page>()) }
    fun go(want: Page, tapped: Boolean = false) {
        // With the SD card open, Library opens on its 3D photos (the tab still switches to Photos). Library tapped again
        // in the bar flips between Photos and 3D photos (owner); from the menu it only closes it, as any page does.
        val to = when {
            tapped && want == Page.LIBRARY && page == Page.LIBRARY && !navOpen && MenuPages.stereo -> Page.STEREO
            want == Page.LIBRARY && page != Page.STEREO && vm.sdOpen && MenuPages.stereo -> Page.STEREO
            else -> want
        }
        // The page you're on again (dock or menu): back to its top, e.g. from a Settings page to the list.
        if (to == page) { navOpen = false; vm.settingsPage = null; return }
        val back = trail.lastOrNull() == to || (trail.isEmpty() && to == Page.ALBUM)
        trail = ArrayList(if (back) trail.dropLast(1) else (trail + page).takeLast(8))
        vm.turnPage(forward = !back, menu = navOpen) { navOpen = false; vm.settingsPage = null; page = to }
    }
    fun back() = go(trail.lastOrNull() ?: Page.ALBUM)
    LaunchedEffect(vm.wantPage) { vm.wantPage?.let { viewing = null; go(it); vm.wantPage = null } }
    // Library photos waiting for "Remove from the library?" (from the viewer or a Library selection).
    // Photos picked for a bulk delete (by album index). Long-press starts picking; taps add or remove.
    var picked by remember { mutableStateOf(setOf<Int>()) }
    LaunchedEffect(vm.pickDone) { picked = emptySet() }
    BackHandler(picked.isNotEmpty()) { picked = emptySet() }
    // Shockwaves: when a photo is hit (stamped or blown up) a ring travels out through the grid and nudges the others.
    val centers = remember { mutableStateMapOf<Int, Offset>() }
    val waves = remember { mutableStateListOf<Wave>() }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(vm.exploding) {
        val ids = vm.exploding.sorted()
        if (ids.isEmpty()) return@LaunchedEffect
        // Only what comes down hard shakes the rest.
        if (vm.gbMode && vm.outLook != DeleteLook.STAMP && vm.outLook != DeleteLook.EXPLODE) return@LaunchedEffect
        val hit = (EXPLODE_MS * if (vm.outLook == DeleteLook.STAMP) 0.35 else 0.3).toLong()
        ids.forEachIndexed { i, id ->
            launch {
                kotlinx.coroutines.delay(60L * i.coerceAtMost(10) + hit)
                centers[id]?.let { waves += Wave(it, System.nanoTime(), if (vm.outLook == DeleteLook.STAMP) 14f else 24f) }
            }
        }
    }
    // Something heavy came down ([CamViewModel.thump]): the photos jump.
    LaunchedEffect(vm.thump) { vm.thump?.let { waves += Wave(it, System.nanoTime(), 18f); vm.thump = null } }
    LaunchedEffect(waves.size) {
        while (waves.isNotEmpty()) {
            androidx.compose.runtime.withFrameNanos { }
            now = System.nanoTime()
            waves.removeAll { now - it.start > WAVE_LIFE_NS }
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    // Each wave reaches a photo after distance / speed; the photo is flung away from the hit at once, then springs
    // back with a damped wobble. Closer photos are hit sooner and harder.
    fun shove(at: Offset?): Offset {
        if (at == null || waves.isEmpty()) return Offset.Zero
        var out = Offset.Zero
        for (w in waves) {
            val d = (at - w.center).getDistance()
            if (d < 1f) continue
            val dt = (now - w.start) / 1e9f - d / (WAVE_SPEED_DP * density)
            if (dt <= 0f) continue
            val amp = w.strength * density / (1f + d / (140f * density))
            val disp = amp * kotlin.math.exp(-dt * 7f) * kotlin.math.sin(dt * 34f + 0.35f) / kotlin.math.sin(0.35f + 0.6f)
            out += (at - w.center) / d * disp
        }
        return out
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val askNotify = rememberAskNotify()
    val updater = remember { Updater.get(context) }
    val update by updater.status.collectAsState()
    var updateLater by remember { mutableStateOf(false) }
    LaunchedEffect(update.message) { update.message?.let { snackbar.showSnackbar(it, withDismissAction = true) } }
    LaunchedEffect(update.newer?.version) { if (update.newer != null) vm.sfx(Sfx.DETECTED) }

    val openSav = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openSaveFile) }
    // Photos on their way into another backup, once it's picked.
    var copying by remember { mutableStateOf<List<CameraSave.Photo>>(emptyList()) }
    val copyInto = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.copyTo(copying, it) }; copying = emptyList() }
    val restoreSav = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { confirm = ConfirmAction.Restore(it) }
    }

    // Messages wait until every effect has played (vm.fxPlaying), so they don't land on top of one.
    LaunchedEffect(vm.undoOffer) {
        val offer = vm.undoOffer ?: return@LaunchedEffect
        // Never held for ever by an effect that got stuck.
        kotlinx.coroutines.withTimeoutOrNull(10_000) { androidx.compose.runtime.snapshotFlow { !vm.fxPlaying }.first { it } }
        val r = snackbar.showSnackbar(offer, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Long)
        vm.undoOffer = null
        if (r == SnackbarResult.ActionPerformed) vm.undoDelete()
    }
    LaunchedEffect(vm.message) {
        vm.message?.let {
            kotlinx.coroutines.withTimeoutOrNull(10_000) { androidx.compose.runtime.snapshotFlow { !vm.fxPlaying }.first { idle -> idle } }
            // A beat after it ends, so the message doesn't arrive on the effect's last frame.
            kotlinx.coroutines.delay(150)
            snackbar.showSnackbar(it, withDismissAction = true); vm.message = null
        }
    }

    // A game that isn't a camera: its border, its save.
    var gameRestore by remember { mutableStateOf<Pair<String, android.net.Uri>?>(null) }
    val pickGameSave = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> val g = vm.gameOffer; vm.gameOffer = null; if (uri != null && g != null) gameRestore = g.title to uri }
    vm.gameOffer?.let { game ->
        AppDialog(onDismissRequest = { vm.gameOffer = null }, title = { Text(game.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (game.saveSize > 0) "Not a camera. ${if (game.saveSize < 1024) "${game.saveSize} byte" else "${game.saveSize / 1024} KB"} save." else "Not a camera.")
                    if (game.border) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.gameOffer = null; vm.readBorder() }) { Text("Get the border") }
                    if (game.saveSize > 0) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { pickGameSave.launch(arrayOf("*/*")) }) { Text("Put a backup on it…") }
                }
            },
            confirmButton = { if (game.saveSize > 0) AppButton(shape = btnShape(), onClick = { vm.gameOffer = null; vm.backUpGame() }) { Text("Back up save") } },
            dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.gameOffer = null }) { Text("Close") } })
    }
    gameRestore?.let { (title, uri) ->
        AppDialog(onDismissRequest = { gameRestore = null }, title = { Text("Write over $title's save?") },
            text = { Text("The save on it is copied first.") },
            confirmButton = { AppButton(shape = btnShape(), onClick = { gameRestore = null; vm.restoreGame(uri) }) { Text("Write") } },
            dismissButton = { AppTextButton(shape = btnShape(), onClick = { gameRestore = null }) { Text("Cancel") } })
    }

    val pickCard = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let { t -> vm.useStereoTree(t) } }
    val navActions = listOf(
        NavAction("Open a backup…", Icons.Default.FolderOpen) { vm.openFrom = vm.menuButton; openSav.launch(arrayOf("*/*")) },
        NavAction("Back up cartridge", Icons.Default.SaveAlt, enabled = vm.save != null) { vm.exportSav() },
        NavAction("Print all photos…", Icons.Default.Print, enabled = vm.save != null) { printing = vm.bulkPhotos() },
        NavAction("Copy all to the library", Icons.Default.LibraryAdd, enabled = vm.save != null && !vm.partial) { vm.addToLibrary(vm.bulkPhotos()) },
        // Read, keep everything in the library, free the camera: back to shooting in seconds.
        NavAction("Move all to the library", Icons.Default.MoveToInbox, enabled = vm.readerPresent && vm.busy == null) { askNotify { vm.quickDump() } },
    ) + listOfNotNull(
        // An SD card opens on the Cartridge page like a cartridge: 3D photos, games, LSDj.
        NavAction(if (vm.sdOpen) "Close SD card" else "Open SD card…", Icons.Default.SdCard) {
            when { vm.sdOpen -> vm.sdOpen = false; vm.stereoTree == null -> pickCard.launch(null); else -> vm.openCard() } },
    )
    NavShell(vm, navOpen, { navOpen = it }, page, { go(it, tapped = true) }, navActions) {
    Box(Modifier.fillMaxSize()) {
    // The Library, its 3D photos and an SD card: one screen.
    val shelfScreen: @Composable (Shelf) -> Unit = { s ->
            LibraryScreen(vm, onMenu = { navOpen = true }, onPrint = { printing = it }, onCombine = { combining = Combine(it) }, onRemove = { if (vm.binHours == 0) confirm = ConfirmAction.Forget(it) else vm.removeFromLibrary(it) },
                onRecover = { vm.recoverPhotos(it) }, onForget = { confirm = ConfirmAction.Forget(it) },
                shove = { i -> shove(centers[i]) }, onPlaced = { i, o -> centers.place(i, o) },
                onPut = { vm.forCartridge(it).let { l -> confirm = ConfirmAction.PutOnCamera(l, vm.putOverwrites(l.size), colors = it.any { p -> p.color != null }) } }, onOpen = { viewing = it }, shelf = s, onDelete = { confirm = ConfirmAction.DeleteMany(it) })
    }
    when (page) {
    Page.SETTINGS -> {
        BackHandler { back() }
        SettingsScreen(
            vm, centers = centers, onMenu = { navOpen = true },
            onEditColor = { editColor = it },
            onPrinters = { managePrinters = true }, onConfirm = { confirm = it }, onWriteSav = { restoreSav.launch(arrayOf("*/*")) },
        )
    }
    Page.LIBRARY -> {
        BackHandler { vm.sfx(Sfx.CLOSE); back() }
        shelfScreen(Shelf.PHOTOS)
    }
    Page.FRAMES -> {
        BackHandler { vm.sfx(Sfx.CLOSE); back() }
        FramesScreen(vm, onMenu = { navOpen = true }, onEditBorder = { editBorder = true })
    }
    Page.CAMERA -> {
        BackHandler { vm.sfx(Sfx.CLOSE); back() }
        CameraScreen(vm, onMenu = { navOpen = true })
    }
    Page.STEREO -> {
        BackHandler { vm.sfx(Sfx.CLOSE); vm.wantPage = Page.LIBRARY }
        shelfScreen(Shelf.THREE_D)
    }
    Page.SONGS -> {
        BackHandler { vm.sfx(Sfx.CLOSE); back() }
        SongsScreen(vm, onMenu = { navOpen = true })
    }
    // An SD card opened works like a cartridge, so it's shown on this page; a reader plugged in takes it back.
    Page.ALBUM -> if (vm.sdOpen) {
        LaunchedEffect(vm.readerPresent) { if (vm.readerPresent) vm.sdOpen = false }
        BackHandler { vm.sfx(Sfx.CLOSE); vm.sdOpen = false }
        shelfScreen(Shelf.CARD)
    } else Scaffold(
        bottomBar = {
            val save = vm.save
            if (save != null && picked.isNotEmpty() && vm.live == null) {
                val shown = vm.cartPhotos
                val pickedLost = vm.lost.filter { it.index in picked }
                val pickedPhotos = save.photos.filter { it.index in picked } + pickedLost
                            // Selecting: the shared bar, plus the camera's own Recover / Delete.
                            val every = (shown.filter { it.slot >= 0 && !it.empty } + vm.lost).map { it.index }.toSet()
                            SelectionBar(vm, pickedPhotos, all = picked.containsAll(every), onAll = { picked = every },
                                onCancel = { picked = emptySet() }, onShare = { sharePhotos(context, scope, vm, pickedPhotos) },
                                onPrint = { printing = pickedPhotos }, onCombine = { combining = Combine(pickedPhotos) },
                                lead = {
                                    // Keep (to the library) first: deleted ones too, they're still on the cartridge until written over.
                                    val toKeep = pickedPhotos.filter { !it.empty }
                                    if (toKeep.isNotEmpty()) AppButton(shape = btnShape(), enabled = vm.busy == null,
                                        onClick = { picked = emptySet(); vm.addToLibrary(toKeep) }) { GbIcon(Icons.Default.LibraryAdd); Text("Keep") }
                                }) {
                                val onCart = pickedPhotos.filter { !vm.isLost(it) }
                                val toRecover = onCart.filter { it.deleted }
                                val toDelete = onCart.filter { !it.deleted }
                                // Into another save: a backup file, or from an open backup onto the cartridge.
                                val toCopy = pickedPhotos.filter { !it.empty }
                                if (toCopy.isNotEmpty()) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null,
                                    onClick = { copying = toCopy; picked = emptySet(); copyInto.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.SaveAlt); Text("Copy to backup…") }
                                if (toCopy.isNotEmpty() && vm.canCopyToCart) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null,
                                    onClick = { picked = emptySet(); vm.copyTo(toCopy, null) }) { GbIcon(Icons.Default.VideogameAsset); Text("Copy to cartridge") }
                                // Overwritten ones ("!"): back onto the cartridge, or off the list.
                                if (pickedLost.isNotEmpty()) AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.canEditCart,
                                    onClick = { picked = emptySet(); vm.putBack(pickedLost) }) { GbIcon(Icons.Default.Restore); Text("Put back") }
                                if (pickedLost.isNotEmpty()) AppOutlinedButton(shape = btnShape(), border = outlineBorder(),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    onClick = { picked = emptySet(); vm.forgetLost(pickedLost) }) { GbIcon(Icons.Default.Delete); Text("Remove") }
                                if (toRecover.isNotEmpty()) AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.canEditCart,
                                    onClick = { picked = emptySet(); vm.recoverPhotos(toRecover) }) {
                                    GbIcon(Icons.Default.Restore); Text(if (toDelete.isEmpty()) "Recover" else "Recover ${toRecover.size}")
                                }
                                // Deleted ones can also be wiped for good, all at once.
                                if (toRecover.isNotEmpty()) AppOutlinedButton(shape = btnShape(), enabled = vm.canEditCart,
                                    border = androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.error),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    onClick = { confirm = ConfirmAction.Forget(toRecover) }) {
                                    GbIcon(Icons.Default.DeleteForever); Text(if (toDelete.isEmpty()) "Delete forever" else "Delete ${toRecover.size} forever")
                                }
                                if (toDelete.isNotEmpty()) AppButton(shape = btnShape(), enabled = vm.canEditCart,
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                    onClick = { confirm = ConfirmAction.DeleteMany(toDelete) }) {
                                    GbIcon(Icons.Default.Delete); Text(if (toRecover.isEmpty()) "Delete" else "Delete ${toDelete.size}")
                                }
                            }
            }
        },
        topBar = {
            TopAppBar(
                title = { BarTitle(vm, Page.ALBUM.label) },
                modifier = Modifier.gridCover().barEdge(),
                colors = gbBarColors(vm.gbTheme),
                navigationIcon = { if (!vm.menuRight) NavButton(vm) { navOpen = true } },
                actions = { if (vm.menuRight) NavButton(vm) { navOpen = true } },
            )
        },
    ) { pad ->
        val save = vm.save
        // Deleted photos wiped for good are blank, so they aren't shown at all.
        // Deleted photos only once the whole save is in.
        val shown = vm.cartPhotos; val places = vm.cartPlaces
        val grid = rememberLazyGridState(); val held = remember { mutableStateOf<Int?>(null) }
        if (vm.live == null) KeepReady(grid, shown, vm.palette)
        TileGrid(vm, grid, held,
                vm.live?.let { l -> List(l.count) { "live$it" to it } } ?: (places.mapNotNull { (slot, p) -> p?.takeIf { it.slot >= 0 && !it.empty }?.let { "slot$slot" to it.index } } + vm.lost.map { "lost${it.index}" to it.index }),
                picked, { picked = it }, pad.calculateTopPadding(), pad.calculateBottomPadding(), Modifier.fillMaxSize()) {
            update.newer?.takeIf { !updateLater }?.let { r ->
                item(span = { GridItemSpan(maxLineSpan) }) { UpdateCard(vm, r, update.progress, onUpdate = updater::install, onLater = { updateLater = true }) }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { ReaderCard(vm, onOpenBackup = { openSav.launch(arrayOf("*/*")) }, onSdCard = { if (vm.stereoTree == null) pickCard.launch(null) else vm.openCard() }) }

            val live = vm.live
            if (live != null) {
                // Laid out exactly like the finished album's header, so nothing moves when the photos are in.
                item(span = { GridItemSpan(maxLineSpan) }) {
                    PhotosHeader(null, (if (picked.isNotEmpty()) "${picked.size} selected · " else "") + "${live.photos.size} of ${live.count} photos in…",
                        null, null, null, showDeleted = vm.showDeleted)
                }
                // Every square works from the start: open one before it's read and the viewer waits for it; hold to select.
                items(live.count, key = { "live$it" }) { i ->
                    LiveThumb(i, live.photos[i], vm.palette, vm.effectFor(i), vm::loadSound, picked = i in picked,
                        onLongClick = { vm.sfx(Sfx.CLICK); held.value = i; picked = picked + i }) {
                        when {
                            picked.isNotEmpty() -> { vm.sfx(Sfx.CLICK); picked = picked.toggled(i) }
                            live.photos[i] != null -> { vm.sfx(Sfx.OPEN); entering = false; viewing = live.photos[i] }
                            else -> { vm.sfx(Sfx.OPEN); waiting = i }
                        }
                    }
                }
            } else if (save != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        run {
                            val ready = vm.busy == null
                            val sets by produceState(emptyList<List<CameraSave.Photo>>(), save, vm.findSets, vm.partial, vm.library.size) {
                                value = if (vm.findSets && !vm.partial) withContext(Dispatchers.Default) { vm.colorSets(save) } else emptyList()
                            }
                            val brackets by produceState(emptyList<List<CameraSave.Photo>>(), save, sets, vm.library.size) {
                                value = if (vm.findSets && !vm.partial) withContext(Dispatchers.Default) { vm.hdrSets(save, sets) } else emptyList()
                            }
                            PhotosHeader(null, if (vm.partial) "${save.activeCount} of 30 photos · reading the rest…" else "${save.activeCount} of 30 photos · ${vm.saveSource}",
                                onSaveAll = if (ready) ({ vm.askSaveAll() }) else null,
                                onShareAll = if (ready) ({ sharePhotos(context, scope, vm, vm.bulkPhotos()); Unit }) else null,
                                showDeleted = vm.showDeletedOn, onShowDeleted = if (vm.partial) null else ({ vm.toggleShowDeleted() }),
                                // As in the Library: with nothing to save or hold, no Save all / Share all or hint.
                                showAll = shown.isNotEmpty(), hint = if (shown.isEmpty()) "" else null,
                                sets = sets.map { l -> l.first().title.removePrefix("Photo ") + "–" + l.last().title.removePrefix("Photo ") to { vm.sfx(Sfx.OPEN); combining = Combine(l) } } +
                                    brackets.map { l -> "HDR set " + l.first().title.removePrefix("Photo ") + "–" + l.last().title.removePrefix("Photo ") to { vm.sfx(Sfx.OPEN); vm.mergeStart = Merge.Mode.HDR; vm.merging = l } })
                            // An opened backup that was edited: write it back.
                            if (vm.backupChanged) AppButton(shape = btnShape(), enabled = vm.busy == null, onClick = { vm.saveBackup() }) {
                                GbIcon(Icons.Default.SaveAlt); Text("Save backup")
                            }
                        }
                    }
                }
                if (shown.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyNote(vm, "No photos on the cartridge.")
                    }
                }
                items(places, key = { "slot${it.first}" }) { (_, photo) ->
                    val p = photo ?: return@items EmptyPlace()
                    // Holding works without the reader (Save, Share, Print, Keep); the cartridge's own actions say if they can't.
                    val canPick = p.slot >= 0 && !p.empty && vm.busy == null
                    GridThumb(vm, p, picked = p.index in picked, shove = { shove(centers[p.index]) }, onPlaced = { centers.place(p.index, it) },
                        onLongClick = if (canPick) ({ vm.sfx(Sfx.CLICK); held.value = p.index; picked = picked + p.index }) else null) {
                        when {
                            picked.isEmpty() -> { vm.sfx(Sfx.OPEN); viewing = p }
                            canPick -> { vm.sfx(Sfx.CLICK); picked = picked.toggled(p.index) }
                        }
                    }
                }
                // Player look: the free slots as empty glass blocks, so the page always shows the cartridge's 30.
                if (vm.playerLook && !vm.partial && places.isNotEmpty()) items(maxOf(0, 30 - places.size), key = { "free$it" }) { i -> with(PlayerLook) { EmptyCube(100 + i) } }
                // Written over since the last read: still here (with a "!") until they're kept, put back or time out.
                if (!vm.partial) items(vm.lost, key = { "lost${it.index}" }) { p ->
                    GridThumb(vm, p, picked = p.index in picked, shove = { shove(centers[p.index]) }, onPlaced = { centers.place(p.index, it) },
                        onLongClick = { vm.sfx(Sfx.CLICK); held.value = p.index; picked = picked + p.index }) {
                        if (picked.isEmpty()) { vm.sfx(Sfx.OPEN); viewing = p } else { vm.sfx(Sfx.CLICK); picked = picked.toggled(p.index) }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); viewing = save.gameFace }) { Text("Game Face") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.OPEN); viewing = save.lastSeen }) { Text("Last Seen Image") }
                    }
                }
            }
        }
    }
    }
    vm.saveAsk?.let { list -> SaveAllDialog(vm, list, onChangeLook = { p -> vm.saveAsk = null; viewing = p }) }
    // Gone to the Library while something was on its way there: the rest plays from that side.
    LaunchedEffect(page) { vm.shownPage = page; vm.libraryPage(page == Page.LIBRARY); vm.onFramesPage = page == Page.FRAMES; if (page != Page.ALBUM) vm.letGo() }
    // Super draws its effects as a paint program does: outlined, with a hard shadow.
    Box(Modifier.fillMaxSize().paintInk(LocalSuper.current?.kind == IntroStyle.SGB, (LocalScreenGrid.current?.cellPx ?: vm.gridCell).toFloat())) {
        SendOverlay(vm, centers)
        CombineOverlay(vm, centers)
        ArrivalOverlay(vm, centers, onLibrary = page == Page.LIBRARY && !navOpen)
        SaveOverlay(vm, inside = false, centers)
        PrintOverlay(vm)
        ShotOverlay(vm)
        ExtraOverlay(vm)
        FramesOutOverlay(vm, inside = false)
        WipeOverlay(vm, centers)
        SplitOverlay(vm, centers)
        androidx.compose.runtime.SideEffect { vm.tileAt = { centers[it] } }
        FlyInOverlay(vm)
        ParcelOverlay(vm)
    }
    PlugLight(vm)
    // Plain look: no send animations, so a thin bar under the top bar shows a cartridge or print job is running
    // (the Cartridge page's card has its own).
    if (!vm.gbMode && vm.busy != null && page != Page.ALBUM) {
        val p = vm.progress
        Box(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp).fillMaxWidth()) {
            PxProgress(p)
        }
    }
    // One place for messages, whichever page is showing.
    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) { androidx.compose.runtime.key(it) { Box(Modifier.popOpen(quiet = true)) { AppSnackbar(it) } } }
    }
    }

    // The photo being waited for: once it's off the cart the viewer shows it, playing it in.
    waiting?.let { i ->
        val got = vm.live?.photos?.get(i) ?: vm.save?.photos?.firstOrNull { it.index == i }
        LaunchedEffect(got) { if (got != null) { entering = true; viewing = got; waiting = null } }
        if (got == null && vm.live == null && vm.busy == null) LaunchedEffect(Unit) { waiting = null }
    }
    val open = viewing
    if (open != null || waiting != null) {
        // Swipes go through the photos in the order the album shows them.
        val around = when {
            open == null -> emptyList()
            open.stereo != null -> if (open.inLibrary) vm.stereoShown else vm.cardPhotos
            open.inLibrary -> vm.libraryPhotos
            open.index >= 30 -> listOf(open)
            else -> vm.live?.let { l -> l.photos.values.sortedBy { q -> q.index } } ?: vm.cartPhotos
        }
        PhotoDialog(vm, open, around, waitingTitle = "Photo %02d".format((waiting ?: 0) + 1), entrance = entering,
            onGo = { n -> entering = false; viewing = n }, onPrint = { open?.let { printing = listOf(it) } }, onEditBorder = { editBorder = true },
            onRecover = { viewing = null; open?.let { vm.recoverPhoto(it) } },
            onForget = { open?.let { confirm = ConfirmAction.Forget(listOf(it)) }; viewing = null },
            onDelete = { open?.let { confirm = ConfirmAction.DeleteOne(it) } },
            onUnkeep = { open?.let { if (vm.binHours == 0) confirm = ConfirmAction.Forget(listOf(it)) else vm.removeFromLibrary(listOf(it)) }; viewing = null },
            onPut = { open?.let { o -> vm.forCartridge(listOf(o)).let { l -> confirm = ConfirmAction.PutOnCamera(l, vm.putOverwrites(l.size), colors = o.color != null) } } },
            onColors = { open?.let { p -> vm.libraryItem(p)?.let { item -> item.color?.let { c -> combining = Combine.edit(item.id, c) } } } }) { vm.sfx(Sfx.CLOSE); viewing = null; waiting = null; entering = false }
    }
    // No printer yet: go straight to finding one; once one is added the print dialog takes over.
    printing?.let { list ->
        if (vm.printers.isEmpty()) PrintersDialog(vm) { if (vm.printers.isEmpty()) printing = null }
        // Printing from the viewer closes it too, back to the photos.
        else PrintDialog(vm, list, onManage = { managePrinters = true }, onPrinted = { viewing = null; vm.pickDone++ }) { printing = null }
    }
    if (managePrinters) PrintersDialog(vm) { managePrinters = false }
    // From the viewer it shows the photo being viewed; from Settings, the first photo.
    if (editBorder) BorderEditor(vm, viewing?.takeIf { it.index != CameraSave.LAST_SEEN }) { editBorder = false }
    vm.converting?.let { src -> ConvertDialog(vm, src) }
    combining?.let { job -> CombineDialog(vm, job) { combining = null } }
    vm.merging?.let { MergeDialog(vm, it) { vm.merging = null; vm.mergeEditing = null; vm.mergeStart = null } }
    vm.drawing?.let { DrawDialog(vm, it) { vm.drawing = null } }
    // The Camera page's three filter shots open the same dialog.
    // A library photo open in the viewer follows its entry: new colours after an edit, closed once it's gone.
    LaunchedEffect(vm.library) { viewing?.let { v -> if (v.inLibrary) viewing = vm.libraryPhotos.firstOrNull { it.stem == v.stem } } }
    LaunchedEffect(vm.combineRequest) { vm.combineRequest?.let { combining = Combine(it, fresh = true); vm.combineRequest = null } }
    editColor?.let { slot -> ColorDialog(vm.palette.colors[slot], onDismiss = { editColor = null }) { vm.setCustomColor(slot, it); editColor = null } }
    var eraseBackup by remember { mutableStateOf(true) }
    confirm?.let { action ->
        // Its own warning tone, so a confirmation that changes the camera never sounds like an ordinary tap.
        LaunchedEffect(action) { vm.sfx(Sfx.WARNING) }
            val take: () -> Unit = {
                confirm = null
                // Done once it's said yes to, on every page alike (the shelves' selection too, where a deleted photo
                // can stay in the list, marked: the SD card's since its bin).
                picked = emptySet(); vm.selectionDone++
                when (action) {
                    is ConfirmAction.DeleteOne -> { viewing = null; vm.deletePhoto(action.photo) }
                    is ConfirmAction.DeleteMany -> vm.deletePhotos(action.photos)
                    ConfirmAction.EraseAll -> vm.eraseEverything(eraseBackup)
                    is ConfirmAction.Forget -> vm.forgetPhotos(action.photos)
                    is ConfirmAction.Restore -> vm.restoreSave(action.uri)
                    is ConfirmAction.PutOnCamera -> { viewing = null; vm.putOnCamera(action.photos) }
                }
            }
        AppDialog(
            onDismissRequest = { confirm = null },
            icon = if (LocalGbLook.current) null else ({ Icon(Icons.Default.Warning, null) }),
            title = { Text(action.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(action.text)
                    if (action == ConfirmAction.EraseAll) CheckRow(eraseBackup, { eraseBackup = !eraseBackup }, "Save a backup to Download/GBCam first")
                }
            },
            confirmButton = {
                // A careful one swaps them: the big button keeps you safe, the step is the small red one.
                if (action.careful) AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); confirm = null }) { Text("Cancel") }
                else AppButton(shape = btnShape(), onClick = take, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(action.button) }
            },
            dismissButton = {
                if (action.careful) AppTextButton(shape = btnShape(), onClick = take,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(action.button) }
                else AppTextButton(shape = btnShape(), onClick = { confirm = null }) { Text("Cancel") }
            },
        )
    }
}

/**
 * A step that asks first. [careful]: one that can't be taken back later, unlike its look-alikes (an SD card's photos
 * go at once, while a cartridge's are only marked deleted; owner): Cancel is the big button and the step the small one.
 */
/** Photos on the SD card (not kept in GBCam): deleting them takes them off the card at once. */
private fun List<CameraSave.Photo>.onCard() = any { it.stereo != null && !it.inLibrary }
/** What deleting off the card does: into the bin for its time (Settings), or gone at once with the bin on Instant. */
private val CARD_GONE get() = when (Library.binHours) {
    0 -> "Unlike the cartridge, the SD card doesn't mark them as deleted: they're gone at once. Undo only works right after."
    -1 -> "Off the card now. GBCam keeps them in the bin to recover."
    else -> "Off the card now. GBCam keeps them for ${binLabel(Library.binHours)} to recover."
}

internal sealed class ConfirmAction(val title: String, val text: String, val button: String, val careful: Boolean = false) {
    class DeleteMany(val photos: List<CameraSave.Photo>) : ConfirmAction(
        (if (photos.size == 1) "Delete ${photos[0].title}" else "Delete ${photos.size} photos") + (if (photos.onCard()) " from the SD card?" else "?"),
        if (photos.onCard()) CARD_GONE else "You can undo it right after.",
        "Delete", careful = photos.onCard() && Library.binHours == 0,
    )
    class DeleteOne(val photo: CameraSave.Photo) : ConfirmAction(
        "Delete ${photo.title}" + (if (listOf(photo).onCard()) " from the SD card?" else "?"),
        if (listOf(photo).onCard()) CARD_GONE else "Removed from the cartridge.",
        "Delete", careful = listOf(photo).onCard() && Library.binHours == 0,
    )
    data object EraseAll : ConfirmAction(
        "Erase all save data?",
        "Photos, Game Face, settings, scores.",
        "Erase everything",
    )
    class PutOnCamera(val photos: List<CameraSave.Photo>, overwrites: Int, colors: Boolean = false) : ConfirmAction(
        if (photos.size == 1) "Put it on the cartridge?" else "Put ${photos.size} photos on the cartridge?",
        (if (colors) "Colors go on as their filter shots. " else "") +
        (if (photos.size == 1) "Goes into a free spot." else "They go into free spots.") +
            when (overwrites) { 0 -> ""; 1 -> " One deleted photo is written over for good."
                else -> " $overwrites deleted photos are written over for good." },
        "Put on cartridge",
    )
    class Forget(val photos: List<CameraSave.Photo>) : ConfirmAction(
        if (photos.size == 1) "Delete ${photos[0].title} forever?" else "Delete ${photos.size} photos forever?",
        if (photos.size == 1) "Can't be recovered after this."
        else "Can't be recovered after this.",
        "Delete forever",
    )
    class Restore(val uri: android.net.Uri) : ConfirmAction(
        "Restore this backup?",
        "Replaces what's on the cartridge. The current save is backed up first.",
        "Write",
    )
}


/** A Game Boy cartridge in 8 × 8 blocks: body (#), label (o). */
private val CART = listOf("#######.", "#.....##", "#.oooo.#", "#.oooo.#", "#.oooo.#", "#......#", "#......#", "########")

@Composable
internal fun ReaderCard(vm: CamViewModel, onOpenBackup: () -> Unit, onSdCard: () -> Unit, present: Boolean = vm.readerPresent, cartIn: Boolean? = vm.cartIn) {
    val gb = LocalGbLook.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val cell = LocalScreenGrid.current?.cellPx?.toFloat() ?: with(density) { 3.dp.toPx() }
    // The reader comes in from below (where the cable is): the card is bumped up. Once a camera cartridge is found in
    // it, the cartridge drops in from the top of the card and the card bumps down as it lands. Pulled out: a bump
    // down and the cartridge flies back out the top. Plug-in effect Off: no bumps, the cartridge just shows.
    val moves = vm.plugLook != PlugLook.OFF
    val cartShown = present && cartIn == true
    val slide = remember { androidx.compose.animation.core.Animatable(if (cartShown) 1f else 0f) }
    val bump = remember { androidx.compose.animation.core.Animatable(0f) }
    var seenReader by remember { mutableStateOf(present) }
    var seenCart by remember { mutableStateOf(cartShown) }
    var holdBar by remember { mutableStateOf(false) }
    val kick = with(density) { 6.dp.toPx() }
    val springy = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.3f, stiffness = 500f)
    LaunchedEffect(present) {
        if (present == seenReader) return@LaunchedEffect
        seenReader = present
        if (!moves) return@LaunchedEffect
        if (present) launch { holdBar = true; kotlinx.coroutines.delay(550); holdBar = false }
        if (present) {
            // With an effect over the screen, its own sound plays instead.
            if (!(vm.gbMode && vm.plugLook.overlay)) vm.sfx(Sfx.DETECTED)
            bump.snapTo(-kick); bump.animateTo(0f, springy)
        }
        else { bump.snapTo(kick); bump.animateTo(0f, springy) }
    }
    LaunchedEffect(cartShown) {
        if (cartShown == seenCart) return@LaunchedEffect
        seenCart = cartShown
        if (!moves) { slide.snapTo(if (cartShown) 1f else 0f); return@LaunchedEffect }
        if (cartShown) {
            slide.animateTo(1f, androidx.compose.animation.core.tween(280, easing = androidx.compose.animation.core.FastOutLinearInEasing))
            vm.sfx(Sfx.LAND)
            bump.snapTo(kick)
            bump.animateTo(0f, springy)
        } else {
            vm.sfx(Sfx.SWISH)
            slide.animateTo(0f, androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.LinearOutSlowInEasing))
        }
    }
    // GB mode moves in whole grid cells.
    fun snap(px: Float) = if (gb) kotlin.math.round(px / cell) * cell else px
    val lit by androidx.compose.animation.animateColorAsState(
        if (present && cartIn != false) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, label = "lit")
    val litText by androidx.compose.animation.animateColorAsState(
        if (present && cartIn != false) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, label = "litText")
    AppCard(Modifier.fillMaxWidth().graphicsLayer { translationY = snap(bump.value) }) {
        Box(Modifier.fillMaxWidth().clipToBounds()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(pxCircle()).background(if (present) Color(0xFF4CAF50) else Color(0xFF9E9E9E)))
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        present && cartIn == false -> "Put the camera cartridge in"
                        present -> vm.readerLabel ?: "GBxCart RW connected"
                        vm.backupOpen && vm.save != null -> "A backup is open"
                        else -> "Plug in a GBxCart RW with the cartridge"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            // Same height busy or not, so the album below never jumps when a read starts or ends. Just plugged in,
            // the lit button stays a moment for the bump, then the read's bar takes over.
            val busy = vm.busy?.takeIf { !holdBar }
            Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
                if (busy != null) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(busy, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    PxProgress(vm.progress)
                } else if (!present) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Nothing to read yet: what else there is to do.
                    var at by remember { mutableStateOf(Offset.Zero) }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.openFrom = at; onOpenBackup() },
                        modifier = Modifier.weight(1.65f).height(52.dp).onGloballyPositioned { at = it.boundsInRoot().center },
                        contentPadding = PaddingValues(horizontal = 8.dp)) {
                        GbIcon(Icons.Default.FolderOpen); Text("Open a backup…", maxLines = 1)
                    }
                    // An SD card opens here like a cartridge: 3D photos, games, LSDj (Library is in the menu).
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); onSdCard() }, modifier = Modifier.weight(1f).height(52.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)) {
                        GbIcon(Icons.Default.SdCard); Text("SD card", maxLines = 1)
                    }
                } else AppButton(shape = btnShape(), onClick = { vm.readCamera() }, modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = lit, contentColor = litText)) {
                    GbIcon(Icons.Default.Download); Text("Read cartridge")
                }
            }
        }
        // The cartridge, top right; above the card (cut off) while nothing's plugged in.
        val body = MaterialTheme.colorScheme.onSurface
        val label = MaterialTheme.colorScheme.primary
        val size = with(density) { (cell * 8).toDp() }
        Box(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 16.dp).size(size).graphicsLayer {
            translationY = snap(-(1f - slide.value) * (size.toPx() + 12.dp.toPx() + 10.dp.toPx()))
        }) {
            if (gb) androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
                CART.forEachIndexed { y, row -> row.forEachIndexed { x, c ->
                    if (c != '.') drawRect(if (c == 'o') label else body, Offset(x * cell, y * cell), androidx.compose.ui.geometry.Size(cell, cell))
                } }
            } else Icon(Icons.Default.SdCard, null, Modifier.matchParentSize(), tint = body)
        }
        }
    }
}

/** The order a recovered photo's patches come up in ([ReviveLook.DEVELOP]). */
private val PATCHES = (0 until 224).shuffled(kotlin.random.Random(5))

/** Where a tile is, or that it's gone (unspecified). */
internal fun MutableMap<Int, Offset>.place(index: Int, at: Offset) { if (at.isSpecified) put(index, at) else remove(index) }

/** Player, Shredder: when piece [k] of the block shakes loose, bottom rows first (0..1 of the effect). */
private fun crumbleAt(k: Int): Float { val x = k % FlyIn.COLS; val y = k / FlyIn.COLS; return 0.02f + 0.5f * (FlyIn.ROWS - 1 - y) / (FlyIn.ROWS - 1f) + 0.08f * ((x * 37 + y * 11) % 7) / 7f }
/** Player, Develop: when piece [k] has settled in its place. */
private fun settleAt(k: Int) = 0.3f + 0.62f * ((k * 29 + 7) % FlyIn.N) / FlyIn.N

@Composable
private fun Thumb(p: CameraSave.Photo, palette: Palette, exploding: Boolean = false, out: DeleteLook = DeleteLook.STAMP, back: ReviveLook = ReviveLook.GLOW, stayInPlace: Boolean = false,
                  /** Not sent away or wiped: something to see here. */
                  there: Boolean = true,
                  /** Also on the other side: kept in the library (a cartridge photo), or on the cartridge (a library photo). */
                  elsewhere: Boolean = false,
                  shove: () -> Offset = { Offset.Zero }, onPlaced: (Offset) -> Unit = {}, explodeDelay: Long = 0, reviving: Boolean = false, picked: Boolean = false, onLongClick: (() -> Unit)? = null,
                  /** Player: in its glass block ([PlayerLook.cube]), which moves, breaks and comes [near] as a whole. */
                  cubed: Boolean = false, near: () -> Float = { 0f },
                  /** 3DS: in its print frame ([CtrControls.print]), which hops, jolts and drops with the picture. */
                  framed: Boolean = false,
                  /** A 3D photo's own picture (both eyes when its tile wiggles), instead of drawing [p]'s pixels. */
                  pictures: List<androidx.compose.ui.graphics.ImageBitmap>? = null, onClick: () -> Unit) {
    val stamp = out == DeleteLook.STAMP
    // An animation plays its frames; a 3D photo's eyes take turns.
    val bmps = pictures ?: remember(p.pixels, p.color, p.parts, palette) { p.stills.map { Thumbs.of(it, palette) } }
    var frameAt by remember(p) { mutableStateOf(0) }
    if (bmps.size > 1) LaunchedEffect(p, bmps.size) { while (true) { kotlinx.coroutines.delay((if (p.stereo != null) Wiggle.ms else p.frameMs).coerceAtLeast(60).toLong()); frameAt = (frameAt + 1) % bmps.size } }
    val bmp = bmps[frameAt % bmps.size]
    val gb = LocalGbLook.current; val printed = LocalCtrLook.current
    // The print frame's edge (CtrControls.print's padding): the tile's own size is the picture inside it.
    val frameInset = if (framed) with(androidx.compose.ui.platform.LocalDensity.current) { 4.dp.roundToPx() } else 0
    val light = Color(0xFF000000 or palette.colors[0].toLong()); val dark = Color(0xFF000000 or palette.colors[3].toLong())
    // Explosion: a quick shake, then the picture flashes, shrinks away and bursts into palette-coloured pixels.
    val boom = remember(p.index) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(exploding) {
        if (exploding) { kotlinx.coroutines.delay(explodeDelay); boom.animateTo(1f, androidx.compose.animation.core.tween(out.ms.toInt() - 50, easing = androidx.compose.animation.core.LinearEasing)) }
        else boom.snapTo(0f)
    }
    val t = boom.value
    // Recovery: a beam of light, the picture fading in from white, and sparkles drifting up.
    val glow = remember(p.index) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(reviving) {
        if (reviving) { glow.snapTo(0f); glow.animateTo(1f, androidx.compose.animation.core.tween(back.ms.toInt().coerceAtLeast(1), easing = androidx.compose.animation.core.LinearEasing)) }
        else glow.snapTo(0f)
    }
    val g = glow.value
    val broken by remember(boom, glow, out, back, cubed) { androidx.compose.runtime.derivedStateOf { cubed && (out == DeleteLook.SHRED && boom.value > 0f || out == DeleteLook.EXPLODE && boom.value >= 0.3f ||
        back == ReviveLook.DEVELOP && glow.value > 0f && glow.value < 1f) } }
    val shards = remember(p.index) {
        val r = java.util.Random(p.index * 7919L)
        List(28) { floatArrayOf(r.nextFloat() * 6.283f, 0.5f + r.nextFloat(), r.nextInt(4).toFloat(), 0.5f + r.nextFloat()) }
    }
    // Told where it is (its real middle, also when it's half scrolled away), and when it's gone.
    val placed = androidx.compose.runtime.rememberUpdatedState(onPlaced)
    var at by remember { mutableStateOf(Offset.Unspecified) }
    // Player: where in this tile the photo shows inside its block, for the pieces it breaks into or is built from.
    val spot = remember { arrayOf(androidx.compose.ui.geometry.Rect.Zero) }
    androidx.compose.runtime.DisposableEffect(p.index) { val tell = placed.value; if (at.isSpecified) tell(at); onDispose { tell(Offset.Unspecified) } }
    Box(Modifier
        .onGloballyPositioned { at = it.localToRoot(Offset(it.size.width / 2f, it.size.height / 2f)); onPlaced(at)
            if (cubed) { val o = it.localToRoot(Offset.Zero); spot[0] = PlayerLook.photoSpot(androidx.compose.ui.geometry.Rect(o, it.size.toSize()), it.findRootCoordinates().size.toSize()).translate(-o) }
            TileSize.px = it.size.width - 2 * frameInset }
        .graphicsLayer {
            shove().let { translationX = it.x; translationY = it.y }
            // Recovering: it lifts off, floats with a gentle bob while it heals, then settles back down.
            if (g > 0f && g < 1f && back == ReviveLook.GLOW) {
                val rise = kotlin.math.sin((g / 0.25f).coerceAtMost(1f) * Math.PI.toFloat() / 2)
                val settle = ((g - 0.8f) / 0.2f).coerceIn(0f, 1f)
                val lift = rise * (1f - settle * settle)
                translationY += -lift * size.height * 0.14f + kotlin.math.sin(g * 14f) * 2.5f * lift
                shadowElevation = 18f * lift
            }
            if (stamp) {
                // Stamped: the X slams in (a little squash on impact); then, unless deleted photos are shown, it drops away.
                // The moment the X lands the photo is slammed flat and kicked, then wobbles back.
                if (t >= 0.35f) {
                    val dt = (t - 0.35f) * EXPLODE_MS / 1000f
                    val hitK = kotlin.math.exp(-dt * 12f) * kotlin.math.cos(dt * 45f)
                    // A jolt down and back, without squashing (squashing would stretch the pixels unevenly).
                    translationY += 6f * density * hitK
                }
                if (!stayInPlace) {
                    val drop = ((t - 0.6f) / 0.4f).coerceIn(0f, 1f)
                    translationY += drop * drop * size.height * 0.5f
                    alpha = 1f - drop
                }
            } else if (out == DeleteLook.FALL && t > 0f) {
                // Works loose with a little hop, then drops off the screen, in whole photo pixels.
                val u = size.width / 128f
                val y = if (t < 0.25f) -6f * kotlin.math.sin(t / 0.25f * Math.PI.toFloat()) else ((t - 0.25f) / 0.75f).let { it * it } * 1200f
                translationY += y.roundToInt() * u
                // Player and 3DS aren't pixels: it tips over the edge and tumbles as it goes.
                if (!gb && t > 0.25f) { val q = (t - 0.25f) / 0.75f; val side = if (p.index % 2 == 0) 1f else -1f
                    rotationZ = side * 50f * q; rotationX = -80f * q; cameraDistance = 14f * density }
            } else if (out == DeleteLook.EXPLODE) {
                translationX += if (t in 0.001f..0.3f) kotlin.math.sin(t * 90f) * 6f * (1f - t / 0.3f) else 0f
            }
        }
        .then(if (!framed) Modifier else with(CtrControls) {
            // Blown up, the print goes with the picture: its frame fades as the pieces fly.
            Modifier.print(picked, film = p.frames != null, fade = { if (out == DeleteLook.EXPLODE && t > 0.3f) 1f - ((t - 0.3f) / 0.2f).coerceIn(0f, 1f) else 1f }) })
        .then(if (!cubed) Modifier else Modifier
            // What's gone of the block is drawn here as pieces on their way ([PlayerLook.BlockPart] leaves them out of the block).
            .drawWithContent {
                drawContent()
                val spotted = spot[0]; val o = spotted.topLeft; val pw = spotted.width; val ph = spotted.height
                val cols = FlyIn.COLS; val rows = FlyIn.ROWS; val cw = pw / cols; val ch = ph / rows; val tw = bmp.width / cols; val th = bmp.height / rows
                if (out == DeleteLook.EXPLODE && t >= 0.3f) {
                    // It breaks into 4 × 4 little glass blocks, each carrying its piece of the photo: thrown out, tumbling, falling, fading.
                    val q = (t - 0.3f) / 0.7f
                    for (k in 0 until 16) { val (ang, speed, _, _) = shards[k]
                        val tx = k % 4; val ty = k / 4
                        val out2 = Offset(tx - 1.5f, ty - 1.5f) * (pw * 0.18f) + Offset(kotlin.math.cos(ang), kotlin.math.sin(ang)) * (pw * 0.25f * speed)
                        val pos = o + Offset(tx * pw / 4, ty * ph / 4) + out2 * (1f - (1f - q) * (1f - q)) + Offset(0f, q * q * size.height * 0.6f)
                        val s = 1f - 0.35f * q; val bw = pw / 4 * s; val bh = ph / 4 * s
                        drawGlassBit(bmp, tx * (bmp.width / 4), ty * (bmp.height / 4), bmp.width / 4, bmp.height / 4, pos + Offset(pw / 8 - bw / 2, ph / 8 - bh / 2), bw, bh, 1f - q * q, (if (k % 2 == 0) 1f else -1f) * q * speed * 3.5f)
                    }
                } else if (out == DeleteLook.SHRED && t > 0f) {
                    // Crumbles: the block comes apart into little glass cubes that drop out from the bottom row up, each
                    // shaking loose first, then tumbling away.
                    for (k in 0 until FlyIn.N) { val tx = k % cols; val ty = k / cols
                        if (t <= crumbleAt(k)) continue
                        val q = ((t - crumbleAt(k) - 0.06f) / 0.32f).coerceIn(0f, 1f)
                        val shake = if (q == 0f) (if ((t * 90).toInt() % 2 == 0) 1f else -1f) * cw * 0.06f else 0f
                        val side = ((tx * 53 + ty * 29) % 9 - 4) / 4f
                        val pos = o + Offset(tx * cw + shake + side * cw * 0.8f * q, ty * ch + q * q * size.height * 1.3f)
                        drawGlassBit(bmp, tx * tw, ty * th, tw, th, pos, cw, ch, 1f - q * q, side * q * 3f)
                    }
                } else if (g > 0f && g < 1f && back == ReviveLook.DEVELOP) {
                    // Recovered: built out of little glass cubes, each dropping into its place and settling.
                    for (k in 0 until FlyIn.N) { val q = (g - settleAt(k)) / 0.2f + 1f
                        if (q <= 0f || q >= 1f) continue
                        val k2 = 1f + 0.6f * (1f - q) * (1f - q)
                        drawGlassBit(bmp, k % cols * tw, k / cols * th, tw, th, o + Offset(k % cols * cw + cw * (1f - k2) / 2f, k / cols * ch + ch * (1f - k2) / 2f - (1f - q) * (1f - q) * ch * 1.5f), cw * k2, ch * k2, q, (1f - q) * 2f) }
                }
            }
            .then(with(PlayerLook) { Modifier.cube(true, p.index, part = { when {
                out == DeleteLook.EXPLODE && t >= 0.3f -> PlayerLook.BlockPart(alpha = 0f)
                out == DeleteLook.SHRED && t > 0f -> PlayerLook.BlockPart(cells = { t <= crumbleAt(it) })
                // The deleted one goes first.
                g > 0f && g < 1f && back == ReviveLook.DEVELOP -> if (g < 0.1f) PlayerLook.BlockPart(alpha = 1f - g / 0.1f) else PlayerLook.BlockPart(cells = { g >= settleAt(it) }, slot = 1f - g)
                else -> null } }, near = near) }))
        .drawWithContent {
            drawContent()
            if (g > 0f && g < 1f && back == ReviveLook.DEVELOP && printed) {
                // 3DS: an instant photo developing: pale at first, the picture coming up smoothly, warm on the way.
                val e = g * g * (3f - 2f * g)
                drawRect(androidx.compose.ui.graphics.lerp(Color(0xFFF6F2EA), Color(0xFFE8D8B8), e).copy(alpha = 1f - e))
            } else if (g > 0f && g < 1f && back == ReviveLook.DEVELOP && !cubed) {
                // Blank paper first; the picture comes up in patches.
                val u = size.width / 16f; val v = size.height / 14f
                for (k in 0 until 224) { val born = PATCHES[k] / 224f * 0.75f + 0.1f
                    if (g < born) drawRect(light, Offset(k % 16 * u, k / 16 * v), androidx.compose.ui.geometry.Size(u + 0.5f, v + 0.5f))
                    else if (g < born + 0.12f) drawRect(light.copy(alpha = 0.5f), Offset(k % 16 * u, k / 16 * v), androidx.compose.ui.geometry.Size(u + 0.5f, v + 0.5f)) }
            } else if (g > 0f && g < 1f && back != ReviveLook.DEVELOP) {
                // White wash fading off the picture, a soft beam, and rising sparkles.
                drawRect(Color.White.copy(alpha = (1f - g / 0.6f).coerceIn(0f, 1f) * 0.9f))
                val beam = (if (g < 0.3f) g / 0.3f else (1f - g) / 0.7f).coerceIn(0f, 1f)
                drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFFFFF4C0).copy(alpha = 0.7f * beam), Color.Transparent)),
                    Offset(size.width * 0.2f, 0f), androidx.compose.ui.geometry.Size(size.width * 0.6f, size.height))
                shards.forEach { (ang, speed, _, sz) ->
                    val x = size.width * (0.5f + kotlin.math.cos(ang) * 0.4f)
                    val y = size.height * (1f - ((g * speed + sz * 0.3f) % 1f))
                    val a = kotlin.math.sin(g * 3.1416f) * (0.5f + 0.5f * kotlin.math.sin(g * 20f + ang * 3))
                    // Whole photo pixels on the photo's own grid.
                    val u = size.width / 128f
                    val s = u * kotlin.math.max(1, kotlin.math.round(128f / 28f * sz).toInt())
                    if (printed) { softStar(Offset(x, y), s * 1.8f, Color.White.copy(alpha = a.coerceIn(0f, 1f))); return@forEach }
                    // Player: little glass cubes rising and turning.
                    if (cubed) { drawGlassCube(null, 0, 0, 0, 0, Offset(x, y), s * 1.6f, s * 1.6f, g * 5f + ang, g * 4f - ang, a.coerceIn(0f, 1f), glass = 0.8f); return@forEach }
                    drawRect(Color.White.copy(alpha = a.coerceIn(0f, 1f)), Offset(kotlin.math.floor((x - s / 2) / u) * u, kotlin.math.floor((y - s / 2) / u) * u), androidx.compose.ui.geometry.Size(s, s))
                }
            }
            if (t > 0f && stamp) {
                // A pixel X drops in from above, a whole photo pixel at a time, and slams down; the photo darkens.
                val k = (t / 0.35f).coerceIn(0f, 1f)
                if (t >= 0.35f) drawRect(Color.Black.copy(alpha = ((t - 0.35f) / 0.2f).coerceIn(0f, 1f) * DELETED_DIM))
                if (cubed) amberCross(-(1f - k) * (1f - k) * 12f, k) else if (printed) softCross(k * (2f - k)) else pixelX(light, dark, -((1f - k) * (1f - k) * 96f).toInt())
            } else if (t > 0f && out == DeleteLook.EXPLODE) {
                // Flash over the picture, then shards flying out and fading.
                if (t < 0.45f) drawRect(Color.White.copy(alpha = (if (t < 0.3f) t / 0.3f else (0.45f - t) / 0.15f).coerceIn(0f, 1f) * 0.8f))
                if (t >= 0.3f && !cubed) {
                    val q = (t - 0.3f) / 0.7f
                    val c = Offset(size.width / 2, size.height / 2)
                    val u = size.width / 128f
                    shards.forEach { (ang, speed, slot, sz) ->
                        val d = q * speed * size.width * 0.75f
                        val pos = c + Offset(kotlin.math.cos(ang) * d, kotlin.math.sin(ang) * d + q * q * size.height * 0.3f)
                        // Squares of whole photo pixels, on the photo's grid.
                        val s = u * kotlin.math.max(1, kotlin.math.round(8f * sz * (1f - q * 0.5f)).toInt())
                        if (printed) { fxDot(Color(0xFF000000 or palette.colors[slot.toInt()].toLong()).copy(alpha = 1f - q), pos - Offset(s / 2, s / 2), s); return@forEach }
                        drawRect(Color(0xFF000000 or palette.colors[slot.toInt()].toLong()).copy(alpha = 1f - q),
                            Offset(kotlin.math.floor((pos.x - s / 2) / u) * u, kotlin.math.floor((pos.y - s / 2) / u) * u), androidx.compose.ui.geometry.Size(s, s))
                    }
                }
            }
        }) {
    Box(Modifier
        // Player: the whole block crumbles instead.
        .shredded(if (out == DeleteLook.SHRED && !cubed) t else 0f, dark, light)
        .drawWithContent { drawContent(); if (out == DeleteLook.POOF) drawPoof(t, androidx.compose.ui.geometry.Rect(Offset.Zero, size)) }
        .graphicsLayer {
            if (out == DeleteLook.POOF && t > 0f) {
                // Stretches up a little, is squashed flat, and is gone.
                val k = (t / POOF_AT).coerceIn(0f, 1f); transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                val squash = if (k < 0.35f) -0.5f * kotlin.math.sin(k / 0.35f * Math.PI.toFloat()) else ((k - 0.35f) / 0.65f).let { it * it }
                scaleX = 1f + 0.22f * squash; scaleY = 1f - 0.5f * squash; if (t >= POOF_AT + 0.04f) alpha = 0f
            }
        }
        .graphicsLayer { if (out == DeleteLook.EXPLODE) alpha = if (t < 0.3f) 1f else (1f - (t - 0.3f) / 0.2f).coerceIn(0f, 1f) }
        // Picked photos shrink a little, except in GB mode, where the ring and tick say it (shrinking mixes pixel sizes).
        // 3DS: its print frame says it.
        .graphicsLayer { if (picked && !gb && !printed) { scaleX = 0.86f; scaleY = 0.86f } }
        // Player look: the photo sits in its glass block, no outline of its own.
        // 3DS: square, inside its print frame (CtrControls.print).
        .then(if (LocalPlayerLook.current) Modifier.clip(RoundedCornerShape(2.dp)) else if (LocalCtrLook.current) Modifier.clipToBounds()
            else Modifier.clip(pxShape(6.dp)).border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp)))
        .combinedClickable(onLongClickLabel = onLongClick?.let { "Select" }, onLongClick = onLongClick, onClick = onClick)) {
        Image(
            bmp, p.title,
            modifier = Modifier.fillMaxWidth().aspectRatio(128f / 112f).noGrid(there && !broken)
                .drawWithContent {
                    drawContent()
                    // Deleted: darkened; in GB mode with a pixel X in the palette's lightest shade.
                    if (p.deleted) {
                        drawRect(Color.Black.copy(alpha = DELETED_DIM))
                        if (gb) pixelX(light, dark) else if (cubed) amberCross() else if (printed) softCross()
                    }
                },
            // A panorama keeps its shape; a 3D photo fills the tile, as a gallery's do.
            contentScale = if (p.stereo != null) ContentScale.Crop else if (p.width * 112 in p.height * 100..p.height * 156) ContentScale.FillBounds else ContentScale.Fit,
            filterQuality = if (p.stereo != null) FilterQuality.Medium else FilterQuality.Low,
        )
        if (p.deleted && !gb && !cubed && !printed) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color(0x99000000), pxShape(10.dp)).padding(3.dp)) {
            Icon(Icons.Default.Delete, "Deleted", Modifier.size(14.dp), tint = Color.White)
        } else if (elsewhere && !p.deleted) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color(0x99000000)).padding(3.dp)) {
            // A cartridge photo already in the library shows the library's icon; a library photo on the cartridge, the cartridge's.
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
                if (gb) GbIcon(if (p.inLibrary) Icons.Default.SdCard else Icons.Default.PhotoLibrary, gap = false)
                else Icon(if (p.inLibrary) Icons.Default.SdCard else Icons.Default.PhotoLibrary,
                    if (p.inLibrary) "On the cartridge" else "In the library", Modifier.size(14.dp), tint = Color.White)
            }
        }
        // In the library's bin: the hours it has left, where cartridge photos show their number.
        val lost = p.index in CameraSave.LOST_BASE until CameraSave.LIBRARY_BASE
        if (lost) Text("!", color = Color.White, style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.align(Alignment.Center).background(Color(0x99000000)).padding(horizontal = 12.dp))
        val label = if (lost || p.index == CameraSave.ERASE_PREVIEW || p.stereo != null && !p.inLibrary) null else if (!p.inLibrary) "%02d".format(p.index + 1) else p.binnedAt?.let { Library.hoursLeft(it) }?.let { "${it}h" }
        if (label != null) Text(
            label,
            color = Color.White, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomEnd).background(Color(0x99000000)).padding(horizontal = 4.dp),
        )
    }
    // An animation (play mark), a merge (layers mark) or a 3D photo, in the corner like the colour mark.
    // Bottom left: the bottom right holds the number or the bin's hours.
    if (p.stereo != null && !p.stereo.flat) Box(Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color(0x99000000)).padding(3.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
            // A 3D video: a film mark beside the 3D one.
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (p.stereo.video) { if (LocalGbLook.current) GbIcon(Icons.Default.Videocam, gap = false) else Icon(Icons.Default.Videocam, "Video", Modifier.size(14.dp), tint = Color.White) }
                if (LocalGbLook.current) GbIcon(Icons.Default.ViewInAr, gap = false) else Icon(Icons.Default.ViewInAr, "3D", Modifier.size(14.dp), tint = Color.White)
            }
        }
    }
    if (p.parts != null) Box(Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color(0x99000000)).padding(3.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
            // Which kind: from the name it was kept under (the Merge mode's label).
            val kind = p.label?.substringBefore(" ·").orEmpty()
            val icon = when {
                p.frameMs > 0 -> Icons.Default.PlayArrow
                kind.startsWith("HDR") -> Icons.Default.HdrOn
                kind.startsWith("Panorama") -> Icons.Default.Panorama
                else -> Icons.Default.Layers
            }
            if (LocalGbLook.current) GbIcon(icon, gap = false) else Icon(icon, if (p.frameMs > 0) "Animation" else "Merged", Modifier.size(14.dp), tint = Color.White)
        }
    }
    // A colour picture: a little red-green-blue mark in the corner (whole grid cells in GB mode).
    if (p.color != null) {
        val cell = LocalScreenGrid.current?.cellPx?.let { with(androidx.compose.ui.platform.LocalDensity.current) { it.toDp() } }
        val dot = cell?.times(2) ?: 6.dp
        Row(Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color.Black).padding(cell ?: 1.dp)) {
            listOf(Color(0xFFE53935), Color(0xFF43A047), Color(0xFF1E88E5)).forEach { Box(Modifier.size(dot).background(it)) }
        }
    }
    if (picked) PickedMark(ring = !cubed && !printed)
    }
}

/** Which screen a picture is on: off, the consoles' own as they're unlocked ([ConsoleScreens.shown]), or a TV. For photos and LSDj. */
@Composable
internal fun ScreenChips(vm: CamViewModel, l: LcdSpec, onPick: (LcdSpec) -> Unit) = ChipRow {
    PxChip(!l.enabled, { onPick(l.copy(enabled = false)) }, { Text("Off") })
    ConsoleScreens.shown(vm.unlocked).forEach { k ->
        PxChip(l.enabled && !l.crt && l.screen == k, { onPick(l.copy(enabled = true, crt = false, screen = k)) }, { Text(k.chip) }, icon = k.icon)
    }
    // One CRT: a monitor or a living-room TV is its Cable and Glass (the owner: not two buttons).
    PxChip(l.enabled && l.crt, { onPick(l.copy(enabled = true, crt = true)) }, { Text("CRT") }, icon = Icons.Default.Tv)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoDialog(vm: CamViewModel, photo: CameraSave.Photo?, around: List<CameraSave.Photo>, waitingTitle: String = "", entrance: Boolean = false, onGo: (CameraSave.Photo) -> Unit, onPrint: () -> Unit, onEditBorder: () -> Unit, onRecover: () -> Unit, onForget: () -> Unit, onUnkeep: () -> Unit = {}, onPut: () -> Unit = {}, onColors: () -> Unit = {}, onDelete: () -> Unit = {}, onDone: () -> Unit) {
    ShowingPicture(vm)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // GB mode: it grows out of its tile, in steps, and goes back into the tile of the photo that's open then.
    fun tile(): Offset? = photo?.let { vm.tileAt(it.index) }?.takeIf { vm.gbMode && vm.growPhotos && !entrance && TileSize.px > 0 }
    var from by remember { mutableStateOf(tile()) }
    val grown = remember { androidx.compose.animation.core.Animatable(if (from == null) 1f else 0f) }
    var card by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    // The picture's place in the card.
    var inner by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var pic by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val onScreen = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
    val atPic = Modifier.onGloballyPositioned { c -> onScreen[0] = androidx.compose.ui.geometry.Rect(c.positionOnScreen(), androidx.compose.ui.geometry.Size(c.size.width.toFloat(), c.size.height.toFloat())); inner?.takeIf { it.isAttached && c.isAttached }?.let { i -> pic = i.localBoundingBoxOf(c, clipBounds = false) } }
    // Player look: no steps; the block swings round and comes up past its place before it settles.
    val swing = vm.playerLook
    // 3DS: straight out of its tile with a bounce, and back.
    val bounce = vm.ctrLook && !swing
    // Where the photo is in the picture (its frame or border round it), and whether the picture is drawn yet: it grows
    // from the photo alone, and only once there's something to show.
    var window by remember { mutableStateOf<android.graphics.RectF?>(null) }
    LaunchedEffect(photo?.index, vm.lookKey) { photo?.let { p -> window = if (p.stereo != null) android.graphics.RectF(0f, 0f, 1f, 1f) else withContext(Dispatchers.Default) { vm.photoWindow(p) } } }
    var drawn by remember { mutableStateOf(photo == null) }
    val ready = card != null && pic != null && (drawn && window != null || from == null)
    LaunchedEffect(ready) {
        if (!ready) { kotlinx.coroutines.delay(600); if (!ready) drawn = true; if (window == null) window = android.graphics.RectF(0f, 0f, 1f, 1f) }
        else grown.animateTo(1f, if (bounce) androidx.compose.animation.core.spring(0.55f, 420f) else androidx.compose.animation.core.tween(if (swing) 460 else 220))
    }
    var leaving by remember { mutableStateOf(false) }
    val screen = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    fun onDismiss() {
        val to = tile()?.takeIf { it.y in 0f..screen.height.toFloat() }
        if (leaving || to == null) { onDone(); return }
        leaving = true; from = to
        scope.launch { grown.animateTo(0f, androidx.compose.animation.core.tween(if (swing) 320 else 180)); onDone() }
    }
    Dialog(::onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        // The whole screen, so nothing is cut off on the way; a tap next to the card closes it.
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } }, contentAlignment = Alignment.Center) {
        Card(Modifier.fillMaxWidth(0.94f).onGloballyPositioned { c -> card = androidx.compose.ui.geometry.Rect(c.positionOnScreen(), androidx.compose.ui.geometry.Size(c.size.width.toFloat(), c.size.height.toFloat())) }
            // The photo keeps its shape: the card is sized so the photo in it covers the tile, and opens up around it.
            .graphicsLayer {
                val f = from; val c = card; val p = pic
                val past = if (bounce) (grown.value - 1f).coerceAtLeast(0f) else 0f
                val g = if (swing || bounce) grown.value.coerceAtMost(1f) else kotlin.math.round(grown.value * 8f) / 8f
                if (past > 0f) { scaleX = 1f + past * 0.5f; scaleY = scaleX }
                if (f == null || g >= 1f) return@graphicsLayer
                val w = window
                if (c == null || p == null || w == null || !drawn) { alpha = 0f; return@graphicsLayer }
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                // The photo alone (its frame or border not yet) covers the tile, then everything opens out round it.
                val ph = androidx.compose.ui.geometry.Rect(p.left + p.width * w.left, p.top + p.height * w.top, p.left + p.width * w.right, p.top + p.height * w.bottom)
                val k = TileSize.px / ph.width; val z = (k + (1f - k) * g) * (if (swing) 1f + 0.07f * kotlin.math.sin(Math.PI.toFloat() * g) else 1f)
                scaleX = z; scaleY = z
                if (swing) { rotationY = -32f * (1f - g); rotationX = 12f * (1f - g); cameraDistance = 12f * density }
                translationX = (f.x - c.left - ph.center.x * k) * (1f - g); translationY = (f.y - c.top - ph.center.y * k) * (1f - g)
                clip = true
                shape = androidx.compose.foundation.shape.GenericShape { full, _ ->
                    addRect(androidx.compose.ui.geometry.Rect(ph.left * (1f - g), ph.top * (1f - g), ph.right + (full.width - ph.right) * g, ph.bottom + (full.height - ph.bottom) * g))
                }
            }.then(if (vm.playerLook) with(PlayerLook) { Modifier.panel(6.dp) } else Modifier)
            .pointerInput(Unit) { detectTapGestures { } }.textBox().screenGrid()) { Box(Modifier.onGloballyPositioned { inner = it }) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val framedShape = vm.framedSize.let { (w, h) -> w / h.toFloat() }
                if (photo == null) {
                    // Opened before it was read: an empty screen until it comes off the cart.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(waitingTitle, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(40.dp))
                    }
                    Box(atPic.pictureSize(framedShape).clip(pxShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center) { Text("Coming off the cart…", style = MaterialTheme.typography.bodySmall) }
                } else {
                val p = photo
                // The LCD look takes a moment to draw, so the preview is made off the main thread.
                // Drawn at the save size, so zooming in shows exactly what gets saved, dot grid and all.
                val bmps by produceState<List<androidx.compose.ui.graphics.ImageBitmap>?>(null, p, vm.lookKey) {
                    if (p.stereo == null) value = withContext(Dispatchers.Default) { p.stills.map { vm.exportBitmap(it).asImageBitmap() } }
                }
                // An animation plays its frames here too.
                var frameAt by remember(p) { mutableStateOf(0) }
                if (p.frames != null) LaunchedEffect(p) { while (true) { kotlinx.coroutines.delay(p.frameMs.coerceAtLeast(60).toLong()); frameAt++ } }
                val bmp = bmps?.let { it[frameAt % it.size] }
                if ((bmp != null || p.stereo != null) && !drawn) androidx.compose.runtime.SideEffect { drawn = true }
                // What Save and Keep take a copy of.
                androidx.compose.runtime.SideEffect { vm.shown = { bmp?.let { b -> onScreen[0]?.let { Shown(it, b) } } } }
                val at = around.indexOfFirst { it.index == p.index }
                fun go(d: Int) { around.getOrNull(at + d)?.let { vm.sfx(Sfx.SWISH); onGo(it) } }
                // As tall as the ✕ pinned beside it, which would cover the photo's corner.
                Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Library photos can be renamed: tap the name.
                    var renaming by remember(p.index) { mutableStateOf(false) }
                    var name by remember(p.index) { mutableStateOf(p.title) }
                    val canRename = p.inLibrary && !p.deleted && p.stereo == null
                    Text(name + if (p.deleted) " (deleted)" else "", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).then(if (canRename) Modifier.clickable { renaming = true } else Modifier))
                    if (renaming) {
                        var text by remember { mutableStateOf(p.title.substringBefore(" · ")) }
                        AppDialog(onDismissRequest = { renaming = false }, title = { Text("Name") },
                            text = { AppTextField(text, { text = it.take(40) }, singleLine = true) },
                            confirmButton = { AppTextButton(shape = btnShape(), enabled = text.isNotBlank(), onClick = {
                                vm.renameLibrary(p, text); name = text.trim() + p.title.substringAfter(" · ", "").let { if (it.isEmpty()) "" else " · $it" }; renaming = false
                            }) { Text("Rename") } },
                            dismissButton = { AppTextButton(shape = btnShape(), onClick = { renaming = false }) { Text("Cancel") } })
                    }
                    if (at >= 0 && around.size > 1) {
                        AppTextButton(shape = btnShape(), enabled = at > 0, onClick = { go(-1) }) { Text("<") }
                        Text("${at + 1} / ${around.size}", style = MaterialTheme.typography.bodySmall)
                        AppTextButton(shape = btnShape(), enabled = at < around.size - 1, onClick = { go(1) }) { Text(">") }
                    }
                    Spacer(Modifier.width(40.dp))
                }
                // A 3D photo: the same viewer, with what a 3D photo has instead of palette, frame and screen.
                if (p.stereo != null) StereoView(vm, p, atPic, onSwipe = { go(it) }, onDismiss = { onDismiss() },
                    onRecover = onRecover, onForget = onForget, onRemove = onUnkeep, onDelete = onDelete) else {
                // Waited for: it plays in with the load-in effect at full size, then the finished picture takes over.
                var playIn by remember(p.index) { mutableStateOf(entrance) }
                if (playIn) LaunchedEffect(p.index) { kotlinx.coroutines.delay(loadFxMs(vm.effectFor(p.index)) + 150); playIn = false }
                val b = bmp
                // The frame and screen look are there from the first moment: the same picture with a blank photo,
                // with the photo playing in through the window (dot gaps on top when the screen look is on).
                val shell by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, p.index, vm.lookKey) {
                    val blank = CameraSave.Photo(p.index, -1, 128, 112, ByteArray(128 * 112), deleted = false, empty = false)
                    value = withContext(Dispatchers.Default) { evenPixels(vm.exportBitmap(blank), 2).asImageBitmap() }
                }
                val sh = shell
                if (playIn || b == null) Box(atPic.pictureSize((b ?: sh)?.let { it.width.toFloat() / it.height } ?: (128f / 112f)),
                    contentAlignment = Alignment.Center) {
                    if (playIn && sh != null) BoxWithConstraints(Modifier.fillMaxSize()) {
                        Image(sh, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low)
                        // The window in the shell: the frame is centred on the 128×112 photo, at the shell's own scale.
                        val k = sh.width / 2f / (if (vm.lcd.enabled) maxOf(vm.scale, LcdSpec.MIN_SCALE) else vm.scale).toFloat()
                        val fw = k; val fh = sh.height * k / sh.width
                        val left = ((fw / 2f).toInt() - 64) / fw; val top = ((fh / 2f).toInt() - 56) / fh
                        Box(Modifier.offset(x = maxWidth * left, y = maxHeight * top).size(maxWidth * (128f / fw), maxHeight * (112f / fh))) {
                            LiveThumb(p.index, p, vm.palette, vm.effectFor(p.index), vm::loadSound, bare = true)
                            if (vm.lcd.enabled && !vm.lcd.crt) DotGaps(Color(0xFF000000 or vm.palette.colors[0].toLong()), if (vm.lcd.boldGrid) 0.20f else 0.12f)
                        }
                    }
                    else if (playIn) LiveThumb(p.index, p, vm.palette, vm.effectFor(p.index), vm::loadSound)
                    // The bare photo until it's drawn with its border and screen look.
                    else Image(remember(p, vm.palette) { evenPixels(PhotoRenderer.render(p, vm.palette)).asImageBitmap() }, null, Modifier.fillMaxSize(), filterQuality = FilterQuality.Low)
                } else ZoomImage(b, "${p.title}. Pinch or double-tap to zoom, swipe for the next photo.", atPic.pictureSize(b.width.toFloat() / b.height), key = p,
                    onSwipe = { d -> go(d) }, over = { if (p.frames == null) WipedOff(vm, b, p.index, CardDefaults.cardColors().containerColor) })
                // Quick controls in two groups: changes show in the picture right away.
                val l = vm.lcd
                // GB mode: what folds out under the three buttons (0 = nothing), so they stay where they were tapped.
                var fold by remember { mutableIntStateOf(0) }
                val sc = if (l.enabled) maxOf(vm.scale, LcdSpec.MIN_SCALE) else vm.scale
                val gbLook = LocalGbLook.current
                val frameName = frameName(vm)
                // A colour photo has its own colours instead of a palette.
                val colors: (() -> Unit)? = if (p.color != null && p.inLibrary && !p.deleted) onColors else null
                GroupLabel("Picture")
                if (gbLook) {
                    fun fold(n: Int) { vm.sfx(Sfx.CLICK); fold = if (fold == n) 0 else n }
                    ChipRow {
                        if (p.color == null) PxChip(fold == 1, { fold(1) }, { Text("Palette") }, icon = Icons.Default.Palette)
                        else if (colors != null) PxChip(false, { vm.sfx(Sfx.CLICK); colors() }, { Text("Colors…") }, icon = Icons.Default.Palette)
                        // A tap opens or closes its row; holding switches it off (or the last one back on).
                        PxChip(fold == 2, { fold(2) }, { Text("Frame") }, icon = FrameIcon, modifier = Modifier.onHold { vm.toggleFrame() })
                        if (vm.borders.isNotEmpty()) PxChip(fold == 3, { fold(3) }, { Text("Border") },
                            icon = if (vm.borders.any { it.id == vm.around }) Icons.Default.Tv else Icons.Default.TvOff, modifier = Modifier.onHold { vm.toggleBorder() })
                    }
                    if (fold == 1 && p.color == null) PaletteStrip(vm)
                    // This photo in each frame (there can be a lot of saved ones), and what the picked one can do.
                    if (fold == 2) {
                        FrameStrip(vm, p)
                        if (vm.frame == FrameMode.MADE) PxChip(false, { vm.sfx(Sfx.CLICK); onEditBorder() }, { Text("Edit border") }, icon = Icons.Default.Edit)
                        if (vm.frame != FrameMode.NONE) InkStrip(vm, around = false)
                        if (vm.frame == FrameMode.CUSTOM) FrameImageControls(vm)
                    }
                    // Around all of that: a Super Game Boy border.
                    if (fold == 3) {
                        AroundStrip(vm, p)
                        if (vm.borders.any { it.id == vm.around }) InkStrip(vm, around = true)
                        if (vm.borders.any { it.id == vm.around && it.player }) PxChip(vm.playerStretch, { vm.togglePlayerStretch() }, { Text("Stretch") }, icon = Icons.Default.Fullscreen)
                    }
                    // Save size: one sideways row, like the palettes (the screen look needs ×6 or more for its dots).
                    GroupLabel("Size")
                    ScrollRow(gap = 6.dp) {
                        ((if (l.enabled) LcdSpec.MIN_SCALE else 1)..10).forEach { n ->
                            PxChip(sc == n, { vm.sfx(Sfx.CLICK); vm.updateScale(n) }, { Text("×$n") })
                        }
                    }
                } else {
                    // Without GB mode: ordinary drop-down menus.
                    ChipRow {
                        val order = vm.paletteOrder; val pals = order.map { vm.palettes[it] }
                        @Composable fun inks(around: Boolean) { val inks = Inks(vm, around); MenuChip((if (around) "Border colors: " else "Frame colors: ") + inks.items[inks.picked].first, Icons.Default.Palette, inks.items.map { it.first }, inks.picked, onPick = inks::pick) }
                        if (colors != null) PxChip(false, colors, { Text("Colors…") }, icon = Icons.Default.Palette)
                        else if (p.color == null) MenuChip("Palette: ${vm.palette.short}", Icons.Default.Palette, pals.map { it.name }, pals.indexOfFirst { it.name == vm.palette.name },
                            leading = { i -> Row(Modifier.size(40.dp, 16.dp).clip(pxShape(3.dp))) { pals[i].colors.forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(Color(0xFF000000 or c.toLong()))) } } }) { vm.selectPalette(order[it]) }
                        val fc = frameChoices(vm)
                        MenuChip("Frame: $frameName", FrameIcon, fc.map { it.label },
                            fc.indexOfFirst { it.picked(vm) }) { i -> fc[i].pick(vm) }
                        if (vm.frame != FrameMode.NONE) inks(around = false)
                        val sgb = vm.borders
                        if (vm.borders.isNotEmpty()) MenuChip("Border: ${aroundName(vm)}", Icons.Default.Tv, listOf("None") + sgb.map { it.name }, sgb.indexOfFirst { it.id == vm.around } + 1) { i ->
                            vm.pickAround(if (i == 0) 0L else sgb[i - 1].id)
                        }
                        if (sgb.any { it.id == vm.around }) inks(around = true)
                        if (sgb.any { it.id == vm.around && it.player }) PxChip(vm.playerStretch, { vm.togglePlayerStretch() }, { Text("Stretch") }, icon = Icons.Default.Fullscreen)
                        val sizes = ((if (l.enabled) LcdSpec.MIN_SCALE else 1)..10).toList()
                        MenuChip("Size: ×$sc", Icons.Default.PhotoSizeSelectLarge, sizes.map { "×$it" }, sizes.indexOf(sc)) { vm.updateScale(sizes[it]) }
                        if (vm.frame == FrameMode.MADE) PxChip(false, { onEditBorder() }, { Text("Edit border") }, icon = Icons.Default.Edit)
                    }
                    if (vm.frame == FrameMode.CUSTOM) FrameImageControls(vm)
                }
                GroupLabel("Screen look")
                ScreenChips(vm, l) { vm.updateLcd(it) }
                if (l.enabled && l.crt) {
                    fun pick(n: LcdSpec) { vm.sfx(Sfx.CLICK); vm.updateLcd(n) }
                    if (LocalGbLook.current) {
                        GroupLabel("Cable")
                        ChipRow { Cable.entries.forEach { c -> PxChip(l.cable == c, { pick(l.copy(cable = c)) }, { Text(c.label) }) } }
                        // Where the TV is from only shows with composite.
                        if (l.cable == Cable.COMPOSITE) ChipRow { listOf(false, true).forEach { eu -> PxChip(l.pal == eu, { pick(l.copy(pal = eu)) }, { Text(if (eu) "PAL" else "NTSC") }) } }
                        GroupLabel("Glass")
                        ChipRow { Mask.entries.forEach { m -> PxChip(l.mask == m, { pick(l.copy(mask = m)) }, { Text(m.label) }) } }
                    } else ChipRow {
                        MenuChip("Cable: ${l.cable.label}", Icons.Default.Cable, Cable.entries.map { it.label }, l.cable.ordinal) { vm.updateLcd(l.copy(cable = Cable.entries[it])) }
                        if (l.cable == Cable.COMPOSITE) MenuChip("TV: " + if (l.pal) "PAL" else "NTSC", Icons.Default.Tv, listOf("NTSC", "PAL"), if (l.pal) 1 else 0) { vm.updateLcd(l.copy(pal = it == 1)) }
                        MenuChip("Glass: ${l.mask.label}", Icons.Default.Grain, Mask.entries.map { it.label }, l.mask.ordinal) { vm.updateLcd(l.copy(mask = Mask.entries[it])) }
                    }
                }
                if (l.enabled && !l.crt && l.screen in listOf(ScreenKind.DMG, ScreenKind.POCKET)) ChipRow {
                    run {
                        PxChip(l.shadow > 0, { vm.updateLcd(l.copy(shadow = (l.shadow + 1) % 3)) },
                            { Text("Shadow: " + listOf("none", "soft", "strong")[l.shadow]) }, icon = Icons.Default.Layers)
                        PxChip(l.boldGrid, { vm.updateLcd(l.copy(boldGrid = !l.boldGrid)) }, { Text("Bold grid") }, icon = Icons.Default.GridOn)
                        PxChip(l.grain, { vm.updateLcd(l.copy(grain = !l.grain)) }, { Text("Grain") }, icon = Icons.Default.Grain)
                        PxChip(l.bezel, { vm.updateLcd(l.copy(bezel = !l.bezel)) }, { Text("Edge shade") }, icon = Icons.Default.Vignette)
                    }
                }
                if (p.deleted) {
                    // On the cartridge it needs the reader; the library's bin is on the phone.
                    val can = p.inLibrary || vm.canEditCart
                    Text(if (p.inLibrary) p.binnedAt?.let { Library.hoursLeft(it) }?.let { "In the bin: gone in $it h." } ?: "In the bin."
                        else "Deleted, but still there until new pictures are taken.", style = MaterialTheme.typography.bodySmall)
                    if (p.slot >= 0 || p.inLibrary) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton(shape = btnShape(), enabled = can, onClick = onRecover) { GbIcon(Icons.Default.Restore); Text("Recover") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = can, onClick = onForget,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete forever…") }
                    }
                }
                ChipRow {
                    // Off the cartridge, Keep (to the library) comes first: that's what you'll mostly want; Save is for the phone's pictures.
                    val onCartOnly = !p.inLibrary
                    if (onCartOnly) {
                        val kept = vm.inLibrary(p)
                        AppButton(shape = btnShape(), enabled = !kept, onClick = {
                            vm.addToLibrary(listOf(p))
                        }) {
                            GbIcon(if (kept) Icons.Default.LibraryAddCheck else Icons.Default.LibraryAdd); Text(if (kept) "Kept" else "Keep")
                        }
                    }
                    if (onCartOnly) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.savePhoto(p) }) { GbIcon(Icons.Default.Download); Text("Save") }
                    else AppButton(shape = btnShape(), onClick = { vm.savePhoto(p) }) { GbIcon(Icons.Default.Download); Text("Save") }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { sharePhotos(context, scope, vm, listOf(p), posted = false) }) {
                        GbIcon(Icons.Default.Share); Text("Share")
                    }
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onPrint) { GbIcon(Icons.Default.Print); Text("Print") }
                    // Drawing and stamps, on a copy: grey photos only.
                    if (p.color == null && p.parts == null && !p.empty) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { onDismiss(); vm.sfx(Sfx.OPEN); vm.drawPhoto(p) }) {
                        GbIcon(Icons.Default.Brush); Text("Draw")
                    }
                    // The library keeps a copy on the phone, safe from erasing the camera.
                    if (p.inLibrary && !p.deleted) {
                        // An animation or merge: back into the photos it's made of.
                        if (p.parts != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = {
                            onDismiss(); vm.editMerge(p)
                        }) { GbIcon(Icons.Default.Edit); Text("Edit") }
                        if (p.parts != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = {
                            vm.libraryItem(p)?.let { vm.splitParts(it.id) }; onDismiss()
                        }) { GbIcon(Icons.Default.Layers); Text("Split into photos") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.canEditCart && vm.save != null && p.width == GbPicture.W && p.height == GbPicture.H,
                            onClick = onPut) { GbIcon(Icons.Default.VideogameAsset); Text("Put on cartridge") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onUnkeep,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { GbIcon(Icons.Default.Delete); Text("Remove") }
                    } else if (!p.inLibrary) {
                        if (vm.isLost(p)) AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.canEditCart && vm.save != null,
                            onClick = { onDismiss(); vm.putBack(listOf(p)) }) { GbIcon(Icons.Default.Restore); Text("Put back") }
                        if (p.slot >= 0) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.canEditCart, onClick = onDelete,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { GbIcon(Icons.Default.Delete); Text("Delete") }
                    }
                }
                // The untouched picture, for archiving or other tools.
                AppTextButton(shape = btnShape(), onClick = { vm.saveOriginal(p) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text("Save original (${p.width} × ${p.height})", style = MaterialTheme.typography.bodySmall)
                }
                // The saved file's real size.
                b?.let { Text("${it.width} × ${it.height} px · ${frameLine(vm)}${l.label?.let { " · $it" } ?: ""}",
                    style = MaterialTheme.typography.bodySmall) }
                }
                }
            }
            // Pinned: stays at the top right however far the viewer is scrolled.
            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).then(if (LocalPlayerLook.current) with(PlayerLook) { Modifier.panel(4.dp) }
                else Modifier.clip(pxShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.9f)))) {
                CloseButton(::onDismiss)
            }
            androidx.compose.runtime.DisposableEffect(Unit) { vm.photoOpen = true; onDispose { vm.photoOpen = false; vm.shown = null } }
            Box(Modifier.matchParentSize()) { FramesOutOverlay(vm, inside = true) }
        } }
        SaveOverlay(vm, inside = true, emptyMap())
        KeepOverlay(vm)
        }
    }
}

/** A symbol drawn with the border's own pixel font, 2 dp per font pixel, so the button shows exactly what goes on the picture. */
@Composable
private fun FontGlyph(c: String) {
    val ink = LocalContentColor.current
    val w = PixelFont.width(c, 1).coerceAtLeast(1)
    val cell = LocalScreenGrid.current?.unit ?: 5
    val d = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.Canvas(Modifier.size(with(d) { (w * cell).toDp() }, with(d) { (7 * cell).toDp() }).semantics { contentDescription = c }) {
        val p = size.height / 7f
        PixelFont.draw(c, 0, 0, 1) { x, y -> drawRect(ink, Offset(x * p, y * p), androidx.compose.ui.geometry.Size(p, p)) }
    }
}

/** Photos kept on the phone: a grid like the album's, opening in the same viewer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryScreen(vm: CamViewModel, onMenu: () -> Unit, onPrint: (List<CameraSave.Photo>) -> Unit, onCombine: (List<CameraSave.Photo>) -> Unit,
                          onRemove: (List<CameraSave.Photo>) -> Unit, onPut: (List<CameraSave.Photo>) -> Unit, onOpen: (CameraSave.Photo) -> Unit,
                          onRecover: (List<CameraSave.Photo>) -> Unit, onForget: (List<CameraSave.Photo>) -> Unit,
                          shove: (Int) -> Offset, onPlaced: (Int, Offset) -> Unit,
                          /** Which photos: the Library's, its 3D photos tab, or the SD card's (on the Cartridge page). One screen for all three. */
                          shelf: Shelf = Shelf.PHOTOS, onDelete: (List<CameraSave.Photo>) -> Unit = {}) {
    var fromPrinter by remember { mutableStateOf(false) }
    var albumOpen by remember { mutableStateOf(false) }
    // Your own picture: picked here, turned into a camera photo in the convert dialog, kept in the library.
    val pickPicture = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { it?.let(vm::startConvert) }
    // Each photo once: the grid crashes on a key used twice (owner's phone).
    val photos = when (shelf) { Shelf.PHOTOS -> vm.libraryPhotos; Shelf.THREE_D -> vm.stereoShown; Shelf.CARD -> vm.cardPhotos }
        .distinctBy { it.stereo?.uri?.toString() ?: "#${it.index}" }
    val three = shelf != Shelf.PHOTOS
    val toCard = rememberToCard(vm)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Hold a photo to select several, like the album; taps then add or remove.
    var picked by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(vm.pickDone) { picked = emptySet() }
    // Removed photos drop out of the selection.
    LaunchedEffect(photos) { picked = picked.filter { s -> photos.any { pickKey(it) == s } }.toSet() }
    BackHandler(picked.isNotEmpty()) { picked = emptySet() }
    val pickedPhotos = photos.filter { pickKey(it) in picked }
    // Put on cartridge asks first; once it's confirmed the selection is done.
    LaunchedEffect(vm.selectionDone) { picked = emptySet() }
    Scaffold(bottomBar = {
        if (picked.isNotEmpty()) {
                val every = photos.map { pickKey(it) }.toSet()
                SelectionBar(vm, pickedPhotos, all = picked.containsAll(every), onAll = { picked = every },
                    onCancel = { picked = emptySet() },
                    onShare = { if (three) scope.launch { shareStereo(context, vm, pickedPhotos) } else sharePhotos(context, scope, vm, pickedPhotos) },
                    // 3D photos aren't printed.
                    onPrint = if (three) null else ({ onPrint(pickedPhotos) }), onCombine = if (three) null else ({ onCombine(pickedPhotos) }),
                    onSave = if (three) ({ vm.saveStereoFiles(pickedPhotos.filter { !it.deleted }); picked = emptySet() }) else null,
                    lead = {
                        // Off the SD card, Keep comes first, as on the cartridge.
                        if (shelf == Shelf.CARD) pickedPhotos.filter { !vm.stereoKept(it) }.mapNotNull { it.stereo }.takeIf { it.isNotEmpty() }?.let { fs ->
                            AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); vm.keepStereo(fs); picked = emptySet() }) { GbIcon(Icons.Default.LibraryAdd); Text("Keep") } }
                        if (shelf == Shelf.THREE_D) pickedPhotos.filter { !it.deleted && it.stereo?.let { f -> !f.flat || dsName(f.name) } == true }.mapNotNull { it.stereo }.takeIf { it.isNotEmpty() }?.let { fs ->
                            AppButton(shape = btnShape(), onClick = { toCard(fs); picked = emptySet() }) { GbIcon(Icons.Default.SdCard); Text("To SD card") } }
                    }) {
                    val binned = pickedPhotos.filter { it.deleted }; val kept = pickedPhotos.filter { !it.deleted }
                    if (binned.isNotEmpty()) {
                        AppButton(shape = btnShape(), onClick = { onRecover(binned); picked = emptySet() }) { GbIcon(Icons.Default.Restore); Text("Recover") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { onForget(binned) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete forever…") }
                    }
                    if (shelf == Shelf.CARD) { if (kept.isNotEmpty()) AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        onClick = { onDelete(kept) }) { GbIcon(Icons.Default.Delete); Text("Delete") } }
                    else if (kept.isNotEmpty()) {
                        AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                            onClick = { onRemove(kept); picked = emptySet() }) { GbIcon(Icons.Default.Delete); Text("Remove") }
                        if (!three) AppTonalButton(shape = btnShape(), border = pxBorder(), enabled = vm.canEditCart && vm.save != null,
                            onClick = { onPut(kept) }) { GbIcon(Icons.Default.VideogameAsset); Text("Put on cartridge") }
                    }
                }
        }
    }, topBar = {
        TopAppBar(
            // The 3D shelf says so: it's in the Library, but a page of its own to look at.
            title = { BarTitle(vm, when (shelf) { Shelf.CARD -> Page.ALBUM.label; Shelf.THREE_D -> Page.STEREO.label; else -> Page.LIBRARY.label }) },
            navigationIcon = { if (!vm.menuRight) NavButton(vm, onMenu) },
            actions = { if (vm.menuRight) NavButton(vm, onMenu) },
            modifier = Modifier.gridCover().barEdge(),
            colors = gbBarColors(vm.gbTheme),
        )
    }) { pad ->
        val days = remember(photos) { photos.groupByDay { it.stereo?.date ?: vm.libraryItem(it)?.savedAt ?: 0L } }
        val grid = rememberLazyGridState(); val held = remember { mutableStateOf<String?>(null) }
        if (!three) KeepReady(grid, photos, vm.palette)
        TileGrid(vm, grid, held, remember(photos) { photos.map { pickKey(it) to pickKey(it) } }, picked, { picked = it }, pad.calculateTopPadding(), pad.calculateBottomPadding()) {
            if (MenuPages.stereo && shelf != Shelf.CARD) item(span = { GridItemSpan(maxLineSpan) }) { LibraryTabs(vm, if (three) Page.STEREO else Page.LIBRARY) }
            item(span = { GridItemSpan(maxLineSpan) }) {
                run {
                    val ready = vm.busy == null && photos.isNotEmpty()
                    if (three) {
                        // 3D photos: the same header, their own counts and where they come from.
                        val live = photos.filter { !it.deleted }; val d3 = live.count { it.stereo?.flat == false }
                        val counts = listOfNotNull(if (d3 > 0) "$d3 in 3D" else null, (live.size - d3).takeIf { it > 0 }?.let { "$it in 2D" },
                            vm.stereoBin.size.takeIf { it > 0 && !(shelf == Shelf.CARD) }?.let { "$it in the bin" }).joinToString(" · ")
                        PhotosHeader(null,
                            when { shelf == Shelf.CARD && vm.cardOut -> "SD card (taken out) · $counts"; shelf == Shelf.CARD && counts.isNotEmpty() -> "SD card · $counts"; shelf == Shelf.CARD && (vm.cardGames.isNotEmpty() || vm.cardHasLsdj) -> "SD card"
                                shelf == Shelf.CARD -> "Nothing for GBCam on this card"; counts.isNotEmpty() -> "$counts on this phone"; else -> "No 3D photos yet" },
                            onSaveAll = if (ready) ({ vm.saveStereoFiles(live) }) else null,
                            onShareAll = if (ready) ({ scope.launch { shareStereo(context, vm, live) }; Unit }) else null,
                            showAll = live.isNotEmpty(), hint = if (photos.isEmpty()) "" else null,
                            showDeleted = if (shelf == Shelf.THREE_D && vm.stereoBin.isNotEmpty() || shelf == Shelf.CARD && vm.cardBin.isNotEmpty() && vm.binHours != 0) vm.showDeletedOn else null, onShowDeleted = { vm.toggleShowDeleted() },
                            more = { StereoShelfButtons(vm, card = shelf == Shelf.CARD) })
                    } else
                    PhotosHeader(null,
                        photos.count { !it.deleted }.let { n -> if (n == 1) "1 photo on this phone" else "$n photos on this phone" } +
                            vm.library.count { it.binnedAt != null }.let { b -> if (b > 0) " · $b in the bin" else "" },
                        onSaveAll = if (ready) ({ vm.askSaveAll(photos) }) else null,
                        onShareAll = if (ready) ({ sharePhotos(context, scope, vm, photos); Unit }) else null,
                        showAll = photos.isNotEmpty(), hint = if (photos.isEmpty()) "" else null,
                        showDeleted = if (vm.libraryHasBin) vm.showDeletedOn else null, onShowDeleted = { vm.toggleShowDeleted() },
                        more = {
                            ChipRow {
                                if (vm.phoneCamera) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { pickPicture.launch("image/*") }) {
                                    GbIcon(Icons.Default.FolderOpen); Text("Add a picture…")
                                }
                                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { fromPrinter = true }) {
                                    GbIcon(Icons.Default.Print); Text("From printer…")
                                }
                                // The camera's own pictures, once its cartridge or ROM has been read.
                                if (vm.cameraAlbum.isNotEmpty()) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = { vm.sfx(Sfx.OPEN); albumOpen = true }) {
                                    GbIcon(Icons.Default.Collections); Text("Camera pictures…")
                                }
                            }
                        })
                    if (fromPrinter) PrinterAdapterDialog(vm) { vm.stopPrinter(); fromPrinter = false }
                    if (albumOpen) CameraAlbumDialog(vm) { albumOpen = false }
                }
            }
            if (photos.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyNote(vm, "Nothing here yet.")
            }
            // Grouped by the day they came in: a header per day with Save (that day to the phone) and Select.
            days.forEach { (day, list) ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "day-$day") {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(dayLabel(day), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text("${list.size}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        AppTextButton(shape = btnShape(), enabled = vm.busy == null && list.any { !it.deleted }, onClick = {
                            if (three) vm.saveStereoFiles(list.filter { !it.deleted }) else vm.askSaveAll(list.filter { !it.deleted }) }) {
                            GbIcon(Icons.Default.Download); Text("Save")
                        }
                        // The day's own All: once all of it is picked it takes them out again, like the bar's All / None.
                        val keys = list.map { pickKey(it) }; val dayAll = picked.containsAll(keys)
                        AppTextButton(shape = btnShape(), onClick = { vm.sfx(if (dayAll) Sfx.CLOSE else Sfx.CLICK); picked = if (dayAll) picked - keys.toSet() else picked + keys }) { Text(if (dayAll) "Deselect" else "Select") }
                    }
                }
                items(list, key = { pickKey(it) }) { p ->
                    // Coming in off the SD card: the same load-in as a cartridge read, on the 3D photo's own picture.
                    if (p.stereo?.let { vm.cardLanding[it.uri.toString()] } == true) {
                        val pic = rememberStereoThumb(vm, p.stereo!!)?.firstOrNull()
                        LiveThumb(p.index, if (pic != null) p else null, vm.palette, vm.cardEffectFor(p.index), vm::loadSound, picture = pic, number = false)
                    } else GridThumb(vm, p, picked = pickKey(p) in picked, shove = { shove(p.index) }, onPlaced = { onPlaced(p.index, it) },
                        onLongClick = { vm.sfx(Sfx.CLICK); held.value = pickKey(p); picked = picked + pickKey(p) }) {
                        if (picked.isEmpty()) { vm.sfx(Sfx.OPEN); onOpen(p) }
                        else { vm.sfx(Sfx.CLICK); picked = picked.toggled(pickKey(p)) }
                    }
                }
            }
        }
    }
}

/** What a [LibraryScreen] shows: the Library's photos, its 3D photos, or an SD card's (on the Cartridge page). */
internal enum class Shelf { PHOTOS, THREE_D, CARD }
/** What picks a photo in a grid: its file name, or for a 3D photo where it is (two cards can both have HNI_0001). */
internal fun pickKey(p: CameraSave.Photo) = p.stereo?.uri?.toString() ?: p.fileStem

/** Runs of photos from the same day (local time), in the order given, keyed by that day (epoch day). */
internal fun <T> List<T>.groupByDay(at: (T) -> Long): List<Pair<Long, List<T>>> {
    val zone = java.time.ZoneId.systemDefault()
    // One header per day, in the order its first photo comes: a list in name order (an SD card's) can have a day's
    // photos apart, and two headers for one day share a key and crash the grid (owner's phone, 0.4.9).
    val out = LinkedHashMap<Long, MutableList<T>>()
    for (x in this) out.getOrPut(java.time.Instant.ofEpochMilli(at(x)).atZone(zone).toLocalDate().toEpochDay()) { mutableListOf() } += x
    return out.map { (d, l) -> d to l }
}

/** "Today", "Yesterday", or the date (with the year when it isn't this year). */
private fun dayLabel(day: Long): String {
    val d = java.time.LocalDate.ofEpochDay(day); val today = java.time.LocalDate.now()
    // No date kept (0 = 1 Jan 1970).
    if (d.year < 2000) return "Earlier"
    return when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> d.format(java.time.format.DateTimeFormatter.ofPattern(if (d.year == today.year) "EEE d MMM" else "d MMM yyyy"))
    }
}

/**
 * Save all, asked first: swipe through every photo as it will be saved (the look picked in the viewer: palette,
 * frame, size, Game Boy screen), its size and look in one line. Change look opens that photo in the viewer.
 */
@Composable
private fun SaveAllDialog(vm: CamViewModel, list: List<CameraSave.Photo>, onChangeLook: (CameraSave.Photo) -> Unit) {
    val pager = androidx.compose.foundation.pager.rememberPagerState { list.size }
    val p = list[pager.currentPage.coerceIn(0, list.size - 1)]
    AppDialog(
        onDismissRequest = { vm.saveAsk = null },
        title = { Text(if (list.size == 1) "Save 1 photo?" else "Save ${list.size} photos?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.fillMaxWidth().height(240.dp).noGrid()) { i ->
                    val ph = list[i]
                    // Rendered off the main thread, exactly as Save writes it; shown 1:1 when it fits (no resampling).
                    val bmp by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, ph, vm.lookKey) {
                        value = withContext(kotlinx.coroutines.Dispatchers.Default) { vm.exportBitmap(ph) }
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        bmp?.let { Image(it.asImageBitmap(), ph.title, contentScale = ContentScale.Inside, filterQuality = FilterQuality.Low) }
                    }
                }
                val b by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, p, vm.lookKey) {
                    value = withContext(kotlinx.coroutines.Dispatchers.Default) { vm.exportBitmap(p) }
                }
                Text((if (list.size > 1) "${pager.currentPage + 1} / ${list.size} · " else "") +
                    (b?.let { "${it.width} × ${it.height} px · " } ?: "") + vm.palette.name +
                    " · " + frameLine(vm) +
                    (vm.lcd.label?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { AppButton(shape = btnShape(), onClick = { val l = list; vm.saveAsk = null; vm.pickDone++; if (l.size == 1) vm.savePhoto(l[0]) else vm.saveAll(l) }) { Text("Save") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { onChangeLook(p) }) { Text("Change look") } },
    )
}

/**
 * A photo in the Cartridge or Library grid with the delete and recover animations (GB mode: stamp, explosion,
 * shockwave, revive; plain: fades). One for both pages, so deleting looks and feels the same everywhere.
 */
@Composable
internal fun GridThumb(vm: CamViewModel, p: CameraSave.Photo, picked: Boolean, shove: () -> Offset, onPlaced: (Offset) -> Unit,
                      onLongClick: (() -> Unit)?, onClick: () -> Unit) {
    val boomAt = vm.exploding.sorted().indexOf(p.index)
    // Outside GB mode it's an everyday app: deleting just fades the photo out (or dims it when deleted
    // photos are shown) and recovering fades it back, instead of the stamp, explosion and shockwave.
    val playful = vm.gbMode
    val fadeAlpha = remember(p.index) { androidx.compose.animation.core.Animatable(1f) }
    if (!playful) {
        val gone = boomAt >= 0
        val back = p.index in vm.reviving
        LaunchedEffect(gone, back) {
            when {
                back -> { fadeAlpha.snapTo(0f); fadeAlpha.animateTo(1f, androidx.compose.animation.core.tween(300)) }
                gone -> fadeAlpha.animateTo(if (vm.showDeleted && vm.stamping) 0.45f else 0f, androidx.compose.animation.core.tween(250))
                else -> fadeAlpha.snapTo(1f)
            }
        }
    }
    // Player: a picked block comes near; tapped, it comes near and back as the photo opens.
    val near = remember(p.index) { androidx.compose.animation.core.Animatable(if (picked) 1f else 0f) }
    LaunchedEffect(picked) { near.animateTo(if (picked) 1f else 0f, androidx.compose.animation.core.spring(dampingRatio = 0.5f, stiffness = 300f)) }
    // On its way: the photo itself is the one flying off, so its spot is empty meanwhile.
    // Waiting to arrive (just sent to the library): it shows once its envelope opens on the Library page.
    val sent by remember(p.index) { androidx.compose.runtime.derivedStateOf { vm.sending?.gone(p.index) == true } }
    val arriving by remember(p.index) { androidx.compose.runtime.derivedStateOf { p.index in vm.arrivingIdx } }
    val away = sent || arriving
    val wiped by remember(p.index) { androidx.compose.runtime.derivedStateOf { (vm.wiping?.rubbed?.get(p.index) ?: 0f) > 0f } }
    Box(Modifier.zIndex(if (playful && boomAt >= 0) 1f else if (near.value > 0.01f) 2f else 0f).graphicsLayer { alpha = if (away) 0f else if (!playful) fadeAlpha.value else 1f }
        .turnsUp(vm, p).rubbedOut(vm, p.index)) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val tap: () -> Unit = if (!vm.playerLook) onClick else ({ onClick(); scope.launch { near.animateTo(1f, androidx.compose.animation.core.tween(160))
        kotlinx.coroutines.delay(500); near.animateTo(if (picked) 1f else 0f, androidx.compose.animation.core.tween(400)) }; Unit })
    // Picked, or a copy went off: it hops up a few cells.
    val hop = rememberHop(p.index, picked, sent)
    val cellPx = (LocalScreenGrid.current?.cellPx ?: 1).toFloat()
    val hash = remember(p.pixels) { p.pixels.contentHashCode() }
    // A 3D photo: its file's picture; on the SD card, marked when it's in 3D photos already.
    val pics = p.stereo?.let { rememberStereoThumb(vm, it) ?: NO_PICTURE }
    val elsewhere = if (p.stereo != null) !p.inLibrary && vm.stereoKept(p) else hash in if (p.inLibrary) vm.cartHashes else vm.libraryHashes
    // 3DS: each photo a print in a white frame; picked = the frame turns blue; animations on a strip of film.
    if (vm.ctrLook) Box(with(CtrControls) { Modifier.buildBounce() }) { CtrThumb(vm, p, boomAt, playful, elsewhere, shove, hop, cellPx, onPlaced, picked, onLongClick, tap, near, pics) }
    else Thumb(p, vm.palette, exploding = playful && boomAt >= 0, out = vm.outLook, back = vm.reviveLook, stayInPlace = vm.showDeleted, there = !away && !wiped, elsewhere = elsewhere, shove = { (if (playful) shove() else Offset.Zero) - Offset(0f, hop().times(3f).roundToInt() * cellPx) },
        onPlaced = onPlaced, explodeDelay = 60L * boomAt.coerceIn(0, 10), reviving = playful && p.index in vm.reviving,
        picked = picked, onLongClick = onLongClick, onClick = tap, cubed = vm.playerLook, near = { near.value }, pictures = pics)
    }
}

@Composable
private fun CtrThumb(vm: CamViewModel, p: CameraSave.Photo, boomAt: Int, playful: Boolean, elsewhere: Boolean, shove: () -> Offset,
                     hop: () -> Float, cellPx: Float, onPlaced: (Offset) -> Unit, picked: Boolean,
                     onLongClick: (() -> Unit)?, tap: () -> Unit, near: androidx.compose.animation.core.Animatable<Float, *>, pics: List<androidx.compose.ui.graphics.ImageBitmap>?) =
    Thumb(p, vm.palette, exploding = playful && boomAt >= 0, out = vm.outLook, back = vm.reviveLook, stayInPlace = vm.showDeleted, elsewhere = elsewhere, shove = { (if (playful) shove() else Offset.Zero) - Offset(0f, hop().times(3f).roundToInt() * cellPx) },
        onPlaced = onPlaced, explodeDelay = 60L * boomAt.coerceIn(0, 10), reviving = playful && p.index in vm.reviving,
        picked = picked, onLongClick = onLongClick, onClick = tap, cubed = false, near = { near.value }, framed = true, pictures = pics)

/** Where a photo was until it was deleted just now: its place stays empty, so the others stay where they are. */
/** An empty page, the same on every page: its picture for the look (when extras are on) and [text]. */
@Composable
private fun EmptyNote(vm: CamViewModel, text: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 64.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (vm.extrasOn) EmptyEnvelope(vm)
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun EmptyPlace() = if (LocalPlayerLook.current) with(PlayerLook) { EmptyCube(99) }
    else Box(Modifier.fillMaxWidth().aspectRatio(128f / 112f).border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), pxShape(6.dp)))

/** Thin lines in the screen's own colour between the pixels, like the Game Boy screen look's dot grid. */
@Composable
private fun DotGaps(paper: Color, share: Float) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val cw = size.width / 128f; val ch = size.height / 112f
        val gw = cw * share; val gh = ch * share
        for (x in 0..128) drawRect(paper, Offset(x * cw - gw / 2, 0f), androidx.compose.ui.geometry.Size(gw, size.height))
        for (y in 0..112) drawRect(paper, Offset(0f, y * ch - gh / 2), androidx.compose.ui.geometry.Size(size.width, gh))
    }
}

/** A chip that opens an ordinary drop-down menu of [items], the picked one ticked. */
@Composable
internal fun MenuChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, items: List<String>, selected: Int,
                     leading: (@Composable (Int) -> Unit)? = null, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PxChip(open, { open = true }, { Row(verticalAlignment = Alignment.CenterVertically) { Text(label); Spacer(Modifier.width(4.dp)); SmallIcon(Icons.Default.ArrowDropDown) } }, icon = icon)
        AppMenu(open, { open = false }) {
            items.forEachIndexed { i, t ->
                // Opens at the picked one, however far down the list it is.
                val here = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
                if (i == selected) LaunchedEffect(Unit) { withFrameNanos { }; here.bringIntoView() }
                DropdownMenuItem(text = { Text(t) }, onClick = { open = false; onPick(i) }, modifier = Modifier.bringIntoViewRequester(here),
                    leadingIcon = leading?.let { f -> { f(i) } },
                    trailingIcon = if (i == selected) ({ Icon(Icons.Default.Check, "Picked") }) else null)
            }
        }
    }
}

/** ✕ at the top right of a pop-up. */
@Composable
private fun CloseButton(onClick: () -> Unit) {
    AppIconButton(onClick = onClick) { SmallIcon(Icons.Default.Close) }
}

/** A small heading over a group of controls. */
@Composable
internal fun GroupLabel(text: String) {
    // Area and setting names are all bold titles (the pixel font's real bold in GB mode).
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
}

@Composable
private fun ColorDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    var r by remember { mutableFloatStateOf(((initial shr 16) and 0xFF).toFloat()) }
    var g by remember { mutableFloatStateOf(((initial shr 8) and 0xFF).toFloat()) }
    var b by remember { mutableFloatStateOf((initial and 0xFF).toFloat()) }
    val rgb = (r.toInt() shl 16) or (g.toInt() shl 8) or b.toInt()
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom color") },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(48.dp).clip(pxShape(8.dp)).background(Color(0xFF000000 or rgb.toLong())))
                Text("#%06X".format(rgb), Modifier.padding(vertical = 8.dp))
                listOf(Triple("R", r) { v: Float -> r = v }, Triple("G", g) { v: Float -> g = v }, Triple("B", b) { v: Float -> b = v })
                    .forEach { (label, value, set) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.width(20.dp))
                            AppSlider(value, set, valueRange = 0f..255f, modifier = Modifier.weight(1f))
                        }
                    }
                Text("Saved as your Custom palette.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { AppButton(shape = btnShape(), onClick = { onPick(rgb) }) { Text("Use") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Make your own 160×144 border: background, pattern, outline and pixel text above and below the photo. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BorderEditor(vm: CamViewModel, photo: CameraSave.Photo? = null, onDismiss: () -> Unit) {
    var spec by remember { mutableStateOf(vm.frameSpec) }
    val focus = LocalFocusManager.current
    val sample = remember(vm.save, photo) {
        photo ?: vm.save?.photos?.firstOrNull { !it.deleted && !it.empty } ?: vm.save?.gameFace
    }
    // Drawn like the saved picture: at the save size with the screen look that's on (dots, shadow, grain, edge
    // shade), off the main thread; the last one stays up while the next is drawn.
    var preview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(spec, vm.palette, sample, vm.scale, vm.lcd) {
        preview = withContext(Dispatchers.Default) {
            val shown = sample ?: CameraSave.Photo(0, -1, 128, 112, ByteArray(128 * 112) { i -> if ((((i % 128) / 8) + ((i / 128) / 8)) % 2 == 0) 1 else 2 }, deleted = false, empty = false)
            PhotoRenderer.export(shown, vm.palette, vm.scale, FrameMode.MADE, null, null, spec, vm.lcd).asImageBitmap()
        }
    }

    AppWindow(onDismiss, DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Card(Modifier.fillMaxWidth(0.96f).fillMaxHeight(0.92f).popOpen().screenGrid()) {
            Column(Modifier.padding(16.dp)) {
                Text("My border", style = MaterialTheme.typography.titleLarge)
                // On its side there's little height: a smaller picture, so the settings under it stay in reach.
                val low = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480
                Box(Modifier.padding(vertical = 8.dp).then(if (low) Modifier.height(110.dp) else Modifier.fillMaxWidth(0.62f)).align(Alignment.CenterHorizontally).aspectRatio(160f / 144f).noGrid()) {
                    preview?.let { Image(it, "Border preview", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low) }
                }
                // Saved borders: tap one to load it; save the one on screen as a new one, or remove the one picked.
                val same = vm.savedBorders.firstOrNull { it.spec == spec }
                ChipRow(Modifier.padding(bottom = 8.dp)) {
                    vm.savedBorders.forEach { b -> PxChip(b === same, { vm.sfx(Sfx.CLICK); spec = b.spec }, { Text(b.name) }) }
                    if (same == null) PxChip(false, { vm.saveBorder(spec) }, { Text("Keep as new") })
                    else PxChip(false, { vm.deleteBorder(same.name) }, { Text("Remove ${same.name}") })
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val max = FrameSpec.maxChars(spec.bigText)
                    var editingTop by remember { mutableStateOf(false) }
                    AppTextField(
                        spec.top, { spec = spec.copy(top = takeLetters(it.replace("\n", ""), max)) },
                        label = { Text("Text above the photo") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                        modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) editingTop = true },
                        supportingText = { Text("${PixelFont.length(spec.top)}/$max") },
                    )
                    AppTextField(
                        spec.bottom, { spec = spec.copy(bottom = takeLetters(it.replace("\n", ""), max)) },
                        label = { Text("Text below the photo") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                        modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) editingTop = false },
                        supportingText = { Text("${PixelFont.length(spec.bottom)}/$max") },
                    )
                    // Symbols go into whichever line was edited last (the bottom one to start with).
                    Text("Add a symbol ${if (editingTop) "above" else "below"}:", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        PixelFont.symbols.forEach { c ->
                            AppTextButton(shape = btnShape(), contentPadding = PaddingValues(horizontal = 6.dp), modifier = Modifier.defaultMinSize(minWidth = 40.dp), onClick = {
                                vm.sfx(Sfx.CLICK)
                                spec = if (editingTop) { if (PixelFont.length(spec.top) < max) spec.copy(top = spec.top + c) else spec }
                                    else { if (PixelFont.length(spec.bottom) < max) spec.copy(bottom = spec.bottom + c) else spec }
                            }) { FontGlyph(c) }
                        }
                    }
                    // The camera's and Photo!'s fonts, once read (the same list as Draw's Text).
                    if (vm.letterFonts.isNotEmpty()) {
                        Text("Font", style = MaterialTheme.typography.titleSmall)
                        ChipRow {
                            (listOf("GBCam") + vm.letterFonts.map { it.first }).forEach { n -> val k = if (n == "GBCam") "" else n
                                PxChip(spec.font == k, { vm.sfx(Sfx.CLICK); spec = spec.copy(font = k, bigText = spec.bigText && k.isEmpty()) }, label = { Text(n) }, modifier = Modifier.chosen(spec.font == k)) }
                        }
                    }
                    if (spec.font.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                        PxSwitch(spec.bigText, { big ->
                            val m = FrameSpec.maxChars(big)
                            spec = spec.copy(bigText = big, top = takeLetters(spec.top, m), bottom = takeLetters(spec.bottom, m))
                        })
                        Text("Big text", Modifier.padding(start = 8.dp))
                    }
                    SlotPicker("Text color", spec.textColor, vm.palette) { spec = spec.copy(textColor = it) }
                    SlotPicker("Border color", spec.border, vm.palette) { spec = spec.copy(border = it) }
                    Text("Pattern", style = MaterialTheme.typography.titleSmall)
                    ChipRow {
                        FramePattern.entries.forEach { p ->
                            PxChip(spec.pattern == p, { spec = spec.copy(pattern = p) }, label = { Text(p.label) })
                        }
                    }
                    if (spec.pattern != FramePattern.NONE) {
                        SlotPicker("Pattern color", spec.patternColor, vm.palette) { spec = spec.copy(patternColor = it) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PxSwitch(spec.outline, { spec = spec.copy(outline = it) })
                        Text("Line around the photo", Modifier.padding(start = 8.dp))
                    }
                    if (spec.outline) SlotPicker("Line color", spec.outlineColor, vm.palette) { spec = spec.copy(outlineColor = it) }
                    Text("Follows the palette.", style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    AppTextButton(shape = btnShape(), onClick = { spec = FrameSpec() }) { Text("Reset") }
                    Spacer(Modifier.weight(1f))
                    AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Cancel") }
                    AppButton(shape = btnShape(), onClick = { vm.updateFrameSpec(spec); onDismiss() }) { Text("Use border") }
                }
            }
        }
    }
}

/** A pop-up's picture: as wide as it gets, but on a phone on its side only part of the height, so the controls show too. */
@Composable
internal fun Modifier.pictureSize(ratio: Float): Modifier {
    val tall = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    return if (tall >= 480) fillMaxWidth().aspectRatio(ratio)
        else fillMaxWidth().height((tall * 0.45f).dp).wrapContentSize(Alignment.Center).aspectRatio(ratio, matchHeightConstraintsFirst = true)
}

/** The first [n] letters of [s], never splitting an emoji. */
private fun takeLetters(s: String, n: Int): String = if (PixelFont.length(s) <= n) s else s.substring(0, s.offsetByCodePoints(0, n))

@Composable
private fun SlotPicker(label: String, selected: Int, palette: Palette, onPick: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(110.dp))
        palette.colors.forEachIndexed { i, c ->
            val col = Color(0xFF000000 or c.toLong())
            // The picked one gets a ✓ in whichever palette shade stands out on it, so even the lightest shows.
            val mark = Color(0xFF000000 or (if (col.luminance() > 0.45f) palette.colors[3] else palette.colors[0]).toLong())
            Box(
                Modifier.padding(end = 8.dp).size(36.dp).clip(pxShape(8.dp))
                    .background(col)
                    .border(if (i == selected) 3.dp else 1.dp, if (i == selected) mark else MaterialTheme.colorScheme.outline, pxShape(8.dp))
                    .clickable { onPick(i) }
                    .semantics { if (i == selected) contentDescription = "Picked" },
                contentAlignment = Alignment.Center,
            ) { if (i == selected) CheckMark(mark) }
        }
    }
}

/** The app name drawn with the pixel font, for the Game Boy look. */
@Composable
private fun PixelTitle(text: String, palette: Palette) {
    val bmp = remember(text, palette) {
        val w = PixelFont.width(text, 1) + 2
        val px = IntArray(w * 9)
        PixelFont.draw(text, 1, 1, 1) { x, y -> px[y * w + x] = palette.argb(0) }
        android.graphics.Bitmap.createBitmap(px, w, 9, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    // One grid cell per font pixel, like all the other text.
    val cell = LocalScreenGrid.current?.unit ?: 6
    val h = with(androidx.compose.ui.platform.LocalDensity.current) { (9 * cell).toDp() }
    Image(bmp, text, Modifier.height(h).aspectRatio(bmp.width / 9f), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None)
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrintDialog(vm: CamViewModel, photos: List<CameraSave.Photo>, onManage: () -> Unit, onPrinted: () -> Unit = {}, onDismiss: () -> Unit) {
    var chosen by remember { mutableStateOf(vm.printers.firstOrNull()?.id) }
    // One again every time: an old number would waste paper.
    var copies by remember { mutableIntStateOf(1) }
    var pickSize by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.sfx(Sfx.OPEN) }
    ShowingPicture(vm, print = true)
    val printer = vm.printers.firstOrNull { it.id == chosen } ?: vm.printers.firstOrNull()
    val first = photos.firstOrNull()
    // Ask the printer what's loaded and select it, so the size is right without picking it by hand.
    var detecting by remember { mutableStateOf(false) }
    var detected by remember { mutableStateOf<MediaDetect.Result?>(null) }
    LaunchedEffect(printer?.id) {
        detected = null
        val p = printer ?: return@LaunchedEffect
        if (p.model == PrinterModel.EPSON) return@LaunchedEffect
        detecting = true
        val r = vm.detectMedia(p)
        detecting = false
        detected = r
        if (r?.media != null) vm.sfx(Sfx.DETECTED)
        r?.media?.let { m -> vm.printers.firstOrNull { it.id == p.id }?.takeIf { it.mediaId != m.id }?.let { vm.savePrinter(it.copy(mediaId = m.id)) } }
    }
    val preview by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, first, printer?.media, vm.printScaleTick, vm.printDarkness, vm.printGrid, vm.printFill, vm.printSmooth, vm.lookKey) {
        value = if (first == null || printer == null) null else withContext(Dispatchers.Default) { dotsBitmap(vm.printPreview(first, printer.media, vm.printScale(printer)), ThermalProfile.of(printer.model)) }
    }
    AppDialog(
        onDismissRequest = { vm.sfx(Sfx.CLOSE); onDismiss() },
        title = { Text(if (photos.size == 1) "Print ${photos[0].title}" else "Print ${photos.size} photos") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (vm.printers.isEmpty()) {
                    Text("No printer yet.")
                    AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = onManage) { Text("Find printers…") }
                    return@Column
                }
                // One line per choice; the full lists only open when asked for.
                if (vm.printers.size == 1) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(printer?.let { printerName(vm, it) } ?: "", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    AppTextButton(shape = btnShape(), onClick = onManage) { Text("Printers…") }
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { ChipRow { vm.printers.forEach { p -> PxChip(p.id == printer?.id, { chosen = p.id }, { Text(printerName(vm, p)) }) } } }
                    AppTextButton(shape = btnShape(), onClick = onManage, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)) { Text("Printers…") }
                }
                if (printer != null) {
                    val d = detected
                    val epson = printer.model == PrinterModel.EPSON
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(printer.media.label, style = MaterialTheme.typography.titleSmall)
                            if (!epson) Text(
                                when {
                                    detecting -> "Checking…"
                                    d == null -> "Couldn't check"
                                    d.media?.id == printer.media.id -> "In the printer"
                                    d.media != null -> "Printer has ${d.media.label}"
                                    else -> "Printer has \"${d.reported}\""
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        AppTextButton(shape = btnShape(), onClick = { pickSize = !pickSize }) { Text(if (pickSize) "Done" else "Change") }
                    }
                    if (pickSize) ChipRow {
                        printer.model.media.forEach { m ->
                            PxChip(m.id == printer.media.id, { vm.sfx(Sfx.CLICK); vm.savePrinter(printer.copy(mediaId = m.id)); pickSize = false }, { Text(m.label) })
                        }
                    }
                    val b = preview
                    Box(Modifier.fillMaxWidth().background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline).padding(8.dp), contentAlignment = Alignment.Center) {
                        if (b == null) Box(Modifier.fillMaxWidth(0.6f).height(40.dp), contentAlignment = Alignment.Center) { PxProgress(null) }
                        else ZoomImage(b, "Print preview. Pinch or double-tap to zoom.", Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height))
                    }
                    Nudge("Copies", copies, 1..20) { vm.sfx(Sfx.CLICK); copies = it }
                    Text("Darkness", style = MaterialTheme.typography.titleSmall)
                    PxSteps(vm.printDarkness, PrintJobs.DARKNESS_STEPS) { vm.updatePrintDarkness(it) }
                    // Smooth = the screen look in fine dots; Fill width = bigger pixels (Smooth: white sides cut); Grid = lines between pixels.
                    ChipRow {
                        PxChip(vm.printSmooth, { vm.updatePrintSmooth(!vm.printSmooth) }, { Text("Smooth") })
                        PxChip(vm.printFill, { vm.updatePrintFill(!vm.printFill) }, { Text("Fill width") })
                        if (!vm.printSmooth && vm.framedSize.let { (w, h) -> PrintJobs.gridFits(printer.media, w, h) }) PxChip(vm.printGrid, { vm.updatePrintGrid(!vm.printGrid) }, { Text("Grid") })
                    }
                    // The same effect switches as the photo viewer; the print preview above follows them.
                    if (vm.printSmooth && (!vm.lcd.enabled || !vm.lcd.crt && vm.lcd.screen in listOf(ScreenKind.DMG, ScreenKind.POCKET))) {
                        val l = vm.lcd
                        ChipRow {
                            PxChip(l.shadow > 0, { vm.updateLcd(l.copy(enabled = true, shadow = (l.shadow + 1) % 3)) },
                                { Text(listOf("No shadow", "Soft shadow", "Strong shadow")[l.shadow]) })
                            PxChip(l.boldGrid, { vm.updateLcd(l.copy(enabled = true, boldGrid = !l.boldGrid)) }, { Text("Bold grid") })
                            PxChip(l.grain, { vm.updateLcd(l.copy(enabled = true, grain = !l.grain)) }, { Text("Grain") })
                        }
                    }
                }
            }
        },
        confirmButton = {
            AppButton(shape = btnShape(), enabled = printer != null && vm.busy == null, onClick = { printer?.let { vm.print(photos, it, copies) }; onPrinted(); onDismiss() }) { Text((photos.size * copies).let { if (it > 1) "Print $it" else "Print" }) }
        },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onDismiss() }) { Text("Cancel") } },
    )
}

/** The model without its maker ("QL-710W"), with how it's reached when there are two of the same. */
private fun printerName(vm: CamViewModel, p: SavedPrinter): String = p.model.short.let { n -> when {
    vm.printers.count { it.model == p.model } <= 1 -> n
    p.isUsb -> "$n (USB)"
    else -> "$n (${p.serviceName ?: p.host})"
} }

private fun dotsBitmap(d: Dots, profile: ThermalProfile): androidx.compose.ui.graphics.ImageBitmap {
    // As it comes out on thermal paper (dot gain, blotchy dark areas, deep grey ink), not plain black and white.
    val px = PrintJobs.thermalLook(d, profile)
    return android.graphics.Bitmap.createBitmap(px, d.w, d.h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrintersDialog(vm: CamViewModel, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { vm.sfx(Sfx.OPEN) }
    DisposableEffect(Unit) { vm.startDiscovery(); onDispose { vm.stopDiscovery() } }
    var manualHost by remember { mutableStateOf("") }
    var manualModel by remember { mutableStateOf(PrinterModel.QL) }
    var byAddress by remember { mutableStateOf(false) }
    // Removed while this is open, with where each was: Undo puts it back, calibration and all.
    var removed by remember { mutableStateOf(listOf<Pair<SavedPrinter, Int>>()) }
    val focus = LocalFocusManager.current
    AppDialog(
        onDismissRequest = { vm.sfx(Sfx.CLOSE); onDismiss() },
        title = { Text("Printers") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (vm.printers.isNotEmpty()) {
                    vm.printers.forEachIndexed { i, p ->
                        if (i > 0) HorizontalDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.model.label, style = MaterialTheme.typography.titleSmall)
                                Text(when {
                                    p.isUsb -> "USB"
                                    p.serviceName != null -> "Wi-Fi"
                                    else -> "${p.host}:${p.port}"
                                }, style = MaterialTheme.typography.bodySmall)
                            }
                            AppTextButton(shape = btnShape(), onClick = { removed = removed + (p to vm.removePrinter(p)) }) { Text("Remove") }
                        }
                        PrinterCalibrate(vm, p)
                    }
                    HorizontalDivider()
                }
                removed.filter { (p, _) -> vm.printers.none { it.id == p.id || it.samePlace(p) } }.forEach { gone ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${gone.first.model.label} removed.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        AppTextButton(shape = btnShape(), onClick = { vm.putBackPrinter(gone.first, gone.second); removed = removed - gone }) { Text("Undo") }
                    }
                }
                val context = LocalContext.current
                var usbList by remember { mutableStateOf(UsbPrinter.connected(context)) }
                LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); usbList = UsbPrinter.connected(context) } }
                val freshUsb = usbList.filter { (d, _) -> vm.printers.none { it.serviceName == UsbPrinter.key(d) } }
                if (freshUsb.isNotEmpty()) {
                    Text("Plugged in by USB", style = MaterialTheme.typography.titleSmall)
                    freshUsb.forEach { (d, m) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m?.label ?: UsbPrinter.name(d))
                                Text(if (m == null) "Unknown printer" else "USB", style = MaterialTheme.typography.bodySmall)
                            }
                            m?.let { model ->
                                AppButton(shape = btnShape(), onClick = { vm.addPrinter(SavedPrinter(model, UsbPrinter.key(d), "usb", 0, model.media.first().id)) }) { Text("Add") }
                            }
                        }
                    }
                    HorizontalDivider()
                }
                Text("On this Wi-Fi", style = MaterialTheme.typography.titleSmall)
                val fresh = vm.found.filter { f -> vm.printers.none { it.serviceName == f.serviceName || !it.isUsb && it.host == f.host && it.port == f.port } }
                // Looking (20 s), then what it found, or none and a way to look again.
                if (vm.discovering) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.width(80.dp)) { PxProgress(null) }
                    Text("Looking for printers…", style = MaterialTheme.typography.bodySmall)
                } else if (fresh.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (vm.found.isEmpty()) "None found." else "No other printers.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); vm.startDiscovery() }) { Text("Look again") }
                }
                fresh.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.model?.label ?: f.serviceName)
                            Text(if (f.model == null) "Unknown printer" else f.host, style = MaterialTheme.typography.bodySmall)
                        }
                        f.model?.let { m ->
                            AppButton(shape = btnShape(), onClick = { vm.addPrinter(SavedPrinter(m, f.serviceName, f.host, f.port, m.media.first().id)) }) { Text("Add") }
                        }
                    }
                }
                HorizontalDivider()
                // Rarely needed (a printer the Wi-Fi search can't see): one button until asked for.
                if (!byAddress) AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLICK); byAddress = true }) { Text("Add by address…") }
                else {
                Text("Add by address", style = MaterialTheme.typography.titleSmall)
                ChipRow {
                    PrinterModel.entries.forEach { m -> PxChip(manualModel == m, { manualModel = m }, { Text(m.short) }) }
                }
                AppTextField(
                    manualHost, { manualHost = it.trim() }, label = { Text("IP address") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = manualHost.isNotBlank(), onClick = {
                    val (h, port) = manualHost.split(":").let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 9100) }
                    vm.addPrinter(SavedPrinter(manualModel, null, h, port, manualModel.media.first().id)); manualHost = ""; byAddress = false
                }) { Text("Add printer") }
                }
            }
        },
        confirmButton = { AppButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); onDismiss() }) { Text("Done") } },
    )
}


/**
 * Calibrate one saved printer: prints a strip with five numbered rows; the row picked is kept for this printer
 * and its paper (`printScale`). None right: one more strip further that way.
 */
@Composable
private fun PrinterCalibrate(vm: CamViewModel, p: SavedPrinter) {
    // The strip printed last (its rows' scales), while waiting for a pick.
    var strip by remember(p.id) { mutableStateOf<List<Double>?>(null) }
    val tuned = remember(vm.printScaleTick, p.id, p.mediaId) { vm.printScale(p) != 1.0 }
    val speed = remember(vm.printScaleTick, p.id) { vm.printSpeed(p) }
    // Slow is cleaner; each speed has its own calibration.
    if (p.model.speeds.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Speed", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 12.dp))
        ChipRow { p.model.speeds.forEach { s -> PxChip(speed == s, { vm.pickPrintSpeed(p, s); strip = null }, { Text(s.label) }) } }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (tuned) "Calibrated" else "Not calibrated", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = vm.busy == null, onClick = {
            vm.sfx(Sfx.CLICK); PrintJobs.CALIBRATE_FIRST.let { vm.printCalibration(p, it); strip = it }
        }) { GbIcon(Icons.Default.Print); Text("Calibrate") }
    }
    strip?.let { st ->
        Text("Which row looks right?", style = MaterialTheme.typography.bodyMedium)
        // The four boxes as they should come out, and the two ways it goes wrong.
        ShadeBoxes("Good", listOf(0xFFF4F2EC, 0xFFB4B2AE, 0xFF6C6A6A, 0xFF201E20), good = true)
        ShadeBoxes("Too light", listOf(0xFFF4F2EC, 0xFFEAE8E2, 0xFFB0AEAA, 0xFF504E50), good = false)
        ShadeBoxes("Too dark", listOf(0xFFF4F2EC, 0xFF7A7878, 0xFF2C2A2C, 0xFF201E20), good = false)
        ChipRow {
            st.forEachIndexed { i, sc -> PxChip(false, { vm.setPrintScale(p, sc); vm.sfx(Sfx.SAVED); strip = null }, { Text("${i + 1}") }) }
        }
        ChipRow {
            PxChip(false, { PrintJobs.calibrateNext(st, darker = true).let { vm.printCalibration(p, it); strip = it } }, { Text("All too light") })
            PxChip(false, { PrintJobs.calibrateNext(st, darker = false).let { vm.printCalibration(p, it); strip = it } }, { Text("All too dark") })
            PxChip(false, { vm.sfx(Sfx.CLOSE); strip = null }, { Text("Cancel") })
        }
    }
}

/** A calibration row drawn as it comes out of the printer: four boxes on thermal paper, with what it means. */
@Composable
private fun ShadeBoxes(label: String, shades: List<Long>, good: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.foundation.Canvas(Modifier.width(112.dp).height(28.dp).noGrid()
            .border(if (good) 2.dp else 1.dp, if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)) {
            drawRect(Color(shades[0]))
            val gap = size.height * 0.16f; val bw = (size.width - gap * 5) / 4; val bh = size.height - gap * 2
            shades.forEachIndexed { i, c ->
                val at = Offset(gap + i * (bw + gap), gap)
                drawRect(Color(c), at, androidx.compose.ui.geometry.Size(bw, bh))
                // The white box is a line around paper, as on the strip.
                if (i == 0) drawRect(Color(shades[3]), at, androidx.compose.ui.geometry.Size(bw, bh), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            }
        }
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun UpdateCard(vm: CamViewModel, r: Release, progress: Float?, onUpdate: () -> Unit, onLater: (() -> Unit)? = null) {
    AppCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("New version ${r.version}", style = MaterialTheme.typography.titleMedium)
            if (r.notes.isNotBlank()) Text(r.notes, style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (progress != null && vm.gbMode) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FillingCart(vm, progress); Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.titleMedium)
            } else if (progress != null) PxProgress(progress)
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(shape = btnShape(), onClick = onUpdate) { GbIcon(Icons.Default.SystemUpdate); Text("Update") }
                if (onLater != null) AppTextButton(shape = btnShape(), onClick = onLater) { Text("Later") }
            }
        }
    }
}

/**
 * An image you can pinch or double-tap to zoom and drag around when zoomed. One finger at 1x is left alone, so a
 * scrolling dialog around it still scrolls. Pixel-sharp once zoomed past 1 bitmap pixel per screen pixel.
 */
@Composable
private fun ZoomImage(b: androidx.compose.ui.graphics.ImageBitmap, description: String, modifier: Modifier, key: Any? = null, onSwipe: ((Int) -> Unit)? = null, over: @Composable () -> Unit = {}) {
    var zoom by remember(key, b.width, b.height) { mutableStateOf(1f) }
    var pan by remember(key, b.width, b.height) { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(modifier.clipToBounds().noGrid()) {
        val boxW = constraints.maxWidth.toFloat(); val boxH = constraints.maxHeight.toFloat()
        fun clampPan(o: Offset, z: Float) = Offset(
            o.x.coerceIn(-boxW * (z - 1) / 2, boxW * (z - 1) / 2),
            o.y.coerceIn(-boxH * (z - 1) / 2, boxH * (z - 1) / 2))
        // Even pixels at the fitted size (see evenPixels); zoomed in, the pixels are big enough to draw them plainly.
        val k = kotlin.math.ceil(boxW / b.width).toInt().coerceIn(1, 8)
        val even = remember(b, k) { if (k == 1 && boxW.toInt() == b.width) b else evenPixels(b.asAndroidBitmap(), k).asImageBitmap() }
        Image(
            even, description,
            modifier = Modifier.fillMaxSize()
                .pointerInput(key) { detectTapGestures(onDoubleTap = { zoom = if (zoom > 1f) 1f else 3f; pan = Offset.Zero }) }
                .pointerInput(key) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        // Not zoomed in: a sideways swipe goes to the next or previous photo.
                        var swipe = 0f; var pinched = false
                        do {
                            val event = awaitPointerEvent()
                            val pinching = event.changes.count { it.pressed } >= 2
                            if (pinching) pinched = true
                            if (pinching || zoom > 1f) {
                                zoom = (zoom * event.calculateZoom()).coerceIn(1f, 8f)
                                pan = clampPan(pan + event.calculatePan(), zoom)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else swipe += event.calculatePan().x
                        } while (event.changes.any { it.pressed })
                        if (onSwipe != null && !pinched && zoom <= 1f && abs(swipe) > boxW * 0.2f) onSwipe(if (swipe < 0) 1 else -1)
                    }
                }
                .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y },
            contentScale = ContentScale.FillBounds,
            filterQuality = if (zoom > 1.5f) FilterQuality.None else FilterQuality.Low,
        )
        if (zoom <= 1f) over()
    }
}

/** One shockwave going out from a hit photo. */
private class Wave(val center: Offset, val start: Long, val strength: Float)
private const val WAVE_LIFE_NS = 1_100_000_000L
/** How fast a shockwave crosses the grid, in dp per second. */
private const val WAVE_SPEED_DP = 2200f

/**
 * One album slot while the camera is being read: an empty frame until the photo has come off the cart, then the
 * chosen entrance. Pixels lays the tiles down in the order the data arrived, Tetris drops the tile rows onto a
 * stack from the bottom up, Shuffle slides scattered tiles home, Pop springs the whole photo in.
 */
/** [b] washed toward white by [white] (0..1), or with its colours turned over: the load-in's Fade and Pop for a picture that isn't four shades. */
private fun tinted(b: android.graphics.Bitmap, white: Float = 0f, invert: Boolean = false): ImageBitmap {
    val out = android.graphics.Bitmap.createBitmap(b.width, b.height, android.graphics.Bitmap.Config.ARGB_8888)
    val m = if (invert) floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)
        else { val k = 1f - white; floatArrayOf(k, 0f, 0f, 0f, 255f * white, 0f, k, 0f, 0f, 255f * white, 0f, 0f, k, 0f, 255f * white, 0f, 0f, 0f, 1f, 0f) }
    android.graphics.Canvas(out).drawBitmap(b, 0f, 0f, android.graphics.Paint().apply { colorFilter = android.graphics.ColorMatrixColorFilter(m) })
    return out.asImageBitmap()
}

@Composable
internal fun LiveThumb(index: Int, p: CameraSave.Photo?, palette: Palette, effect: LoadEffect, sound: (Sfx?, Float) -> Unit,
                      picked: Boolean = false, bare: Boolean = false, onLongClick: (() -> Unit)? = null,
                      /** Any other picture (a 3D photo's tile) coming in the same way, instead of [p]'s Game Boy pixels. */
                      picture: ImageBitmap? = null, number: Boolean = true, onClick: (() -> Unit)? = null) {
    // Opened big it's in a window over everything: nothing can fall into that.
    @Suppress("NAME_SHADOWING") val effect = if (bare && effect == LoadEffect.PARCEL) LoadEffect.PIXELS else effect
    val gb = LocalGbLook.current
    // Player: in its glass block from the start, like the finished album's; things fly onto the photo inside it.
    val cubed = LocalPlayerLook.current && !bare
    val ctr = LocalCtrLook.current && !bare
    var bounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val a = remember(index, p != null) { androidx.compose.animation.core.Animatable(0f) }
    val whole by remember(a) { androidx.compose.runtime.derivedStateOf { a.value >= 1f } }
    // A present: nothing on its place before it, and its frame and number come out with the photo ([drawPresent]).
    val wrapped = ctr && effect == LoadEffect.PRESENT && !(whole && p != null)
    Box(Modifier.fillMaxWidth().aspectRatio(128f / 112f).noGrid(!cubed || whole)
        .then(if (effect.flies || effect == LoadEffect.PARCEL) Modifier.onGloballyPositioned {
            val r = androidx.compose.ui.geometry.Rect(it.localToRoot(Offset.Zero), Size(it.size.width.toFloat(), it.size.height.toFloat()))
            bounds = if (cubed) PlayerLook.photoSpot(r, it.findRootCoordinates().size.toSize()) else r } else Modifier)
        .graphicsLayer { if (picked && !gb && !ctr) { scaleX = 0.86f; scaleY = 0.86f } }
        // Player: no block before its photo: it's built as the picture comes in, the same way.
        .then(with(PlayerLook) { Modifier.cube(cubed, index, part = { val v = a.value; when {
            p != null && v >= 1f -> null
            p == null || effect == LoadEffect.PARCEL -> PlayerLook.BlockPart(alpha = 0f, photo = false, slot = 1f)
            effect.flies -> { val nth = IntArray(FlyIn.N); FlyIn.order(index, effect == LoadEffect.BITS).forEachIndexed { k, b -> nth[b] = k }
                PlayerLook.BlockPart(cells = { v >= FlyIn.land(nth[it]) }, photo = false, slot = 1f - v) }
            effect == LoadEffect.TETRIS -> PlayerLook.BlockPart(from = 1f - (0 until 14).count { tetrisFall(v, it) >= 1f } / 14f, photo = false, slot = 1f - v)
            effect == LoadEffect.SCANLINE -> PlayerLook.BlockPart(to = v, photo = false, slot = 1f - v)
            else -> PlayerLook.BlockPart(alpha = v * v, photo = false, slot = 1f - v) } }) })
        // The same outline as the finished album's photos, so nothing changes when the album takes over: in 3DS the
        // same print frame, square (the owner saw rounded, frameless tiles until a read was done).
        .then(when { bare || cubed -> Modifier; ctr -> with(CtrControls) { Modifier.print(picked, film = false) { if (wrapped && !picked) 0f else 1f } }.then(if (effect == LoadEffect.PRESENT) Modifier else Modifier.clipToBounds())
            else -> Modifier.clip(pxShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant).border(1.dp, MaterialTheme.colorScheme.outline, pxShape(6.dp)) })
        .then(if (onClick != null) Modifier.combinedClickable(onLongClickLabel = onLongClick?.let { "Select" }, onLongClick = onLongClick, onClick = onClick) else Modifier)
    ) {
        if (p != null) {
            // Every frame of every effect draws from ×3 pictures with smoothing, like the album: even pixels at any size.
            // Once in, the same even-pixel picture the album shows, so nothing changes when the album takes over.
            // A picture of its own is laid on the same ×3 grid (384 × 336), so every effect cuts it the same way.
            val pic = remember(picture) { picture?.asAndroidBitmap()?.let { android.graphics.Bitmap.createScaledBitmap(it.copy(android.graphics.Bitmap.Config.ARGB_8888, false), 128 * 3, 112 * 3, true) } }
            val even = remember(p, palette, pic) { pic?.asImageBitmap() ?: evenPixels(PhotoRenderer.render(p, palette)).asImageBitmap() }
            // Mosaic: the photo in ever smaller blocks. Fade: the camera's own fade-in, one shade step at a time.
            val mosaic = remember(p, palette, effect) {
                if (effect != LoadEffect.MOSAIC) emptyList() else {
                    val full = pic ?: PhotoRenderer.render(p, palette)
                    listOf(16, 8, 4, 2).map { b ->
                        val small = android.graphics.Bitmap.createScaledBitmap(full, 128 / b, 112 / b, true)
                        android.graphics.Bitmap.createScaledBitmap(small, 128 * 3, 112 * 3, false).asImageBitmap()
                    }
                }
            }
            val fades = remember(p, palette, effect, pic) {
                if (effect != LoadEffect.FADE) emptyList() else if (pic != null) (0..2).map { k -> tinted(pic, white = 1f - (k + 1) / 4f) } else (0..2).map { k ->
                    PhotoRenderer.render(CameraSave.Photo(p.index, p.slot, p.width, p.height,
                        ByteArray(p.pixels.size) { i -> minOf(p.pixels[i].toInt(), k).toByte() }, p.deleted, p.empty), palette).let { evenPixels(it) }.asImageBitmap()
                }
            }
            // Pop blinks the photo in with its shades swapped, like a Game Boy screen flashing.
            val inverted = remember(p, palette, effect) {
                if (effect != LoadEffect.OFF) null else pic?.let { tinted(it, invert = true) } ?: evenPixels(PhotoRenderer.render(p, palette.copy(colors = palette.colors.reversed()))).asImageBitmap()
            }
            val scatter = remember(index) {
                val r = java.util.Random(index * 104729L)
                FloatArray(224 * 3) { if (it % 3 == 2) r.nextFloat() * 0.4f else r.nextFloat() }
            }
            if (effect.flies) androidx.compose.runtime.DisposableEffect(index) {
                FlyIn.flights[index] = FlyIn.Flight(even, { bounds }, { a.value }, FlyIn.order(index, effect == LoadEffect.BITS), bits = effect == LoadEffect.BITS)
                onDispose { FlyIn.flights.remove(index) }
            }
            // In the package until it has fallen onto this spot ([ParcelOverlay]).
            val drop = remember(index, even) { if (effect == LoadEffect.PARCEL) Parcel.drop(index, even) { bounds } else null }
            if (drop != null) androidx.compose.runtime.DisposableEffect(drop) { Parcel.drops[index] = drop; onDispose { if (Parcel.drops[index] === drop) Parcel.drops.remove(index) } }
            LaunchedEffect(index) {
                if (drop != null) {
                    kotlinx.coroutines.withTimeoutOrNull(9000) { androidx.compose.runtime.snapshotFlow { drop.down }.first { it } }
                    drop.down = true; a.snapTo(1f); return@LaunchedEffect
                }
                var step = -1
                a.animateTo(1f, androidx.compose.animation.core.tween(loadFxMs(effect).toInt(), easing = androidx.compose.animation.core.LinearEasing)) {
                    when (effect) {
                        // A tick per tile row, climbing as the photo fills in.
                        LoadEffect.PIXELS -> { val row = (value * 14).toInt(); if (row != step && row < 14) { step = row; sound(null, row / 13f) } }
                        // A thunk each time a row lands.
                        LoadEffect.TETRIS -> { val landed = (0 until 14).count { k -> tetrisFall(value, k) >= 1f }; if (landed != step && landed > 0) { step = landed; sound(Sfx.LAND, 0f) } }
                        LoadEffect.SHUFFLE -> if (step < 0) { step = 0; sound(Sfx.SWISH, 0f) }
                        // Two shakes, and the pop when it opens.
                        LoadEffect.PRESENT -> { val k = if (value >= PRESENT_OPENS) 3 else if (value >= 0.36f) 2 else if (value >= 0.2f) 1 else 0
                            if (k != step) { step = k; when (k) { 1, 2 -> sound(null, 0.3f * k); 3 -> sound(Sfx.POP, 1f) } } }
                        LoadEffect.SMOOTH, LoadEffect.RANDOM_PHOTO, LoadEffect.RANDOM_READ, LoadEffect.PARCEL -> {}
                        LoadEffect.OFF -> { val k = popStep(value); if (k != step && k == 1) { step = k; sound(null, 1f) } }
                        LoadEffect.SPIRAL -> { val k = (value * 14).toInt(); if (k != step && k < 14) { step = k; sound(null, k / 13f) } }
                        LoadEffect.BLINDS -> { val k = (value * 8).toInt(); if (k != step && k < 8) { step = k; sound(null, k / 7f) } }
                        // A tick each few pieces landing, rising as the photo fills.
                        LoadEffect.FLY, LoadEffect.BITS -> { val k = (0 until FlyIn.N).count { value >= FlyIn.land(it) } / 7; if (k != step && k > 0) { step = k; sound(null, k / 8f) } }
                        // A tick per printed band, like the printer's head stepping the paper.
                        LoadEffect.PRINTER -> { val band = printerBand(value); if (band != step && band < 7) { step = band; sound(null, band / 6f) } }
                        LoadEffect.MOSAIC -> { val k = (value * 5).toInt().coerceAtMost(4); if (k != step) { step = k; sound(null, k / 4f) } }
                        LoadEffect.DISSOLVE -> { val k = (value * 10).toInt(); if (k != step && k < 10) { step = k; sound(null, k / 9f) } }
                        LoadEffect.FADE -> { val k = (value * 4).toInt().coerceAtMost(3); if (k != step) { step = k; sound(null, k / 3f) } }
                        LoadEffect.SCANLINE -> { val row = (value * 14).toInt(); if (row != step && row < 14) { step = row; sound(null, row / 13f) } }
                    }
                }
                if (effect != LoadEffect.PRESENT) sound(Sfx.POP, 0f)
            }
            // Fly in and Bits: each piece landing knocks the slot, harder as it fills; it sits still once the last one is in.
            // Game Boy jolts a whole photo pixel, the Player's glass block wobbles, the 3DS print gives a soft bounce.
            val glassLook = LocalPlayerLook.current; val softLook = LocalCtrLook.current
            Canvas(Modifier.matchParentSize().graphicsLayer {
                if (!effect.flies) return@graphicsLayer
                val v = a.value; val first = FlyIn.land(0)
                if (v < first || v >= 1f) return@graphicsLayer
                val landed = (0 until FlyIn.N).count { v >= FlyIn.land(it) }
                val hit = (landed / FlyIn.N.toFloat()).coerceIn(0.3f, 1f)
                val side = if (landed % 2 == 0) 1f else -1f
                when {
                    glassLook -> { rotationZ = side * 1.6f * hit; rotationY = -side * 4f * hit; cameraDistance = 12f * density }
                    softLook -> { val k = 1f + 0.035f * hit * (if (landed % 3 == 0) 1f else 0.4f); scaleX = k; scaleY = 2f - k }
                    else -> { val px = size.width / 128f; translationX = side * px * (if (hit > 0.6f) 2f else 1f); translationY = (if (landed % 4 == 0) px else 0f) }
                }
            }) {
                val v = a.value
                if (v >= 1f) {
                    drawImage(even, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
                    return@Canvas
                }
                val cw = size.width / 16f; val ch = size.height / 14f
                val px = size.width / 128f; val py = size.height / 112f
                fun tile(tx: Int, ty: Int, xf: Float, yf: Float) {
                    // Moving tiles step a whole photo pixel at a time, like Game Boy sprites (Shuffle, Tetris).
                    val x = kotlin.math.round(xf / px) * px; val y = kotlin.math.round(yf / py) * py
                    val x0 = x.roundToInt(); val y0 = y.roundToInt()
                    drawImage(even, IntOffset(tx * 8, ty * 8).x3(), IntSize(8, 8).x3(), IntOffset(x0, y0),
                        IntSize((x + cw).roundToInt() - x0, (y + ch).roundToInt() - y0), filterQuality = FilterQuality.Low)
                }
                when (effect) {
                    LoadEffect.PIXELS -> {
                        val shown = (v * 224).toInt().coerceAtMost(224)
                        for (i in 0 until shown) tile(i % 16, i / 16, i % 16 * cw, i / 16 * ch)
                        // The newest tiles glow for a moment, and a bright cursor sits where the next one goes.
                        for (i in maxOf(0, shown - 16) until shown) {
                            drawRect(Color.White.copy(alpha = 0.5f * (1f - (shown - i) / 16f)), Offset(i % 16 * cw, i / 16 * ch), Size(cw, ch))
                        }
                        if (shown < 224) drawRect(Color.White, Offset(shown % 16 * cw, shown / 16 * ch), Size(cw, ch))
                    }
                    LoadEffect.TETRIS -> for (k in 0 until 14) {
                        val f = tetrisFall(v, k)
                        if (f <= 0f) continue
                        val row = 13 - k
                        val y = row * ch - (1f - f * f) * (row * ch + ch)
                        for (tx in 0 until 16) tile(tx, row, tx * cw, y)
                    }
                    LoadEffect.SHUFFLE -> for (i in 0 until 224) {
                        val q = ((v - scatter[i * 3 + 2]) / 0.6f).coerceIn(0f, 1f)
                        val e = 1f - (1f - q) * (1f - q) * (1f - q)
                        val tx = i % 16; val ty = i / 16
                        tile(tx, ty, (scatter[i * 3] * 15f + (tx - scatter[i * 3] * 15f) * e) * cw, (scatter[i * 3 + 1] * 13f + (ty - scatter[i * 3 + 1] * 13f) * e) * ch)
                    }
                    LoadEffect.PRINTER -> {
                        // Like the printer: the paper rises out of a slot at the bottom, top of the picture first,
                        // in 16-pixel bands, each a quick feed then a pause while the next band prints.
                        val band = printerBand(v); val within = ((v * 7f) - band).coerceIn(0f, 1f)
                        val fed = ((band + minOf(1f, within * 2.5f)) / 7f).coerceAtMost(1f)
                        val shownH = (112 * fed).roundToInt()
                        if (shownH > 0) {
                            val py = size.height / 112f
                            val top = size.height - shownH * py
                            drawImage(even, IntOffset(0, 0).x3(), IntSize(128, shownH).x3(), IntOffset(0, top.roundToInt()),
                                IntSize(size.width.roundToInt(), size.height.roundToInt() - top.roundToInt()), filterQuality = FilterQuality.Low)
                            // The slot's shadow along the bottom while it's still printing.
                            if (fed < 1f) drawRect(Color.Black.copy(alpha = 0.25f), Offset(0f, size.height - py), Size(size.width, py))
                        }
                    }
                    LoadEffect.MOSAIC -> {
                        val k = (v * 5).toInt().coerceAtMost(4)
                        val img = if (k < 4) mosaic.getOrNull(k) else even
                        if (img != null) drawImage(img, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
                    }
                    LoadEffect.DISSOLVE -> {
                        // 4×4-pixel cells land in a random order, each with a quick flash.
                        val px = size.width / 128f; val py = size.height / 112f
                        for (c in 0 until 896) {
                            val at = scatter[(c % 224) * 3 + 2] * 2.2f + (c / 224) * 0.03f
                            val q = ((v * 1.05f - at) / 0.12f)
                            if (q <= 0f) continue
                            val cx = c % 32 * 4; val cy = c / 32 * 4
                            val x0 = (cx * px).roundToInt(); val y0 = (cy * py).roundToInt()
                            drawImage(even, IntOffset(cx, cy).x3(), IntSize(4, 4).x3(), IntOffset(x0, y0),
                                IntSize(((cx + 4) * px).roundToInt() - x0, ((cy + 4) * py).roundToInt() - y0), filterQuality = FilterQuality.Low)
                            if (q < 1f) drawRect(Color.White.copy(alpha = 0.7f * (1f - q)), Offset(x0.toFloat(), y0.toFloat()), Size(4 * px, 4 * py))
                        }
                    }
                    LoadEffect.FADE -> {
                        val k = (v * 4).toInt().coerceAtMost(3)
                        val img = if (k < 3) fades.getOrNull(k) else even
                        if (img != null) drawImage(img, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
                    }
                    LoadEffect.SCANLINE -> {
                        // A bright line sweeps down, drawing the photo one pixel row at a time.
                        val rows = (v * 112f).roundToInt().coerceIn(0, 112)
                        val py = size.height / 112f
                        if (rows > 0) drawImage(even, IntOffset(0, 0).x3(), IntSize(128, rows).x3(), IntOffset(0, 0),
                            IntSize(size.width.roundToInt(), (rows * py).roundToInt()), filterQuality = FilterQuality.Low)
                        if (rows < 112) {
                            drawRect(Color.White.copy(alpha = 0.9f), Offset(0f, rows * py), Size(size.width, py * 1.5f))
                            drawRect(Color.White.copy(alpha = 0.25f), Offset(0f, (rows - 3) * py), Size(size.width, py * 3f))
                        }
                    }
                    LoadEffect.SMOOTH -> drawImage(even, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                        alpha = (v * 1.6f).coerceIn(0f, 1f), filterQuality = FilterQuality.Low)
                    LoadEffect.OFF -> {
                        // In at once, no scaling (that would mix pixel sizes): a white flash, then a couple of
                        // blinks between the photo and its swapped shades.
                        val dst = IntSize(size.width.roundToInt(), size.height.roundToInt())
                        when (popStep(v)) {
                            0 -> {}
                            1 -> drawRect(Color.White)
                            2, 4 -> inverted?.let { drawImage(it, dstSize = dst, filterQuality = FilterQuality.Low) }
                            else -> drawImage(even, dstSize = dst, filterQuality = FilterQuality.Low)
                        }
                    }
                    LoadEffect.SPIRAL -> {
                        // Tiles laid down from the outside in, round and round.
                        val shown = (v * 1.15f * 224).toInt().coerceAtMost(224)
                        for (k in 0 until shown) { val i = SPIRAL_ORDER[k]; tile(i % 16, i / 16, i % 16 * cw, i / 16 * ch) }
                        if (shown in 1 until 224) { val i = SPIRAL_ORDER[shown - 1]; drawRect(Color.White.copy(alpha = 0.6f), Offset(i % 16 * cw, i / 16 * ch), Size(cw, ch)) }
                    }
                    // Still in the package, or falling: the tile stays empty.
                    LoadEffect.PARCEL -> {}
                    LoadEffect.PRESENT -> drawPresent(v, index, even)
                    LoadEffect.FLY, LoadEffect.BITS -> {
                        // Only the pieces that have landed; the ones on their way are drawn by [FlyInOverlay].
                        val ord = FlyIn.order(index, effect == LoadEffect.BITS)
                        val bw = size.width / FlyIn.COLS; val bh = size.height / FlyIn.ROWS
                        for (k in 0 until FlyIn.N) if (v >= FlyIn.land(k)) {
                            val b = ord[k]; val tx = b % FlyIn.COLS; val ty = b / FlyIn.COLS
                            val x0 = (tx * bw).roundToInt(); val y0 = (ty * bh).roundToInt()
                            drawImage(even, IntOffset(tx * 16, ty * 16).x3(), IntSize(16, 16).x3(), IntOffset(x0, y0),
                                IntSize(((tx + 1) * bw).roundToInt() - x0, ((ty + 1) * bh).roundToInt() - y0), filterQuality = FilterQuality.Low)
                        }
                    }
                    LoadEffect.BLINDS -> {
                        // Every 8-pixel band opens from its top edge at once, like slats turning.
                        val rows = (v * 1.1f * 8).toInt().coerceIn(0, 8)
                        val py = size.height / 112f
                        if (rows > 0) for (band in 0 until 14) {
                            val y0 = (band * 8 * py).roundToInt()
                            drawImage(even, IntOffset(0, band * 8).x3(), IntSize(128, rows).x3(), IntOffset(0, y0),
                                IntSize(size.width.roundToInt(), ((band * 8 + rows) * py).roundToInt() - y0), filterQuality = FilterQuality.Low)
                        }
                    }
                    LoadEffect.RANDOM_PHOTO, LoadEffect.RANDOM_READ -> drawImage(even, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
                }
            }
        }
        // An album place's number; the card's 3D photos have none (as their finished tiles).
        if (number && !wrapped) Text("%02d".format(index + 1), color = Color.White, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomEnd).background(Color(0x99000000)).padding(horizontal = 4.dp))
        if (picked) PickedMark(ring = !cubed && !ctr)
    }
}

/** How much deleted photos are darkened. */
private const val DELETED_DIM = 0.42f

/** A 40 × 40 pixel X, 3 pixels thick, and the 1-pixel outline around it, in photo pixels. */
private val X_MASK = BooleanArray(1600) { i -> val x = i % 40; val y = i / 40; kotlin.math.abs(x - y) <= 1 || kotlin.math.abs(x + y - 39) <= 1 }
private val X_EDGE = BooleanArray(1600) { i ->
    val x = i % 40; val y = i / 40
    !X_MASK[i] && (-1..1).any { dy -> (-1..1).any { dx -> val xx = x + dx; val yy = y + dy; xx in 0..39 && yy in 0..39 && X_MASK[yy * 40 + xx] } }
}

/**
 * The deleted mark: a pixel X in the middle of a photo, drawn on the photo's own pixel grid (so it never looks
 * finer or blurrier than the photo), [rows] photo pixels lower (negative: higher).
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.pixelX(light: Color, dark: Color, rows: Int = 0) {
    val pw = size.width / 128f; val ph = size.height / 112f
    for (i in 0 until 1600) {
        val c = when { X_MASK[i] -> light; X_EDGE[i] -> dark; else -> continue }
        val x = 44 + i % 40; val y = 36 + i / 40 + rows
        if (y < 0 || y >= 112) continue
        val x0 = (x * pw).roundToInt(); val y0 = (y * ph).roundToInt()
        drawRect(c, Offset(x0.toFloat(), y0.toFloat()), Size(((x + 1) * pw).roundToInt() - x0.toFloat(), ((y + 1) * ph).roundToInt() - y0.toFloat()))
    }
}

/** Pop's steps: 0 nothing, 1 white flash, 2 swapped shades, 3 photo, 4 swapped, 5 photo. */
private fun popStep(v: Float) = when {
    v < 0.10f -> 0; v < 0.20f -> 1; v < 0.32f -> 2; v < 0.44f -> 3; v < 0.54f -> 4; else -> 5
}

/** The 16 × 14 photo tiles in spiral order, from the top-left corner inwards. */
private val SPIRAL_ORDER: IntArray = run {
    val out = ArrayList<Int>(224)
    var top = 0; var bottom = 13; var left = 0; var right = 15
    while (top <= bottom && left <= right) {
        for (x in left..right) out += top * 16 + x
        for (y in top + 1..bottom) out += y * 16 + right
        if (top < bottom) for (x in right - 1 downTo left) out += bottom * 16 + x
        if (left < right) for (y in bottom - 1 downTo top + 1) out += y * 16 + left
        top++; bottom--; left++; right--
    }
    out.toIntArray()
}

/** Which of the printer's 7 bands (16 pixel rows each) is feeding at [v]. */
private fun printerBand(v: Float) = (v * 7f).toInt().coerceIn(0, 7)

/** How far row [k] (0 = bottom row) has fallen at [v]: rows drop one after another and land, bottom first. */
private fun tetrisFall(v: Float, k: Int): Float {
    val fall = 0.22f
    return ((v - k * (1f - fall) / 13f) / fall).coerceIn(0f, 1f)
}

/**
 * Your own picture turned into a Game Boy Camera photo: 128 × 112, four shades, the camera's own dithering. Pinch to
 * zoom and drag to place it in the frame; brightness and contrast work like the camera's; the preview is in the
 * picked palette.
 */
@Composable
private fun ConvertDialog(vm: CamViewModel, src: android.graphics.Bitmap) {
    val luma = remember(src, vm.convertZoom, vm.convertX, vm.convertY) { cameraLuma(src, vm.convertZoom, vm.convertX, vm.convertY) }
    val px = remember(luma, vm.convertBrightness, vm.convertContrast) { GbPicture.fromLuma(luma, vm.convertBrightness, vm.convertContrast) }
    val layers = remember(src, vm.convertColor, vm.convertZoom, vm.convertX, vm.convertY, vm.convertBrightness, vm.convertContrast) {
        if (vm.convertColor) vm.convertLayers(src) else null
    }
    val bmp = remember(px, layers, vm.palette) {
        val p = CameraSave.Photo(98, -1, GbPicture.W, GbPicture.H, px, deleted = false, empty = false, color = layers)
        evenPixels(PhotoRenderer.render(p, vm.palette)).asImageBitmap()
    }
    AppDialog(
        onDismissRequest = { vm.cancelConvert() },
        title = { Text("Your picture") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Pinch and drag move the picture under the frame: dragging right shows more of its left side.
                Image(bmp, "Your picture as a Game Boy Camera photo. Pinch to zoom, drag to move it.",
                    Modifier.onGloballyPositioned { c -> vm.convertAt = androidx.compose.ui.geometry.Rect(c.positionOnScreen(), androidx.compose.ui.geometry.Size(c.size.width.toFloat(), c.size.height.toFloat())) }
                        .pictureSize(128f / 112f).noGrid().pointerInput(src) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            vm.convertZoom = (vm.convertZoom * zoom).coerceIn(1f, 8f)
                            val win = cameraWindow(src.width, src.height, vm.convertZoom, vm.convertX, vm.convertY)
                            val perPx = win[2].toFloat() / size.width
                            // Keep the centre where the window can actually go, so a drag back moves at once.
                            val halfW = win[2] / 2f / src.width; val halfH = win[3] / 2f / src.height
                            vm.convertX = (vm.convertX - pan.x * perPx / src.width).coerceIn(halfW, 1f - halfW)
                            vm.convertY = (vm.convertY - pan.y * perPx / src.height).coerceIn(halfH, 1f - halfH)
                        }
                    },
                    filterQuality = FilterQuality.Low)
                Text("Pinch and drag to frame it.", style = MaterialTheme.typography.bodySmall)
                // Colour: as three filter shots, like the camera's own colour photos (Colors to tweak, Put on cartridge as 3).
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Color", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    PxSwitch(vm.convertColor, { vm.sfx(Sfx.CLICK); vm.convertColor = it })
                }
                LevelLabel("Brightness", vm.convertBrightness != GbPicture.DEFAULT_BRIGHTNESS) { vm.sfx(Sfx.CLICK); vm.convertBrightness = GbPicture.DEFAULT_BRIGHTNESS }
                Level(vm.convertBrightness) { vm.convertBrightness = it }
                LevelLabel("Contrast", vm.convertContrast != GbPicture.DEFAULT_CONTRAST) { vm.sfx(Sfx.CLICK); vm.convertContrast = GbPicture.DEFAULT_CONTRAST }
                Level(vm.convertContrast) { vm.convertContrast = it }
                Text("Goes to the library.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { AppButton(shape = btnShape(), onClick = { vm.keepConverted() }) { Text("Keep in library") } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.cancelConvert() }) { Text("Cancel") } },
    )
}

/** What the Combine colors dialog opens with: source photos, or a library colour picture to tweak ([editing]). */
private class Combine(val photos: List<CameraSave.Photo>, val picks: List<ColorCombine.Channel>? = null,
                      val gains: FloatArray? = null, val editing: Long? = null,
                      /** Just taken: the shots aren't in the library. */
                      val fresh: Boolean = false) {
    companion object {
        /** A library colour picture opened again: its layers as photos, in channel order. */
        fun edit(id: Long, c: ColorCombine.Layers): Combine {
            val used = c.layers.withIndex().filter { it.value != null }
            return Combine(used.map { (ch, px) -> CameraSave.Photo(90 + ch, -1, c.width, c.height, px!!, deleted = false, empty = false,
                label = ColorCombine.Channel.entries[ch].label) }, used.map { ColorCombine.Channel.entries[it.index] }, c.gains.copyOf(), id)
        }
    }
}

/**
 * Three photos taken through red, green and blue filters (and maybe a fourth without one, for the brightness) made
 * into one colour picture, kept in the library with what it's made of: each photo gets a channel and a strength,
 * and it can be opened again to change them or split back into photos.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CombineDialog(vm: CamViewModel, job: Combine, onDismiss: () -> Unit) {
    ShowingPicture(vm)
    val photos = job.photos
    val order = ColorCombine.Channel.entries
    var picks by remember(job) { mutableStateOf(job.picks ?: photos.indices.map { order[it] }) }
    // Strength per channel as 1..16 blocks, 8 = as taken.
    var levels by remember(job) { mutableStateOf(List(4) { ch -> ((job.gains?.get(ch) ?: 1f) * 8).roundToInt().coerceIn(1, 16) }) }
    val w = photos[0].width; val h = photos[0].height
    // Per photo: how far it's moved to line up with the others (the camera moved a little between filter shots).
    val line = remember(job) { LineUp(photos.size) }; val shifts = line.shifts
    val layers = remember(picks, levels, shifts) {
        ColorCombine.Layers(w, h, order.map { ch -> picks.indexOf(ch).takeIf { it >= 0 }?.let { k ->
            photos.getOrNull(k)?.pixels?.let { ColorCombine.shift(it, w, h, shifts[k].first, shifts[k].second) } } },
            FloatArray(4) { levels[it] / 8f })
    }
    val color = remember(layers) {
        if (!layers.complete) null else android.graphics.Bitmap.createBitmap(layers.argb(), w, h, android.graphics.Bitmap.Config.ARGB_8888)
    }
    AppDialog(
        // Shots just taken are only here: Back doesn't throw them away.
        onDismissRequest = { if (!job.fresh) onDismiss() },
        // A stray tap next to it doesn't lose the lining up.
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(if (job.editing != null) "Colors" else "Combine colors") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Colour fringes show how far off a photo is. Auto fits every photo to the green one (or the first).
                Box(Modifier.pictureSize(w.toFloat() / h).noGrid().background(Color.Black)
                    .dragsLineUp(vm, line, w),
                    contentAlignment = Alignment.Center) {
                    if (color != null) Image(evenPixels(color).asImageBitmap(), "The colour picture", Modifier.fillMaxSize(), filterQuality = FilterQuality.Low)
                    else Text("Pick red, green and blue.", color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(16.dp))
                }
                LineUpControls(vm, line, photos, picks.map { if (it == ColorCombine.Channel.LIGHT) "Light" else it.label }, picks.indexOf(ColorCombine.Channel.GREEN).coerceAtLeast(0))
                GroupLabel("Strength")
                photos.forEachIndexed { i, p ->
                    // The photo and its strength, then its channel: one row of equal buttons under them.
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(56.dp).aspectRatio(p.width.toFloat() / p.height).noGrid()) {
                                Image(evenPixels(PhotoRenderer.render(p, vm.palette)).asImageBitmap(), p.title, Modifier.fillMaxSize(), filterQuality = FilterQuality.Low)
                            }
                            val ch = picks[i].ordinal
                            Box(Modifier.padding(start = 8.dp).weight(1f)) { Level(levels[ch]) { v -> levels = levels.toMutableList().also { it[ch] = v } } }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            order.filter { it != ColorCombine.Channel.LIGHT || photos.size > 3 }.forEach { ch ->
                                // Picking a channel that another photo has swaps the two.
                                PxChip(picks[i] == ch, {
                                    vm.sfx(Sfx.CLICK)
                                    val j = picks.indexOf(ch)
                                    picks = picks.toMutableList().also { l -> if (j >= 0) l[j] = l[i]; l[i] = ch }
                                }, {
                                    Text(if (ch == ColorCombine.Channel.LIGHT) "Light" else ch.label, maxLines = 1,
                                        modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                }, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                if (job.fresh) AppTextButton(shape = btnShape(), onClick = { vm.keepShots(photos); onDismiss() }) {
                    GbIcon(Icons.Default.LibraryAdd); Text("Keep the shots instead")
                }
                if (job.editing != null) AppTextButton(shape = btnShape(), onClick = { vm.splitColor(job.editing); onDismiss() }) {
                    GbIcon(Icons.Default.Layers); Text("Split into photos")
                }
            }
        },
        confirmButton = {
            AppButton(shape = btnShape(), enabled = color != null, onClick = { onDismiss(); vm.keepColor(layers, job.editing, photos, picks) }) {
                GbIcon(Icons.Default.LibraryAdd); Text(if (job.editing != null) "Done" else "Keep in library")
            }
        },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text(if (job.fresh) "Discard" else "Cancel") } },
    )
}

/** The app's messages: the regular snackbar, with the pixel ✕ in GB mode instead of the smooth one. */
@Composable
private fun AppSnackbar(data: SnackbarData) {
    if (hasConsoleMessage()) { ConsoleMessage(data); return }
    Snackbar(
        modifier = Modifier.padding(12.dp).gridCover(),
        shape = if (LocalGbLook.current) androidx.compose.ui.graphics.RectangleShape else androidx.compose.material3.SnackbarDefaults.shape,
        // In the bar's own text colour: the theme's button colour is the bar's colour in GB mode (Undo was invisible).
        action = data.visuals.actionLabel?.let { label -> { AppTextButton(shape = btnShape(), onClick = { data.performAction() }) {
            Text(label, color = if (LocalGbLook.current) MaterialTheme.colorScheme.inverseOnSurface else androidx.compose.material3.SnackbarDefaults.actionColor,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        } } },
        dismissAction = if (data.visuals.withDismissAction) ({ AppIconButton(onClick = { data.dismiss() }) { SmallIcon(Icons.Default.Close) } }) else null,
    ) { Text(data.visuals.message) }
}

/** Source rectangles on the ×3 even-pixel pictures ([evenPixels]) the load-in effects draw from. */
private fun IntOffset.x3() = IntOffset(x * 3, y * 3)
private fun IntSize.x3() = IntSize(width * 3, height * 3)

@Composable
private fun CameraAlbumDialog(vm: CamViewModel, onDismiss: () -> Unit) {
    // Each edition's pictures, in the palette; tap to pick, Keep copies them to the library.
    // Pictures two editions share are shown once.
    val all = remember(vm.cameraAlbum) { vm.cameraAlbum.flatMap { (ed, l) -> l.map { ed to it } }.distinctBy { it.second.contentHashCode() } }
    var picked by remember { mutableStateOf(emptySet<Int>()) }
    val pal = vm.palette
    val pics = remember(all, pal) { all.map { (ed, px) -> PhotoRenderer.render(CameraSave.Photo(0, -1, CartAlbum.W, CartAlbum.H, px, deleted = false, empty = false, label = ed), pal).asImageBitmap() } }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("Camera pictures") },
        text = {
            LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.heightIn(max = 420.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(all.size) { k ->
                    Box(Modifier.aspectRatio(128f / 112f).noGrid().clickable { vm.sfx(Sfx.CLICK); picked = if (k in picked) picked - k else picked + k }) {
                        Image(pics[k], all[k].first, Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
                        if (k in picked) PickedMark(ring = true)
                    }
                }
            }
        },
        confirmButton = {
            AppButton(shape = btnShape(), enabled = picked.isNotEmpty(), onClick = { vm.keepAlbumPictures(picked.sorted().map { all[it] }); onDismiss() }) {
                GbIcon(Icons.Default.LibraryAdd); Text(if (picked.size > 1) "Keep ${picked.size}" else "Keep")
            }
        },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Pictures from a printer emulator: a microcontroller the Game Boy prints to over the link cable, passing them on
 * over USB. Listens while open; or opens a log saved from one.
 */
@Composable
private fun PrinterAdapterDialog(vm: CamViewModel, onDismiss: () -> Unit) {
    val openLog = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { vm.importPrinterLog(it) } }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("From printer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (vm.printerListening) "Listening. Print from the Game Boy." else "A printer emulator on USB, at 115200 baud.",
                    style = MaterialTheme.typography.bodyMedium)
                if (vm.printerReceived > 0) Text(if (vm.printerReceived == 1) "1 picture in the library." else "${vm.printerReceived} pictures in the library.",
                    style = MaterialTheme.typography.bodyMedium)
                vm.printerLast?.let { PaperFeed(vm, it, vm.printerReceived) }
                if (vm.printerListening) PxProgress(null)
                AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { openLog.launch("text/*") }) {
                    GbIcon(Icons.Default.FolderOpen); Text("Open a log…")
                }
            }
        },
        confirmButton = {
            if (vm.printerListening) AppButton(shape = btnShape(), onClick = { vm.stopPrinter() }) { GbIcon(Icons.Default.Stop); Text("Stop") }
            else AppButton(shape = btnShape(), onClick = { vm.listenPrinter() }) { GbIcon(Icons.Default.Usb); Text("Listen") }
        },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun ImportAsk(vm: CamViewModel, ask: List<Triple<android.net.Uri, String, StereoImport.Split?>>) {
    var pick by remember(ask) { mutableStateOf(ask.firstNotNullOfOrNull { it.third } ?: StereoImport.Split.SIDE) }
    val source by produceState<android.graphics.Bitmap?>(null, ask) { value = vm.importPreview(ask.first().first, ask.first().second) }
    val eyes = remember(source, pick) { source?.let { runCatching { StereoImport.eyes(it, pick) }.getOrNull() } }
    var eye by remember { mutableIntStateOf(0) }
    LaunchedEffect(eyes) { while (eyes != null) { kotlinx.coroutines.delay(vm.wiggleMs.toLong()); eye = 1 - eye } }
    AppDialog(onDismissRequest = { vm.importAsk = null }, title = { Text("Make it 3D?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            eyes?.let { (l, r) -> val b = if (eye == 0) l else r
                Image(b.asImageBitmap(), null, Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height).noGrid(), contentScale = ContentScale.Fit) }
                ?: Text("Where are the two pictures?", style = MaterialTheme.typography.bodySmall)
            ChipRow { for (sp in StereoImport.Split.entries) PxChip(pick == sp, { vm.sfx(Sfx.CLICK); pick = sp }, { Text(sp.label) }) }
        } },
        confirmButton = { AppButton(shape = btnShape(), onClick = { vm.importAsk = null; ask.forEach { (u, n) -> vm.importStereo(u, n, pick) } }) { Text("Make it 3D") } },
        dismissButton = { AppTextButton(onClick = { vm.importAsk = null }) { Text("Cancel") } })
}
