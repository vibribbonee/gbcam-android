package dev.vibribbonee.camdump

import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** The app's pages, in menu order. */
enum class Page(val label: String, val icon: ImageVector, val hint: String) {
    ALBUM("Cartridge", Icons.Default.SdCard, "Photos on the cartridge"),
    LIBRARY("Library", Icons.Default.PhotoLibrary, "Photos kept on this phone"),
    // In the middle of the docks and menus (owner).
    CAMERA("Camera", Icons.Default.PhotoCamera, "See what the camera sees"),
    FRAMES("Frames", FrameIcon, "What goes around your photos"),
    SONGS("Songs", Icons.Default.LibraryMusic, "LSDj songs"),
    STEREO("DS photos", Icons.Default.ViewInAr, "From a 3DS or DSi"),
    SETTINGS("Settings", Icons.Default.Settings, "Pictures, printing, app, cartridge"),
}

/** Something to do from the menu that isn't a page (open a save file, print everything…). */
class NavAction(val label: String, val icon: ImageVector, val enabled: Boolean = true, val onClick: () -> Unit)

/**
 * The menu. In GB mode the page slides away to the left with a springy bounce and a swish, and the menu sits behind
 * it like a Game Boy menu, a cursor at the page you're on; tap the page or press back and it slides home.
 * Without GB mode it's the ordinary navigation drawer: no bounce, no sound.
 */
@Composable
fun NavShell(vm: CamViewModel, open: Boolean, onOpenChange: (Boolean) -> Unit, page: Page, onGo: (Page) -> Unit,
             actions: List<NavAction>, content: @Composable () -> Unit) {
    // The 3DS theme has no Super colours of its own, but its dock all the same.
    val kind = LocalSuper.current?.kind ?: IntroStyle.CTR.takeIf { LocalCtrLook.current }
    val shell = @Composable {
        if (LocalGbLook.current) GbNav(vm, open, onOpenChange, page, onGo, actions, content)
        else PlainNav(vm.menuRight, open, onOpenChange, page, onGo, actions, content)
    }
    // Super and Player keep their menu at the bottom (ConsoleDock): no side menu; what isn't a page rises out of
    // the dock's Menu button (DockMenu).
    // Player: the page goes on under the dock's curve and is cut along it, not in a straight line.
    if (kind == IntroStyle.GBP && dockFor(kind, vm.gbMode)) Box(Modifier.fillMaxSize()) {
        var dockH by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
        val under = with(androidx.compose.ui.platform.LocalDensity.current) { (dockH.toDp() - EDGE_TOP).coerceAtLeast(0.dp) }
        Box(Modifier.fillMaxSize().padding(bottom = under).clip(AboveCurve).consumeWindowInsets(WindowInsets.navigationBars)) {
            content()
            DockMenu(kind, open, actions) { onOpenChange(false) }
        }
        Box(Modifier.align(Alignment.BottomCenter).onSizeChanged { dockH = it.height }) {
            ConsoleDock(kind, page, onGo, placed = { p, c -> vm.dockIcons[p] = c }, bump = vm.dockHitPage to vm.dockHit) { onOpenChange(!open) }
        }
    } else if (kind != null && dockFor(kind, vm.gbMode)) Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).clipToBounds().consumeWindowInsets(WindowInsets.navigationBars).then(if (kind == IntroStyle.CTR) Modifier.buildPage() else Modifier)) {
            content()
            DockMenu(kind, open, actions) { onOpenChange(false) }
        }
        ConsoleDock(kind, page, onGo, placed = { p, c -> vm.dockIcons[p] = c }, bump = vm.dockHitPage to vm.dockHit) { onOpenChange(!open) }
    } else shell()
}

/**
 * A page's title in the top bar. With the menu on the left the bar is mirrored: menu left, title right
 * (not squeezed against the menu button). [mirror] = false keeps it on the left, next to a back arrow.
 */
@Composable
fun BarTitle(vm: CamViewModel, text: String, mirror: Boolean = true) {
    val end = mirror && !vm.menuRight
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().padding(end = if (end) 16.dp else 0.dp),
        contentAlignment = if (end) Alignment.CenterEnd else Alignment.CenterStart) { Text(text, maxLines = 1) }
}

