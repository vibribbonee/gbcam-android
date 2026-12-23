package dev.vibribbonee.camdump

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private val vm: CamViewModel by viewModels()

    private val usbEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = vm.refreshReader()
    }
    // An SD card or card reader going in or out, for the 3D photos' card ([CamViewModel.cardChanged]).
    private val cardEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { vm.cardChanged(intent.action == Intent.ACTION_MEDIA_MOUNTED) }
    }

    // Volume up/down take a picture while the Camera page is open and running; otherwise they change the volume.
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val shutter = keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
        if (shutter && vm.cameraPageOpen && vm.liveRunning) { if (event.repeatCount == 0) vm.snapLive(); return true }
        return super.onKeyDown(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ContextCompat.registerReceiver(
            this, usbEvents,
            IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
        ContextCompat.registerReceiver(
            this, cardEvents,
            IntentFilter().apply {
                addAction(Intent.ACTION_MEDIA_MOUNTED); addAction(Intent.ACTION_MEDIA_UNMOUNTED); addAction(Intent.ACTION_MEDIA_REMOVED); addAction(Intent.ACTION_MEDIA_EJECT)
                addDataScheme("file")
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
        if (savedInstanceState == null && vm.introOn) vm.playIntro()
        if (savedInstanceState == null) opened(intent)
        LauncherIcon.apply(this, vm.gbMode, vm.theme)
        setContent {
            val dark = isSystemInDarkTheme()
            val gb = vm.gbTheme
            // Retro mode's console look: its font, or (Player) not pixels at all but the console's own menus (PlayerLook).
            val console = vm.introOnce ?: vm.theme
            val player = gb && console == IntroStyle.GBP
            val ctr = gb && console == IntroStyle.CTR
            val pixels = gb && !player && !ctr
            CtrLook.dark = vm.ctrDark.on(dark)
            // The clock and battery on the theme's own page: Player is always dark, 3DS as picked.
            val darkBars = if (player) true else if (ctr) CtrLook.dark else dark
            androidx.compose.runtime.LaunchedEffect(darkBars) {
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = !darkBars; isAppearanceLightNavigationBars = !darkBars }
            }
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val camFont = vm.cameraFontPicked
            val family = androidx.compose.runtime.remember(console, camFont) {
                runCatching { ConsoleFonts.family(ctx, console, camFont) }.getOrDefault(PixelFamily) }
            val dens = androidx.compose.ui.platform.LocalDensity.current
            // Advance has a sharper screen: cells half the size, its letters and icons drawn with twice the pixels.
            val fine = pixels && console == IntroStyle.GBA
            val unitPx = gridCellPx(dens.density, dens.fontScale).let { if (fine) maxOf(1, it / 2) * 2 else it }
            val cell = (if (fine) unitPx / 2 else unitPx).toFloat()
            vm.gridCell = cell.toInt()
            val screen = androidx.compose.ui.graphics.rememberGraphicsLayer()
            Box(Modifier.fillMaxSize()) {
                // Recorded so the GB mode switch can break the screen into blocks (ModeSwitchOverlay).
                Box(Modifier.fillMaxSize().drawWithContent { screen.record { this@drawWithContent.drawContent() }; drawLayer(screen) }) {
                    FxLook.glass = player; FxLook.soft = ctr
                    CompositionLocalProvider(LocalGbLook provides pixels, LocalPlayerLook provides player, LocalCtrLook provides ctr, LocalBuild provides { vm.buildT }, LocalDockBuild provides { if (vm.buildPageOnly) -1L else vm.buildT }, LocalPageOut provides { vm.pageOut.floatValue }, LocalExtras provides vm.extrasOn, LocalClick provides { vm.sfx(Sfx.CLICK) },
                        androidx.compose.foundation.LocalOverscrollFactory provides if (gb) null else androidx.compose.foundation.LocalOverscrollFactory.current) {
                        MaterialTheme(
                            colorScheme = when {
                                player -> PlayerLook.scheme()
                                ctr -> CtrLook.scheme()
                                gb && console == IntroStyle.SGB -> SuperLook.scheme(dark)
                                gb && (console == IntroStyle.GBC || console == IntroStyle.GBA) ->
                                    consoleWindows(gameBoyScheme(vm.palette, dark), SuperColors.of(console, vm.gameInks, dark)?.bar?.primary ?: Color.Gray)
                                gb -> gameBoyScheme(vm.palette, dark)
                                else -> paletteAccentScheme(SuperColors.accent(vm.theme, vm.gameInks) ?: vm.palette, dark)
                            },
                            typography = if (pixels) pixelTypography(unitPx / (dens.density * dens.fontScale), family) else if (player) PlayerLook.typography() else if (ctr) CtrLook.typography() else Typography(),
                            shapes = if (pixels) SquareShapes else if (player) PlayerLook.shapes else if (ctr) CtrLook.shapes else Shapes(),
                        ) {
                            CompositionLocalProvider(LocalScreenGrid provides if (gb) GridSpec(cell.toInt(), dark || player, show = (if (player) vm.tvScreen != TvScreen.OFF else vm.gbGrid && pixels) && !vm.photoOpen, fine = fine,
                                pattern = if (player) vm.tvScreen.pattern else null) else null,
                                LocalSuper provides if (gb) SuperColors.of(console, vm.gameInks, dark || player) else null) {
                                // 3DS: its page drifts on its own canvas behind, so only that redraws as it moves.
                                if (ctr) CtrControls.Backdrop(vm.shownPage, moving = vm.extrasOn)
                                // Buttons take the page's colour, eased over as it changes (only their drawing redoes).
                                if (ctr) androidx.compose.runtime.LaunchedEffect(vm.shownPage) {
                                    val from = CtrLook.accent; val to = CtrLook.accentFor(vm.shownPage)
                                    // The page was away in between ([CamViewModel.pageLeft]): the new one has its colour at once.
                                    if (vm.buildPageOnly && vm.buildT >= 0) { CtrLook.accent = to; return@LaunchedEffect }
                                    androidx.compose.animation.core.animate(0f, 1f, animationSpec = androidx.compose.animation.core.tween(350)) { v, _ -> CtrLook.accent = androidx.compose.ui.graphics.lerp(from, to, v) } }
                                vm.pageLeaving?.let { next -> androidx.compose.runtime.LaunchedEffect(next) {
                                    androidx.compose.animation.core.animate(0f, 1f, animationSpec = androidx.compose.animation.core.tween(120, easing = androidx.compose.animation.core.LinearEasing)) { v, _ -> vm.pageOut.floatValue = v }; vm.pageLeft() } }
                                // The build-up's clock, ticking only while it plays.
                                vm.buildAt?.let { at -> androidx.compose.runtime.LaunchedEffect(at) {
                                    while (true) { androidx.compose.runtime.withFrameMillis { }
                                        val e = android.os.SystemClock.uptimeMillis() - at
                                        if (e > BUILD_MS || !vm.ctrLook) { vm.buildT = -1L; vm.buildAt = null; break }
                                        vm.buildT = e } } }
                                Box(Modifier.fillMaxSize().then(if (player) with(PlayerLook) { Modifier.backdrop() } else Modifier).screenGrid()) {
                                    // Pop-ups live here, so they can still go out after what opened them is done.
                                    val windows = androidx.compose.runtime.remember { WindowHost() }
                                    CompositionLocalProvider(LocalWindowHost provides windows) { CamScreen(vm); windows.Show() } }
                            }
                            if (!gb) vm.introStartedAt?.let { PlainIntro(APP_NAME, it) { vm.introStartedAt = null } }
                            else if ((vm.introOnce ?: vm.introStyle) == IntroStyle.CTR) vm.introStartedAt?.let { CtrIntro(vm.introText, vm.introSub, it, sfx = { s -> vm.sfx(s) }, onReady = vm::readyBuild, onHold = vm::holdBuild, onBuild = vm::startBuild, onSkip = vm::introSkipped) { vm.introStartedAt = null } }
                            else vm.introStartedAt?.let { IntroScreen(vm.introOnce ?: vm.introStyle, vm.introText, vm.introSub, it, sfx = { s -> vm.sfx(s) }, ladder = vm::introLadder, place = vm.introPlace, onSkip = vm::introSkipped,
                                palette = if (vm.introPalette) List(4) { i -> androidx.compose.ui.graphics.Color(vm.palette.argb(i)) } else null) { vm.introStartedAt = null } }
                        }
                    }
                }
                ModeSwitchOverlay(vm, screen)
                if (gb) MaterialTheme(colorScheme = gameBoyScheme(vm.palette, dark)) { PageTurnOverlay(vm, screen) }
            }
        }
    }

    override fun onStart() { super.onStart(); CartService.onScreen = true }
    override fun onStop() { CartService.onScreen = false; super.onStop() }

    override fun onResume() {
        super.onResume()
        vm.refreshReader()
        Updater.get(this).opened()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        vm.refreshReader()
        opened(intent)
    }

    /** A file another app opened or shared with GBCam: the same way as Open a backup… or Open files…. */
    private fun opened(intent: Intent?) {
        val uris = when (intent?.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> androidx.core.content.IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java).orEmpty()
            else -> emptyList()
        }
        if (uris.isNotEmpty()) vm.openShared(uris)
    }

    override fun onDestroy() {
        unregisterReceiver(usbEvents); unregisterReceiver(cardEvents)
        super.onDestroy()
    }
}

