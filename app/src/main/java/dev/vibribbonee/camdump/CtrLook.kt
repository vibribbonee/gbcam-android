package dev.vibribbonee.camdump

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.animation.core.animateFloat
import dev.vibribbonee.camdump.PlayerSounds.Echo
import dev.vibribbonee.camdump.PlayerSounds.Note
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** The 3DS look is on (Retro mode, 3DS theme): rounded, not pixels, light or dark ([CtrLook.dark]). */
val LocalCtrLook = staticCompositionLocalOf { false }

/**
 * The 3DS theme: our own drawing in the style of its HOME menu and camera app. A light grey page with rows of
 * rounded squares in it, white rounded panels, white buttons with a grey rim (the main one blue), and the
 * corner brackets that mark what's picked. [dark]: the same in charcoal and black with thin light outlines, white
 * icons and mint brackets. Never the console maker's art, logo or sounds.
 */
object CtrLook {
    /** Dark mode (MainActivity: the phone's, or as picked in Settings). Every colour below follows it. */
    var dark by androidx.compose.runtime.mutableStateOf(false)
    private fun c(light: Long, night: Long) = Color(if (dark) night else light)
    val blue = Color(0xFF2AA6E0)
    /**
     * The colour of main and picked buttons, switches' chosen pill and group titles: the page's own (its dock
     * tile's; Settings its own blue), eased over when the page changes (MainActivity). Read while drawing.
     */
    var accent by androidx.compose.runtime.mutableStateOf(blue)
    /** What effects are drawn in, lightest first: paper, its shade, the page's colour, and grey for lines. */
    val fxShades get() = listOf(Color.White, Color(0xFFE3E8ED), accent, Color(0xFF7B838C))
    fun accentFor(p: Page): Color = when (p.home) { Page.SETTINGS -> blue; else -> tint(p.home) }
    val deepBlue = Color(0xFF1784C2)
    val orange = Color(0xFFF59A23)
    val ink get() = c(0xFF3E3E3E, 0xFFE9EBED)
    /** Quieter words and icons: group titles. */
    val soft get() = c(0xFF6E6E6E, 0xFFB4B8BD)
    /** Words on something that can't be pressed now. */
    val faint get() = c(0xFFAAAAAA, 0xFF6C6F73)
    /** Panels and menus, and the line round them. */
    val face get() = c(0xFFFFFFFF, 0xFF242527)
    val line get() = c(0xFFCDCDCD, 0xFF5B5E63)
    /** A slider's empty track. */
    val groove get() = c(0xFFD9D9D9, 0xFF111213)
    /** The brackets round what's picked. */
    val cursor get() = c(0xFF2AA6E0, 0xFF46DDB0)
    /** The page's plain colour under a page's own tint. */
    val page get() = c(0xFFEDEDED, 0xFF212223)