/** The top bar's menu button: "MENU" in GB mode, the usual ☰ otherwise; on the side picked in Settings ([CamViewModel.menuRight]). */
@Composable
fun NavButton(vm: CamViewModel, onClick: () -> Unit) {
    // Super and Player: the dock has the Menu button.
    if (vm.docked) return
    if (LocalGbLook.current) {
        // A picture just taken flies in here ([ShotOverlay]): knocked up a few cells, and back.
        val knock = remember { Animatable(0f) }
        val cell = (LocalScreenGrid.current?.cellPx ?: 4).toFloat()
        val hit = remember { vm.menuHit }
        LaunchedEffect(vm.menuHit) { if (vm.menuHit != hit) { knock.snapTo(1f); knock.animateTo(0f, spring(dampingRatio = 0.35f, stiffness = 700f)) } }
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { vm.menuButton = null } }
        TextButton(shape = btnShape(), onClick = onClick, modifier = Modifier
            .onGloballyPositioned { vm.menuButton = it.localToRoot(Offset(it.size.width / 2f, it.size.height / 2f)) }
            .graphicsLayer { translationY = -kotlin.math.round(knock.value * 3f) * cell }) { Text("MENU", color = gbBarInk()) }
    }
    else IconButton(onClick = onClick) { Icon(Icons.Default.Menu, "Menu") }
}

@Composable
private fun PlainNav(right: Boolean, open: Boolean, onOpenChange: (Boolean) -> Unit, page: Page, onGo: (Page) -> Unit,
                     actions: List<NavAction>, content: @Composable () -> Unit) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    LaunchedEffect(open) { if (open && !drawer.isOpen) drawer.open() else if (!open && drawer.isOpen) drawer.close() }
    LaunchedEffect(drawer) { snapshotFlow { drawer.currentValue }.collect { onOpenChange(it == DrawerValue.Open) } }
    // The drawer always comes from the layout's start; for the right side, flip the direction around it and back
    // inside, so it slides in from the right with everything in it the right way round.
    val outer = androidx.compose.ui.platform.LocalLayoutDirection.current
    val flip = if (right) androidx.compose.ui.unit.LayoutDirection.Rtl else outer
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides flip) {
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides outer) {
                val below = remember { BelowItems() }
                Column(Modifier.fillMaxHeight().closeBelow(below) { onOpenChange(false) }.verticalScroll(rememberScrollState())) {
                    Text(APP_NAME, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(28.dp, 20.dp, 16.dp, 12.dp))
                    MenuPages.shown.forEach { p ->
                        NavigationDrawerItem(
                            label = { Text(p.label) }, selected = p == page.home, onClick = { onGo(p) },
                            icon = { Icon(p.icon, null) }, modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                        )
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 28.dp, vertical = 8.dp))
                    actions.forEach { a ->
                        NavigationDrawerItem(
                            label = { Text(a.label, color = if (a.enabled) androidx.compose.ui.graphics.Color.Unspecified else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)) },
                            selected = false, onClick = { if (a.enabled) { onOpenChange(false); a.onClick() } },
                            icon = { Icon(a.icon, null, tint = if (a.enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)) },
                            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding).then(if (a.enabled) Modifier else Modifier.semantics { disabled() }),
                        )
                    }
                    below.Marker()
                    Spacer(Modifier.height(16.dp))
                }
            } }
        },
    ) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides outer) { content() }
        BackHandler(open) { onOpenChange(false) }
    }
    }
}

