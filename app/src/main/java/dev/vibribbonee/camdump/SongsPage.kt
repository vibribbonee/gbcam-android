package dev.vibribbonee.camdump

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.VideogameAsset
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** The pages in the menu and docks: Songs only once the owner opened their LSDj game file (set by [CamViewModel]). */
object MenuPages {
    var songs by mutableStateOf(false)
    var stereo by mutableStateOf(false)
    // 3D photos is a tab of the Library ([LibraryTabs]), not a page of its own in menus.
    val shown get() = Page.entries.filter { (it != Page.SONGS || songs) && it != Page.STEREO }
}

/** The menu or dock entry a page sits under: 3D photos under Library. */
val Page.home get() = if (this == Page.STEREO) Page.LIBRARY else this

/** Library's two tabs, once 3D photos are found: Photos and 3D photos. */
@Composable
fun LibraryTabs(vm: CamViewModel, page: Page) {
    if (!MenuPages.stereo) return
    ChipRow {
        listOf(Page.LIBRARY to "Photos", Page.STEREO to "3D photos").forEach { (p, n) ->
            PxChip(page == p, { if (page != p) { vm.sfx(Sfx.CLICK); vm.wantPage = p } }, { Text(n) }, icon = if (p == Page.STEREO) Icons.Default.ViewInAr else Icons.Default.PhotoLibrary)
        }
    }
}