    fun scheme() = if (dark) androidx.compose.material3.darkColorScheme(
        primary = Color(0xFF5CC0EE), onPrimary = Color(0xFF06222F), primaryContainer = Color(0xFF17445A), onPrimaryContainer = Color(0xFFD5EDFA),
        secondary = orange, onSecondary = Color(0xFF2E1A00), secondaryContainer = Color(0xFF5A3A0C), onSecondaryContainer = Color(0xFFFDE4C2),
        tertiary = Color(0xFF46DDB0), onTertiary = Color(0xFF00281C),
        background = Color.Transparent, onBackground = ink,
        surface = face, onSurface = ink, surfaceVariant = Color(0xFF34363A), onSurfaceVariant = soft,
        surfaceContainerLowest = Color(0xFF161718), surfaceContainerLow = Color(0xFF1F2022), surfaceContainer = Color(0xFF242527),
        surfaceContainerHigh = Color(0xFF2A2B2E), surfaceContainerHighest = Color(0xFF34363A),
        outline = Color(0xFF7A7E84), outlineVariant = Color(0xFF45484C), inverseSurface = Color(0xFFE9EBED), inverseOnSurface = Color(0xFF242527), inversePrimary = deepBlue,
    ) else lightColorScheme(
        primary = blue, onPrimary = Color.White, primaryContainer = Color(0xFFD5EDFA), onPrimaryContainer = Color(0xFF0B3A52),
        secondary = orange, onSecondary = Color.White, secondaryContainer = Color(0xFFFDE4C2), onSecondaryContainer = Color(0xFF4A2A00),
        tertiary = Color(0xFF5DBB46), onTertiary = Color.White,
        // The page is drawn behind ([backdrop]), so its own fill stays clear.
        background = Color.Transparent, onBackground = ink,
        surface = Color.White, onSurface = ink, surfaceVariant = Color(0xFFEDEDED), onSurfaceVariant = Color(0xFF6A6A6A),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8F8F8), surfaceContainer = Color(0xFFF3F3F3),
        surfaceContainerHigh = Color(0xFFFBFBFB), surfaceContainerHighest = Color(0xFFF0F0F0),
        outline = Color(0xFFB9B9B9), outlineVariant = Color(0xFFD8D8D8), inverseSurface = Color(0xFF4A4A4A), inverseOnSurface = Color.White, inversePrimary = Color(0xFF8FD3F3),
    )

    /** A plain round sans, titles a bit heavier, as on its menus. */
    fun typography(): Typography {
        val base = Typography()
        fun TextStyle.ctr(heavy: Boolean = false) = copy(fontFamily = FontFamily.SansSerif, letterSpacing = 0.01.em,
            fontWeight = if (heavy) FontWeight.Medium else FontWeight.Normal)
        return base.copy(
            displayLarge = base.displayLarge.ctr(), displayMedium = base.displayMedium.ctr(), displaySmall = base.displaySmall.ctr(),
            headlineLarge = base.headlineLarge.ctr(true), headlineMedium = base.headlineMedium.ctr(true), headlineSmall = base.headlineSmall.ctr(true),
            titleLarge = base.titleLarge.ctr(true), titleMedium = base.titleMedium.ctr(true), titleSmall = base.titleSmall.ctr(true),
            bodyLarge = base.bodyLarge.ctr(), bodyMedium = base.bodyMedium.ctr(), bodySmall = base.bodySmall.ctr(),
            labelLarge = base.labelLarge.ctr(true), labelMedium = base.labelMedium.ctr(), labelSmall = base.labelSmall.ctr(),
        )
    }

    /** Soft round corners everywhere. */
    val shapes = Shapes(extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(10.dp),
        large = RoundedCornerShape(14.dp), extraLarge = RoundedCornerShape(18.dp))
    val buttonShape = RoundedCornerShape(8.dp)

    /** A white rounded panel with a grey rim and a soft shadow under it. */
    fun DrawScope.panel(radius: Float) {
        val s = 2.dp.toPx()
        drawRoundRect(Color.Black.copy(alpha = if (dark) 0.35f else 0.10f), Offset(0f, s), size, CornerRadius(radius))
        drawRoundRect(face, cornerRadius = CornerRadius(radius))
        drawRoundRect(line, cornerRadius = CornerRadius(radius), style = Stroke(1.dp.toPx()))
    }
    /** The bubble a title sits in: pale with dark words, in the dark too. */
    fun DrawScope.bubble() {
        if (!dark) { panel(size.height / 2); return }
        drawRoundRect(Color.Black.copy(alpha = 0.35f), Offset(0f, 2.dp.toPx()), size, CornerRadius(size.height / 2))
        drawRoundRect(Color(0xFFECEEF0), cornerRadius = CornerRadius(size.height / 2))
    }
    val bubbleInk = Color(0xFF3E3E3E)

    /**
     * A button's face, as on its settings screens: a rounded bar (not a full half-circle at the ends) whose face goes
     * from white to a light grey (charcoal to black in the dark, [lit] for a main one), standing on a darker lip along the bottom with a soft shadow under it, so it reads as
     * something to press. [main] = blue with white letters. Content should leave [LIP] free at the bottom. [down]: how
     * far it's pressed onto its lip (1 = all the way; a little under 0 as it pops back up). [fill]: a main one's colour ([danger] for deleting).
     */
    fun DrawScope.button(main: Boolean, enabled: Boolean, radius: Float, down: Float = 0f, fill: Color = accent) {
        val r = CornerRadius(radius); val lip = LIP.toPx(); val face = Size(size.width, size.height - lip)
        drawRoundRect(Color.Black.copy(alpha = if (enabled) 0.13f else 0.05f), Offset(0f, lip + 1.5.dp.toPx()), face, r)
        val (top, bottom, edge) = when {
            !enabled -> Triple(c(0xFFF6F6F6, 0xFF292A2C), c(0xFFE9E9E9, 0xFF222325), c(0xFFD0D0D0, 0xFF36383B))
            main -> lit(fill)
            else -> Triple(c(0xFFFFFFFF, 0xFF3C3E41), c(0xFFECECEC, 0xFF26272A), c(0xFFB4B4B4, 0xFF6A6E73))
        }
        // In the dark the lip is black and only the outline is light.
        drawRoundRect(if (dark) Color(0xFF0B0C0D) else edge, Offset(0f, lip), face, r)
        translate(top = lip * down) {
        drawRoundRect(Brush.verticalGradient(listOf(top, bottom), endY = face.height), size = face, cornerRadius = r)
        // A shine over the upper half.
        val s = 1.5.dp.toPx()
        drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) (if (main && enabled) 0.12f else 0.07f) else if (main && enabled) 0.35f else 0.8f), Color.Transparent), endY = face.height * 0.55f),
            Offset(s, s), Size(size.width - 2 * s, face.height * 0.5f), CornerRadius(maxOf(0f, radius - s)))
        drawRoundRect(edge.copy(alpha = 0.55f), size = face, cornerRadius = r, style = Stroke(1.dp.toPx()))
        }
    }
    /**
     * A coloured face, top to bottom, and its edge: glossy by day; in the dark deep like the dock's tiles, with the
     * colour itself in the thin outline (the owner: the bright one was jarring on charcoal).
     */
    fun lit(fill: Color): Triple<Color, Color, Color> = if (dark) Triple(androidx.compose.ui.graphics.lerp(fill, Color(0xFF1E1F21), 0.28f), androidx.compose.ui.graphics.lerp(fill, Color(0xFF141516), 0.52f), androidx.compose.ui.graphics.lerp(fill, Color.White, 0.12f))
        else Triple(androidx.compose.ui.graphics.lerp(fill, Color.White, 0.42f), fill, androidx.compose.ui.graphics.lerp(fill, Color.Black, 0.38f))
    /** The main button of something that deletes. */
    val danger = Color(0xFFDA3A34)
    /** How far a button's lip shows under its face. */
    val LIP = 3.dp
    /** A button's corner: a third of a small one's height, and no more than [CORNER] on big ones (never a half-circle). */
    fun DrawScope.corner(h: Float) = minOf(h * 0.3f, CORNER.toPx())
    val CORNER = 12.dp

    /**
     * The cursor: four corner brackets round what's picked, breathing in and out ([beat] 0..1 goes round once a
     * second or so). [color] [cursor] by default.
     */
    fun DrawScope.brackets(beat: Float, color: Color = cursor, grow: Float = 1f, w: Float = size.width, h: Float = size.height) {
        val out = (2.dp.toPx() + 2.dp.toPx() * sin(beat * 2 * PI.toFloat())) * grow
        val arm = minOf(w, h) * 0.26f; val t = 3.5.dp.toPx() * grow
        val l = -out; val tp = -out; val r = w + out; val b = h + out
        val halo = if (dark) Color.Black else Color.White
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            drawRoundRect(halo.copy(alpha = 0.8f * grow), Offset(minOf(x, x + dx * arm) - 1, minOf(y, y + dy * t) - 1), Size(arm + 2, t + 2), CornerRadius(t))
            drawRoundRect(halo.copy(alpha = 0.8f * grow), Offset(minOf(x, x + dx * t) - 1, minOf(y, y + dy * arm) - 1), Size(t + 2, arm + 2), CornerRadius(t))
            drawRoundRect(color.copy(alpha = grow), Offset(minOf(x, x + dx * arm), minOf(y, y + dy * t)), Size(arm, t), CornerRadius(t / 2))
            drawRoundRect(color.copy(alpha = grow), Offset(minOf(x, x + dx * t), minOf(y, y + dy * arm)), Size(t, arm), CornerRadius(t / 2))
        }
        corner(l, tp, 1f, 1f); corner(r, tp, -1f, 1f); corner(l, b, 1f, -1f); corner(r, b, -1f, -1f)
    }

    /** Each page's own colour for its tile in the dock. */
    fun tint(p: Page) = when (p) {
        Page.ALBUM -> Color(0xFFF59A23); Page.LIBRARY -> Color(0xFF2AA6E0); Page.FRAMES -> Color(0xFFE8508C)
        Page.SONGS -> Color(0xFF9A6AD8); Page.STEREO -> Color(0xFF3DB8A8); Page.CAMERA -> Color(0xFF5DBB46); Page.SETTINGS -> Color(0xFF7A7A7A)
    }
}