@Composable
private fun GbNav(vm: CamViewModel, open: Boolean, onOpenChange: (Boolean) -> Unit, page: Page, onGo: (Page) -> Unit,
                  actions: List<NavAction>, content: @Composable () -> Unit) {
    val slide = remember { Animatable(0f) }
    // A peek slides the menu in with the page (like a drawer), so the part that shows is its start, "Library" included.
    var peeking by remember { mutableStateOf(false) }
    var peekTarget by remember { mutableStateOf(0.3f) }
    LaunchedEffect(open, vm.menuPeek, vm.pageSwap == null) {
        // Being pushed off for another page: where it ends up is decided once that's done.
        if (vm.pageSwap != null) return@LaunchedEffect
        if (!open && vm.menuPeek) {
            // A peek: a photo is flying to the Library item; open part way, no bounce.
            peeking = true
            vm.sfx(Sfx.SWISH)
            slide.animateTo(peekTarget, spring(dampingRatio = 0.8f, stiffness = 420f))
        } else if (open) {
            peeking = false
            vm.sfx(Sfx.SWISH)
            var landed = false
            // Overshoots, bounces back off the menu's edge with a thunk and a knock, and settles.
            slide.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 360f)) {
                if (!landed && value >= 1f) { landed = true; vm.navHit() }
            }
        } else if (vm.menuShut) { vm.menuShut = false; slide.snapTo(0f)
        } else if (slide.value != 0f) {
            var landed = false
            // Slides home and knocks against the edge of the screen.
            slide.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 520f)) {
                if (!landed && value <= 0f) { landed = true; vm.navHit() }
            }
        }
    }
    // Another page picked: this one is pushed right off the edge, and the new one slides home in its place.
    LaunchedEffect(vm.pageSwap) {
        val s = vm.pageSwap ?: return@LaunchedEffect
        try { vm.sfx(Sfx.SWISH); slide.animateTo(1.5f, androidx.compose.animation.core.tween(150, easing = androidx.compose.animation.core.FastOutLinearInEasing)) }
        finally { s.swap(); if (vm.pageSwap === s) vm.pageSwap = null }
    }
    val cell = LocalScreenGrid.current?.cellPx?.toFloat()
    // A landing on Library: knocked away from the page (whole cells), wobbles back; a puff of blocks where it hit.
    val knock = remember { Animatable(0f) }
    val poof = remember { Animatable(1f) }
    LaunchedEffect(vm.libraryHit) {
        if (vm.libraryHit == 0) return@LaunchedEffect
        val look = vm.hitLook
        kotlinx.coroutines.coroutineScope {
            if (look.poof) launch { poof.snapTo(0f); poof.animateTo(1f, androidx.compose.animation.core.tween(380)) }
            if (look.knock) { knock.snapTo(1f); knock.animateTo(0f, spring(dampingRatio = look.damping, stiffness = 520f)) }
        }
    }
    // How far a peek opens: just enough for the Library row (cursor, icon, name) and a margin.
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.bodyLarge
    val density = LocalDensity.current
    val peekPx = remember(cell, labelStyle, vm.landPage) {
        with(density) { (16.dp + 18.dp + 6.dp + 10.dp).toPx() } + 7 * (cell ?: with(density) { 2.dp.toPx() }) +
            measurer.measure(vm.landPage.label, labelStyle).size.width
    }
    val scheme = LocalSuper.current?.menu ?: MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().background(scheme.background)) {
        val panel = maxWidth * 0.7f
        val panelPx = with(LocalDensity.current) { panel.toPx() }
        val right = vm.menuRight
        // Clear of the system bars and a camera cut-out, on its own side too (a phone on its side).
        val edge = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + if (right) WindowInsetsSides.Right else WindowInsetsSides.Left)
        val inset = with(LocalDensity.current) { val d = androidx.compose.ui.platform.LocalLayoutDirection.current; if (right) edge.getRight(this, d) else edge.getLeft(this, d) }
        val peekTo = ((peekPx + inset) / panelPx).coerceIn(0.15f, 0.6f)
        peekTarget = peekTo
        val poofColor = scheme.onBackground
        // In a peek the rows slide in over the peek's own travel, so they're in place once it's open.
        val rowSlide = if (peeking) (slide.value / peekTo).coerceIn(0f, 1f) else slide.value
        val below = remember { BelowItems() }
        // The menu behind the page, on the side picked (right by default); its rows slide in one after another as the page moves off.
        // The theme's text colour (this sits outside any Surface, so it would otherwise be black, unreadable in dark mode).
        if (slide.value > 0.001f) InColors(scheme) { Column(
            Modifier.align(if (right) Alignment.CenterEnd else Alignment.CenterStart).width(panel).fillMaxHeight()
                // On the right a peek brings the menu in with the page, so it's the start of the rows that shows. On the
                // left the rows start at the screen's edge already: the page just moves off them.
                .graphicsLayer { if (peeking && right) translationX = ((1f - slide.value) * panelPx).let { d -> cell?.let { c -> kotlin.math.round(d / c) * c } ?: d } }
                .windowInsetsPadding(edge)
                .closeBelow(below) { vm.sfx(Sfx.CLOSE); onOpenChange(false) }
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // No heading: the page's MENU button stays in view beside the menu (tap it, or the page, to slide back).
            Spacer(Modifier.height(44.dp))
            var row = 0
            var libraryRow by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
            MenuPages.shown.forEach { p ->
                // The Library item (or Cartridge, for an opened backup) is where photos fly to: its icon.
                Box(if (p == vm.landPage) Modifier.onGloballyPositioned { libraryRow = it }
                    .graphicsLayer {
                        val c = cell ?: 1f
                        translationX = kotlin.math.round(knock.value * 5f) * c * (if (right) 1f else -1f)
                    }
                    .drawWithContent {
                        drawContent()
                        val f = poof.value
                        if (f < 1f) {
                            val c = cell ?: 2f
                            val at = vm.libraryIcon?.takeIf { it.isAttached }?.let { i -> libraryRow?.takeIf { it.isAttached }?.localPositionOf(i, Offset(i.size.width / 2f, i.size.height / 2f)) } ?: Offset(size.height, size.height / 2f)
                            for (k in 0 until 8) {
                                val a = Math.PI * 2 * k / 8
                                val d = (2f + f * 9f) * c
                                val x = kotlin.math.round((at.x + kotlin.math.cos(a).toFloat() * d) / c) * c
                                val y = kotlin.math.round((at.y + kotlin.math.sin(a).toFloat() * d) / c) * c
                                val sz = if (f < 0.5f) 2 * c else c
                                drawRect(poofColor.copy(alpha = 1f - f), Offset(x, y), androidx.compose.ui.geometry.Size(sz, sz))
                            }
                        }
                    } else Modifier) {
                    GbMenuRow(right, rowSlide, row++, cell, p.icon, p.label, null, current = p == page.home, enabled = true,
                        onIcon = { vm.menuIcons[p] = it }) {
                        vm.sfx(Sfx.CLICK); onGo(p)
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outline)
            actions.forEach { a ->
                GbMenuRow(right, rowSlide, row++, cell, a.icon, a.label, null, current = false, enabled = a.enabled) {
                    vm.sfx(Sfx.CLICK); onOpenChange(false); a.onClick()
                }
            }
            below.Marker()
        } }
        Box(Modifier.fillMaxSize().graphicsLayer {
            var x = (if (right) -1f else 1f) * slide.value * panelPx
            // Moves in whole grid cells, so the page's pixels stay on the screen grid.
            if (cell != null && cell > 0f) x = kotlin.math.round(x / cell) * cell
            translationX = x
            vm.pageShift = x
            shadowElevation = if (slide.value > 0.01f) 28f else 0f
        }) {
            content()
            // While the menu is out, a tap anywhere on the page slides it back.
            if (open) Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null) {
                vm.sfx(Sfx.CLOSE); onOpenChange(false)
            })
        }
        BackHandler(open) { vm.sfx(Sfx.CLOSE); onOpenChange(false) }
    }
}