/** LSDj's songs: on the cartridge in the reader, or in an opened backup. Save, share, add, delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongsScreen(vm: CamViewModel, onMenu: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val add = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.addSongs(it) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openSaveFile) }
    val card = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::useCard) }
    // The card may have been put in or taken out since.
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.scanCard() }
    // Songs play only while the page is open.
    androidx.compose.runtime.DisposableEffect(Unit) { vm.lsdjTouched(); onDispose { vm.stopSong(); vm.lsdjTouched() } }
    val romPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.useLsdjRom(u) }
    androidx.compose.runtime.LaunchedEffect(vm.lsdjRomWanted) { if (vm.lsdjRomWanted) { vm.lsdjRomWanted = false; romPick.launch(arrayOf("*/*")) } }
    var deleting by remember { mutableStateOf<LsdjSave.Song?>(null) }
    var audioOf by remember { mutableStateOf<LsdjSave.SongFile?>(null) }
    var forgetting by remember { mutableStateOf<CamViewModel.KeptSong?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.loadKept() }
    val s = vm.lsdj
    val idle = vm.busy == null
    // The list Play moves through: saved songs in order, then the working one.
    fun queue() = vm.lsdj?.let { l -> l.songs.map { "slot:${it.slot}" to l.file(it.slot) } + ("working" to l.working()) }
    fun share(f: LsdjSave.SongFile) = scope.launch {
        vm.songUri(f)?.let { u ->
            vm.sfx(Sfx.CLICK)
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/octet-stream")
                .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
        }
    }
    // What every song can do from its ⋮ menu; [get] hands over the song when it's there.
    fun common(get: ((LsdjSave.SongFile) -> Unit) -> Unit, keep: Boolean = true, edit: Boolean = false) = listOfNotNull(
        if (edit) RowAct("Open in LSDj", Icons.Default.VideogameAsset) { get { vm.openLsdj(it) } } else null,
        RowAct("Audio", Icons.Default.MusicNote) { get { vm.sfx(Sfx.CLICK); audioOf = it } },
        RowAct("Save", Icons.Default.Download) { get { vm.saveSong(it) } },
        RowAct("Share", Icons.Default.Share) { get { share(it) } },
        if (keep) RowAct("Keep in GBCam", Icons.Default.LibraryAdd) { get { vm.keepSongs(listOf(it)) } } else null)
    Scaffold(topBar = {
        TopAppBar(title = { BarTitle(vm, Page.SONGS.label) }, navigationIcon = { if (!vm.menuRight) NavButton(vm, onMenu) },
            actions = { if (vm.menuRight) NavButton(vm, onMenu) }, modifier = Modifier.gridCover().barEdge(), colors = gbBarColors(vm.gbTheme))
    }, bottomBar = { if (vm.playingSong != null) NowPlaying(vm) }) { pad ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "top") {
                AppCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp, 12.dp)) {
                    Text(when { s == null -> "Put LSDj in the reader"; vm.songsUri != null && vm.cardSaves.any { it.uri == vm.songsUri } -> "From the SD card"; vm.songsUri != null -> "From a backup"; else -> "From the cartridge" },
                        style = MaterialTheme.typography.titleSmall)
                    if (s != null) {
                        Text("${s.freeBlocks} of ${LsdjSave.BLOCKS} blocks free", style = MaterialTheme.typography.bodySmall)
                        Column(Modifier.padding(vertical = 4.dp)) { PxProgress(1f - s.freeBlocks / LsdjSave.BLOCKS.toFloat()) }
                    }
                    vm.busy?.let { b ->
                        Text(b, style = MaterialTheme.typography.bodySmall)
                        Column(Modifier.padding(vertical = 4.dp)) { PxProgress(vm.progress) }
                    }
                    ChipRow(Modifier.padding(top = 4.dp)) {
                        AppButton(shape = btnShape(), enabled = vm.readerPresent && idle, onClick = { vm.readSongs() }) { GbIcon(Icons.Default.SdCard); Text(if (s == null) "Read cartridge" else "Read again") }
                        if (s != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.sfx(Sfx.CLICK); add.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.Add); Text("Add songs…") }
                        if (s != null && s.songs.isNotEmpty()) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.saveAllSongs() }) { GbIcon(Icons.Default.Download); Text("Save all") }
                        if (s != null && s.songs.isNotEmpty()) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.keepSongs(s.songs.map { s.file(it.slot) }) }) { GbIcon(Icons.Default.LibraryAdd); Text("Keep all") }
                        if (s != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.backUpSongs() }) { GbIcon(Icons.Default.SaveAlt); Text("Back up") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.openLsdj() }) { GbIcon(Icons.Default.VideogameAsset); Text("LSDj") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = idle, onClick = { vm.sfx(Sfx.CLICK); open.launch(arrayOf("*/*")) }) { GbIcon(Icons.Default.FolderOpen); Text("Open a backup…") }
                        AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.sfx(Sfx.CLICK); card.launch(vm.cardTree) }) { GbIcon(Icons.Default.SdCard); Text(if (vm.cardTree == null) "SD card…" else "Other SD card…") }
                    }
                } }
            }
            if (vm.cardSaves.isNotEmpty()) {
                item(key = "cardLabel") { GroupLabel("On the SD card") }
                items(vm.cardSaves, key = { "card${it.uri}" }) { f ->
                    if (f.kind == CamViewModel.CardKind.SAVE) Column {
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(f.path, style = MaterialTheme.typography.titleMedium, maxLines = 2, modifier = Modifier.weight(1f))
                            if (vm.songsUri != f.uri) AppTonalButton(shape = btnShape(), enabled = idle, onClick = { vm.openCardSave(f.uri) }) { Text("Open") }
                        }
                        HorizontalDivider()
                    } else SongRow(vm, f.path, if (f.kind == CamViewModel.CardKind.WORKING) "One song (working)" else "Song file",
                        vm.playingSong == "card:${f.uri}", { scope.launch { vm.cardSong(f)?.let { vm.playSong("card:${f.uri}", it, listOf("card:${f.uri}" to it)) } } },
                        common({ scope.launch { vm.cardSong(f)?.let(it) } }, edit = true),
                        add = if (s != null && idle) RowAct("Add to songs", Icons.Default.Add) { vm.addCardSong(f) } else null)
                }
            }
            if (s != null) {
                item(key = "workingLabel") { GroupLabel("Working on") }
                item(key = "working") { SongRow(vm, s.workingName ?: "Not saved yet", null, vm.playingSong == "working", { vm.playSong("working", s.working(), queue()) },
                    listOf(RowAct("Open in LSDj", Icons.Default.VideogameAsset) { vm.openLsdj() }) + common({ it(s.working()) })) }
                item(key = "savedLabel") { GroupLabel("Saved songs") }
                if (s.songs.isEmpty()) item(key = "none") { Text("None yet.", style = MaterialTheme.typography.bodyMedium) }
                items(s.songs, key = { "song${it.slot}" }) { song ->
                    SongRow(vm, "%02d  %s".format(song.slot + 1, song.name.ifEmpty { "(no name)" }), "v.%02X · %d bl.".format(song.version, song.blocks.size),
                        vm.playingSong == "slot:${song.slot}", { vm.playSong("slot:${song.slot}", s.file(song.slot), queue()) },
                        common({ it(s.file(song.slot)) }, edit = true) + listOfNotNull(if (idle) RowAct("Delete", Icons.Default.Delete) { vm.sfx(Sfx.CLICK); deleting = song } else null))
                }
            }
            if (vm.keptSongs.isNotEmpty()) {
                item(key = "keptLabel") { GroupLabel("Kept in GBCam") }
                items(vm.keptSongs, key = { "kept${it.file.name}" }) { k ->
                    SongRow(vm, k.song.name.ifBlank { "(no name)" }, k.file.nameWithoutExtension.takeIf { it != k.song.name.trim() }, vm.playingSong == "kept:${k.file.name}",
                        { vm.playSong("kept:${k.file.name}", k.song, vm.keptSongs.map { "kept:${it.file.name}" to it.song }) },
                        common({ it(k.song) }, keep = false, edit = true) + RowAct("Remove", Icons.Default.Delete) { vm.sfx(Sfx.CLICK); forgetting = k },
                        add = if (s != null && idle) RowAct("Put back", Icons.Default.Add) { vm.putBack(k) } else null)
                }
            }
        }
    }
    // A recording ends once nothing has played for a moment (not between songs).
    androidx.compose.runtime.LaunchedEffect(vm.playingSong, vm.recording) {
        if (vm.playingSong == null && vm.recording) { kotlinx.coroutines.delay(1500); if (vm.playingSong == null && vm.recording) vm.toggleRecord() }
    }
    vm.take?.let { t -> TakeDialog(vm, t.size / 2 / 44100, onShare = { u ->
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(context.contentResolver.getType(u) ?: "audio/*")
            .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)) }) }
    audioOf?.let { f -> SongAudioDialog(vm, f, onShare = { u ->
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(context.contentResolver.getType(u) ?: "audio/*")
            .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)); audioOf = null }, onDone = { audioOf = null }) }
    forgetting?.let { k ->
        AlertDialog(modifier = Modifier.popOpen().screenGrid(), onDismissRequest = { forgetting = null },
            title = { Text("Remove ${k.song.name.ifBlank { "this song" }}?") },
            text = { Text("From GBCam.") },
            confirmButton = { AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                onClick = { forgetting = null; vm.forgetKept(k) }) { Text("Remove") } },
            dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); forgetting = null }) { Text("Cancel") } })
    }
    LsdjDialog(vm)
    deleting?.let { song ->
        AlertDialog(modifier = Modifier.popOpen().screenGrid(), onDismissRequest = { deleting = null },
            title = { Text("Delete ${song.name}?") },
            text = { Text(if (vm.songsUri != null) "From the backup." else "From the cartridge.") },
            confirmButton = { AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                onClick = { deleting = null; vm.deleteSong(song.slot) }) { Text("Delete") } },
            dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); deleting = null }) { Text("Cancel") } })
    }
}