/** Settings → Look, 3DS theme: light or dark. */
enum class CtrDark(val label: String) { AUTO("Auto"), LIGHT("Light"), DARK("Dark");
    fun on(phone: Boolean) = when (this) { AUTO -> phone; LIGHT -> false; DARK -> true } }

/** A breathing beat for the cursor brackets, one round a second. */
@Composable
fun ctrBeat(): Float {
    val beat = androidx.compose.animation.core.rememberInfiniteTransition(label = "cursor")
    val v by beat.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.LinearEasing)), label = "beat")
    return v
}

/**
 * The 3DS dock along the bottom: a light strip (black in the dark, its icons white) with a rounded white tile per page (its icon in the page's colour) and
 * the menu. The picked one has the cursor round it and its name in a bubble above, as the HOME menu shows a title.
 */
@Composable
internal fun CtrDock(page: Page, go: (Page) -> Unit, placed: (Page, androidx.compose.ui.layout.LayoutCoordinates) -> Unit, onMenu: () -> Unit) {
    val click = LocalClick.current
    Box(Modifier.fillMaxWidth().then(with(CtrControls) { Modifier.buildDock() }).drawBehind {
        val dark = CtrLook.dark
        drawRect(Brush.verticalGradient(if (dark) listOf(Color(0xFF1B1C1D), Color(0xFF0C0C0D)) else listOf(Color(0xFFF7F7F7), Color(0xFFE9E9E9))))
        // Goes on below its edge: popping in it rises past its place ([CtrControls.buildDock]), and the page mustn't show under it.
        drawRect(if (dark) Color(0xFF0C0C0D) else Color(0xFFE9E9E9), Offset(0f, size.height), Size(size.width, size.height / 2))
        drawRect(if (dark) CtrLook.line else Color(0xFFC6C6C6), Offset.Zero, Size(size.width, 1.dp.toPx()))
        if (!dark) drawRect(Color.White, Offset(0f, 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
    }.windowInsetsPadding(WindowInsets.navigationBars).padding(top = 22.dp, bottom = 10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
            Box(with(CtrControls) { Modifier.buildTile(0) }) { CtrTile(Icons.Default.Menu, "Menu", false, Color(0xFF7A7A7A)) { onMenu() } }
            MenuPages.shown.forEachIndexed { i, p -> Box(Modifier.onGloballyPositioned { placed(p, it) }.knocked(p).then(with(CtrControls) { Modifier.buildTile(i + 1) })) {
                CtrTile(p.icon, p.label, p == page.home, CtrLook.tint(p)) { click(); go(p) } } }
        }
    }
}

@Composable
private fun CtrTile(icon: ImageVector, label: String, picked: Boolean, tint: Color, onClick: () -> Unit) {
    val grow by animateFloatAsState(if (picked) 1f else 0f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "tile")
    val beat = ctrBeat()
    val src = remember { MutableInteractionSource() }; val down = CtrControls.sink(src)
    // Always 44 dp: growing, the cursor and the name bubble are drawn over the others, never pushing a tile aside.
    Box(Modifier.size(44.dp).semantics { contentDescription = label; selected = picked }
        .clickable(src, null, role = Role.Tab, onClick = onClick), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.size(44.dp).graphicsLayer { val z = (1f + 0.08f * grow) * (1f - 0.12f * down.value); scaleX = z; scaleY = z }
            .drawBehind {
                with(CtrLook) { panel(10.dp.toPx()) }
                // A band of the page's colour along the bottom, like an app's tile.
                // In the dark the whole tile takes its page's hue, as bright as the plain grey tile (owner).
                if (CtrLook.dark) { val i = 1.dp.toPx(); val f = CtrLook.face; val c = androidx.compose.ui.graphics.lerp(f, tint, 0.5f)
                    val k = f.luminance() / c.luminance(); fun ch(v: Float) = Math.pow(Math.min(1.0, Math.pow(v.toDouble(), 2.2) * k), 1 / 2.2).toFloat()
                    drawRoundRect(Color(ch(c.red), ch(c.green), ch(c.blue)), Offset(i, i), Size(size.width - 2 * i, size.height - 2 * i), CornerRadius(10.dp.toPx() - i)) }
                drawRoundRect(tint.copy(alpha = if (CtrLook.dark) 0.45f else 0.16f), Offset(3.dp.toPx(), size.height * 0.62f), Size(size.width - 6.dp.toPx(), size.height * 0.38f - 3.dp.toPx()), CornerRadius(7.dp.toPx()))
                if (grow > 0.01f) with(CtrLook) { brackets(beat, grow = grow) }
            }, contentAlignment = Alignment.Center) {
            // In the page's colour in the dark too, a touch lighter so it stands out on black.
            Icon(icon, null, Modifier.size(24.dp), tint = if (CtrLook.dark) androidx.compose.ui.graphics.lerp(tint, Color.White, 0.2f) else tint)
        }
        // The picked one's name in a bubble above it.
        if (grow > 0.05f) Text(label, maxLines = 1, softWrap = false, color = CtrLook.bubbleInk,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.align(Alignment.TopCenter)
                // Takes no room: placed centred above the tile, whatever its width.
                .layout { m, _ -> val pl = m.measure(androidx.compose.ui.unit.Constraints()); layout(0, 0) { pl.place(-pl.width / 2, -pl.height - 10.dp.roundToPx()) } }
                .graphicsLayer { alpha = grow; translationY = (1f - grow) * 8.dp.toPx() }
                .drawBehind { with(CtrLook) { bubble() } }.padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

/**
 * The 3DS theme's start-up: our own, paced like the console's start of a game. The screen goes dark, then at once
 * our name in white sits on near-black between two warm rounded bands in opposite corners, drifting a little; after
 * about two seconds it smears sideways and is gone, a beat of black, then the light page comes up and nine rounded
 * tiles drop onto it one after another, the cursor closing round the middle one. A tap ends it.
 */
@Composable
fun CtrIntro(title: String, sub: String, startedAt: Long, sfx: (Sfx) -> Unit, onReady: () -> Unit = {}, onHold: () -> Unit = {}, onBuild: () -> Unit = {}, onSkip: () -> Unit = {}, onDone: () -> Unit) {
    val done by rememberUpdatedState(onDone)
    var t by remember { mutableLongStateOf(0L) }
    var exitAt by remember { mutableStateOf<Long?>(null) }
    var rang by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    val hold by rememberUpdatedState(onHold); val build by rememberUpdatedState(onBuild)
    // However it ends, the app never stays hidden.
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (held) build() } }
    val total = IntroStyle.CTR.ms
    LaunchedEffect(startedAt) {
        onReady()
        while (true) {
            withFrameMillis { }
            t = android.os.SystemClock.uptimeMillis() - startedAt
            if (!rang && t >= IntroStyle.CTR.soundAt && exitAt == null) { rang = true; sfx(Sfx.BOOT_CTR) }
            if (exitAt == null && t >= total - CTR_EXIT) exitAt = total - CTR_EXIT
            // As the card goes there's only the empty page under it; the app builds itself up once it's gone (owner).
            if (exitAt != null && !held) { held = true; hold() }
            val e = exitAt
            if (e != null && t >= e + CTR_EXIT) break
        }
        done()
    }
    val skip = { if (exitAt == null) exitAt = t; onSkip() }
    androidx.activity.compose.BackHandler { skip() }
    val e = exitAt
    val out = if (e == null) 0f else ((t - e).toFloat() / CTR_EXIT).coerceIn(0f, 1f)
    // The name card: cut in, held, then smeared sideways (0..1) as it goes.
    val smear = ((t - CTR_SMEAR).toFloat() / 180f).coerceIn(0f, 1f)
    val card = t in CTR_CARD until CTR_SMEAR + 180
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - out }.background(Color.Black)
        .clickable(remember { MutableInteractionSource() }, null) { skip() }, contentAlignment = Alignment.Center) {
        if (card) {
            // Two warm bands with a rounded corner (the top one down from the top edge, turning off to the left; the
            // bottom one up from the bottom, turning off to the right, as in the owner's recording). Copies of each
            // keep flying in straight from its corner of the phone toward the middle, diagonally, fading in as they
            // come and out as they near the middle: ripples. No wave: they stay straight.
            val since = (t - CTR_CARD).toFloat()
            Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - smear }) {
                drawRect(Color(0xFF0C0A0A))
                val w = size.minDimension * 0.07f
                fun band(dx: Float, dy: Float, fade: Float) {
                    val x0 = size.width * 0.40f + dx; val y0 = size.height * 0.40f + dy
                    val p = androidx.compose.ui.graphics.Path().apply {
                        moveTo(x0, -size.height); lineTo(x0, y0 - w * 3)
                        quadraticTo(x0, y0, x0 - w * 3, y0); lineTo(-size.width, y0)
                    }
                    for ((k, a) in listOf(5f to 0.10f, 3f to 0.16f, 1.6f to 0.35f, 0.7f to 0.8f))
                        drawPath(p, Color(0xFFE8452C).copy(alpha = a * fade), style = Stroke(w * k / 3))
                    drawPath(p, Color(0xFFFFB090).copy(alpha = 0.5f * fade), style = Stroke(w * 0.08f))
                }
                // From the corner (up-left) to a little past its place toward the middle, one every 430 ms.
                val far = size.minDimension * 0.55f
                for (k in 0 until 3) {
                    val ph = since - k * 430f; if (ph < 0f) continue
                    val q = (ph % 1290f) / 1290f
                    val off = -far * (1f - q) + far * 0.12f * q
                    val fade = kotlin.math.sin(q * 3.1416f)
                    band(off, off, fade)
                    rotate(180f, center) { band(off, off, fade) }
                }
            }
            // The name, smeared: copies pulled apart sideways and stretched.
            Box(contentAlignment = Alignment.Center) {
                val copies = if (smear > 0f) 5 else 1
                for (k in 0 until copies) {
                    val off = (k - (copies - 1) / 2f) * smear * 34f
                    Text(title, color = Color.White, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.graphicsLayer { translationX = off.dp.toPx(); scaleX = 1f + smear * 1.4f; scaleY = 1f - smear * 0.5f
                            alpha = (1f - smear) / copies * (if (copies == 1) 1f else 2.2f) })
                }
            }
        }
    }
}
/** The name card cuts in and starts smearing (ms from the start); how long the dark takes to go at the end. */
private const val CTR_CARD = 250L
private const val CTR_SMEAR = 2250L
private const val CTR_EXIT = 380L

