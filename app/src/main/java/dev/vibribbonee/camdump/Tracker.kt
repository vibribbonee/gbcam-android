package dev.vibribbonee.camdump

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * A tracker pattern: three channels like the Game Boy's (two pulse, one noise), [STEPS] steps each. A step holds a
 * note (pulse: semitones up from C4, 0..23; noise: pitch 0..11) or -1 for nothing.
 */
class Song(val bpm: Int, val notes: List<IntArray>) {
    init { require(notes.size == CHANNELS && notes.all { it.size == STEPS }) }
    /** Four steps per beat. */
    val stepMs get() = 60_000 / bpm / 4
    fun with(ch: Int, step: Int, n: Int) = Song(bpm, notes.mapIndexed { c, a -> if (c == ch) a.copyOf().also { it[step] = n } else a })
    fun withBpm(b: Int) = Song(b.coerceIn(MIN_BPM, MAX_BPM), notes)
    val empty get() = notes.all { a -> a.all { it < 0 } }
    fun encode() = "$bpm;" + notes.joinToString(";") { a -> a.joinToString(",") }

    companion object {
        const val CHANNELS = 3
        const val NOISE = 2
        const val STEPS = 16
        const val MIN_BPM = 60
        const val MAX_BPM = 240
        val NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        fun blank(bpm: Int = 120) = Song(bpm, List(CHANNELS) { IntArray(STEPS) { -1 } })
        fun decode(s: String?): Song? = runCatching {
            val parts = s!!.split(";")
            Song(parts[0].toInt().coerceIn(MIN_BPM, MAX_BPM), parts.drop(1).take(CHANNELS).map { p -> p.split(",").map { it.toInt().coerceIn(-1, 23) }.toIntArray() })
        }.getOrNull()
        /** Pulse note → frequency: C4 (261.6 Hz) and up, equal temperament. */
        fun hz(n: Int) = 261.63 * Math.pow(2.0, n / 12.0)
        /** Noise pitch → the noise clock: low rumble (0) to bright hiss (11). */
        fun noiseHz(n: Int) = 1000.0 * Math.pow(2.0, n / 2.4)
    }
}

/**
 * The Tracker page: pick a channel, tap squares to place notes (higher rows, higher notes), set the tempo, play it
 * as a loop, share it as a WAV. The pattern is kept between visits.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TrackerScreen(vm: CamViewModel, onMenu: () -> Unit) {
    DisposableEffect(Unit) { onDispose { vm.stopSong() } }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var channel by remember { mutableIntStateOf(0) }
    var high by remember { mutableStateOf(false) }
    var playStep by remember { mutableIntStateOf(-1) }
    // The playhead follows the loop.
    LaunchedEffect(vm.songPlaying) {
        if (!vm.songPlaying) { playStep = -1; return@LaunchedEffect }
        while (true) {
            withFrameNanos { }
            val pos = vm.songPosition()
            playStep = if (pos < 0) -1 else (pos % vm.songSamples) * Song.STEPS / vm.songSamples.coerceAtLeast(1)
        }
    }
    val song = vm.song
    Scaffold(topBar = {
        TopAppBar(
            title = { BarTitle(vm, Page.TRACKER.label) },
            navigationIcon = { if (!vm.menuRight) NavButton(vm, onMenu) },
            actions = { if (vm.menuRight) NavButton(vm, onMenu) },
            colors = gbBarColors(vm.gbTheme),
        )
    }, bottomBar = {
        // Pinned at the bottom, so they're always in the same place whatever the channel.
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp, 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vm.songPlaying) Button(shape = btnShape(), onClick = { vm.stopSong() }) { GbIcon(Icons.Default.Stop); Text("Stop") }
            else Button(shape = btnShape(), enabled = !song.empty, onClick = { vm.playSong() }) { GbIcon(Icons.Default.PlayArrow); Text("Play") }
            OutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = !song.empty,
                onClick = { scope.launch { vm.songUri()?.let { shareUris(context, arrayListOf(it), "audio/wav") } } }) { GbIcon(Icons.Default.Share); Text("Share") }
            OutlinedButton(shape = btnShape(), border = outlineBorder(), enabled = !song.empty, onClick = { vm.clearSong() }) { GbIcon(Icons.Default.Delete); Text("Clear") }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Pulse 1", "Pulse 2", "Noise").forEachIndexed { i, name -> PxChip(channel == i, { vm.sfx(Sfx.CLICK); channel = i }, { Text(name) }) }
            }
            // Always takes its space (hidden for Noise, which has no octave), so the grid never moves.
            val octave = channel != Song.NOISE
            androidx.compose.foundation.layout.Row(Modifier.alpha(if (octave) 1f else 0f), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Octave", style = MaterialTheme.typography.bodyLarge)
                PxChip(!high, { if (octave) { vm.sfx(Sfx.CLICK); high = false } }, { Text("Low") })
                PxChip(high, { if (octave) { vm.sfx(Sfx.CLICK); high = true } }, { Text("High") })
            }
            Grid(song, channel, if (channel == Song.NOISE) 0 else if (high) 12 else 0, playStep) { step, n -> vm.placeNote(channel, step, n) }
            Text("Tempo ${song.bpm}", style = MaterialTheme.typography.titleSmall)
            Level(((song.bpm - Song.MIN_BPM) / 12 + 1).coerceIn(1, 16)) { vm.setTempo(Song.MIN_BPM + (it - 1) * 12) }
        }
    }
}

/** Twelve rows of notes (highest on top) by [Song.STEPS] squares, a darker square every beat, the playhead lit. */
@Composable
private fun Grid(song: Song, ch: Int, base: Int, playStep: Int, onTap: (step: Int, n: Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    // GB mode: lines and gaps one screen-grid cell, so nothing falls between cells.
    val cell = LocalScreenGrid.current?.let { with(androidx.compose.ui.platform.LocalDensity.current) { it.cellPx.toDp() } }
    val line = cell ?: 1.dp; val gap = cell ?: 2.dp
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        for (row in 11 downTo 0) {
            val n = base + row
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                Text(if (ch == Song.NOISE) "${row + 1}" else Song.NAMES[n % 12], style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(28.dp))
                for (step in 0 until Song.STEPS) {
                    val on = song.notes[ch][step] == n
                    val beat = step % 4 == 0
                    Box(Modifier.weight(1f).aspectRatio(1f)
                        .background(when { on -> c.primary; step == playStep -> c.primary.copy(alpha = 0.35f); beat -> c.surfaceVariant; else -> c.surface })
                        .border(line, if (beat) c.outline else c.outlineVariant)
                        .clickable { onTap(step, if (on) -1 else n) })
                }
            }
        }
    }
}