/** A song as an audio file: length, M4A or WAV, share or save. */
@Composable
private fun SongAudioDialog(vm: CamViewModel, f: LsdjSave.SongFile, onShare: (android.net.Uri) -> Unit, onDone: () -> Unit) {
    // 0: once round.
    var minutes by remember { mutableStateOf(0) }
    var wav by remember { mutableStateOf(false) }
    val making = vm.audioProgress
    AlertDialog(modifier = Modifier.popOpen().screenGrid(), onDismissRequest = { if (making == null) { vm.sfx(Sfx.CLOSE); onDone() } },
        title = { Text("${f.name.ifBlank { "Song" }} as audio") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (making != null) { Text("Making it…", style = MaterialTheme.typography.bodyMedium); PxProgress(making) }
            else {
                Text("Length", style = MaterialTheme.typography.titleSmall)
                ChipRow { listOf(0, 1, 3, 5, 10).forEach { m -> PxChip(minutes == m, { vm.sfx(Sfx.CLICK); minutes = m }, { Text(if (m == 0) "Once" else "$m min") }) } }
                Text("Format", style = MaterialTheme.typography.titleSmall)
                ChipRow { PxChip(!wav, { vm.sfx(Sfx.CLICK); wav = false }, { Text("M4A") }); PxChip(wav, { vm.sfx(Sfx.CLICK); wav = true }, { Text("WAV") }) }
            }
        } },
        confirmButton = { if (making == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.songAudio(f, wav, minutes * 60, onShare) }) { Text("Share") }
            AppButton(shape = btnShape(), onClick = { vm.songAudio(f, wav, minutes * 60); onDone() }) { Text("Save") }
        } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); if (making != null) vm.cancelSongAudio(); onDone() }) { Text("Cancel") } })
}