/**
 * The 3DS theme's sounds: our own, made after listening to how the console's menus sound: touches are tiny high
 * ticks, deciding a short soft chord, going back a lower one, OK a bright bell, a dialog a quick rising arpeggio,
 * trouble a small dissonant stab. Little echo: a small room.
 */
internal object CtrSounds {
    private fun hz(name: String): Double {
        val n = "C C# D D# E F F# G G# A A# B".split(' ').indexOf(name.dropLast(1))
        return 440.0 * 2.0.pow((n + 12 * (name.last().digitToInt() + 1) - 69) / 12.0)
    }
    private val room = Echo(70, 0.25, 0.16)
    fun notes(s: Sfx): Pair<List<Note>, Echo?> = when (s) {
        // A touch: a tiny bright tick.
        Sfx.CLICK -> listOf(Note(0, 4300.0, 24, attack = 1, vol = 0.22, bright = 0.0, decay = 1.4)) to null
        // Decide / open: a short soft chord, low note first by a hair.
        Sfx.OPEN -> listOf(Note(0, hz("A4"), 260, attack = 3, vol = 0.3, bright = 0.18), Note(6, hz("E5"), 260, attack = 3, vol = 0.26, bright = 0.18),
            Note(12, hz("A5"), 260, attack = 3, vol = 0.22, bright = 0.18)) to room
        // Back / cancel: the same, lower and falling.
        Sfx.CLOSE -> listOf(Note(0, hz("C#5"), 240, attack = 3, vol = 0.28, bright = 0.18), Note(10, hz("F#4"), 250, attack = 3, vol = 0.26, bright = 0.18),
            Note(20, hz("A3"), 260, attack = 3, vol = 0.26, bright = 0.18)) to room
        // Something lands: a light high pluck.
        Sfx.POP -> listOf(Note(0, hz("G6"), 90, attack = 2, vol = 0.22, bright = 0.1)) to room
        Sfx.LAND -> listOf(Note(0, 170.0, 90, toHz = 110.0, attack = 2, vol = 0.45, bright = 0.1)) to null
        Sfx.SWISH -> listOf(Note(0, 0.0, 200, attack = 70, vol = 0.14, pan = -0.5, toPan = 0.5, noise = true)) to null
        // The camera: a click, a bright ping, a second click.
        Sfx.SHUTTER -> listOf(Note(0, 0.0, 12, vol = 0.5, noise = true), Note(0, hz("A7"), 120, attack = 1, vol = 0.14, bright = 0.0),
            Note(70, 0.0, 16, vol = 0.4, noise = true), Note(70, 2400.0, 60, attack = 1, vol = 0.1)) to room
        // OK: a bright bell, wide.
        Sfx.SAVED -> listOf(Note(0, hz("E6"), 420, attack = 2, vol = 0.3, bright = 0.5, wide = true), Note(0, hz("B6"), 300, attack = 2, vol = 0.08, bright = 0.3, wide = true)) to room
        // Deleted: a fall from D5 down to G#3.
        Sfx.DELETED -> listOf(Note(0, hz("D5"), 380, toHz = hz("G#3"), attack = 6, vol = 0.32, bright = 0.12)) to room
        Sfx.STAMP -> listOf(Note(0, 190.0, 90, toHz = 120.0, attack = 1, vol = 0.45, bright = 0.12), Note(0, 0.0, 50, attack = 1, vol = 0.12, noise = true)) to null
        Sfx.EXPLODE -> listOf(Note(0, 0.0, 500, attack = 4, vol = 0.32, wide = true, noise = true), Note(0, 140.0, 420, toHz = 70.0, attack = 4, vol = 0.36, bright = 0.1)) to room
        // Brought back: a sparkle climbing up a major seventh chord.
        Sfx.HEAVENLY -> listOf("C6", "E6", "G6", "B6", "C7").mapIndexed { i, n -> Note(i * 70, hz(n), 520 - i * 40, attack = 2, vol = 0.18, bright = 0.35, wide = true) } to room
        // Something plugged in (a card going in): a short high blip, then a second higher.
        Sfx.DETECTED -> listOf(Note(0, hz("F#7"), 60, attack = 1, vol = 0.16), Note(80, hz("C#8"), 90, attack = 1, vol = 0.14)) to room
        // A dialog / printing: three notes rising.
        Sfx.PRINT -> listOf(Note(0, hz("A4"), 160, attack = 2, vol = 0.26, bright = 0.2), Note(110, hz("E5"), 160, attack = 2, vol = 0.26, bright = 0.2),
            Note(220, hz("B6"), 300, attack = 2, vol = 0.2, bright = 0.3)) to room
        // A notice: two pings an octave apart.
        Sfx.WARNING -> listOf(Note(0, hz("F#5"), 140, attack = 2, vol = 0.26, bright = 0.3), Note(90, hz("F#6"), 300, attack = 2, vol = 0.22, bright = 0.3)) to room
        // Wrong: a small stab that rubs.
        Sfx.ERROR -> listOf(Note(0, hz("F6"), 300, attack = 2, vol = 0.16, bright = 0.2), Note(0, hz("C5"), 330, attack = 2, vol = 0.24, bright = 0.2),
            Note(0, hz("F#4"), 330, attack = 2, vol = 0.24, bright = 0.2)) to room
        else -> emptyList<Note>() to null
    }

