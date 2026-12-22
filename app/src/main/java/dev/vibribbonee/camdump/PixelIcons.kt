package dev.vibribbonee.camdump

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * Hand-drawn 7×7 icons for GB mode, in the same style as the pixel font (smooth vector icons spoil the pixels).
 * Keyed by the Material icon's short name, so [GbIcon] can swap any icon it has a drawing for.
 */
object PixelIcons {
    internal val src = mapOf(
        "Download" to "...#... ...#... ...#... .#####. ..###.. ...#... #######",
        "SystemUpdate" to "...#... ...#... ...#... .#####. ..###.. ...#... #######",
        "Share" to "...#... ..###.. .#.#.#. ...#... #..#..# #.....# #######",
        "Print" to ".#####. .#...#. ####### #.....# ####### .#...#. .#####.",
        "Restore" to ".#..... ####... .#..##. ......# ......# .....#. .####..",
        "Delete" to "..###.. ####### .#...#. .#.#.#. .#.#.#. .#...#. .#####.",
        "Collections" to "..##### ..#...# #####.# #...#.# #...### #...#.. #####..",
        "PhotoCamera" to "..##... ####### #..#..# #.###.# #..#..# ####### .......",
        "Settings" to "..#.#.. .#####. ##...## .#...#. ##...## .#####. ..#.#..",
        "Tune" to "##.#### ....... ####.## ....... #.##### ....... ###.###",
        "Close" to "#.....# .#...#. ..#.#.. ...#... ..#.#.. .#...#. #.....#",
        "Check" to "....... ......# .....## #...##. ##.##.. .###... ..#....",
        "Palette" to ".####.. #....#. #.#.#.# #.....# #.#..#. #...#.. .###...",
        "Tv" to "####### #.....# #.....# #.....# ####### ..#.#.. .#####.",
        "TextFields" to "####### #..#..# ...#... ...#... ...#... ..###.. .......",
        "Brush" to "......# .....#. ....#.. ..##... .####.. ####... ##.....",
        "FormatColorFill" to "..#.... .#.#... #...#.. .#...#. ..#.### ...#.## ....#.#",
        "TextFields" to "####### #..#..# ...#... ...#... ...#... ...#... ..###..",
        "EmojiEmotions" to ".#####. #.....# #.#.#.# #.....# ##...## #.###.# .#####.",
        "Undo" to "..#.... .##.... ######. .##...# ..#...# ......# ..####.",
        "Redo" to "....#.. ....##. .###### #...##. #...#.. #...... .####..",
        "Flip" to "...#... .#.#.#. ##.#.## ##.#.## ##.#.## .#.#.#. ...#...",
        // The TV with a line through it: no border.
        "TvOff" to "####### #....## #...#.# #..#..# ##.#### .##.#.. ######.",
        // Four corners pushed out: stretched to fill.
        "Fullscreen" to "###.### #.....# #.....# ....... #.....# #.....# ###.###",
        // A square split corner to corner: two exposures in one.
        "HdrOn" to "####### #####.# ####..# ###...# ##....# #.....# #######",
        // A wide strip with a hill: a panorama.
        "Panorama" to "....... ####### #.....# #..#..# #.###.# ####### .......",
        "Layers" to "#####.. #...##. #...##. #...##. ######. .#####. .......",
        "GridOn" to "#.#.#.# ####### #.#.#.# ####### #.#.#.# ####### #.#.#.#",
        "Grain" to "#...#.. ..#...# #...#.. ..#...# #...#.. ..#...# #...#..",
        "Vignette" to "####### ##...## #.....# #.....# #.....# ##...## #######",
        "CropOriginal" to "####### #.....# #.###.# #.###.# #.###.# #.....# #######",
        "Edit" to ".....## ....### ...###. ..###.. .###... ##..... #......",
        "VideogameAsset" to "....... .#####. ##.#### #...#.# ##.#### .#...#. .......",
        "ViewInAr" to "..##### .#...## #####.# #...#.# #...#.# #...##. #####..",
        "LibraryMusic" to "..##### ..#...# ..#...# ..#...# .##..## ###.### .#...#.",
        "MusicNote" to "...###. ...#.## ...#... ...#... .###... ####... .##....",
        "Movie" to "#.#.#.# ####### #.....# #.....# #.....# ####### #.#.#.#",
        "Vibration" to "#.###.# ..#.#.. #.#.#.# ..#.#.. #.#.#.# ..#.#.. #.###.#",
        "Usb" to "...#... ..###.. #..#... ##.#.#. .###.#. ...##.. ...#...",
        "Speed" to "..###.. .#...#. #....## #...#.# #..#..# #.....# .......",
        "AutoAwesome" to "..#.... .###... ..#..#. ....### .....#. #...... .......",
        "FolderOpen" to "###.... #.####. #.....# ####### #.....# #.....# #######",
        "SaveAlt" to "...#... ...#... .#.#.#. ..###.. #..#..# #.....# #######",
        // Two arrows passing each other: switch cameras.
        "Cameraswitch" to "..#.... .###### ..#.... ....... ....#.. ######. ....#..",
        "FlashOn" to "....##. ...##.. ..##... .#####. ...##.. ..##... .##....",
        "Bookmarks" to ".#####. .#####. .#####. .#####. .#####. .##.##. .#...#.",
        "DeleteForever" to "..###.. ####### .#...#. .##.##. .#.#.#. .##.##. .#####.",
        "Cursor" to ".#..... .##.... .###... .####.. .###... .##.... .#.....",
        "Stop" to "....... .#####. .#####. .#####. .#####. .#####. .......",
        "PlayArrow" to ".#..... .##.... .###... .####.. .###... .##.... .#.....",
        "FiberManualRecord" to "....... ..###.. .#####. .#####. .#####. ..###.. .......",
        "StopCircle" to "..###.. .#...#. #.###.# #.###.# #.###.# .#...#. ..###..",
        "SkipNext" to "#....#. ##...#. ###..#. ####.#. ###..#. ##...#. #....#.",
        "SkipPrevious" to ".#....# .#...## .#..### .#.#### .#..### .#...## .#....#",
        "PhotoLibrary" to "..##### ..#...# ###.#.# #.##### #...#.. #####.. .......",
        "LibraryAdd" to "....... ...#... ...#... #######  ...#... ...#... .......",
        "LibraryAddCheck" to "....... ......# .....#. #...#.. .#.#... ..#.... .......",
        "Warning" to "...#... ..#.#.. ..#.#.. .#.#.#. .#...#. #..#..# #######",
        "SdCard" to "#####.. #....#. #.###.# #.###.# #.....# #.....# #######",
        "Menu" to "....... ####### ....... ####### ....... ####### .......",
        "Mail" to "....... ####### ##...## #.#.#.# #..#..# ####### .......",
        "MoveToInbox" to "...#... ...#... .#.#.#. ..###.. #..#..# #.....# #######",
        "Add" to "...#... ...#... ...#... ####### ...#... ...#... ...#...",
        "MoreVert" to "...#... ...#... ....... ...#... ....... ...#... ...#...",
        "Info" to "..###.. .#...#. #..#..# #.....# #..#..# .#.#.#. ..###..",
        "Frame" to "####### ####### ##...## ##...## ##...## ####### #######",
    )
    private val bits: Map<String, BooleanArray> = src.mapValues { (_, s) ->
        val rows = s.split(Regex(" +")); BooleanArray(49) { rows[it / 7].getOrElse(it % 7) { '.' } == '#' }
    }
    fun has(name: String) = name in bits
    internal fun get(name: String) = bits[name]
}