/** A finished recording: M4A or WAV, share, save or throw away. */
@Composable
private fun TakeDialog(vm: CamViewModel, seconds: Int, onShare: (android.net.Uri) -> Unit) {
    var wav by remember { mutableStateOf(false) }
    val making = vm.audioProgress
    AlertDialog(modifier = Modifier.popOpen().screenGrid(), onDismissRequest = {},
        title = { Text("Recording %d:%02d".format(seconds / 60, seconds % 60)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (making != null) { Text("Making it…", style = MaterialTheme.typography.bodyMedium); PxProgress(making) }
            else ChipRow { PxChip(!wav, { vm.sfx(Sfx.CLICK); wav = false }, { Text("M4A") }); PxChip(wav, { vm.sfx(Sfx.CLICK); wav = true }, { Text("WAV") }) }
        } },
        confirmButton = { if (making == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.keepTake(wav, onShare) }) { Text("Share") }
            AppButton(shape = btnShape(), onClick = { vm.keepTake(wav) }) { Text("Save") }
        } },
        dismissButton = { AppTextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); if (making != null) vm.cancelSongAudio() else vm.dropTake() }) { Text(if (making != null) "Cancel" else "Delete") } })
}

/** What's playing: name, time, previous / stop / next and the Game Boy hum. */
@Composable
private fun NowPlaying(vm: CamViewModel) {
    AppCard(Modifier.fillMaxWidth().gridCover().padding(horizontal = 12.dp, vertical = 8.dp)
        .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.Companion.navigationBars)) {
        Column(Modifier.padding(12.dp, 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(vm.playingName, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
                if (vm.recording) { val r = vm.recordedSecs.toInt()
                    Text("REC %d:%02d  ".format(r / 60, r % 60), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                val t = vm.playedSecs.toInt()
                Text("%d:%02d".format(t / 60, t % 60), style = MaterialTheme.typography.bodyMedium)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                @Composable fun act(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) =
                    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.semantics { contentDescription = label }) { GbIcon(icon) }
                act("Previous", Icons.Default.SkipPrevious) { vm.skipSong(-1) }
                act("Stop", Icons.Default.Stop) { vm.sfx(Sfx.CLOSE); if (vm.recording) vm.toggleRecord(); vm.stopSong() }
                act("Next", Icons.Default.SkipNext, vm.canSkip) { vm.skipSong(1) }
                act(if (vm.recording) "Stop recording" else "Record", if (vm.recording) Icons.Default.StopCircle else Icons.Default.FiberManualRecord) { vm.toggleRecord() }
                Text("Hum", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(start = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                Spacer(Modifier.width(8.dp))
                PxSwitch(vm.songHum) { vm.toggleSongHum() }
            }
        }
    }
}

private class RowAct(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/** A song: Play and Add (or Put back) in reach, the rest under ⋮. */
@Composable
private fun SongRow(vm: CamViewModel, name: String, sub: String?, playing: Boolean, onPlay: () -> Unit, more: List<RowAct>, add: RowAct? = null) {
    var open by remember { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Tapped: what it can do, the same as ⋮.
            Column(Modifier.weight(1f).clickable(onClickLabel = "Actions") { vm.sfx(Sfx.CLICK); open = true }.padding(vertical = 4.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            @Composable fun act(label: String, icon: ImageVector, onClick: () -> Unit) =
                IconButton(onClick = onClick, modifier = Modifier.size(40.dp).semantics { contentDescription = "$label $name" }) { SmallIcon(icon) }
            // Add first, so Play and ⋮ line up down the page.
            add?.let { act(it.label, it.icon, it.onClick) }
            act(if (playing) "Stop" else "Play", if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, onPlay)
            Box {
                act("More", Icons.Default.MoreVert) { vm.sfx(Sfx.CLICK); open = true }
                AppMenu(open, { open = false }) {
                    more.forEach { a ->
                        androidx.compose.material3.DropdownMenuItem(text = { Text(a.label) }, leadingIcon = { SmallIcon(a.icon) },
                            onClick = { open = false; a.onClick() }, modifier = Modifier.semantics { contentDescription = "${a.label} $name" })
                    }
                }
            }
        }
        HorizontalDivider()
    }
}