    /**
     * The start-up ([CtrIntro], from the moment the card is there): under the name a soft chord, and with every pair
     * of bands flying in (one each 430 ms) a warm note. No noise: breaths and a rush there were loud swooshes (owner).
     */
    fun boot(): ShortArray {
        val notes = listOf("C4", "G4", "D5", "E5", "G5")
        return PlayerSounds.render(notes.indices.map { k -> Note(k * 430 + 150, hz(notes[k]), 900, attack = 40, vol = 0.17, bright = 0.2, wide = true) } +
            listOf(Note(0, hz("C3"), 1900, attack = 90, vol = 0.2, wide = true), Note(0, hz("E4"), 1700, attack = 120, vol = 0.09, wide = true)), room)
    }

    /**
     * The app building itself up, [tiles] on the dock, on the same clock as the drawing ([BuildTimes]): a soft knock as
     * the dock pops up, a little pop a tile as it lands, each a note higher, and light taps as the panels do. Nothing
     * rushes: a burst of noise a tile was a row of loud wooshes (owner). Well under the start-up's chime.
     */
    fun build(tiles: Int): ShortArray {
        val up = listOf("C5", "D5", "E5", "G5", "A5", "C6", "D6", "E6", "G6"); val out = ArrayList<Note>()
        out += Note((BuildTimes.DOCK * BuildTimes.REACH).toInt(), 200.0, 80, toHz = 150.0, attack = 3, vol = 0.07, bright = 0.1)
        for (i in 0 until tiles) { val f = hz(up[i.coerceAtMost(up.size - 1)])
            out += Note(BuildTimes.tileLands(i), f * 0.8, 110, toHz = f, attack = 3, vol = 0.055, bright = 0.12, pan = if (tiles < 2) 0.0 else -0.6 + 1.2 * i / (tiles - 1)) }
        listOf(90f, 230f, 370f, 510f, 650f).forEachIndexed { k, y -> out += Note(BuildTimes.rowLands(y), 300.0 - 22 * k, 60, toHz = 210.0 - 12 * k, attack = 2, vol = 0.045 - 0.004 * k, bright = 0.1, pan = if (k % 2 == 0) -0.25 else 0.25) }
        return PlayerSounds.render(out, room)
    }

    fun sound(s: Sfx): ShortArray? = notes(s).takeIf { it.first.isNotEmpty() }?.let { (ns, e) -> PlayerSounds.render(ns, e) }
}