/**
 * Frames' own icon: a wide band with a thin lip inside it around an empty middle (a frame's moulding), so it reads as
 * a border and not as another photo (Library's icon is a picture). Named "Frame" so the pixel look finds its own drawing.
 */
val FrameIcon: ImageVector by lazy {
    ImageVector.Builder("Filled.Frame", 24.dp, 24.dp, 24f, 24f).apply {
        addPath(androidx.compose.ui.graphics.vector.PathData {
            fun box(a: Float, b: Float) { moveTo(a, a); lineTo(b, a); lineTo(b, b); lineTo(a, b); close() }
            box(2.5f, 21.5f); box(5.9f, 18.1f); box(7f, 17f); box(8.4f, 15.6f)
        }, pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd, fill = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black))
    }.build()
}

private fun ImageVector.shortName() = name.substringAfterLast('.')

/** A pixel icon, 7×7 font pixels: one grid cell each when the screen grid is on, so it lines up like the text. */
@Composable fun PixelIcon(name: String, color: Color = LocalContentColor.current) {
    val b = PixelIcons.get(name) ?: return
    val spec = LocalScreenGrid.current
    val side = if (spec != null) with(LocalDensity.current) { (7 * spec.unit).toDp() } else 14.dp
    Canvas(Modifier.size(side)) {
        val p = size.width / 7
        for (i in b.indices) if (b[i]) drawRect(color, Offset((i % 7) * p, (i / 7) * p), Size(p, p))
    }
}

/** An icon with a gap after it: the pixel drawing in GB mode (or nothing if there isn't one), the vector icon otherwise. */
@Composable fun GbIcon(icon: ImageVector, gap: Boolean = true) {
    if (LocalGbLook.current) {
        if (!PixelIcons.has(icon.shortName())) return
        PixelIcon(icon.shortName())
    } else if (LocalPlayerLook.current) PlayerLook.Icon(icon)
    else Icon(icon, null)
    if (gap) Spacer(Modifier.width(6.dp))
}

/** A tick: the pixel one in GB mode, the regular one otherwise. For picked photos, swatches and checkboxes. */
@Composable fun CheckMark(color: Color = LocalContentColor.current) {
    if (LocalGbLook.current) PixelIcon("Check", color)
    else Icon(androidx.compose.material.icons.Icons.Default.Check, null, Modifier.size(16.dp), tint = color)
}

/** A small icon for chips and setting rows. */
@Composable fun SmallIcon(icon: ImageVector, color: Color = LocalContentColor.current) {
    if (LocalGbLook.current) PixelIcon(icon.shortName(), color)
    else if (LocalPlayerLook.current) PlayerLook.Icon(icon, 18.dp, color)
    else Icon(icon, null, Modifier.size(18.dp), tint = color)
}
