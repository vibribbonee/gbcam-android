package dev.vibribbonee.camdump

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.filled.Stop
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

/** The pages in the menu and docks: Songs only once LSDj has been seen (set by [CamViewModel]). */
object MenuPages {
    var songs by mutableStateOf(false)
    val shown get() = Page.entries.filter { it != Page.SONGS || songs }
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
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.stopSong() } }
    val romPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.useLsdjRom(u) }
    androidx.compose.runtime.LaunchedEffect(vm.lsdjRomWanted) { if (vm.lsdjRomWanted) { vm.lsdjRomWanted = false; romPick.launch(arrayOf("*/*")) } }
    var deleting by remember { mutableStateOf<LsdjSave.Song?>(null) }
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
                        if (s != null) AppOutlinedButton(shape = btnShape(), border = outlineBorder(), onClick = { vm.backUpSongs() }) { GbIcon(Icons.Default.SaveAlt); Text("Back up") }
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
                    } else SongRow(f.path, if (f.kind == CamViewModel.CardKind.WORKING) "One song (working)" else "Song file",
                        { vm.saveCardSong(f) }, { scope.launch { vm.cardSong(f)?.let { share(it) } } }, null,
                        onAdd = if (s != null && idle) ({ vm.addCardSong(f) }) else null,
                        playing = vm.playingSong == "card:${f.uri}", onPlay = { scope.launch { vm.cardSong(f)?.let { vm.playSong("card:${f.uri}", it, listOf("card:${f.uri}" to it)) } } })
                }
            }
            if (s != null) {
                item(key = "workingLabel") { GroupLabel("Working on") }
                item(key = "working") { SongRow(s.workingName ?: "Not saved yet", null, { vm.saveSong(s.working()) }, { share(s.working()) }, null,
                    playing = vm.playingSong == "working", onPlay = { vm.playSong("working", s.working(), queue()) }) }
                item(key = "savedLabel") { GroupLabel("Saved songs") }
                if (s.songs.isEmpty()) item(key = "none") { Text("None yet.", style = MaterialTheme.typography.bodyMedium) }
                items(s.songs, key = { "song${it.slot}" }) { song ->
                    SongRow("%02d  %s".format(song.slot + 1, song.name.ifEmpty { "(no name)" }), "v.%02X · %d blocks".format(song.version, song.blocks.size),
                        { vm.saveSong(s.file(song.slot)) }, { share(s.file(song.slot)) }, if (idle) ({ vm.sfx(Sfx.CLICK); deleting = song }) else null,
                        playing = vm.playingSong == "slot:${song.slot}", onPlay = { vm.playSong("slot:${song.slot}", s.file(song.slot), queue()) })
                }
            }
        }
    }
    deleting?.let { song ->
        AlertDialog(modifier = Modifier.popOpen().screenGrid(), onDismissRequest = { deleting = null },
            title = { Text("Delete ${song.name}?") },
            text = { Text(if (vm.songsUri != null) "From the backup." else "From the cartridge.") },
            confirmButton = { AppButton(shape = btnShape(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                onClick = { deleting = null; vm.deleteSong(song.slot) }) { Text("Delete") } },
            dismissButton = { TextButton(shape = btnShape(), onClick = { vm.sfx(Sfx.CLOSE); deleting = null }) { Text("Cancel") } })
    }
}

/** What's playing: name, time, previous / stop / next and the Game Boy hum. */
@Composable
private fun NowPlaying(vm: CamViewModel) {
    AppCard(Modifier.fillMaxWidth().gridCover().padding(horizontal = 12.dp, vertical = 8.dp)
        .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.Companion.navigationBars)) {
        Column(Modifier.padding(12.dp, 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(vm.playingName, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
                val t = vm.playedSecs.toInt()
                Text("%d:%02d".format(t / 60, t % 60), style = MaterialTheme.typography.bodyMedium)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                @Composable fun act(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) =
                    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.semantics { contentDescription = label }) { GbIcon(icon) }
                act("Previous", Icons.Default.SkipPrevious) { vm.skipSong(-1) }
                act("Stop", Icons.Default.Stop) { vm.sfx(Sfx.CLOSE); vm.stopSong() }
                act("Next", Icons.Default.SkipNext, vm.canSkip) { vm.skipSong(1) }
                Text("Hum", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(start = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                Spacer(Modifier.width(8.dp))
                PxSwitch(vm.songHum) { vm.toggleSongHum() }
            }
        }
    }
}

@Composable
private fun SongRow(name: String, sub: String?, onSave: () -> Unit, onShare: () -> Unit, onDelete: (() -> Unit)?, onAdd: (() -> Unit)? = null,
                    playing: Boolean = false, onPlay: (() -> Unit)? = null) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall)
            }
            @Composable fun act(label: String, icon: ImageVector, onClick: () -> Unit) =
                IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = "$label $name" }) { SmallIcon(icon) }
            if (onPlay != null) act(if (playing) "Stop" else "Play", if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, onPlay)
            act("Save", Icons.Default.Download, onSave)
            act("Share", Icons.Default.Share, onShare)
            if (onAdd != null) act("Add to songs", Icons.Default.Add, onAdd)
            if (onDelete != null) act("Delete", Icons.Default.Delete, onDelete)
        }
        HorizontalDivider()
    }
}