@Composable
private fun GbMenuRow(right: Boolean, slide: Float, row: Int, cell: Float?, icon: ImageVector, label: String, hint: String?, current: Boolean, enabled: Boolean,
                      onIcon: ((androidx.compose.ui.layout.LayoutCoordinates) -> Unit)? = null, onClick: () -> Unit) {
    val density = LocalDensity.current.density
    val alpha = if (enabled) 1f else 0.4f
    Row(
        Modifier.fillMaxWidth()
            .graphicsLayer {
                // Each row arrives a beat after the one above, from the right.
                // However long the menu, the last row is in place too once it's open.
                val late = (row * 0.045f).coerceAtMost(0.6f)
                val k = ((slide - late) / (1f - late) * 1.15f).coerceIn(0f, 1f)
                // In from the side the menu is on.
                var x = (if (right) 1f else -1f) * (1f - k) * 60f * density
                if (cell != null && cell > 0f) x = kotlin.math.round(x / cell) * cell
                translationX = x
                this.alpha = k * alpha
            }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.CenterStart) { if (current) PixelIcon("Cursor") }
        Box(if (onIcon != null) Modifier.onGloballyPositioned(onIcon) else Modifier) { GbIcon(icon, gap = false) }
        Spacer(Modifier.width(6.dp))
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * A tap on the menu's empty space below its last item closes it (not one between items, so a slightly missed
 * tap on an item does nothing). Put [Marker] after the last item.
 */
private class BelowItems {
    var menu: androidx.compose.ui.layout.LayoutCoordinates? = null
    var mark: androidx.compose.ui.layout.LayoutCoordinates? = null
    fun isBelow(y: Float): Boolean {
        val c = menu ?: return false; val m = mark ?: return false
        if (!c.isAttached || !m.isAttached) return false
        return y > c.localPositionOf(m, androidx.compose.ui.geometry.Offset.Zero).y
    }
    @Composable fun Marker() = Spacer(Modifier.fillMaxWidth().height(0.dp).onGloballyPositioned { mark = it })
}

private fun Modifier.closeBelow(b: BelowItems, close: () -> Unit) =
    onGloballyPositioned { b.menu = it }
        .pointerInput(Unit) { detectTapGestures { if (b.isBelow(it.y)) close() } }