/** The app in the four colors of a palette: lightest as background, darkest for text and buttons. */
/** GB mode: the whole app in the palette's four shades; in dark mode the darkest is the background, the lightest the ink. */
internal fun gameBoyScheme(p: Palette, dark: Boolean): androidx.compose.material3.ColorScheme {
    val c0 = Color(p.argb(0)); val c1 = Color(p.argb(1)); val c2 = Color(p.argb(2)); val c3 = Color(p.argb(3))
    if (dark) return darkColorScheme(
        primary = c0, onPrimary = c3, primaryContainer = c2, onPrimaryContainer = c0,
        secondary = c1, onSecondary = c3, secondaryContainer = c2, onSecondaryContainer = c0,
        tertiary = c1, onTertiary = c3,
        background = c3, onBackground = c0, surface = c3, onSurface = c0,
        surfaceVariant = c2, onSurfaceVariant = c0, outline = c1, outlineVariant = c2,
        surfaceContainerLowest = c3, surfaceContainerLow = c3, surfaceContainer = c3,
        surfaceContainerHigh = c2, surfaceContainerHighest = c2,
        inverseSurface = c0, inverseOnSurface = c3, inversePrimary = c2,
        error = c0, onError = c3,
    )
    return lightColorScheme(
        primary = c3, onPrimary = c0, primaryContainer = c1, onPrimaryContainer = c3,
        secondary = c2, onSecondary = c0, secondaryContainer = c1, onSecondaryContainer = c3,
        tertiary = c2, onTertiary = c0,
        background = c0, onBackground = c3, surface = c0, onSurface = c3,
        surfaceVariant = c1, onSurfaceVariant = c3, outline = c2, outlineVariant = c1,
        surfaceContainerLowest = c0, surfaceContainerLow = c0, surfaceContainer = c0,
        surfaceContainerHigh = c1, surfaceContainerHighest = c1,
        inverseSurface = c3, inverseOnSurface = c0, inversePrimary = c1,
        error = c3, onError = c0,
    )
}
