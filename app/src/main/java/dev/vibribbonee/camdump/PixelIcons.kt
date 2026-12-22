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
        "ArrowDropDown" to "....... ....... ####### .#####. ..###.. ...#... .......",
        // The screens ([ScreenIcons]): each its own handheld, then a stair turned into a curve, and a blur.
        "ScreenDMG" to "######. #....#. #....#. ######. #.##.#. ######. #####..",
        "ScreenPOCKET" to "....... .#####. .#...#. .#...#. .#####. .##.##. .#####.",
        "ScreenLIGHT" to "#..#..# ....... ..###.. #.#.#.# ..###.. ..###.. #.....#",
        "ScreenCOLOR" to ".#####. .#.#.#. .#.#.#. .#####. .#.###. .###.#. .#####.",
        "ScreenADVANCE" to "....... .#####. ##...## #.....# ##...## ####### .......",
        "ScreenSP" to ".#####. .#...#. .#...#. .#####. ####### #.###.# #######",
        "ScreenSMOOTH" to "....### ..##... .#..... .#..... #...... #...... #......",
        "ScreenSOFT" to ".#.#.#. #.#.#.# .#####. #.###.# .#####. #.#.#.# .#.#.#.",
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

/** An icon for each screen look: our own simple drawings of the kind of handheld, not of a real one's lettering or marks. */
internal object ScreenIcons {
    private val made = HashMap<ScreenKind, ImageVector>()
    fun of(k: ScreenKind): ImageVector = made.getOrPut(k) {
        ImageVector.Builder("Filled.Screen${k.name}", 24.dp, 24.dp, 24f, 24f).apply {
            addPath(androidx.compose.ui.graphics.vector.PathData {
                fun box(l: Float, t: Float, r: Float, b: Float, c: Float = 1f) { moveTo(l + c, t); lineTo(r - c, t); arcTo(c, c, 0f, false, true, r, t + c); lineTo(r, b - c); arcTo(c, c, 0f, false, true, r - c, b)
                    lineTo(l + c, b); arcTo(c, c, 0f, false, true, l, b - c); lineTo(l, t + c); arcTo(c, c, 0f, false, true, l + c, t); close() }
                fun dot(x: Float, y: Float, d: Float = 1.2f) = box(x - d, y - d, x + d, y + d, d * 0.95f)
                when (k) {
                    ScreenKind.DMG -> { box(4.5f, 2f, 19.5f, 22f, 2f); box(6.8f, 4.3f, 17.2f, 12.5f, 0.5f); box(7f, 16.2f, 11f, 17.4f, 0.3f); dot(14.2f, 18f); dot(17f, 16f) }
                    ScreenKind.POCKET -> { box(6f, 4f, 18f, 21f, 1.6f); box(7.6f, 5.6f, 16.4f, 13.2f, 0.4f); dot(9.4f, 17f, 1f); dot(14.8f, 17f, 1f) }
                    ScreenKind.LIGHT -> { box(7f, 7f, 17f, 21f, 1.4f); box(8.6f, 8.6f, 15.4f, 14.6f, 0.4f); dot(12f, 17.8f, 1f)
                        box(11.2f, 1.6f, 12.8f, 5f, 0.6f); box(2f, 10.6f, 5f, 12.2f, 0.6f); box(19f, 10.6f, 22f, 12.2f, 0.6f); dot(5f, 4.8f, 1f); dot(19f, 4.8f, 1f) }
                    ScreenKind.COLOR -> { box(5f, 2f, 19f, 22f, 3f); box(7f, 4.4f, 9.6f, 12.4f, 0.3f); box(10.7f, 4.4f, 13.3f, 12.4f, 0.3f); box(14.4f, 4.4f, 17f, 12.4f, 0.3f); dot(9f, 17f); dot(15f, 17f) }
                    ScreenKind.ADVANCE -> { box(1.5f, 6f, 22.5f, 18f, 4f); box(7f, 8.2f, 17f, 15.8f, 0.5f); dot(4.4f, 11.6f); dot(19.6f, 11.6f) }
                    ScreenKind.SP -> { box(4.5f, 2f, 19.5f, 11.4f, 1.4f); box(7f, 3.8f, 17f, 9.8f, 0.4f); box(4.5f, 12.6f, 19.5f, 22f, 1.4f); dot(8.4f, 17.2f, 1.4f); dot(15.6f, 17.2f, 1.4f) }
                    // Square steps on one side, the curve they become on the other.
                    ScreenKind.SMOOTH -> { moveTo(3f, 21f); lineTo(3f, 15f); lineTo(6f, 15f); lineTo(6f, 9f); lineTo(9f, 9f); lineTo(9f, 6f); lineTo(15f, 6f); lineTo(15f, 3f); lineTo(21f, 3f); arcTo(18f, 18f, 0f, false, false, 3f, 21f); close() }
                    ScreenKind.SOFT -> { dot(12f, 12f, 4f); for (i in 0 until 8) { val a = i * Math.PI / 4; dot(12f + 7f * kotlin.math.cos(a).toFloat(), 12f + 7f * kotlin.math.sin(a).toFloat(), 1.5f); dot(12f + 10.3f * kotlin.math.cos(a + 0.39).toFloat(), 12f + 10.3f * kotlin.math.sin(a + 0.39).toFloat(), 0.8f) } }
                }
            }, pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd, fill = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black))
        }.build()
    }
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
