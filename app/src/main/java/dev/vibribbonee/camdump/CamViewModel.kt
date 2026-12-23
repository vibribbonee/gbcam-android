package dev.vibribbonee.camdump

import androidx.compose.ui.layout.findRootCoordinates
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.withContext

const val EXPLODE_MS = 650L
const val REVIVE_MS = 1300L
/** How long a photo that went to the library waits for the Library page to be opened, to arrive there. */
const val ARRIVAL_WAIT_MS = 8000L
/** How long one photo's load-in effect takes. */
const val LOAD_FX_MS = 650L
/** How long a load-in effect plays: Fly in takes longer than the rest. */
fun loadFxMs(e: LoadEffect) = when { e.flies -> FlyIn.MS; e == LoadEffect.PRESENT -> 1000L; else -> LOAD_FX_MS }
/** The app's full name (top bar, docs). On the home screen it's just "GBCam". */
const val APP_NAME = "GBCam Manager"

/** How photos appear while the camera is read. */
/** How a photo appears while it's read. Stored by position, so new ones go at the end. */
enum class LoadEffect(val label: String) {
    PIXELS("Pixels"), TETRIS("Tetris"), SHUFFLE("Shuffle"), OFF("Pop"),
    PRINTER("Printer"), MOSAIC("Mosaic"), DISSOLVE("Dissolve"), FADE("Fade"), SCANLINE("Scanline"),
    /** A plain fade, always used outside GB mode (not offered as a choice). */
    SMOOTH("Fade in"),
    SPIRAL("Spiral"), BLINDS("Blinds"),
    /** Not effects themselves: a different effect for each photo, or one picked at random for each read. */
    RANDOM_PHOTO("Random per photo"), RANDOM_READ("Random per read"),
    /** The photo's pieces fly up out of the port at the bottom edge and arc into place. */
    FLY("Fly in"),
    /** They come through the cable in a package that's shaken out over their spots ([ParcelOverlay]). */
    PARCEL("Package"),
    /** Ones and zeros run up out of the port like along a circuit board and turn into the picture ([FlyIn]). */
    BITS("Data bits"),
    /** 3DS only: each photo comes wrapped up as a present that pops open ([drawPresent]). */
    PRESENT("Presents");
    /** In pieces out of the port, drawn by [FlyInOverlay] until they land. */
    val flies get() = this == FLY || this == BITS
    val random get() = this == RANDOM_PHOTO || this == RANDOM_READ
    /**
     * Right for the look's era. The Game Boy looks: every one (they're all its 8 × 8 tiles and four-step fades). The
     * Player, a GameCube on a TV: blocks, scanlines and plain moves, no pixel tricks. The 3DS draws smooth: plain moves
     * and a real fade only.
     */
    fun fits(player: Boolean, ctr: Boolean) = when { ctr -> this in CTR_FIT; player -> this in PLAYER_FIT; else -> this != SMOOTH && this != PRESENT }
    companion object {
        private val CTR_FIT = setOf(PRESENT, PARCEL, FLY, SMOOTH, OFF, BLINDS, SHUFFLE, RANDOM_PHOTO, RANDOM_READ)
        private val PLAYER_FIT = setOf(PARCEL, FLY, TETRIS, SHUFFLE, SCANLINE, FADE, OFF, BLINDS, RANDOM_PHOTO, RANDOM_READ)
        /** What Settings offers in a look: [choices] that fit it (the 3DS gets the smooth fade in place of the stepped one). */
        fun choicesFor(player: Boolean, ctr: Boolean) = (choices + SMOOTH).filter { it.fits(player, ctr) }
        /** The effects random modes pick from in a look. */
        fun playableFor(player: Boolean, ctr: Boolean) = entries.filter { !it.random && it.fits(player, ctr) }

        /** What Settings offers. */
        val choices get() = listOf(PARCEL, BITS) + entries.filter { it != SMOOTH && it != PARCEL && it != BITS }
        /** The effects random modes pick from. */
        val playable get() = entries.filter { it != SMOOTH && !it.random }
    }
}
/** The picture part of a photo slot (the thumbnail and info block after it aren't compared). */
private const val PICTURE_BYTES = 0xE00

/** The filter shots in order (Camera page, Color shot by shot / filters). */
val SHOT_NAMES = listOf("Red filter", "Green filter", "Blue filter", "No filter")

class CamViewModel(app: Application) : AndroidViewModel(app) {
    /** The 3DS music's mixer (one, so sounds can cue it). First, so it's there before anything can play a sound. */
    private val ctrMusic = CtrMusic.Mixer()
    private val ctx get() = getApplication<Application>()
    private val prefs = app.getSharedPreferences("settings", 0)
    private val usb = UsbAccess(app)

    // ----- state -----
    var save by mutableStateOf<CameraSave?>(null); private set
    /**
     * The album's places on the page (slots) as they were before something was deleted or recovered here: what's left
     * stays where it is, and a photo put back is back in its place. Until the page is left or something else is read.
     */
    private var held by mutableStateOf<List<Int>>(emptyList())
    private fun hold() { if (held.isEmpty()) held = cartPhotos.map { it.slot } }
    fun letGo() { held = emptyList() }
    private fun shows(p: CameraSave.Photo) = !p.deleted || (showDeleted && !partial && !p.empty)
    /** The Cartridge page's grid: a slot and its photo, null where one was just deleted. */
    val cartPlaces: List<Pair<Int, CameraSave.Photo?>> by androidx.compose.runtime.derivedStateOf {
        val all = save?.photos.orEmpty(); val showing = all.filter(::shows)
        if (held.isEmpty() || showing.isEmpty()) showing.map { it.slot to it }
        else held.map { s -> s to showing.firstOrNull { it.slot == s } } + showing.filter { it.slot !in held }.map { it.slot to it }
    }
    /** Its photos, in that order. */
    val cartPhotos: List<CameraSave.Photo> by androidx.compose.runtime.derivedStateOf { cartPlaces.mapNotNull { it.second } }
    /** Something heavy came down on the page, there (root coordinates): the photos jump. */
    var thump by mutableStateOf<androidx.compose.ui.geometry.Offset?>(null)
    var saveSource by mutableStateOf(""); private set
    var busy by mutableStateOf<String?>(null); private set
    var progress by mutableStateOf<Float?>(null); private set
    var message by mutableStateOf<String?>(null)
    var readerLabel by mutableStateOf<String?>(null); private set
    var readerPresent by mutableStateOf(false); private set

    // Remembered by name, so adding palettes never changes which one is picked. Before 0.2.0 it was a list
    // position, with the custom palette right after the six built-in ones.
    private var paletteName by mutableStateOf(prefs.getString("paletteName", null) ?: prefs.getInt("palette", Palettes.DEFAULT_INDEX).let {
        if (it == 6) Palettes.defaultCustom.name else Palettes.builtIn.getOrElse(it) { Palettes.builtIn[Palettes.DEFAULT_INDEX] }.name
    })
    val paletteIndex: Int get() = palette.name.let { n -> palettes.indexOfFirst { it.name == n } }.coerceAtLeast(0)
    /** The palette from before one of the border's game was picked: it comes back when the border goes. */
    private var paletteBefore: String? = prefs.getString("paletteBefore", null)
    var customPalette by mutableStateOf(loadCustom()); private set
    var scale by mutableStateOf(prefs.getInt("scale", 4)); private set
    var frame by mutableStateOf(runCatching { FrameMode.valueOf(prefs.getString("frame", "NONE")!!.replace("PLAIN", "MADE").replace("CART", "CUSTOM")) }.getOrDefault(FrameMode.NONE)); private set
    var showDeleted by mutableStateOf(prefs.getBoolean("showDeleted", false)); private set
    /** How long the library's bin keeps photos ([Library.BIN_HOURS]). */
    var binHours by mutableStateOf(prefs.getInt("binHours", 24).also { Library.binHours = it }); private set
    fun pickBinHours(h: Int) {
        binHours = h; Library.binHours = h; prefs.edit().putInt("binHours", h).apply()
        viewModelScope.launch { library = withContext(Dispatchers.IO) { Library.load(ctx) } }
    }
    // ----- frames kept on this phone: your own pictures and Super Game Boy borders (KeptFrames) -----
    var kept by mutableStateOf(KeptFrames.load(app)); private set
    val myFrames get() = kept.filter { !it.around }
    val borders get() = kept.filter { it.around }
    /** The picked one of [myFrames], and the picked border around the picture (0 = none). */
    var myFrame by mutableStateOf(prefs.getLong("myFrame", 0L).let { id -> if (kept.any { it.id == id && !it.around }) id else kept.firstOrNull { !it.around }?.id ?: 0L }); private set
    var around by mutableStateOf(prefs.getLong("around", 0L)); private set
    private val keptPictures = java.util.concurrent.ConcurrentHashMap<Pair<KeptFrame, List<Int>?>, Bitmap>()
    /** [f] as it goes on a photo: your own picture placed in 160 × 144, a cartridge's in [pal], a border as it is. */
    fun keptPicture(f: KeptFrame, pal: Palette = palette): Bitmap? {
        val key = f to pal.colors.takeIf { f.shades }
        return keptPictures[key] ?: KeptFrames.picture(ctx, f.id)?.let { if (f.around) { if (f.own && f.shades) PhotoRenderer.recolor(it, pal) else if (f.own) PhotoRenderer.fitBorder(it, f.zoom, f.x, f.y, f.player, f.tiled) else it } else if (f.shades) PhotoRenderer.recolor(it, pal) else PhotoRenderer.fitFrame(it, f.zoom, f.x, f.y) }?.also { b ->
            // While it's being placed only the latest place is kept.
            if (!f.shades) keptPictures.keys.removeAll { it.first.id == f.id }; keptPictures[key] = b
        }
    }
    private val myPick get() = myFrames.firstOrNull { it.id == myFrame }
    /** A frame taller than the Game Boy's screen: no border goes around it, so picking one of the two lets go of the other. */
    private fun tall(f: KeptFrame?) = f?.shades == true && (keptPicture(f)?.height ?: 0) > 144
    fun pickMyFrame(id: Long) { myFrame = id; prefs.edit().putLong("myFrame", id).apply(); updateFrame(FrameMode.CUSTOM) }
    fun pickAround(id: Long) {
        if (id != 0L) { aroundBefore = id; if (frame == FrameMode.CUSTOM && tall(myPick)) updateFrame(FrameMode.NONE) }
        around = id; prefs.edit().putLong("around", id).apply()
    }
    /** The border picked last, for switching it back on. */
    private var aroundBefore = prefs.getLong("around", 0L)
    /** Border off, or the last one back on. */
    fun toggleBorder() {
        val back = aroundBefore.takeIf { id -> borders.any { it.id == id } } ?: borders.firstOrNull()?.id ?: return
        sfx(Sfx.CLICK); pickAround(if (around != 0L && borders.any { it.id == around }) 0L else back)
    }
    /** The frame picked last, for switching it back on. */
    private var frameBefore: FrameMode? = null
    /** Frame off, or the last one back on (holding the viewer's Frame chip). */
    fun toggleFrame() {
        if (frame != FrameMode.NONE) { frameBefore = frame; sfx(Sfx.CLICK); updateFrame(FrameMode.NONE) }
        else frameBefore?.let { sfx(Sfx.CLICK); updateFrame(it) }
    }
    private val pickedBorder get() = borders.firstOrNull { it.id == around }
    /**
     * What the frame and the border are coloured with: null = the usual way (Game Boy frames follow the photo, your own
     * pictures and Super Game Boy borders keep their colours), [FOLLOW] = the photo's palette, else a palette by name.
     */
    var frameInk by mutableStateOf(prefs.getString("frameInk", null) ?: FOLLOW.takeIf { prefs.getBoolean("frameMatch", false) }); private set
    var aroundInk by mutableStateOf(prefs.getString("aroundInk", null)); private set
    fun pickFrameInk(name: String?) { sfx(Sfx.CLICK); frameInk = name; prefs.edit().putString("frameInk", name).remove("frameMatch").apply() }
    fun pickAroundInk(name: String?) { sfx(Sfx.CLICK); aroundInk = name; prefs.edit().putString("aroundInk", name).apply() }
    private fun ink(name: String?, pal: Palette): Palette? = when {
        name == null -> null
        name == FOLLOW || pal === PRINT_GRAYS -> pal
        else -> palettes.firstOrNull { it.name == name }
    }
    /** [photo] with everything around it, for saving, printing, the preview and the tiles to pick from. */
    fun framed(photo: CameraSave.Photo, pal: Palette = palette, scale: Int = 1, lcd: LcdSpec = LcdSpec(), mode: FrameMode = frame, spec: FrameSpec = frameSpec,
               mine: KeptFrame? = myPick, border: KeptFrame? = pickedBorder): Bitmap {
        if (border != null && mode == FrameMode.CUSTOM && tall(mine)) return framed(photo, pal, scale, lcd, FrameMode.NONE, spec, null, border)
        // A colour picture isn't in the palette: "as photo" is then its own colours.
        val own = photo.color?.takeIf { pal !== PRINT_GRAYS && it.complete }?.let(PhotoInk::of)
        val ink = ink(frameInk, own ?: pal)
        return PhotoRenderer.export(photo, pal, scale, mode, mine?.let { keptPicture(it, ink ?: own ?: pal) }, flashgbxFrame, spec, lcd,
            (ink ?: own.takeIf { mode == FrameMode.MADE }).takeUnless { mode == FrameMode.CUSTOM && mine?.shades == true }, border?.let { keptPicture(it) },
            if (pal === PRINT_GRAYS) pal else ink(aroundInk, own ?: pal), mine?.takeIf { it.shades }?.top, stretch = border?.player == true && playerStretch)
    }
    /** How big a photo is with what's picked around it ([framed]), in Game Boy pixels. */
    val framedSize: Pair<Int, Int> get() = (pickedBorder ?: myPick.takeIf { frame == FrameMode.CUSTOM })?.let { keptPicture(it) }?.let { it.width to it.height }
        ?: if (pickedBorder == null && frame == FrameMode.NONE) GbPicture.W to GbPicture.H else 160 to 144
    /** Game Boy Player borders: the picture stretched over the whole screen (off: unstretched, black around it). */
    var playerStretch by mutableStateOf(prefs.getBoolean("playerStretch", false)); private set
    fun togglePlayerStretch() { playerStretch = !playerStretch; prefs.edit().putBoolean("playerStretch", playerStretch).apply(); sfx(Sfx.CLICK) }
    private fun storeKept(all: List<KeptFrame>) { kept = all; viewModelScope.launch(Dispatchers.IO) { synchronized(KeptFrames) { KeptFrames.store(ctx, kept) } } }
    fun placeMyFrame(f: KeptFrame) = storeKept(kept.map { if (it.id == f.id) f else it })
    /** What a picture of yours is used as: 0 = a frame, 1 = a border, 2 = a Player border. */
    fun useAs(f: KeptFrame, kind: Int) {
        sfx(Sfx.CLICK)
        val g = f.copy(around = kind > 0, own = kind > 0, player = kind == 2, x = 0, y = 0)
        placeMyFrame(g)
        if (kind == 0) { if (around == f.id) pickAround(0L); pickMyFrame(f.id) }
        else { if (myFrame == f.id && frame == FrameMode.CUSTOM) updateFrame(FrameMode.NONE); pickAround(f.id) }
    }
    fun renameKept(id: Long, name: String) = storeKept(kept.map { if (it.id == id) it.copy(name = name.trim().take(20).ifEmpty { it.name }) else it })
    private var goneFrames: List<KeptFrame>? = null
    /** Off the list, with Undo; their files go at the next start ([KeptFrames.tidy]). */
    fun deleteKept(l: List<KeptFrame>) {
        if (l.isEmpty()) return
        val ids = l.map { it.id }.toSet()
        sfx(Sfx.CLOSE); storeKept(kept.filter { it.id !in ids })
        if (around in ids) pickAround(0)
        if (myFrame in ids) { myFrame = 0; if (frame == FrameMode.CUSTOM) updateFrame(FrameMode.NONE) }
        undoOffer = if (l.size == 1) "${l[0].name} deleted." else "${l.size} deleted."
        goneFrames = l
    }
    /** Keeps [b] under [name]; one that looks exactly the same is found instead. */
    private suspend fun keepFrame(name: String, b: Bitmap, around: Boolean, shades: Boolean = false, top: Int = 16, palettes: List<List<Int>> = emptyList(), player: Boolean = false, own: Boolean = false): KeptFrame = withContext(Dispatchers.IO) {
        kept.firstOrNull { it.around == around && KeptFrames.picture(ctx, it.id)?.sameAs(b.copy(Bitmap.Config.ARGB_8888, false)) == true } ?: run {
            val f = KeptFrame(maxOf(System.currentTimeMillis(), (kept.maxOfOrNull { it.id } ?: 0) + 1), KeptFrames.freeName(name, kept.map { it.name }), around, shades = shades, top = top, palettes = palettes, player = player, own = own)
            KeptFrames.write(ctx, f.id, b)
            withContext(Dispatchers.Main) { storeKept(kept + f) }; f
        }
    }
    /**
     * The one way a file is saved to the phone: [write] it, the save effect ([kind]; a file for frames, songs and
     * backups), then where it went. Any failure, running out of memory too, is said, not a crash.
     */
    private fun saveFile(said: String, kind: SaveFx.Kind = SaveFx.Kind.BACKUP, photos: List<CameraSave.Photo> = emptyList(), plain: Boolean = false,
                         tooBig: String = "Not enough memory to save that.", write: () -> Unit) = viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) { write() }
            playSave(kind, photos, plain)
            sfx(Sfx.SAVED); message = said
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: OutOfMemoryError) { sfx(Sfx.ERROR); message = tooBig
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message ?: "Couldn't save it." }
    }

    /**
     * The one way something is made ready for the share sheet: [make] on IO. Any failure, running out of memory too,
     * is said ([tooBig] for memory) and gives null.
     */
    private suspend fun <T> forShare(tooBig: String = "Not enough memory to share that.", make: suspend () -> T): T? = try { withContext(Dispatchers.IO) { make() } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: OutOfMemoryError) { sfx(Sfx.ERROR); message = tooBig; null }
        catch (e: Exception) { sfx(Sfx.ERROR); message = e.message ?: "Couldn't share it."; null }

    fun saveKept(l: List<KeptFrame>) = saveFile("Saved to Pictures/GBCam.") { l.forEach { f -> Storage.savePng(ctx, KeptFrames.picture(ctx, f.id) ?: error("That frame is gone."), "${f.name.replace(Regex("[^A-Za-z0-9 _-]"), "")}-${Storage.stamp()}", "") } }

    /** Another game is in the reader, and it has a Super Game Boy border: asks whether to get it. */
    /** A game in the reader that isn't a camera, and what it has: a Super Game Boy border, a save (bytes). */
    class GameOffer(val title: String, val border: Boolean, val saveSize: Int)
    var gameOffer by mutableStateOf<GameOffer?>(null)
    /** Copies the game's save in the reader to Download/GBCam/Saves. */
    fun backUpGame() {
        if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; return }
        runOp("Copying the save…", onFile = false) { cart ->
            val (title, data) = (cart as CameraCart).readGameSave(CameraCart.Progress { d, t -> progress = d.toFloat() / t })
            withContext(Dispatchers.IO) { Storage.saveDownload(ctx, data, GameSaves.fileName(title, Storage.stamp()), "Saves") }
            sfx(Sfx.SAVED); message = "Saved to Download/GBCam/Saves."
        }
    }
    /** Writes a backup over the game's save, after copying the save that's there. */
    fun restoreGame(uri: Uri) {
        if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; return }
        viewModelScope.launch {
            val data = runCatching { bytes(uri) }.getOrNull() ?: run { sfx(Sfx.ERROR); message = "Couldn't open that file."; return@launch }
            runOp("Writing the save…", onFile = false) { cart ->
                val cam = cart as CameraCart
                val (title, before) = cam.readGameSave(CameraCart.Progress { d, t -> progress = d.toFloat() / t / 3 })
                withContext(Dispatchers.IO) { Storage.saveDownload(ctx, before, GameSaves.fileName("$title before", Storage.stamp()), "Saves") }
                cam.writeGameSave(data, CameraCart.Progress { d, t -> progress = 1f / 3 + d.toFloat() / t * 2 / 3 })
                sfx(Sfx.SAVED); message = "Written. The old save is in Download/GBCam/Saves."
            }
        }
    }
    /** Gets the border off the game in the reader (its start is run on the phone, see [SgbBorder]). */
    fun readBorder() {
        if (!readerPresent) { sfx(Sfx.WARNING); message = "Plug in the reader first."; return }
        runOp("Getting the border…", onFile = false) { cart -> val (h, bank) = cart.game(); if (h.game) unlock(if (h.color) IntroStyle.GBC else IntroStyle.DMG); keepFromGame(h, bank) }
    }
    /** The borders and frames kept from one or more games, and how many of them are new. */
    private class Kept(val all: List<KeptFrame>, val new: List<KeptFrame>)
    /** Everything a game has to go around photos: its Super Game Boy borders, and a camera's own frames. */
    private suspend fun framesOf(h: SgbBorder.Header, more: Long = 8000, bank: (Int) -> ByteArray): Kept {
        val name = h.title.ifEmpty { "Game" }; val camera = h.type == 0xFC
        if (!h.sgb && !camera) throw java.io.IOException("$name has no Super Game Boy border.")
        val job = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
        val had = kept.map { it.id }.toSet()
        // Each bank is read off the cartridge once.
        val banks = HashMap<Int, ByteArray>(); val once = { n: Int -> banks.getOrPut(n) { bank(n) } }
        val found = if (!h.sgb) SgbBorder.Found(emptyList(), emptyList()) else withContext(Dispatchers.Default) { SgbBorder.find(h, more = if (camera && CartFrames.knownTitle(name)) 1500 else more, cancelled = { job?.isActive == false }, bank = once) }
        val around = found.borders.map { keepFrame(if (camera && CartFrames.knownTitle(name)) CartFrames.name(name) else name, Bitmap.createBitmap(it, SgbBorder.W, SgbBorder.H, Bitmap.Config.ARGB_8888), around = true, palettes = found.palettes) }
        val own = when {
            !camera -> emptyList()
            CartFrames.knownTitle(name) -> { keepAlbum(CartFrames.name(name), once); keepStamps(once(CartStamps.BANK) + once(CartStamps.BANK + 1), CartFrames.name(name)); keepSymbols(once(CartSymbols.BANK)); keepMoreFonts(once(CartFont.MORE_BANK)); keepCameraFont(once(CartFont.BANK)); keepCartFrames(once(CartFrames.FIRST_BANK) + once(CartFrames.FIRST_BANK + 1), CartFrames.name(name)) +
                keepTallFrames((0 until CartFrames.TALL_BANKS).map { once(CartFrames.TALL_BANK + it) }.reduce(ByteArray::plus), CartFrames.name(name)) }
            else -> withContext(Dispatchers.Default) { PhotoFrames.find(h.banks, once) }.map { f -> keepShades(f.name, f.shades, f.height, f.top) }
                .also { if (it.isNotEmpty()) keepPhotoFonts(h.banks, once) }
        }
        if (around.isEmpty() && own.isEmpty()) throw java.io.IOException("Couldn't find frames in $name.")
        return Kept(around + own, (around + own).distinct().filter { it.id !in had })
    }
    private suspend fun keepShades(name: String, shades: IntArray, height: Int, top: Int): KeptFrame =
        keepFrame(name, Bitmap.createBitmap(IntArray(shades.size) { i -> if (shades[i] < 0) 0 else PRINT_FRAME.argb(shades[i]) }, 160, height, Bitmap.Config.ARGB_8888), around = false, shades = true, top = top)
    /** The 18 frames in a Game Boy Camera ([CartFrames]). */
    private suspend fun keepCartFrames(two: ByteArray, name: String): List<KeptFrame> = withContext(Dispatchers.Default) {
        // Once per edition (Camera, Gold, Pocket Camera…): each has its own frames; ones already kept aren't kept twice.
        prefs.edit().putBoolean("cameraFrames:$name", true).apply()
        (0 until CartFrames.COUNT).mapNotNull { n -> CartFrames.decode(two, n)?.let { keepShades("$name ${n + 1}", it, 144, 16) } }
    }
    /** Its tall ones ([CartFrames.tall]), for prints: also once per edition. */
    private suspend fun keepTallFrames(three: ByteArray, name: String): List<KeptFrame> = withContext(Dispatchers.Default) {
        prefs.edit().putBoolean("cameraTall:$name", true).apply()
        CartFrames.tall(three).mapIndexed { n, f -> keepShades("$name tall ${n + 1}", f, CartFrames.TALL_H, CartFrames.TALL_TOP) }
    }
    /** What came is picked, said and shown; [bare] files had nothing. */
    private suspend fun framesKept(got: Kept, name: String?, bare: Int = 0) = withContext(Dispatchers.Main) {
        val borders = got.new.count { it.around }; val frames = got.new.size - borders
        if (borders > 0 || name != null) got.all.firstOrNull { it.around }?.let { pickAround(it.id) }
        // The first of a kind unlocks its intro: it plays once, right after they've landed.
        val all = this@CamViewModel.borders
        val unlocks = listOfNotNull(IntroStyle.SGB.takeIf { got.all.any { it.around && !it.player && !it.own } },
            IntroStyle.GBP.takeIf { got.all.any { it.player && !it.own } }).filter { it !in unlocked }
        fun n(k: Int, what: String) = if (k == 1) "1 $what" else "$k ${what}s"
        val what = listOfNotNull(n(borders, "border").takeIf { borders > 0 }, n(frames, "frame").takeIf { frames > 0 }).joinToString(" and ")
        sfx(Sfx.SAVED)
        val said = (if (what.isEmpty()) "You already have these." else "$what saved" + (name?.let { ": $it." } ?: ".")) +
            (if (bare > 0) " ${n(bare, "file")} had none." else "")
        message = said
        val l = got.new.ifEmpty { got.all }
        if (extrasOn) framesDue = l.take(FRAMES_FLY).map { it.id }.toSet()
        if (!onFramesPage) wantPage = Page.FRAMES
        viewModelScope.launch {
            for (n in 0 until 24) { if (onFramesPage && wantPage == null && pageTurn == null && pageSwap == null) break; kotlinx.coroutines.delay(50) }
            playFrames(l)
            kotlinx.coroutines.delay(300)
            unlocks.forEach { unlock(it) }
        }
    }
    private suspend fun keepFromGame(h: SgbBorder.Header, bank: (Int) -> ByteArray) = framesKept(framesOf(h, bank = bank), gameName(h))
    private fun gameName(h: SgbBorder.Header) = if (h.type == 0xFC && CartFrames.knownTitle(h.title)) CartFrames.name(h.title) else h.title.ifEmpty { "Game" }

    /** Everything that decides how a saved picture looks, for screens that redraw it when any of it changes. */
    val lookKey: List<Any?> get() = listOf(playerStretch, palette, scale, frame, myFrames.firstOrNull { it.id == myFrame }, frameSpec, lcd, frameInk, aroundInk, pickedBorder, palettes)

    var lcd by mutableStateOf(LcdSpec.decode(prefs.getString("lcd", null))); private set
    fun updateLcd(spec: LcdSpec) { sfx(Sfx.CLICK); lcd = spec; prefs.edit().putString("lcd", spec.encode()).apply() }

    var frameSpec by mutableStateOf(FrameSpec.decode(prefs.getString("frameSpec", null))); private set

    /** Borders saved under a name, like saved palettes. */
    class SavedBorder(val name: String, val spec: FrameSpec)
    var savedBorders by mutableStateOf(loadBorders()); private set
    private fun loadBorders(): List<SavedBorder> = runCatching {
        val a = org.json.JSONArray(prefs.getString("savedBorders", null) ?: "[]")
        List(a.length()) { a.getJSONObject(it).let { o -> SavedBorder(o.getString("name"), FrameSpec.decode(o.getString("spec"))) } }
    }.getOrDefault(emptyList())
    private fun storeBorders() = prefs.edit().putString("savedBorders", org.json.JSONArray(savedBorders.map {
        org.json.JSONObject().put("name", it.name).put("spec", it.spec.encode())
    }).toString()).apply()
    /** Saves [spec] as "Border N" and returns that name. */
    fun saveBorder(spec: FrameSpec): String {
        val used = savedBorders.map { it.name }.toSet()
        val name = generateSequence(1) { it + 1 }.map { "Border $it" }.first { it !in used }
        savedBorders = savedBorders + SavedBorder(name, spec); storeBorders(); sfx(Sfx.SAVED)
        return name
    }
    fun deleteBorder(name: String) { savedBorders = savedBorders.filter { it.name != name }; storeBorders(); sfx(Sfx.CLOSE) }

    fun updateFrameSpec(spec: FrameSpec) {
        frameSpec = spec
        prefs.edit().putString("frameSpec", spec.encode()).apply()
        updateFrame(FrameMode.MADE)
    }
    /** FlashGBX's own photo frame (res/pc_frame.png, GPL-3.0). */
    val flashgbxFrame: Bitmap? = runCatching { app.assets.open("flashgbx_frame.png").use { BitmapFactory.decodeStream(it) } }.getOrNull()

    /** Palettes the user saved, by name ("My palette 1", …), kept one per line as name<TAB>colors. */
    var savedPalettes by mutableStateOf(loadSaved()); private set
    /** Everything Super Game Boy (border picker, Super intro and colors) stays out of sight until there's a border. */
    val superOpen: Boolean get() = IntroStyle.SGB in unlocked
    /** The Player intro and theme: once there's a Game Boy Player border. */
    val playerOpen: Boolean get() = IntroStyle.GBP in unlocked
    val gameInks: List<List<Int>> get() = borders.firstOrNull { it.id == around }?.palettes.orEmpty()
    /** The colours of the picked border's game, there while the border is. */
    val gamePalettes: List<Palette> get() = pickedBorder.game
    private val KeptFrame?.game get() = this?.palettes.orEmpty().let { l -> l.mapIndexed { i, c -> Palette(if (l.size == 1) "Game" else "Game ${i + 1}", c) } }
    /**
     * The palette as it is with [border] around the photo. A game's colours stay picked: each border then brings its own
     * ("Game 2", or its first), and one without them shows the palette from before.
     */
    fun paletteWith(border: KeptFrame?): Palette {
        val own = Palettes.builtIn + savedPalettes + customPalette
        val game = if (paletteName.isGame) border.game else emptyList()
        return game.firstOrNull { it.name == paletteName } ?: game.firstOrNull() ?: own.firstOrNull { it.name == if (paletteName.isGame) paletteBefore else paletteName } ?: Palettes.builtIn[Palettes.DEFAULT_INDEX]
    }
    private val String.isGame get() = this == "Game" || startsWith("Game ") && removePrefix("Game ").toIntOrNull() != null
    /** The order they're shown in: the picked border's own game first, it's there because of what was just picked. */
    val paletteOrder: List<Int> get() { val game = gamePalettes.map { it.name }; return palettes.let { l -> l.indices.sortedBy { l[it].name !in game } } }
    val palettes: List<Palette> get() = Palettes.builtIn + savedPalettes + gamePalettes + customPalette
    fun isSaved(p: Palette) = savedPalettes.any { it.name == p.name }

    /** Keeps the colours shown now as a new palette and picks it. */
    fun saveCurrentPalette() {
        val used = savedPalettes.map { it.name }.toSet()
        val name = generateSequence(1) { it + 1 }.map { "My palette $it" }.first { it !in used }
        savedPalettes = savedPalettes + Palette(name, palette.colors, name.removePrefix("My palette ").let { "Mine $it" })
        storeSaved(); selectPalette(palettes.indexOfFirst { it.name == name }); sfx(Sfx.SAVED)
    }

    fun deleteSavedPalette(p: Palette) {
        val wasPicked = palette.name == p.name
        savedPalettes = savedPalettes.filter { it.name != p.name }; storeSaved()
        if (wasPicked) selectPalette(palettes.size - 1)
    }

    private fun storeSaved() = prefs.edit().putString("savedPalettes",
        savedPalettes.joinToString("\n") { it.name + "\t" + it.colors.joinToString(",") }).apply()

    private fun loadSaved(): List<Palette> = prefs.getString("savedPalettes", null).orEmpty().lines().mapNotNull { line ->
        val name = line.substringBefore('\t', "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val c = line.substringAfter('\t').split(',').mapNotNull { it.trim().toIntOrNull() }
        if (c.size == 4) Palette(name, c, name.removePrefix("My palette ").let { "Mine $it" }) else null
    }
    val palette: Palette get() = paletteWith(pickedBorder)
    /** What effects draw their things in (envelopes, folders, the truck, sparkles): the theme's colours in Retro mode, else the
     *  photos' palette. Photos themselves stay in [palette]. */
    val fxPalette: Palette get() = (if (gbMode) SuperColors.accent(theme, gameInks) else null) ?: palette
    val fxShades: List<androidx.compose.ui.graphics.Color> get() = if (ctrLook) CtrLook.fxShades else List(4) { androidx.compose.ui.graphics.Color(fxPalette.argb(it)) }

    var autoRead by mutableStateOf(prefs.getBoolean("autoRead", true)); private set
    fun toggleAutoRead() { autoRead = !autoRead; prefs.edit().putBoolean("autoRead", autoRead).apply() }
    /** QuickDump instead of a plain read when a reader is plugged in (opt-in). */
    var autoDump by mutableStateOf(prefs.getBoolean("autoDump", false)); private set
    fun toggleAutoDump() { autoDump = !autoDump; prefs.edit().putBoolean("autoDump", autoDump).apply() }
    private var everChecked = false

    /**
     * Called on resume and on USB plug events. With [autoRead], a reader that's just been plugged in (or is there
     * when the app opens, before anything was read) gets read at once if a camera is in it.
     */
    fun refreshReader() {
        val was = readerPresent
        readerPresent = usb.findDevice() != null
        val first = !everChecked; everChecked = true
        if (!readerPresent) cartIn = null
        if (readerPresent && !was && !first) plugCount++
        if (!readerPresent && was) unplugCount++
        val fresh = (!was && !first) || (first && save == null)
        if (autoRead && readerPresent && busy == null && !cartBusy && fresh) readCamera(auto = true, dump = autoDump)
        else if (readerPresent && !was) probeCart()
    }

    /** Whether a camera cartridge is in the reader: null until it's known (or no reader). */
    var cartIn by mutableStateOf<Boolean?>(null); private set
    /** Counts the reader being plugged in, for the plug-in effect. */
    var plugCount by mutableIntStateOf(0); private set
    /** Counts it being pulled out: the plug-in effect's ending ([PlugLight]). */
    var unplugCount by mutableIntStateOf(0); private set
    internal val plugFx = FxPick(prefs, "plugLook", PlugLook.entries) { lookFx.plug }
    val plugLook: PlugLook get() = plugFx.now
    fun pickPlugLook(l: PlugLook?) {
        plugFx.set(l)
        // Picking one plays it, as a preview: plugging in, then pulling out.
        val now = plugLook
        if (now.overlay && gbMode) {
            plugCount++
            viewModelScope.launch { kotlinx.coroutines.delay(1800); if (plugLook == now) unplugCount++ }
        }
    }

    /** A quick look whether a camera cartridge is in the reader (only its header), so it can slot in on screen. */
    private fun probeCart() {
        if (busy != null || cartBusy) return
        cartBusy = true
        viewModelScope.launch {
            try {
                val cart = usb.open()
                try { withContext(Dispatchers.IO) { CameraCart(cart).checkCamera() }; cartIn = true }
                catch (e: java.io.IOException) { if (noCamera(e)) cartIn = false }
                finally { withContext(Dispatchers.IO) { cart.close() } }
            } catch (_: Exception) {
            } finally { cartBusy = false }
        }
    }
    // ----- LSDj songs (SongsPage.kt) -----
    /** The LSDj save shown on the Songs page: from the cartridge, or an opened backup ([songsUri]). */
    var lsdj by mutableStateOf<LsdjSave?>(null); private set
    var songsUri by mutableStateOf<Uri?>(null); private set
    private var lsdjNext: Boolean? = null
    /** The Songs page is hidden until the owner opens their LSDj game file (owner's wish), and stays from then on. */
    var songsUnlocked by mutableStateOf(prefs.getBoolean("songsUnlocked", false) || lsdjRomFile.exists()); private set
    /** Settings → Extras: off hides the page; nothing is lost. */
    var songsOn by mutableStateOf(prefs.getBoolean("songsOn", true)); private set
    init { MenuPages.songs = songsUnlocked && songsOn }
    fun turnSongs(on: Boolean) { if (!on) stopSong(); songsOn = on; prefs.edit().putBoolean("songsOn", on).apply(); MenuPages.songs = songsUnlocked && on; sfx(Sfx.CLICK) }
    /** The game file was opened: the page is there, also when it had been turned off. */
    private fun unlockSongs() {
        if (MenuPages.songs) return
        val new = !songsUnlocked
        songsUnlocked = true; songsOn = true; MenuPages.songs = true; prefs.edit().putBoolean("songsUnlocked", true).putBoolean("songsOn", true).apply()
        wantPage = Page.SONGS; sfx(if (new) Sfx.HEAVENLY else Sfx.SAVED); message = if (new) "LSDj unlocked Songs." else "Songs is back on."
    }
    /** Everything Songs keeps on the phone goes: kept songs, the game file. The page hides until the game file is opened again. The SD card stays picked: it's shared. */
    fun wipeSongs() = viewModelScope.launch {
        stopSong(); lsdj = null; songsUri = null
        cardSaves = emptyList(); cardRoms = emptyList(); romHeld = null; lsdjRomName = null; keptSongs = emptyList()
        withContext(Dispatchers.IO) { keptDir.deleteRecursively(); lsdjRomFile.delete(); ctx.filesDir.listFiles { f -> f.name.startsWith("lsdj-new-") }?.forEach { it.delete() } }
        songsUnlocked = false; MenuPages.songs = false; prefs.edit().remove("songsUnlocked").remove("lsdjTree").apply()
        sfx(Sfx.DELETED); message = "Songs' data is deleted."
    }
    private fun showSongs(s: LsdjSave, uri: Uri?, go: Boolean) {
        lsdj = s; songsUri = uri
        if (!MenuPages.songs) message = if (songsUnlocked) "That's LSDj. Songs is off in Settings → Extras." else "That's LSDj. Open its game file (.gb) here to see its songs."
        else if (go) wantPage = Page.SONGS
    }

    fun readSongs(auto: Boolean = false) = runOp("Reading songs…", quiet = auto, onFile = false) { cam ->
        val title = cam.checkLsdj()
        val data = cam.readSave(CameraCart.Progress { d, t -> progress = d.toFloat() / t })
        val s = LsdjSave(data)
        if (!s.valid) throw java.io.IOException("No songs on \"$title\" yet. Save one on the Game Boy first.")
        withContext(Dispatchers.Main) { showSongs(s, null, go = !auto || CartService.onScreen); sfx(Sfx.SAVED) }
    }

    /** An LSDj backup (.sav): shown on the Songs page; changes are written back to it. */
    fun openSongsFile(uri: Uri, data: ByteArray) {
        val s = LsdjSave(data)
        if (!s.valid) { sfx(Sfx.ERROR); message = "That isn't an LSDj save."; return }
        showSongs(s, uri, go = true); sfx(Sfx.OPEN)
    }

    /** Makes the change on the cartridge (only the blocks and header it touches, checked first) or the open backup. */
    private fun changeSongs(label: String, done: String, make: (LsdjSave) -> Pair<LsdjSave, List<IntRange>>) {
        val old = lsdj ?: return
        val (new, ranges) = try { make(old) } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message; return }
        val uri = songsUri
        if (uri != null) { viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(new.bytes) } }
                lsdj = new; sfx(Sfx.SAVED); message = done
            } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message ?: "Couldn't write the backup." }
        }; return }
        runOp(label, onFile = false) { cam ->
            cam.checkLsdj()
            // A song saved on the Game Boy since the read changes the header: then nothing is written.
            if (!cam.readRange(LsdjSave.HEADER, LsdjSave.BLOCK).contentEquals(old.bytes.copyOfRange(LsdjSave.HEADER, LsdjSave.FIRST)))
                throw java.io.IOException("The songs on the cartridge changed. Read them again.")
            ranges.forEach { r -> cam.writeRange(r.first, new.bytes.copyOfRange(r.first, r.last + 1)) }
            withContext(Dispatchers.Main) { lsdj = new; sfx(Sfx.SAVED); message = done }
        }
    }

    /** Song files (.lsdsng) into free slots of the open save; with none open, kept in GBCam. */
    fun addSongs(uris: List<Uri>) = viewModelScope.launch {
        val files = try { withContext(Dispatchers.IO) { uris.map { LsdjSave.readFile(bytes(it)) } } } catch (e: Exception) { sfx(Sfx.ERROR); message = "That isn't an LSDj song."; return@launch }
        if (lsdj == null) keepSongs(files) else addSongFiles(files)
    }
    private fun addSongFiles(files: List<LsdjSave.SongFile>) {
        changeSongs("Adding songs…", if (files.size == 1) "Added ${files[0].name}." else "Added ${files.size} songs.") { s ->
            var cur = s; val ranges = LinkedHashSet<IntRange>()
            files.forEach { f -> val (n, r) = cur.with(f) ?: throw java.io.IOException("No room for ${f.name}."); cur = n; ranges += r }
            cur to (ranges.filter { it.first != LsdjSave.HEADER } + listOf(LsdjSave.HEADER until LsdjSave.FIRST))
        }
    }

    fun deleteSong(slot: Int) { val n = lsdj?.name(slot) ?: return
        changeSongs("Deleting $n…", "Deleted $n.") { it.without(slot) to listOf(LsdjSave.HEADER until LsdjSave.FIRST) } }

    fun saveSong(f: LsdjSave.SongFile) = saveFile("Saved ${f.name} to Download/GBCam/LSDj.") { Storage.saveDownload(ctx, f.bytes(), f.fileName, "LSDj") }

    fun saveAllSongs() { val s = lsdj ?: return
        saveFile("Saved ${s.songs.size} songs to Download/GBCam/LSDj.") { s.songs.forEach { Storage.saveDownload(ctx, s.file(it.slot).bytes(), s.file(it.slot).fileName, "LSDj") } } }

    suspend fun songUri(f: LsdjSave.SongFile): Uri? = forShare { Storage.uriOf(ctx, Storage.shareBytes(ctx, f.fileName, f.bytes())) }

    fun backUpSongs() { val s = lsdj ?: return
        saveFile("Backup saved to Download/GBCam/LSDj.") { Storage.saveDownload(ctx, s.bytes, "LSDj-${Storage.stamp()}.sav", "LSDj") } }

    // ----- kept songs: song files in the app's own files, played, shared or put back from there -----
    class KeptSong(val file: java.io.File, val song: LsdjSave.SongFile)
    var keptSongs by mutableStateOf<List<KeptSong>>(emptyList()); private set
    private val keptDir get() = java.io.File(ctx.filesDir, "songs").apply { mkdirs() }

    suspend fun keptCount() = withContext(Dispatchers.IO) { keptDir.listFiles { f -> f.extension == "lsdsng" }.orEmpty().size }
    fun loadKept() = viewModelScope.launch {
        keptSongs = withContext(Dispatchers.IO) {
            keptDir.listFiles { f -> f.extension == "lsdsng" }.orEmpty().sortedBy { it.name.lowercase() }
                .mapNotNull { f -> runCatching { KeptSong(f, LsdjSave.readFile(f.readBytes())) }.getOrNull() }
        }
    }

    /** Into the kept songs; the same song twice is kept once. */
    fun keepSongs(files: List<LsdjSave.SongFile>) = viewModelScope.launch {
        if (files.isEmpty()) return@launch
        val added = try { withContext(Dispatchers.IO) {
            val have = keptDir.listFiles().orEmpty().map { it.readBytes() }.toMutableList()
            files.count { f ->
                val b = f.bytes()
                if (have.any { it.contentEquals(b) }) false
                else {
                    val stem = f.fileName.removeSuffix(".lsdsng").replace(Regex("[^A-Za-z0-9 _-]"), "_")
                    var out = java.io.File(keptDir, "$stem.lsdsng"); var n = 2
                    while (out.exists()) out = java.io.File(keptDir, "$stem ${n++}.lsdsng")
                    out.writeBytes(b); have += b; true
                }
            }
        } } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message; return@launch }
        loadKept()
        sfx(if (added > 0) Sfx.SAVED else Sfx.CLICK)
        message = when { added == 0 -> "Already kept."; files.size == 1 -> "Kept ${files[0].name}."; else -> "Kept $added songs." }
    }

    fun forgetKept(k: KeptSong) = viewModelScope.launch {
        withContext(Dispatchers.IO) { k.file.delete() }; loadKept(); sfx(Sfx.DELETED)
    }

    /** A kept song into a free slot of the open save (cartridge, backup or the card's). */
    fun putBack(k: KeptSong) = addSongFiles(listOf(k.song))

    // ----- LSDj itself (the owner's own ROM in MiniGb): the editor, 1:1 because it is the real thing -----
    var lsdjMachine by mutableStateOf<LsdjMachine?>(null); private set
    /** The song it was opened on alone (kept in GBCam afterwards), or null for the open save (written back to it). */
    var machineSong by mutableStateOf<LsdjSave.SongFile?>(null); private set
    private var machineStart: ByteArray? = null

    /** Opens LSDj on [song] alone, else on the open save (or a fresh one). */
    fun openLsdj(song: LsdjSave.SongFile? = null) = viewModelScope.launch {
        if (lsdjMachine != null) return@launch
        val rom = lsdjRom() ?: run { message = "Pick your LSDj game file first."; lsdjRomWanted = true; return@launch }
        stopSong(); lsdjTouched()
        val start = song?.let { LsdjSave.empty(it.song).bytes } ?: lsdj?.bytes?.let { b ->
            // No song being worked on: an empty one, or LSDj would first test the whole cartridge.
            if (LsdjSave.songLooksRight(b.copyOf(LsdjSave.SONG))) b.copyOf() else freshLsdj(rom).copyOf(LsdjSave.SONG) + b.copyOfRange(LsdjSave.SONG, b.size)
        } ?: withKept(freshLsdj(rom))
        if (lsdjMachine != null) return@launch
        machineStart = start; machineSong = song ?: if (lsdj == null) LsdjSave.SongFile("NEW", 0, ByteArray(0)) else null
        machineRom = rom; lsdjMachine = machine(rom, start, lsdjColor)
        sfx(Sfx.OPEN)
    }
    private var machineRom: ByteArray? = null
    /** No save open: LSDj's own file list gets the kept songs, as many as fit, so they can be loaded there. */
    private suspend fun withKept(fresh: ByteArray): ByteArray {
        loadKept().join()
        var cur = LsdjSave(fresh); if (!cur.valid) return fresh
        for (k in keptSongs) cur = cur.with(k.song)?.first ?: break
        return cur.bytes
    }
    private fun machine(rom: ByteArray, save: ByteArray, color: Boolean) = LsdjMachine(rom, save, color, { songHum }) { pcm -> recordChunk(pcm); lsdjTouched() }

    // The LSDj screen's look: the theme picks where it starts, a pick of your own stays.
    private var lsdjLcdPick by mutableStateOf(prefs.getString("lsdjLcd", null)?.let(LcdSpec::decode))
    val lsdjLcd: LcdSpec get() = lsdjLcdPick ?: LcdSpec().let { l -> if (!gbMode) l else when (theme) {
        IntroStyle.DMG -> l.copy(enabled = true); IntroStyle.CTR -> l
        // It played on a TV.
        IntroStyle.GBP -> l.copy(enabled = true, crt = true)
        else -> ConsoleScreens.forTheme(theme, l) ?: l } }
    fun pickLsdjLcd(l: LcdSpec) { sfx(Sfx.CLICK); lsdjLcdPick = l; prefs.edit().putString("lsdjLcd", l.encode()).apply() }
    /** -1 = the theme's: on Super and Player the border picked on the Frames page, or the first of theirs. */
    private var lsdjBorderPick by mutableStateOf(prefs.getLong("lsdjBorder", -1L))
    val lsdjBorder: KeptFrame? get() = if (lsdjBorderPick >= 0) borders.firstOrNull { it.id == lsdjBorderPick }
        else if (gbMode && (theme == IntroStyle.SGB || theme == IntroStyle.GBP)) (theme == IntroStyle.GBP).let { tv -> pickedBorder?.takeIf { it.player == tv } ?: borders.firstOrNull { it.player == tv } ?: pickedBorder ?: borders.firstOrNull() } else null
    fun pickLsdjBorder(id: Long) { sfx(Sfx.CLICK); lsdjBorderPick = id; prefs.edit().putLong("lsdjBorder", id).apply() }
    /** LSDj as on a Game Boy Color: from the consoles that had colour. */
    private var lsdjColorPick by mutableStateOf(if (prefs.contains("lsdjColor")) prefs.getBoolean("lsdjColor", false) else null)
    val lsdjColor: Boolean get() = lsdjColorPick ?: (gbMode && theme in listOf(IntroStyle.GBC, IntroStyle.GBA, IntroStyle.GBP, IntroStyle.CTR))
    /** Starts LSDj again as the other console, on the same song (it works in the save itself). */
    fun toggleLsdjColor() {
        val on = !lsdjColor; lsdjColorPick = on; prefs.edit().putBoolean("lsdjColor", on).apply(); sfx(Sfx.CLICK)
        val m = lsdjMachine ?: return; val rom = machineRom ?: return
        m.stop(); lsdjMachine = machine(rom, m.save(), on)
    }

    /** A new save as this LSDj makes it (it tests the cartridge first, so it's made once and kept). */
    private suspend fun freshLsdj(rom: ByteArray): ByteArray {
        val f = java.io.File(ctx.filesDir, "lsdj-new-${romTitle(rom).filter { it.isLetterOrDigit() }}.sav")
        withContext(Dispatchers.IO) { f.takeIf { it.length() == LsdjSave.SIZE.toLong() }?.readBytes() }?.let { return it }
        message = "Setting up LSDj…"
        val b = withContext(Dispatchers.Default) { lsdjPlayer(rom).fresh { !isActive } } ?: return LsdjSave.empty().bytes
        withContext(Dispatchers.IO) { f.writeBytes(b) }
        message = null
        return b
    }
    private fun lsdjPlayer(rom: ByteArray) = LsdjPlayer(rom.size / 0x4000, SgbBorder.Header(rom).type) { n -> rom.copyOfRange(n * 0x4000, n * 0x4000 + 0x4000) }

    /** Work in LSDj while GBCam is in the background: Android may close the app there, and it would be gone. */
    private val parked get() = java.io.File(ctx.filesDir, "lsdj-open.sav")
    fun parkLsdj() { if (lsdjChanged()) lsdjMachine?.save()?.let { b -> runCatching { parked.writeBytes(b) } } }
    init { viewModelScope.launch {
        val b = withContext(Dispatchers.IO) { parked.takeIf { it.exists() }?.readBytes() } ?: return@launch
        try { withContext(Dispatchers.IO) { Storage.saveDownload(ctx, b, "LSDj-${Storage.stamp()}.sav", "LSDj"); parked.delete() }; message = "LSDj was closed. Your work is in Download/GBCam/LSDj." }
        catch (e: Exception) { message = e.message }
    } }

    /** Whether LSDj changed anything since it opened (it's stopped first). */
    fun lsdjChanged(): Boolean { val m = lsdjMachine ?: return false; m.stop(); return !m.save().contentEquals(machineStart) }

    /** Closes LSDj; with [keep], a song opened alone goes to the kept songs, the open save is written back. */
    fun closeLsdj(keep: Boolean) {
        val m = lsdjMachine ?: return
        m.stop(); val now = m.save(); val start = machineStart; val song = machineSong
        lsdjMachine = null; machineSong = null; machineStart = null; machineRom = null
        viewModelScope.launch(Dispatchers.IO) { parked.delete() }
        if (recording) toggleRecord()
        sfx(Sfx.CLOSE)
        if (!keep || start == null || now.contentEquals(start)) return
        val edited = LsdjSave(now)
        if (song != null) {
            val w = edited.working()
            // Opened with no save: the songs saved in LSDj's file list come back out too (the same ones again are kept once).
            val saved = if (song.song.isEmpty()) edited.songs.map { edited.file(it.slot) } else emptyList()
            keepSongs(saved + LsdjSave.SongFile(edited.workingName ?: song.name, w.version, w.song))
        } else if (songsUri == null && !readerPresent) viewModelScope.launch {
            // No cartridge to write to: the work isn't lost.
            try { withContext(Dispatchers.IO) { Storage.saveDownload(ctx, now, "LSDj-${Storage.stamp()}.sav", "LSDj") }; sfx(Sfx.WARNING); message = "No cartridge in. Saved a backup to Download/GBCam/LSDj." }
            catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
        } else changeSongs("Writing songs…", if (songsUri != null) "Put on the backup." else "Put on the cartridge.") { old ->
            // Only the parts that changed (512 bytes at a time).
            val ranges = (0 until LsdjSave.SIZE step 0x200).filter { o -> (o until o + 0x200).any { now[it] != old.bytes[it] } }.map { it until it + 0x200 }
            edited to ranges
        }
    }

    // ----- LSDj saves on an SD card (EZ-Flash Junior, EverDrive): found by themselves once the card's folder is allowed -----
    /** LSDj saves found on the allowed folder: where (folder/name) and the file. */
    /**
     * What LSDj leaves on a flash cart's card: a whole save (128 KB, `.sav` or EverDrive's `.srm`), a save of only the
     * song being worked on (32 KB: carts or copies of LSDj with less save memory), or a song file (`.lsdsng`, `.lsdprj`).
     */
    enum class CardKind { SAVE, WORKING, SONG }
    data class CardFile(val path: String, val uri: Uri, val kind: CardKind)
    var cardSaves by mutableStateOf<List<CardFile>>(emptyList()); private set
    /** The SD card: one for everything (3D photos, games, LSDj), picked on the Cartridge page or the Songs page. */
    val cardTree: Uri? get() = stereoTree

    /** 3D photos: a 3DS's SD card (or any folder) picked once, searched for `.MPO` files; the 3D page shows them. */
    // Songs had its own card until 0.3.26 ("lsdjTree"): that one is the card now if none was picked here.
    var stereoTree by mutableStateOf((prefs.getString("stereoTree", null) ?: prefs.getString("lsdjTree", null))?.let(Uri::parse)); private set
    /**
     * The SD card works like the cartridge: opened on the Cartridge page ([sdOpen]), its photos ([cardStereo]) are
     * kept into 3D photos, GBCam's own ([ownStereo]: the library), and put back onto a card from there.
     */
    var cardStereo by mutableStateOf<List<StereoFile>>(emptyList()); private set
    /** Game files on the card (a flash cart's, or an emulator's): offered for their frames and borders, read only when asked. */
    var cardGames by mutableStateOf<List<Uri>>(emptyList()); private set
    var ownStereoFiles by mutableStateOf<List<StereoFile>>(emptyList()); private set
    val stereoFiles: List<StereoFile> get() = ownStereoFiles + cardStereo
    /** The 3D photos tab as shown: the bin's only with Show deleted photos, as in the Library. */
    val stereoShown: List<CameraSave.Photo> get() = stereoPhotos.filter { !it.deleted || showDeletedOn }
    /** The SD card is open on the Cartridge page. */
    var sdOpen by mutableStateOf(false)
    /** A card photo that's in 3D photos already: a copy has the same size to the byte. */
    fun stereoKept(f: StereoFile): Boolean = f.size > 0 && ownStereoFiles.any { it.size == f.size } ||
        stereoPrints[f.uri.toString()]?.let { p -> ownStereoFiles.any { o -> stereoPrints[o.uri.toString()]?.let { Stereo.samePicture(it, p) } == true } } == true
    /** Each 3D photo's fingerprint ([Stereo.fingerprint]) by where it is: copies are found though the 3DS rewrote them. */
    private var stereoPrints by mutableStateOf<Map<String, Long>>(emptyMap())
    private val printOf = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private suspend fun fingerprints(files: List<StereoFile>) {
        val todo = files.filter { !printOf.containsKey("${it.uri}|${it.size}") }
        if (todo.isNotEmpty()) withContext(Dispatchers.IO) { for (f in todo) runCatching {
            // The left eye (an MPO decodes as its first picture), small.
            val d = stereoData(f, hold = false, swap = false)!!
            val e = if (f.video) Stereo.eyes(d)?.first ?: d else d
            val b = android.graphics.BitmapFactory.decodeByteArray(e, 0, e.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = if (f.video) 2 else 8 })!!
            val g = android.graphics.Bitmap.createScaledBitmap(b, 9, 8, true)
            printOf["${f.uri}|${f.size}"] = Stereo.fingerprint(luma(g))
        } }
        stereoPrints = files.mapNotNull { f -> printOf["${f.uri}|${f.size}"]?.let { f.uri.toString() to it } }.toMap()
    }
    var stereoOpen by mutableStateOf<StereoFile?>(null)
    private var stereoFound by mutableStateOf(prefs.getBoolean("stereoOpen", false))
    /** Settings → Extras: off hides 3D photos and the 3D camera; nothing is lost. */
    var stereoOn by mutableStateOf(prefs.getBoolean("stereoOn", true)); private set
    init { MenuPages.stereo = stereoFound && stereoOn }
    val stereoUnlocked: Boolean get() = stereoFound || IntroStyle.CTR in unlocked
    fun turnStereo(on: Boolean) { stereoOn = on; prefs.edit().putBoolean("stereoOn", on).apply(); MenuPages.stereo = stereoFound && on; if (!on) { camera3d = false; stereoOpen = null }; sfx(Sfx.CLICK) }
    /** A DS photo was opened or taken: its page is there, also when it had been turned off. */
    private fun findStereo() { if (MenuPages.stereo) return; stereoFound = true; stereoOn = true; MenuPages.stereo = true; prefs.edit().putBoolean("stereoOpen", true).putBoolean("stereoOn", true).apply() }
    /** How many 3D photos were taken with GBCam (Download/GBCam/3D) and how many were opened and copied in. */
    suspend fun stereoCounts(): Pair<Int, Int> = withContext(Dispatchers.IO) { Storage.taken3d(ctx).size to stereoDir.listFiles().orEmpty().count { it.isFile && !it.name.startsWith(".") } }
    /** GBCam's copies of opened 3D photos go, and the SD card's permission; with [taken] also the 3D photos it took. The card itself is left alone. */
    fun wipeStereo(taken: Boolean) = viewModelScope.launch {
        stereoTree?.let { t -> runCatching { ctx.contentResolver.releasePersistableUriPermission(t, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }
        stereoTree = null; stereoOpen = null
        val left = withContext(Dispatchers.IO) { stereoDir.deleteRecursively(); cardDir.deleteRecursively()
            if (taken) Storage.taken3d(ctx).count { runCatching { ctx.contentResolver.delete(it.uri, null, null) }.getOrDefault(0) == 0 } else Storage.taken3d(ctx).size }
        ownStereoFiles = emptyList(); cardStereo = emptyList(); sdOpen = false; prefs.edit().remove("stereoTree").apply()
        // Photos left to show keep the page.
        if (left == 0) { stereoFound = false; MenuPages.stereo = false; prefs.edit().remove("stereoOpen").apply() } else scanStereo()
        if (taken && left > 0) { sfx(Sfx.ERROR); message = "Couldn't delete $left. They're in Download/GBCam/3D." } else { sfx(Sfx.DELETED); message = "3D photos' data is deleted." }
    }
    /**
     * A DS photo opened somewhere else (Add a picture…, Open a backup…): the 3D photos page opens up, it's how it's
     * found. A 3D one (.MPO) goes there (and with it the 3DS theme unlocks); a DSi or 3DS camera's flat one
     * (HNI_0001.JPG) too when [flat], else it just opens the page up and goes on as a picture. True when it was taken.
     */
    /** A picked or shared file's own name (the one place it's asked for). */
    private suspend fun fileName(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching { ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
    } ?: uri.lastPathSegment?.substringAfterLast('/')
    private suspend fun dsPhoto(uri: Uri, flat: Boolean = false): Boolean {
        val name = fileName(uri) ?: return false
        if (stereoName(name)) { openStereoFiles(listOf(uri)); return true }
        if (!Regex("^HNI_\\d{4}\\.JPG$", RegexOption.IGNORE_CASE).matches(name)) return false
        if (flat) { openStereoFiles(listOf(uri)); return true }
        findStereo()
        return false
    }
    private fun showStereo(go: Boolean = true) { findStereo(); if (go) wantPage = Page.STEREO }
    /** The picked SD card, opened on the Cartridge page: what's on it for GBCam (3D photos, games, LSDj). */
    fun openCard() { sdOpen = true; wantPage = Page.ALBUM; scanStereo(); scanCard() }
    /**
     * A card reader or SD card put in or taken out (MainActivity watches the phone's storage, as it does USB): the card
     * picked before opens by itself and its photos come in with the load-in, as a cartridge is read when plugged in
     * (**Read when plugged in**). Taken out, the open card is looked at again, so it shows as out.
     */
    private var cardWatch: kotlinx.coroutines.Job? = null
    fun cardChanged(mounted: Boolean) { cardWatch?.cancel(); cardWatch = cardEvent(mounted) }
    /** The phone can say a card is in more than once: only the last word counts ([cardWatch]). */
    private fun cardEvent(mounted: Boolean) = viewModelScope.launch {
        val tree = stereoTree ?: return@launch
        if (!mounted) { if (sdOpen) scanStereo(); return@launch }
        if (!autoRead) return@launch
        // The phone lists a card a while after it says it's in (a big card is checked first), and a reader on a hub
        // wakes the USB side at the same moment: try for a while, once it lists and nothing else is busy (owner's phone).
        var there = false; var waited = 0
        while (waited < 20_000) {
            kotlinx.coroutines.delay(1000); waited += 1000
            there = withContext(Dispatchers.IO) { runCatching {
                ctx.contentResolver.query(android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree)),
                    arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { true } }.getOrNull() == true }
            if (there && busy == null) break
        }
        android.util.Log.i("GBCam", "SD card in: listed=$there busy=${busy != null} after ${waited} ms")
        if (!there || busy != null) return@launch
        cardStereo = emptyList(); openCard()
    }
    /** The card's LSDj: the Songs page, unlocked by the LSDj game file on the card if it isn't yet. */
    fun cardLsdj() = viewModelScope.launch {
        if (MenuPages.songs) { wantPage = Page.SONGS; return@launch }
        val rom = withContext(Dispatchers.IO) { cardRoms.mapNotNull { u -> runCatching { bytes(u) }.getOrNull()?.takeIf(LsdjPlayer::isLsdjRom) }.firstOrNull() }
        if (rom != null) keepLsdjRom(rom) else { sfx(Sfx.WARNING); message = "Open your LSDj game file to see its songs." }
    }
    fun useStereoTree(tree: Uri, open: Boolean = true) {
        // Write too, so photos can be deleted from the card.
        runCatching { ctx.contentResolver.takePersistableUriPermission(tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            .onFailure { runCatching { ctx.contentResolver.takePersistableUriPermission(tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        if (tree != stereoTree) runCatching { cardDir.deleteRecursively() }
        stereoTree = tree; prefs.edit().putString("stereoTree", tree.toString()).apply()
        // Opened like a cartridge: on the Cartridge page.
        if (open) { sdOpen = true; wantPage = Page.ALBUM; scanStereo(said = true); scanCard() } else scanStereo()
    }
    /**
     * The 3DS camera's shot: a burst taken while the phone slid sideways ([StereoShot]s, tracked as they came in;
     * [focal] the camera's focal length in long sides, [turn] how the frames were turned up). Made like this:
     * 1. the two frames closest to a 25th of the width apart by sliding alone, with the least up-down drift, turning
     *    and shake, become the eyes (`Stereo.choosePair`);
     * 2. any turn or roll between them (gyro) is undone on the right eye, if that lines them up better;
     * 3. what's still up or down is moved to meet the left eye point by point (`Stereo.verticalFit`), so only depth is left;
     * 4. the right eye is brightened or darkened to match, and the middle of the picture put on the screen (no
     *    sideways shift there: nearer things come out, further ones go in);
     * 5. both are cut to what they share and written as an `.MPO` a 3DS can show (Download/GBCam/3D), then opened here.
     */
    fun make3d(shots: List<StereoShot>, focal: Float = StereoTurn.FOCAL_LONG, turn: Int = 0) = viewModelScope.launch {
        if (shots.size < 2) { sfx(Sfx.ERROR); message = "Slide the phone while it shoots."; return@launch }
        busy = "Making a 3D photo…"
        var turnedBy = 0f; var flat = false
        try {
            val mpo = withContext(Dispatchers.Default) {
                fun turned(i: Int, j: Int): Float { val a = shots[i].q ?: return 0f; val b = shots[j].q ?: return 0f
                    return StereoTurn.degrees(StereoTurn.between(a, b, turn)).toFloat() }
                val p = Stereo.choosePair(shots.map { it.par }, shots.map { it.parY }, shots.map { it.sharp }, Stereo.SLIDE, ::turned)
                if (p == null) {
                    // It moved the picture but didn't slide: turned only. Say so rather than save a flat "3D" photo.
                    flat = shots.maxOf { kotlin.math.abs(it.par) } < Stereo.SLIDE * 0.3f && (1 until shots.size).any { turned(0, it) > 3f }
                    return@withContext null
                }
                val a = shots[p[0]]; val b = shots[p[1]]
                val l = PhoneFrames.bitmap(a.frame); var r = PhoneFrames.bitmap(b.frame)
                val fw = l.width; val fh = l.height
                fun lumaOf(bm: android.graphics.Bitmap) = IntArray(fw * fh).also { bm.getPixels(it, 0, fw, 0, 0, fw, fh) }
                    .let { px -> IntArray(px.size) { i -> val c = px[i]; ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000 } }
                val ll = lumaOf(l)
                fun misfit(bm: android.graphics.Bitmap) = Stereo.verticalFit(ll, lumaOf(bm), fw, fh)?.let { Stereo.slipMax(it, fw, fh) } ?: Double.MAX_VALUE
                // What to cut off each side (turned-in corners, rows moved in from outside).
                var mx = 0; var my = 0
                // 2. The turn between the two (gyro), undone on the right eye, kept only if they then line up better.
                val m = if (a.q != null && b.q != null) StereoTurn.between(a.q, b.q, turn) else null
                turnedBy = m?.let { StereoTurn.degrees(it).toFloat() } ?: 0f
                if (m != null && turnedBy > 0.2f) {
                    val h = StereoTurn.undo(m, focal * maxOf(fw, fh).toDouble(), fw / 2.0, fh / 2.0)
                    val warped = android.graphics.Bitmap.createBitmap(fw, fh, android.graphics.Bitmap.Config.ARGB_8888)
                    android.graphics.Canvas(warped).drawBitmap(r, android.graphics.Matrix().apply { setValues(FloatArray(9) { h[it].toFloat() }) },
                        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                    if (misfit(warped) <= misfit(r) + 0.5) {
                        r = warped
                        val c = listOf(0.0 to 0.0, fw.toDouble() to 0.0, 0.0 to fh.toDouble(), fw.toDouble() to fh.toDouble()).map { (x, y) -> StereoTurn.map(h, x, y) }
                        mx = kotlin.math.ceil(maxOf(c[0][0], c[2][0], fw - c[1][0], fw - c[3][0], 0.0)).toInt().coerceAtMost(fw / 4)
                        my = kotlin.math.ceil(maxOf(c[0][1], c[1][1], fh - c[2][1], fh - c[3][1], 0.0)).toInt().coerceAtMost(fh / 4)
                    }
                } else if (m == null) {
                    // No gyro: a tilt between them (one side higher in one eye) is turned out of the right eye.
                    val tilt = Stereo.tilt(ll, lumaOf(r), fw, fh).takeIf { kotlin.math.abs(it) in 0.3f..8f } ?: 0f
                    if (tilt != 0f) {
                        val t = android.graphics.Bitmap.createBitmap(fw, fh, android.graphics.Bitmap.Config.ARGB_8888)
                        android.graphics.Canvas(t).apply { rotate(-tilt, fw / 2f, fh / 2f); drawBitmap(r, 0f, 0f, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)) }
                        r = t; mx = kotlin.math.ceil(kotlin.math.sin(Math.toRadians(kotlin.math.abs(tilt).toDouble())) * fw / 2).toInt() + 2; my = mx
                    }
                }
                // 3. Every point moved up or down to meet its match in the left eye.
                val fit = Stereo.verticalFit(ll, lumaOf(r), fw, fh)?.takeIf { Stereo.slipMax(it, fw, fh) < fh / 6.0 }
                if (fit != null) {
                    val px = IntArray(fw * fh).also { r.getPixels(it, 0, fw, 0, 0, fw, fh) }
                    r = android.graphics.Bitmap.createBitmap(Stereo.rectify(px, fw, fh, fit), fw, fh, android.graphics.Bitmap.Config.ARGB_8888)
                    my += kotlin.math.ceil(Stereo.slipMax(fit, fw, fh)).toInt() + 1
                }
                // 4. The same brightness and colour in both eyes (the camera's exposure can change as it slides).
                r = matchLight(l, r, mx, my)
                val lr = lumaOf(r)
                // Without a fit, cut both to the rows they share.
                val dy = if (fit != null) 0 else Stereo.align(ll, lr, fw, fh).second.coerceIn(-fh / 4, fh / 4)
                // The middle on the screen: the right eye's cut starts where the left eye's middle is in it.
                val dx = Stereo.align(ll, lr, fw, fh).first.coerceIn(-fw / 8, fw / 8)
                // 5. Both cut to what they share.
                val cols = fw - 2 * mx - kotlin.math.abs(dx); val rows = fh - 2 * my - kotlin.math.abs(dy)
                if (cols < fw / 2 || rows < fh / 2) return@withContext null
                val lx = mx + maxOf(0, -dx); val ly = my + maxOf(0, -dy)
                val lc = android.graphics.Bitmap.createBitmap(l, lx, ly, cols, rows)
                val rc = android.graphics.Bitmap.createBitmap(r, lx + dx, ly + dy, cols, rows)
                Stereo.mpo(jpeg(lc, 92), jpeg(rc, 92))
            }
            if (mpo == null) { sfx(Sfx.ERROR); message = if (flat) "No depth: slide the phone, don't turn it." else "Slide the phone a bit further."; return@launch }
            // A 3DS only shows files named like its own.
            val name = "HNI_%04d.MPO".format(1 + (System.currentTimeMillis() / 1000 % 9999))
            val uri = withContext(Dispatchers.IO) { Storage.saveDownload(ctx, mpo, name, "3D") }
            sfx(Sfx.SAVED)
            // Opened where it was taken; the 3D photos page has it too.
            ownStereoFiles = listOf(StereoFile(name, uri, System.currentTimeMillis())) + ownStereoFiles
            showStereo(go = false); stereoOpen = ownStereoFiles.first(); unlock(IntroStyle.CTR)
            if (turnedBy > 10f) message = "Keep the phone straight as it slides."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
        finally { busy = null }
    }
    /**
     * Deletes 3D photos from where they are (the card, the phone); a 3D one on the card takes the flat copy a 3DS keeps
     * next to it (same name, .JPG) along. Ones that can't be deleted (the card was only allowed to be read) stay. The ones gone.
     */
    private suspend fun removeStereoFiles(files: List<StereoFile>): List<StereoFile> {
        val r = ctx.contentResolver; val tree = stereoTree
        return withContext(Dispatchers.IO) { files.filter { f ->
            val ok = f.uri.scheme == "file" && runCatching { java.io.File(f.uri.path!!).delete() }.getOrDefault(false) ||
                runCatching { android.provider.DocumentsContract.deleteDocument(r, f.uri) }.getOrDefault(false) ||
                runCatching { r.delete(f.uri, null, null) > 0 }.getOrDefault(false)
            if (ok && !f.flat && tree != null) runCatching {
                val id = android.provider.DocumentsContract.getDocumentId(f.uri)
                android.provider.DocumentsContract.deleteDocument(r, android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id.substringBeforeLast('.') + ".JPG"))
            }
            ok } }
    }

    // ----- 3D photos as photos: the Library's grid, tiles, bin, Undo and viewer take them as they are -----
    /** Own 3D photos in the bin: where each is (uri) → when it went in; gone for good after [binHours], as in the Library. */
    var stereoBin by mutableStateOf<Map<String, Long>>(emptyMap()); private set
    private val stereoBinFile get() = java.io.File(stereoDir, ".bin.txt")
    private fun putStereoBin(m: Map<String, Long>) { stereoBin = m; runCatching { StereoBin.write(stereoBinFile, m) } }
    /** The 3D photos tab: GBCam's own, numbered by their place (the bin included, as the Library's). */
    val stereoPhotos: List<CameraSave.Photo> get() = ownStereoFiles.mapIndexed { i, f -> stereoPhoto(f, CameraSave.STEREO_BASE + i) }
    /** The SD card's photos, on the Cartridge page. */
    val cardPhotos: List<CameraSave.Photo> get() {
        // The card's bin among them (marked deleted, with "Show deleted photos" on), in the card's own order.
        val binned = if (showDeletedOn && binHours != 0) cardBin.filter { b -> cardStereo.none { it.name.equals(b.f.name, true) } } else emptyList()
        val at = binned.associate { it.f.uri.toString() to it.at }
        // Newest first, as the card is read; the list as it is when nothing's binned.
        return (if (binned.isEmpty()) cardStereo else (cardStereo + binned.map { it.f }).sortedByDescending { it.date })
            .distinctBy { it.uri }.mapIndexed { i, f -> stereoPhoto(f, CameraSave.CARD3D_BASE + i, at[f.uri.toString()]) }
    }
    private fun stereoPhoto(f: StereoFile, index: Int, cardBinned: Long? = null): CameraSave.Photo {
        val at = if (index >= CameraSave.CARD3D_BASE) cardBinned else stereoBin[f.uri.toString()]; val stem = f.name.substringBeforeLast('.')
        return CameraSave.Photo(index, -1, 0, 0, ByteArray(0), deleted = at != null, empty = false, label = stem, stem = stem, binnedAt = at, stereo = f)
    }
    /** A 3D photo opened by itself (just taken, or opened as a file), as a photo for the viewer. */
    fun stereoPhotoOf(f: StereoFile): CameraSave.Photo = (stereoPhotos + cardPhotos).firstOrNull { it.stereo?.uri == f.uri } ?: stereoPhoto(f, CameraSave.CARD3D_BASE - 1)
    /** A card photo that's in 3D photos already (a copy is the same size to the byte). */
    fun stereoKept(p: CameraSave.Photo): Boolean = p.stereo?.let(::stereoKept) == true
    private var stereoUndo: List<String>? = null
    /** Card photos (with the flat copy beside each) as they were before a delete: folder, name, bytes, for Undo. */
    private fun forgetUndos() { libUndo = null; stereoUndo = null; cardUndo = null }

    /** Own 3D photos into the bin (with no bin: gone at once), as Remove does in the Library. */
    fun binStereo(photos: List<CameraSave.Photo>) = viewModelScope.launch {
        val t = photos.filter { it.stereo != null && it.inLibrary && !it.deleted }
        if (t.isEmpty()) return@launch
        val idx = t.map { it.index }.toSet()
        if (binHours == 0) { val gone = dropStereo(t) { i, then -> eraseOut(i, then) }
            if (gone.size == t.size) message = if (t.size == 1) "Gone for good." else "${t.size} photos are gone for good."; return@launch }
        val now = System.currentTimeMillis()
        animateOut(idx, soft = true) { putStereoBin(stereoBin + t.associate { it.stereo!!.uri.toString() to now }) }
        forgetUndos(); stereoUndo = t.map { it.stereo!!.uri.toString() }
        val how = binLabel(binHours).lowercase()
        undoOffer = if (binHours < 0) (if (t.size == 1) "In the bin." else "${t.size} photos in the bin.")
            else if (t.size == 1) "In the bin for $how." else "${t.size} photos in the bin for $how."
    }
    fun recoverStereo(photos: List<CameraSave.Photo>) {
        cardBinOf(photos).takeIf { it.isNotEmpty() }?.let { recoverCard(it) }
        unbinStereo(photos.filter { it.inLibrary }.mapNotNull { it.stereo?.uri?.toString() })
    }
    private fun unbinStereo(keys: List<String>) = viewModelScope.launch {
        putStereoBin(stereoBin - keys.toSet())
        revive(stereoPhotos.filter { it.stereo!!.uri.toString() in keys }.map { it.index }.toSet())
    }
    /** Delete forever: own ones off the phone, out of the bin. */
    fun forgetStereo(photos: List<CameraSave.Photo>) = viewModelScope.launch {
        photos.filter { !it.inLibrary && it.deleted }.takeIf { it.isNotEmpty() }?.let { forgetCard(it) }
        val t = photos.filter { it.stereo != null && (it.inLibrary || !it.deleted) }; if (t.isEmpty()) return@launch
        dropStereo(t) { i, then -> eraseOut(i, then) }
    }
    /**
     * Deletes [photos]' files first, then plays [out] (the delete animation) on just the ones that went and takes them
     * away: nothing says or shows "deleted" for one that's still there (owner). Returns the files that went.
     */
    private suspend fun dropStereo(photos: List<CameraSave.Photo>, out: suspend (Set<Int>, suspend () -> Unit) -> Unit): List<StereoFile> {
        val files = photos.mapNotNull { it.stereo }
        val gone = removeStereoFiles(files)
        if (gone.isNotEmpty()) out(photos.filter { it.stereo in gone }.map { it.index }.toSet()) {
            putStereoBin(stereoBin - gone.map { it.uri.toString() }.toSet())
            ownStereoFiles = ownStereoFiles.filter { it !in gone }; cardStereo = cardStereo.filter { it !in gone }
        }
        if (gone.size < files.size) { sfx(Sfx.ERROR); message = if (gone.isEmpty() && files.size == 1) "Couldn't delete it. Pick the SD card again to allow it."
            else "Couldn't delete ${files.size - gone.size}. Pick the SD card again to allow it." }
        return gone
    }
    // ----- The SD card's bin: a deleted card photo's files (the 3DS's flat .JPG beside it too) are kept in GBCam for the
    // bin's time (Settings → Library bin, the same for everything), shown marked deleted with Recover, as the cartridge's
    // and the Library's are (owner); Recover writes them back onto the card. With the bin on Instant only Undo, right after. -----
    class CardBinned(val dir: java.io.File, val f: StereoFile, val at: Long)
    private val cardBinDir get() = java.io.File(ctx.filesDir, "card-bin").apply { mkdirs() }
    var cardBin by mutableStateOf(readCardBin()); private set
    private fun readCardBin(): List<CardBinned> = cardBinDir.listFiles()?.mapNotNull { d -> runCatching {
        val m = java.io.File(d, "meta.txt").readLines()[0].split('\t')
        CardBinned(d, StereoFile(m[0], Uri.parse(m[1]), m[2].toLong(), m[4] == "1", m[3].toLong()), m[5].toLong())
    }.getOrNull() }.orEmpty().sortedByDescending { it.at }
    /** A binned photo's files as they were on the card: (folder, name, bytes). */
    private fun heldOf(b: CardBinned) = java.io.File(b.dir, "meta.txt").readLines().drop(1).mapIndexed { k, l ->
        val (folder, n) = l.split('\t'); Triple(folder, n, java.io.File(b.dir, "$k").readBytes()) }
    private fun binFile(f: StereoFile) = cardBin.firstOrNull { it.f.uri == f.uri }?.let { java.io.File(it.dir, "0") }?.takeIf { it.exists() }
    /** Gone for good once the bin's time is up; with the bin on Instant, all but [keep] (the last delete, for Undo). */
    private fun purgeCardBin(keep: Set<java.io.File> = emptySet()) {
        val now = System.currentTimeMillis()
        for (b in readCardBin()) if (b.dir !in keep && (binHours == 0 || binHours > 0 && now - b.at > binHours * 3_600_000L)) b.dir.deleteRecursively()
        cardBin = readCardBin()
    }
    init { runCatching { purgeCardBin() } }
    /** The card's binned photos (the last delete's, for Undo). */
    private var cardUndo: List<java.io.File>? = null

    /** Off the SD card, as a delete on the cartridge: into the card's bin first (Recover, Undo), then off the card. */
    fun deleteCardStereo(photos: List<CameraSave.Photo>) = viewModelScope.launch {
        val t = photos.filter { it.stereo != null && !it.deleted }; val tree = stereoTree
        if (t.isEmpty() || tree == null) return@launch
        val now = System.currentTimeMillis()
        // Each file kept before it goes (from the card, or the copy read off it).
        val dirs = withContext(Dispatchers.IO) { t.mapNotNull { it.stereo }.associateWith { f -> runCatching {
            val id = android.provider.DocumentsContract.getDocumentId(f.uri); val folder = id.substringBeforeLast('/')
            val flatName = id.substringAfterLast('/').substringBeforeLast('.') + ".JPG"
            val files = listOfNotNull(folder to f.name to (stereoData(f, hold = false, swap = false) ?: bytes(f.uri)), if (f.flat) null else runCatching {
                folder to flatName to bytes(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, "$folder/$flatName")) }.getOrNull())
            val d = java.io.File(cardBinDir, "${now}-${f.name}").apply { deleteRecursively(); mkdirs() }
            files.forEachIndexed { k, (fn, data) -> java.io.File(d, "$k").writeBytes(data) }
            java.io.File(d, "meta.txt").writeText((listOf(listOf(f.name, f.uri, f.date, f.size, if (f.flat) 1 else 0, now).joinToString("\t")) +
                files.map { (fn, _) -> "${fn.first}\t${fn.second}" }).joinToString("\n"))
            d
        }.getOrNull() } }
        val gone = dropStereo(t) { i, then -> animateOut(i, soft = binHours != 0, then = then) }
        withContext(Dispatchers.IO) { dirs.filterKeys { it !in gone }.values.filterNotNull().forEach { it.deleteRecursively() } }
        val kept = gone.mapNotNull { dirs[it] }.toSet()
        purgeCardBin(keep = kept)
        if (gone.isEmpty()) return@launch
        forgetUndos(); cardUndo = kept.toList()
        val n = gone.size
        undoOffer = when { binHours == 0 -> if (n == 1) "Deleted from the SD card." else "$n deleted from the SD card."
            binHours < 0 -> if (n == 1) "Off the card, in the bin." else "$n off the card, in the bin."
            else -> (if (n == 1) "Off the card, in the bin for " else "$n off the card, in the bin for ") + binLabel(binHours).lowercase() + "." }
    }
    /** Writes binned card photos back onto the card (it has to be in); the ones put back leave the bin. */
    private fun recoverCard(dirs: List<java.io.File>) = viewModelScope.launch {
        val tree = stereoTree; val r = ctx.contentResolver
        val bins = cardBin.filter { it.dir in dirs }
        if (tree == null || bins.isEmpty()) return@launch
        var failed = 0
        withContext(Dispatchers.IO) { for (b in bins) {
            val ok = runCatching { heldOf(b) }.getOrDefault(emptyList()).count { (folder, name, data) -> runCatching {
                val out = android.provider.DocumentsContract.createDocument(r, android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, folder), "application/octet-stream", name)!!
                r.openFileDescriptor(out, "w")!!.use { fd -> java.io.FileOutputStream(fd.fileDescriptor).run { write(data); flush() }; fd.fileDescriptor.sync() }; true
            }.getOrDefault(false) }
            if (ok > 0) b.dir.deleteRecursively() else failed++
        } }
        cardBin = readCardBin()
        scanStereo()
        if (failed > 0) { sfx(Sfx.ERROR); message = if (failed == bins.size) "Put the SD card in to recover them." else "Couldn't put $failed back. Is the SD card in?" } else sfx(Sfx.HEAVENLY)
    }
    /** Binned card photos gone for good. */
    private fun forgetCard(photos: List<CameraSave.Photo>) = viewModelScope.launch {
        val bins = cardBin.filter { b -> photos.any { it.stereo?.uri == b.f.uri } }
        eraseOut(photos.map { it.index }.toSet()) { withContext(Dispatchers.IO) { bins.forEach { it.dir.deleteRecursively() } }; cardBin = readCardBin() }
    }
    private fun cardBinOf(photos: List<CameraSave.Photo>) = cardBin.filter { b -> photos.any { it.stereo?.uri == b.f.uri } }.map { it.dir }

    /** To Download/GBCam/3D, where other apps find them (the ones GBCam took are there already). */
    fun saveStereoFiles(photos: List<CameraSave.Photo>) = viewModelScope.launch {
        val t = photos.mapNotNull { it.stereo }.filter { f -> Storage.taken3d(ctx).none { it.uri == f.uri } }
        if (t.isEmpty()) { sfx(Sfx.SAVED); message = "They're in Download/GBCam/3D."; return@launch }
        val n = withContext(Dispatchers.IO) { t.count { f -> runCatching { Storage.saveDownload(ctx, stereoData(f)!!, f.name, "3D") }.isSuccess } }
        playSave(SaveFx.Kind.PHOTO, emptyList())
        sfx(Sfx.SAVED); message = if (n < t.size) "Couldn't save ${t.size - n}." else "In Download/GBCam/3D."
        ownStereoFiles = withContext(Dispatchers.IO) { ownStereo() }
    }
    /** 3D photos and videos to share: one as itself, several as one `.zip` (GBCam opens it back into 3D photos). */
    suspend fun stereoShareUris(photos: List<CameraSave.Photo>): ArrayList<Uri> = forShare {
        val dir = Storage.shareDir(ctx)
        val files = photos.mapNotNull { it.stereo }
        fun uri(f: java.io.File) = Storage.uriOf(ctx, f)
        if (files.size > 1) {
            val zip = java.io.File(dir, "3D photos.zip"); val names = HashSet<String>(); var put = 0
            java.util.zip.ZipOutputStream(zip.outputStream().buffered()).use { z ->
                for (f in files) { val data = stereoData(f, hold = false) ?: continue
                    var n = f.name; var k = 2; while (!names.add(n.lowercase())) n = "${f.name.substringBeforeLast('.')} (${k++}).${f.name.substringAfterLast('.')}"
                    z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(data); z.closeEntry(); put++ }
            }
            if (put == 0) error("Couldn't read those files.")
            arrayListOf(uri(zip))
        } else ArrayList(files.map { f -> uri(java.io.File(dir, f.name).also { it.writeBytes(stereoData(f) ?: error("Couldn't read ${f.name}.")) }) })
    } ?: arrayListOf()
    /** What [stereoShareUris] made is, for the share sheet. */
    fun stereoShareMime(uris: List<Uri>) = uris.singleOrNull()?.lastPathSegment.orEmpty().let { n ->
        // A 3D photo goes as a file, not a picture: chat apps squeeze pictures into a plain JPEG and the second eye is
        // lost (owner, Telegram). Export as makes ones to look at.
        when { n.endsWith(".zip", true) -> "application/zip"; n.endsWith(".avi", true) -> "video/x-msvideo"; else -> "application/octet-stream" } }
    /** Turns the 3D photos' moving tiles on or off (on by default: the owner found the depth reads better that way). */
    var stereoWiggle by mutableStateOf(prefs.getBoolean("stereoWiggle", true)); private set
    /** 3D video tiles play a few moments of the video (on by default). */
    var stereoPlay by mutableStateOf(prefs.getBoolean("stereoPlay", true)); private set
    /** Cross-eyed exports can get a dot over each half, to line the eyes up on (off by default, owner: optional). */
    var crossDots by mutableStateOf(prefs.getBoolean("crossDots", false)); private set
    fun turnCrossDots(on: Boolean) { crossDots = on; prefs.edit().putBoolean("crossDots", on).apply(); sfx(Sfx.CLICK) }
    /** The 3D viewer shows its still point as a small cross (on by default; it draws the eye, so it can be turned off). */
    var stereoPoint by mutableStateOf(prefs.getBoolean("stereoPoint", false)); private set
    fun turnStereoPoint(on: Boolean) { stereoPoint = on; prefs.edit().putBoolean("stereoPoint", on).apply(); sfx(Sfx.CLICK) }
    fun turnStereoPlay(on: Boolean) { stereoPlay = on; prefs.edit().putBoolean("stereoPlay", on).apply(); sfx(Sfx.CLICK) }
    /** How long each eye shows when they take turns (viewer, tiles, GIFs): the speed slider. */
    val wiggleMs get() = Wiggle.ms
    fun setWiggle(ms: Int) { Wiggle.ms = ms.coerceIn(40, 400); prefs.edit().putInt("wiggleMs", Wiggle.ms).apply() }
    init { Wiggle.ms = prefs.getInt("wiggleMs", 140) }
    /** The coloured glasses exports are made for (Red / cyan unless another pair was picked). */
    var glasses by mutableStateOf(Stereo.Glasses.entries.getOrElse(prefs.getInt("glasses", 0)) { Stereo.Glasses.RED_CYAN }); private set
    /** The 3D viewer's **Export as** pick, kept (null = Wiggle GIF). */
    var stereoExportAs by mutableStateOf(prefs.getString("stereoExportAs", null)?.let { n -> Stereo.Layout.entries.firstOrNull { it.name == n } }); private set
    fun pickStereoExport(l: Stereo.Layout?) { stereoExportAs = l; prefs.edit().putString("stereoExportAs", l?.name).apply() }
    fun pickGlasses(g: Stereo.Glasses) { glasses = g; prefs.edit().putInt("glasses", g.ordinal).apply() }
    fun turnStereoWiggle(on: Boolean) { stereoWiggle = on; prefs.edit().putBoolean("stereoWiggle", on).apply(); sfx(Sfx.CLICK) }
    // ----- Each 3D photo's depth (the point that stays still), kept in GBCam: by name and size, so a kept copy has it too -----
    private val depthFile get() = java.io.File(ctx.filesDir, "stereo-depth.txt")
    private var depths by mutableStateOf(StereoBin.read(depthFile))
    /** The depth saved before the last change, per photo, for Undo (null inside = there was none). */
    private var depthBefore by mutableStateOf<Map<String, Long?>>(emptyMap())
    private fun depthKey(f: StereoFile) = f.name.substringBeforeLast('.').replace(Regex(" \\(\\d+\\)$"), "").uppercase() + "|" + f.size
    fun stereoDepth(f: StereoFile): androidx.compose.ui.geometry.Offset? =
        depths[depthKey(f)]?.let { it % DEPTH_FRAME }?.let { androidx.compose.ui.geometry.Offset(it / 100000 / 10000f, it % 100000 / 10000f) }
    /** For a video: the picture the still point was tapped on (owner: pause and tap), 0 for photos and older points. */
    fun stereoDepthFrame(f: StereoFile): Int = ((depths[depthKey(f)] ?: 0L) / DEPTH_FRAME).toInt()
    fun setStereoDepth(f: StereoFile, p: androidx.compose.ui.geometry.Offset?, frame: Int = 0) {
        val k = depthKey(f); val v = p?.let { Math.round(it.x.coerceIn(0f, 1f) * 10000).toLong() * 100000 + Math.round(it.y.coerceIn(0f, 1f) * 10000) + frame.coerceAtLeast(0) * DEPTH_FRAME }
        if (depths[k] == v) return
        depthBefore = depthBefore + (k to depths[k])
        depths = if (v == null) depths - k else depths + (k to v)
        runCatching { StereoBin.write(depthFile, depths) }
    }
    /** Its eyes are the wrong way round (a pair made elsewhere): **Swap**, kept with its point. */
    fun stereoSwapped(f: StereoFile) = depths[depthKey(f) + "|swap"] == 1L
    fun turnStereoSwap(f: StereoFile) {
        val k = depthKey(f) + "|swap"; depths = if (k in depths) depths - k else depths + (k to 1L); sfx(Sfx.CLICK)
        runCatching { StereoBin.write(depthFile, depths) }
    }
    fun canUndoDepth(f: StereoFile) = depthKey(f) in depthBefore
    fun undoDepth(f: StereoFile) {
        val k = depthKey(f); if (k !in depthBefore) return
        val v = depthBefore[k]; depthBefore = depthBefore - k
        depths = if (v == null) depths - k else depths + (k to v); sfx(Sfx.CLICK)
        runCatching { StereoBin.write(depthFile, depths) }
    }
    /** A stored depth: x and y (×10000) below this, the video's picture above it. */
    private val DEPTH_FRAME = 10_000_000_000L
    /** How many of the card's photos are read, newest first (0 = all): a full card can hold thousands. */
    var cardLimit by mutableStateOf(prefs.getInt("cardLimit", 100)); private set
    fun pickCardLimit(n: Int) { cardLimit = n; prefs.edit().putInt("cardLimit", n).apply(); sfx(Sfx.CLICK); scanStereo() }
    // ----- 3D photos kept in GBCam -----
    /** Photos opened one by one, copied here: where they came from may only be ours to read this once. */
    private val stereoDir get() = java.io.File(ctx.filesDir, "stereo").apply { mkdirs() }
    /** What GBCam has itself, newest first: the 3D photos it took (Download/GBCam/3D) and the ones opened in it. */
    private fun ownStereo(): List<StereoFile> { val taken = Storage.taken3d(ctx).map { (n, u, at, size) -> StereoFile(n, u, at, size = size) }
        return (taken + stereoDir.listFiles().orEmpty().filter { it.isFile && !it.name.startsWith(".") && taken.none { t -> t.size == it.length() } }.map { f ->
            StereoFile(f.name, Uri.fromFile(f), f.lastModified(), flat = !stereoName(f.name), size = f.length()) }).sortedByDescending { it.date } }

    /** Photos picked one by one: copied into GBCam, so they are still there next time. The same one twice is kept once. */
    fun openStereoFiles(uris: List<Uri>) = viewModelScope.launch {
        val r = ctx.contentResolver
        val got = withContext(Dispatchers.IO) { uris.mapNotNull { u -> runCatching {
            val name = (runCatching { r.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
                ?: u.lastPathSegment?.substringAfterLast('/') ?: "Photo").replace(Regex("[/\\\\:]"), "_").trimStart('.').ifEmpty { "Photo" }
            StereoKeep.keep(stereoDir, name, r.openInputStream(u)!!.use { it.readBytes() })
        }.getOrNull() } }
        if (got.size < uris.size) { sfx(Sfx.ERROR); message = "Couldn't open ${if (uris.size == 1) "it" else "${uris.size - got.size} of them"}." }
        if (got.isEmpty()) return@launch
        val kept = got.map { f -> StereoFile(f.name, Uri.fromFile(f), f.lastModified(), flat = !stereoName(f.name), size = f.length()) }
        ownStereoFiles = kept + ownStereoFiles.filter { o -> kept.none { it.uri == o.uri } }
        showStereo()
        if (kept.size == 1) kept.first().let { if (it.flat) startConvert(it.uri) else stereoOpen = it }
        if (kept.any { !it.flat }) unlock(IntroStyle.CTR)
    }
    /**
     * Every `.MPO` in the folder (4 levels down, so DCIM/100NIN03 on a 3DS card), newest first; and the `.JPG`s in a
     * DS camera's folders (`…NIN0x`: DSi and 3DS), except the flat copy a 3DS keeps next to each `.MPO`. GBCam's own
     * ([ownStereo]) come first, without the ones that are on the card too.
     */
    fun scanStereo(said: Boolean = false) = viewModelScope.launch {
        val tree = stereoTree
        var own = withContext(Dispatchers.IO) { ownStereo() }
        // The bin: what's been in it long enough goes for good.
        val bin = withContext(Dispatchers.IO) { StereoBin.read(stereoBinFile) }.filterKeys { k -> own.any { it.uri.toString() == k } }
        val old = bin.filterValues { Library.expired(it, System.currentTimeMillis()) }.keys
        if (old.isNotEmpty()) { val gone = removeStereoFiles(own.filter { it.uri.toString() in old }); own = own.filter { it !in gone } }
        putStereoBin(bin - old)
        if (tree == null) cardGames = emptyList()
        var reached = true
        val found = if (tree == null) emptyList() else withContext(Dispatchers.IO) {
            val r = ctx.contentResolver; val out = ArrayList<StereoFile>(); var seen = 0; val games = ArrayList<Uri>()
            fun walk(doc: String, depth: Int, ds: Boolean) {
                val kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, doc)
                val cols = arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE, android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                    android.provider.DocumentsContract.Document.COLUMN_SIZE)
                val dirs = ArrayList<Pair<String, Boolean>>()
                runCatching { r.query(kids, cols, null, null, null) }.getOrNull()?.use { c ->
                    while (c.moveToNext() && seen < 8000) {
                        seen++
                        val id = c.getString(0); val name = c.getString(1) ?: continue
                        if (c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) { if (!name.startsWith(".") && depth < 4) dirs += id to Regex("^\\d{3}NIN\\d\\d$").matches(name.uppercase()); continue }
                        val flat = ds && (name.endsWith(".jpg", ignoreCase = true) || name.endsWith(".jpeg", ignoreCase = true))
                        if (name.substringAfterLast('.', "").lowercase() in GAME_FILES) games += android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id)
                        if (flat || name.endsWith(".mpo", ignoreCase = true) || ds && name.endsWith(".avi", ignoreCase = true)) out += StereoFile(name, android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id), c.getLong(3), flat, if (c.isNull(4)) 0L else c.getLong(4))
                    }
                }
                dirs.forEach { (d, nin) -> walk(d, depth + 1, nin) }
            }
            runCatching { walk(android.provider.DocumentsContract.getTreeDocumentId(tree), 0, false) }
            // Out (or not allowed any more): nothing could be listed at all.
            reached = seen > 0 || runCatching { r.query(android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree)),
                arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { true } }.getOrNull() == true
            // A 3DS also saves the left eye as a .JPG with the same name: that one isn't a photo of its own.
            val pairs = out.filter { !it.flat }.map { it.name.substringBeforeLast('.').uppercase() }.toSet()
            out.removeAll { it.flat && it.name.substringBeforeLast('.').uppercase() in pairs }
            cardGames = games
            out.sortedWith(compareByDescending<StereoFile> { it.name.substringBeforeLast('.') }.thenByDescending { it.date })
        }
        ownStereoFiles = own
        // The card taken out: what was read stays, as a cartridge's photos do once read.
        cardOut = tree != null && !reached && cardStereo.isNotEmpty()
        val newest = if (cardLimit > 0) found.sortedByDescending { it.date }.take(cardLimit) else found
        if (!cardOut) { if (sdOpen && newest.isNotEmpty()) readCardPhotos(newest) else cardStereo = newest }
        fingerprints(own + cardStereo)
        // 3D photos on the card open their page up, as opening one does.
        if (found.isNotEmpty()) findStereo()
        if (said) message = null
        // 3D photos from a 3DS bring its theme.
        if (found.any { !it.flat }) unlock(IntroStyle.CTR)
    }
    /**
     * Card photos into 3D photos (GBCam's own copies), as Keep does with the cartridge's; ones kept already stay
     * as they are. A 3D photo keeps only its MPO: the flat JPG beside it is the same picture.
     */
    fun keepStereo(files: List<StereoFile>) = viewModelScope.launch {
        val r = ctx.contentResolver
        val got = withContext(Dispatchers.IO) { files.mapNotNull { f -> runCatching { StereoKeep.keep(stereoDir, f.name, stereoData(f)!!) }.getOrNull() } }
        if (got.size < files.size) { sfx(Sfx.ERROR); message = "Couldn't keep ${files.size - got.size}." }
        if (got.isEmpty()) return@launch
        ownStereoFiles = withContext(Dispatchers.IO) { ownStereo() }; fingerprints(ownStereoFiles + cardStereo)
        sfx(Sfx.SAVED); if (got.size == files.size) message = if (got.size == 1) "Kept in 3D photos." else "${got.size} kept in 3D photos."
        if (got.any { stereoName(it.name) }) unlock(IntroStyle.CTR)
    }
    /** Whether [f] is on the picked SD card already. */
    fun onCard(f: StereoFile): Boolean = stereoTree?.let { f.uri.toString().startsWith(it.toString()) } == true
    /**
     * Copies 3D photos onto the SD card (the picked tree) where a 3DS shows them: DCIM/nnnNIN03 (the newest such
     * folder, else a new 100NIN03), named HNI_nnnn.MPO after the highest number there, each with its flat HNI_nnnn.JPG.
     * A 3DS only lists photos it could have taken, so others are written as one ([CtrPhoto], [ctrPhoto]). Ones already
     * on it are left.
     */
    fun copyToCard(files: List<StereoFile>, full: Boolean = false) = viewModelScope.launch {
        val tree = stereoTree ?: run { message = "Pick the SD card first."; return@launch }
        val todo = files.filter { !onCard(it) && (!it.flat || it.video) }
        if (todo.isEmpty()) { message = "Already on the card."; return@launch }
        busy = "Copying to the SD card…"
        val n = withContext(Dispatchers.IO) { runCatching {
            val r = ctx.contentResolver
            val cols = arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME, android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE)
            fun kids(doc: String) = buildList { r.query(android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, doc), cols, null, null, null)?.use { c ->
                while (c.moveToNext()) add(Triple(c.getString(0), c.getString(1) ?: "", c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR)) } }
            fun dir(parent: String, name: String): String = kids(parent).firstOrNull { it.third && it.second.equals(name, true) }?.first
                ?: android.provider.DocumentsContract.getDocumentId(android.provider.DocumentsContract.createDocument(r, android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, parent), android.provider.DocumentsContract.Document.MIME_TYPE_DIR, name)!!)
            val root = android.provider.DocumentsContract.getTreeDocumentId(tree)
            // The card itself, or its DCIM if that's what was picked.
            val dcim = if (root.substringAfterLast('/').substringAfterLast(':').equals("DCIM", true)) root else dir(root, "DCIM")
            val nin = Regex("^\\d{3}NIN\\d\\d$")
            val folder = kids(dcim).filter { it.third && nin.matches(it.second.uppercase()) }.maxByOrNull { it.second }?.first ?: dir(dcim, "100NIN03")
            val num = Regex("^HNI_(\\d{4})\\.", RegexOption.IGNORE_CASE)
            var next = (kids(folder).mapNotNull { num.find(it.second)?.groupValues?.get(1)?.toInt() }.maxOrNull() ?: 0) + 1
            // What only the console itself writes is borrowed from a photo it took that's on the card.
            val sample = kids(dcim).filter { it.third && nin.matches(it.second.uppercase()) }.asSequence()
                .flatMap { d -> kids(d.first).filter { num.containsMatchIn(it.second) }.asSequence() }
                .mapNotNull { (id, _, _) -> runCatching { r.openInputStream(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { s ->
                    val head = ByteArray(65536); var n = 0; while (n < head.size) { val k = s.read(head, n, head.size - n); if (k < 0) break; n += k }
                    CtrPhoto.sample(head.copyOf(n)) } }.getOrNull() }.firstOrNull()
            fun put(name: String, mime: String, data: ByteArray): Boolean {
                val out = android.provider.DocumentsContract.createDocument(r, android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, folder), mime, name) ?: return false
                // Synced to the card before it counts as copied: a card taken out right after kept only empty files.
                val ok = runCatching { r.openFileDescriptor(out, "w")!!.use { fd -> java.io.FileOutputStream(fd.fileDescriptor).run { write(data); flush() }; fd.fileDescriptor.sync() }; true }.getOrDefault(false)
                if (!ok) runCatching { android.provider.DocumentsContract.deleteDocument(r, out) }
                return ok
            }
            var done = 0
            // Each one its own second: a 3DS skips a photo whose time matches one it has (copies of one photo did).
            val used = HashSet<Long>()
            for (f in todo) {
                var t = (if (f.date > 0) f.date else System.currentTimeMillis()) / 1000
                while (!used.add(t)) t++
                if (next > 9999) break
                val bytes = stereoData(f, hold = false) ?: continue
                // A 3DS video goes as it is: it's the 3DS's own file.
                if (f.video) { if (StereoVideo.isAvi(bytes) && put("HNI_%04d.AVI".format(next++), "video/avi", bytes)) done++; continue }
                val depth = stereoDepth(f)
                val photo = if (CtrPhoto.fromCtr(bytes)) CtrPhoto.flatOf(bytes)?.let { flat -> CtrPhoto.Out(bytes.copyOf(), flat.copyOf()).also { o ->
                    // A 3DS's own photo keeps its depth unless one was set in GBCam.
                    if (depth != null) Stereo.eyes(bytes)?.let { (l, r) -> val lb = android.graphics.BitmapFactory.decodeByteArray(l, 0, l.size); val rb = android.graphics.BitmapFactory.decodeByteArray(r, 0, r.size)
                        val d = CtrPhoto.forShift(Stereo.lineUp(luma(lb), luma(rb), lb.width, lb.height, depth.x, depth.y, ownDepth(bytes, f, stereoSwapped(f))).first, lb.height); CtrPhoto.setDepth(o.mpo, d); CtrPhoto.setDepth(o.jpg, d) }
                    // Turned round by Swap: its own depth goes the other way too.
                    else if (stereoSwapped(f)) ownDepth(bytes, f, true)?.let { d -> CtrPhoto.setDepth(o.mpo, d); CtrPhoto.setDepth(o.jpg, d) } } }
                    else ctrPhoto(bytes, t * 1000, sample, full, depth)
                if (photo == null) continue
                val n = next++
                if (!put("HNI_%04d.MPO".format(n), "application/octet-stream", photo.mpo)) continue
                put("HNI_%04d.JPG".format(n), "image/jpeg", photo.jpg)
                done++
            }
            done
        }.getOrDefault(-1) }
        busy = null
        if (n <= 0) { sfx(Sfx.ERROR); message = "Couldn't write to the card." } else { sfx(Sfx.SAVED); message = if (n == 1) "On the SD card." else "$n photos on the SD card."; scanStereo() }
    }
    /**
     * [mpo] as a 3DS would have taken it ([CtrPhoto]): each eye fitted into 640 × 480, or 480 × 640 when upright (the
     * two sizes a 3DS was seen to show; filled, a little off the edges rather than black bars), with quarter-size previews; null if it isn't a 3D photo.
     */
    private fun ctrPhoto(mpo: ByteArray, time: Long, sample: CtrPhoto.Sample?, full: Boolean = false, depth: androidx.compose.ui.geometry.Offset? = null): CtrPhoto.Out? {
        val (l, r) = Stereo.split(mpo) ?: return null
        val left = android.graphics.BitmapFactory.decodeByteArray(l, 0, l.size) ?: return null
        val right = android.graphics.BitmapFactory.decodeByteArray(r, 0, r.size) ?: return null
        fun fit(b: android.graphics.Bitmap, w: Int, h: Int): android.graphics.Bitmap {
            val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
            // Filled, the middle kept: both eyes are cut the same, so the depth stays (owner: no borders).
            val k = maxOf(w.toFloat() / b.width, h.toFloat() / b.height); val dw = b.width * k; val dh = b.height * k
            android.graphics.Canvas(out).apply { drawColor(android.graphics.Color.BLACK)
                drawBitmap(b, null, android.graphics.RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)) }
            return out
        }
        // Upright ones stay upright at 480 × 640: a 3DS shows those too. Full size keeps the photo's own pixels in the
        // same shape, at most 3024 tall (taller didn't show on a 3DS) and 4032 wide.
        val up = left.height > left.width
        val k = if (!full) 1f else minOf(if (up) left.height / 640f else left.width / 640f, if (up) 3024f / 640f else 4032f / 640f).coerceAtLeast(1f)
        val w = ((if (up) CtrPhoto.H else CtrPhoto.W) * k).toInt() / 8 * 8; val h = ((if (up) CtrPhoto.W else CtrPhoto.H) * k).toInt() / 8 * 8
        val fl = fit(left, w, h); val fr = fit(right, w, h)
        // The previews stay small whatever the size: they go in the EXIF block, which has room for 64 KB.
        val tw = if (up) CtrPhoto.TH else CtrPhoto.TW; val th = if (up) CtrPhoto.TW else CtrPhoto.TH
        // The depth for the 3DS: the point set in GBCam (else the middle) put on the screen, measured at the 3DS's size.
        val sl = fit(fl, w / k.toInt().coerceAtLeast(1), h / k.toInt().coerceAtLeast(1)); val sr = fit(fr, sl.width, sl.height)
        val shift = Stereo.align(luma(sl), luma(sr), sl.width, sl.height, depth?.x, depth?.y).first
        return CtrPhoto.build(jpeg(fl, 92), jpeg(fr, 92), jpeg(fit(fl, tw, th), 80), jpeg(fit(fr, tw, th), 80),
            CtrPhoto.date(if (time > 0) time else System.currentTimeMillis()), sample, w, h)
            .also { o -> val d = CtrPhoto.forShift(shift, sl.height); CtrPhoto.setDepth(o.mpo, d); CtrPhoto.setDepth(o.jpg, d) }
    }
    /**
     * A 3D video made into what plays elsewhere ([StereoVideo]): side by side for VR (`_SBS_LR.mp4`), red / cyan (MP4,
     * lined up on the photo's depth) or a wiggle GIF; saved to Movies / Pictures GBCam/3D, or shared. Through [job],
     * so it has the busy line and bar and goes on with the screen off.
     */
    /** [at] / [atFrame]: the still point as the viewer shows it (saved or not). */
    fun exportVideo(f: StereoFile, layout: Stereo.Layout?, share: Boolean = false, at: androidx.compose.ui.geometry.Offset? = stereoDepth(f), atFrame: Int = stereoDepthFrame(f)) = viewModelScope.launch {
        val kind = layout
        if (busy != null) return@launch
        val b = stereoData(f) ?: run { sfx(Sfx.ERROR); message = "Can't read it. Is the SD card still in?"; return@launch }
        val a = StereoVideo.parse(b) ?: run { sfx(Sfx.ERROR); message = "Not a 3D video."; return@launch }
        val stem = f.name.substringBeforeLast('.')
        var made: Pair<java.io.File, String>? = null
        job(if (kind == null) "Making the GIF…" else "Making the video…") { runCatching { withContext(Dispatchers.Default) {
            // Lined up where the depth was set (else the middle), on the picture it was set on.
            val k = atFrame.coerceIn(0, maxOf(0, a.frames - 1))
            val dx = StereoVideo.frame(b, a, k, 0)?.let { lb -> StereoVideo.frame(b, a, k, 1)?.let { rb ->
                Stereo.align(luma(lb), luma(rb), lb.width, lb.height, at?.x, at?.y).first } } ?: 0
            val dir = Storage.shareDir(ctx)
            made = if (kind == null) java.io.File(dir, "$stem-wiggle.gif").also { it.writeBytes(StereoVideo.gif(b, a, dx, wiggleMs)) } to "image/gif"
                else java.io.File(dir, Stereo.fileName(kind, stem, glasses, "mp4")).also { StereoVideo.mp4(b, a, kind, glasses, dx, it, crossDots) { p -> progress = p } } to "video/mp4"
        } }.onFailure { sfx(Sfx.ERROR); message = "Couldn't make it." } }
        val (file, mime) = made ?: return@launch
        if (share) { shareFile = Storage.uriOf(ctx, file) to mime; return@launch }
        runCatching { withContext(Dispatchers.IO) { Storage.saveImage(ctx, file.readBytes(), file.name, mime, "3D") } }
            .onSuccess { sfx(Sfx.SAVED); message = "Saved to ${if (mime.startsWith("video")) "Movies" else "Pictures"}/GBCam/3D." }
            .onFailure { sfx(Sfx.ERROR); message = "Couldn't save it." }
    }
    /** A made file waiting for the share sheet (the screen opens it, then clears it). */
    var shareFile by mutableStateOf<Pair<Uri, String>?>(null)
    /** The two eyes of an MPO, decoded (left, right), or null with a message. */
    suspend fun stereoPair(f: StereoFile): Pair<android.graphics.Bitmap, android.graphics.Bitmap>? = withContext(Dispatchers.IO) {
        val bytes = stereoData(f) ?: run { withContext(Dispatchers.Main) { sfx(Sfx.ERROR); message = "Can't read it. Is the SD card still in?" }; return@withContext null }
        val pair = bytes?.let(Stereo::eyes)
        val l = pair?.first?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
        val r = pair?.second?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
        if (l == null || r == null || l.width != r.width || l.height != r.height) { withContext(Dispatchers.Main) { sfx(Sfx.ERROR); message = "Not a 3D photo." }; null } else l to r
    }
    /**
     * A 3D photo's file, held once read (a few at a time; a 3DS photo is 1–2 MB): like a cartridge read, an open photo
     * keeps working when the SD card comes out. Null when it can't be read.
     */
    private val stereoHeld = object : android.util.LruCache<String, ByteArray>(32 * 1024 * 1024) { override fun sizeOf(key: String, value: ByteArray) = value.size }
    /**
     * A 3D file's bytes, as everything reads it: viewer, tiles, exports, save, share, keep, the SD card. With **Swap**
     * on ([stereoSwapped]) its eyes come the other way round, so all of those follow ([swap] false: the file as it is).
     */
    suspend fun stereoData(f: StereoFile, hold: Boolean = true, swap: Boolean = true): ByteArray? {
        val turn = swap && !f.flat && stereoSwapped(f); val key = f.uri.toString() + if (turn) "|swap" else ""
        return stereoHeld.get(key) ?: withContext(Dispatchers.IO) {
            ((binFile(f) ?: cardCopy(f).takeIf { it.exists() })?.let { c -> runCatching { c.readBytes() }.getOrNull() }
                ?: runCatching { ctx.contentResolver.openInputStream(f.uri)!!.use { it.readBytes() } }.getOrNull())
                ?.let { if (turn) Stereo.swapped(it) ?: it else it }?.also { if (hold) stereoHeld.put(key, it) } }
    }

    // ----- The SD card read like the cartridge: once, every photo, with the same busy line and progress bar; kept here,
    // so its photos can still be looked at, kept, saved and shared once it's out -----
    private val cardDir get() = java.io.File(ctx.cacheDir, "card").apply { mkdirs() }
    private fun cardCopy(f: StereoFile) = java.io.File(cardDir,
        java.security.MessageDigest.getInstance("SHA-1").digest(f.uri.toString().toByteArray()).joinToString("") { "%02x".format(it) }.take(24) + "-" + f.size)
    /** The card's photos are shown from the last read: the card isn't there now. */
    var cardOut by mutableStateOf(false); private set
    /** Reads the photos not read yet; they come onto the grid one by one as they're in, each with the cartridge's landing pop. */
    /**
     * The card's photos coming in (keys: their uri), drawn by the shelf through [LiveThumb] with the load-in effect, as a
     * cartridge read's and an opened backup's are (owner: one system). Cleared once they've all landed.
     */
    val cardLanding = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()
    /** A card photo's load-in: the read's effect (a plain fade outside Retro mode); Package needs a read's package, so Fly in. */
    fun cardEffectFor(index: Int): LoadEffect = if (!gbMode) LoadEffect.SMOOTH else effectFor(index).let { if (it == LoadEffect.PARCEL) LoadEffect.FLY else it }
    /** One card read at a time: the auto-open, a tap on SD card and a second "card in" from the phone can all start one
     *  (two at once each added the card's photos: the same photo twice crashed the grid, owner's phone 0.4.10). */
    private val cardReading = kotlinx.coroutines.sync.Mutex()
    internal suspend fun readCardPhotos(found: List<StereoFile>) = cardReading.withLock { readCardPhotosNow(found.distinctBy { it.uri }) }
    private suspend fun readCardPhotosNow(found: List<StereoFile>) {
        val todo = found.filter { !cardCopy(it).exists() }
        // A card just opened or put in plays all its photos in; a look again only the new ones.
        val fresh = cardStereo.isEmpty()
        if ((todo.isEmpty() && !fresh) || busy != null) { cardStereo = found; return }
        readSeed = System.nanoTime()
        fun land(f: StereoFile) { cardLanding[f.uri.toString()] = true }
        val ready = found.filter { it !in todo }
        if (fresh) { cardStereo = emptyList()
            // Ones copied before: in one after another, quicker the more there are.
            val gap = (2400L / ready.size.coerceAtLeast(1)).coerceIn(30L, 90L)
            for (f in ready) { land(f); if (cardStereo.none { it.uri == f.uri }) cardStereo = cardStereo + f; kotlinx.coroutines.delay(gap) }
        } else cardStereo = ready
        if (todo.isEmpty()) { settleCard(); return }
        val bar = onProgress()
        try { job("Reading the SD card…") {
            todo.forEachIndexed { i, f ->
                val ok = withContext(Dispatchers.IO) { runCatching {
                    val part = java.io.File(cardDir, ".part")
                    ctx.contentResolver.openInputStream(f.uri)!!.use { s -> part.outputStream().use { s.copyTo(it) } }
                    part.renameTo(cardCopy(f))
                }.getOrDefault(false) }
                if (ok) { land(f); cardStereo = found.filter { cardCopy(it).exists() } }
                bar.update(i + 1, todo.size)
            }
        } } finally { cardStereo = found }
        settleCard()
    }
    private suspend fun settleCard() { kotlinx.coroutines.delay(loadFxWait + 400); cardLanding.clear() }
    /** A made 3D file to Pictures/GBCam/3D, with the save effect. */
    fun saveStereo(data: ByteArray, fileName: String, mime: String, what: String) =
        saveFile("Saved $what to Pictures/GBCam/3D.", SaveFx.Kind.PHOTO) { Storage.saveImage(ctx, data, fileName, mime, "3D") }
    suspend fun stereoShareUri(data: ByteArray, fileName: String): Uri? = forShare { Storage.uriOf(ctx, Storage.shareBytes(ctx, fileName, data)) }

    /** The folder (an SD card) picked once: kept, then searched. */
    fun useCard(tree: Uri) { useStereoTree(tree, open = false); scanCard(said = true) }

    /** Looks through the allowed folder (4 levels, a few thousand files at most) for 128 KB saves marked as LSDj's. */
    fun scanCard(said: Boolean = false) = viewModelScope.launch {
        val tree = cardTree ?: return@launch
        val found = withContext(Dispatchers.IO) {
            val r = ctx.contentResolver; val out = ArrayList<CardFile>(); var seen = 0; val roms = ArrayList<Uri>()
            fun walk(doc: String, path: String, depth: Int) {
                val kids = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, doc)
                val cols = arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE, android.provider.DocumentsContract.Document.COLUMN_SIZE)
                val dirs = ArrayList<Pair<String, String>>()
                runCatching { r.query(kids, cols, null, null, null) }.getOrNull()?.use { c ->
                    while (c.moveToNext() && seen < 4000) {
                        seen++
                        val id = c.getString(0); val name = c.getString(1) ?: continue
                        if (c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) { if (!name.startsWith(".")) dirs += id to name; continue }
                        val ext = name.substringAfterLast('.', "").lowercase(); val size = c.getLong(3)
                        if (ext == "gb" && size in 0x8000L..0x800000L) {
                            val u = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id)
                            val head = runCatching { r.openInputStream(u)!!.use { s -> ByteArray(0x150).also { b -> var o = 0; while (o < b.size) { val k = s.read(b, o, b.size - o); if (k < 0) break; o += k } } } }.getOrNull()
                            if (head != null && LsdjSave.isLsdj(String(head, 0x134, 11, Charsets.US_ASCII))) roms += u
                            continue
                        }
                        val kind = when {
                            ext == "lsdsng" || ext == "lsdprj" -> CardKind.SONG.takeIf { size > LsdjSave.NAME + 1 }
                            ext != "sav" && ext != "srm" -> null
                            size == LsdjSave.SIZE.toLong() -> CardKind.SAVE
                            size == LsdjSave.SONG.toLong() -> CardKind.WORKING
                            else -> null
                        } ?: continue
                        val u = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id)
                        // Saves are checked for LSDj's marks: "jk" in the header, "rb" in the song.
                        val ok = kind == CardKind.SONG || runCatching { r.openInputStream(u)!!.use { s -> s.readBytes() } }.getOrNull()?.let { b ->
                            if (kind == CardKind.SAVE) LsdjSave.looksLike(b) else LsdjSave.songLooksRight(b) } == true
                        if (ok) out += CardFile(if (path.isEmpty()) name else "$path/$name", u, kind)
                    }
                }
                if (depth < 4) dirs.forEach { (id, n) -> walk(id, if (path.isEmpty()) n else "$path/$n", depth + 1) }
            }
            runCatching { walk(android.provider.DocumentsContract.getTreeDocumentId(tree), "", 0) }
            cardRoms = roms
            out
        }
        cardSaves = found
        if (said) { if (found.isEmpty()) { sfx(Sfx.WARNING); message = "No LSDj saves there." } else sfx(Sfx.POP) }
    }

    /** One of the card's saves on the Songs page; changes go straight back to it. */
    fun openCardSave(u: Uri) = viewModelScope.launch {
        try { openSongsFile(u, withContext(Dispatchers.IO) { bytes(u) }) } catch (e: Exception) { sfx(Sfx.ERROR); message = "Couldn't open it. Is the card still in?" }
    }

    /** A one-song file on the card as a song: a 32 KB save is named after its file ("(SAV3)" → SAV3). */
    suspend fun cardSong(f: CardFile): LsdjSave.SongFile? = try {
        val b = withContext(Dispatchers.IO) { bytes(f.uri) }
        if (f.kind == CardKind.WORKING) {
            val stem = f.path.substringAfterLast('/').substringBeforeLast('.')
            LsdjSave.SongFile(String(LsdjSave.nameBytes(Regex("\\(([^)]+)\\)").findAll(stem).lastOrNull()?.groupValues?.get(1) ?: stem)).trimEnd('\u0000'), 0, b)
        } else LsdjSave.readFile(b)
    } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message ?: "Couldn't open it. Is the card still in?"; null }
    fun saveCardSong(f: CardFile) = viewModelScope.launch { cardSong(f)?.let { saveSong(it) } }
    /** Into the save that's open (cartridge, backup or the card's own save). */
    fun addCardSong(f: CardFile) = viewModelScope.launch { cardSong(f)?.let { addSongFiles(listOf(it)) } }

    // ----- playing songs -----
    /** The row playing ("slot:3", "working", "card:<uri>"), or null. */
    var playingSong by mutableStateOf<String?>(null); private set
    /** Set when Play needs the user's LSDj game file: the Songs page opens the picker. */
    var lsdjRomWanted by mutableStateOf(false)
    private var playJob: kotlinx.coroutines.Job? = null
    private var pendingPlay: Pair<String, LsdjSave.SongFile>? = null
    /** The user's own LSDj, kept in the app's files only (never shipped). */
    private val lsdjRomFile get() = java.io.File(ctx.filesDir, "lsdj.gb")
    /** LSDj game files found on the SD card. */
    var cardRoms by mutableStateOf<List<Uri>>(emptyList()); private set
    /** The card has LSDj on it: its game file or its saves and songs. */
    val cardHasLsdj: Boolean get() = cardRoms.isNotEmpty() || cardSaves.isNotEmpty()

    /** The newest LSDj there is: on the card (kept from then on) or kept from before. */
    private suspend fun lsdjRom(): ByteArray? = romHeld?.takeIf { it.first == cardRoms }?.second ?: withContext(Dispatchers.IO) {
        val on = cardRoms
        fun version(b: ByteArray) = String(b, 0x134, 11, Charsets.US_ASCII)
        val kept = lsdjRomFile.takeIf { it.exists() }?.readBytes()?.takeIf(LsdjPlayer::isLsdjRom)
        val card = cardRoms.mapNotNull { u -> runCatching { bytes(u) }.getOrNull()?.takeIf(LsdjPlayer::isLsdjRom) }.maxByOrNull(::version)
        if (card != null && (kept == null || version(card) > version(kept))) { lsdjRomFile.writeBytes(card); card } else kept
    }?.also { romHeld = cardRoms to it }
    /** The game file read last and the card's files it was picked from, so each Play doesn't read them all again. */
    private var romHeld: Pair<List<Uri>, ByteArray>? = null

    /** The user picked their LSDj game file: kept, then the song they wanted plays. */
    fun useLsdjRom(uri: Uri) = viewModelScope.launch {
        val b = runCatching { withContext(Dispatchers.IO) { bytes(uri) } }.getOrNull()
        if (b == null || !LsdjPlayer.isLsdjRom(b)) { sfx(Sfx.ERROR); message = "That isn't LSDj."; pendingPlay = null; return@launch }
        keepLsdjRom(b)
    }
    private suspend fun keepLsdjRom(b: ByteArray) {
        withContext(Dispatchers.IO) { lsdjRomFile.writeBytes(b) }; romHeld = null
        lsdjRomName = romTitle(b)
        if (!MenuPages.songs) { unlockSongs(); return }
        pendingPlay?.let { (k, f) -> pendingPlay = null; playSong(k, f) } ?: run { sfx(Sfx.SAVED); message = "LSDj added." }
    }

    /** The kept LSDj's title ("LSDj-v9.4.2"), or null when there's none. */
    var lsdjRomName by mutableStateOf<String?>(null); private set
    private fun romTitle(b: ByteArray) = String(b, 0x134, 15, Charsets.US_ASCII).trimEnd('\u0000', ' ').filter { it in ' '..'~' }
    init { viewModelScope.launch(Dispatchers.IO) { lsdjRomFile.takeIf { it.exists() }?.readBytes()?.takeIf(LsdjPlayer::isLsdjRom)?.let { lsdjRomName = romTitle(it) } } }
    fun forgetLsdjRom() { stopSong(); lsdjRomFile.delete(); romHeld = null; ctx.filesDir.listFiles { f -> f.name.startsWith("lsdj-new-") }?.forEach { it.delete() }; lsdjRomName = null; sfx(Sfx.CLOSE) }

    // What plays next: the page's list in order (saved songs, then the working one).
    private var playQueue: List<Pair<String, LsdjSave.SongFile>> = emptyList()
    var playingName by mutableStateOf(""); private set
    /** Seconds of the song played so far. */
    var playedSecs by mutableStateOf(0.0); private set
    val canSkip get() = playQueue.size > 1

    /** Next (+1) or previous (-1) song of the list; at the start of a song, previous plays it again. */
    fun skipSong(by: Int) {
        val i = playQueue.indexOfFirst { it.first == playingSong }; if (i < 0 || playQueue.isEmpty()) return
        sfx(Sfx.CLICK)
        val j = if (by < 0 && playedSecs > 3) i else Math.floorMod(i + by, playQueue.size)
        val (k, f) = playQueue[j]; stopSong(); playSong(k, f)
    }

    @Volatile private var songTrack: android.media.AudioTrack? = null

    /**
     * Plays [f] the way LSDj does (the user's LSDj on the built-in Game Boy), as it's made; again = stop. One job does
     * all of it, the game file's reading too, so [stopSong] always stops it, and it waits for the one before to be gone.
     */
    fun playSong(key: String, f: LsdjSave.SongFile, queue: List<Pair<String, LsdjSave.SongFile>>? = null) {
        if (queue != null) playQueue = queue
        if (playingSong == key) { stopSong(); return }
        val before = playJob; stopSong()
        playingSong = key; playingName = f.name.ifBlank { "(no name)" }; playedSecs = 0.0
        lateinit var me: kotlinx.coroutines.Job
        me = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            var ended = false
            try {
                before?.join()
                val rom = lsdjRom() ?: run { pendingPlay = key to f; message = "Pick your LSDj game file to play songs."; lsdjRomWanted = true; return@launch }
                withContext(Dispatchers.Default) {
                    val rate = 44100
                    val track = android.media.AudioTrack.Builder()
                        .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
                        .setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                            .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_STEREO).build())
                        .setTransferMode(android.media.AudioTrack.MODE_STREAM)
                        .setBufferSizeInBytes(rate * 4 / 2).build()
                    songTrack = track
                    try {
                        track.play()
                        // Writing waits while the buffer is full, so it plays in time however fast it's made.
                        lsdjPlayer(rom).stream(LsdjSave.empty(f.song).bytes, cancel = { !isActive }, hum = { songHum }) { pcm, t ->
                            track.write(pcm, 0, pcm.size); if (isActive) { recordChunk(pcm); playedSecs = (t - 0.5).coerceAtLeast(0.0) } }
                        kotlinx.coroutines.delay(500)
                    } finally { songTrack = null; runCatching { track.stop() }; track.release() }
                }
                ended = true
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { sfx(Sfx.ERROR); message = "Couldn't play ${f.name}."
            } finally { if (playJob === me) { playJob = null; playingSong = null } }
            // A song that played to its end goes on to the next one.
            if (ended && playJob == null) {
                val i = playQueue.indexOfFirst { it.first == key }
                if (i >= 0 && i + 1 < playQueue.size) { val (k, nf) = playQueue[i + 1]; playSong(k, nf) }
            }
        }
        playJob = me; me.start()
    }

    /** Stops what's playing at once, or what was about to. */
    fun stopSong() { playJob?.cancel(); playJob = null; playingSong = null; songTrack?.let { runCatching { it.pause(); it.flush() } } }

    /** How far making an audio file is (0..1), or null when none is being made. */
    var audioProgress by mutableStateOf<Float?>(null); private set
    private var audioJob: kotlinx.coroutines.Job? = null

    /**
     * [f] as an audio file (M4A, or WAV with [wav]): played on the built-in Game Boy until it ends (3 s of silence) or for
     * [seconds] at most, the cut faded out. Saved to Download/GBCam/LSDj, or handed to [onShare].
     */
    /** [f] as audio: once round ([seconds] 0: a looping song stops where it starts over; 10 minutes at most), or for [seconds]. */
    fun songAudio(f: LsdjSave.SongFile, wav: Boolean, seconds: Int, onShare: ((Uri) -> Unit)? = null) {
        if (audioJob?.isActive == true) return
        audioJob = viewModelScope.launch {
            val rom = lsdjRom() ?: run { message = "Pick your LSDj game file first."; lsdjRomWanted = true; return@launch }
            audioProgress = 0f
            try {
                val pcm = withContext(Dispatchers.Default) {
                    val p = lsdjPlayer(rom)
                    val once = seconds <= 0; val max = if (once) 600 else seconds
                    p.render(LsdjSave.empty(f.song).bytes, maxSeconds = max, hum = songHum, onePass = once,
                        progress = { audioProgress = it * if (wav) 1f else 0.8f }, cancel = { !isActive })
                        .also { if (it.size / 2 >= (max - 0.5) * p.rate) SongAudio.fadeOut(it, p.rate) }  // cut at the limit
                }
                deliverAudio(pcm, f.name.ifBlank { "song" }, wav, 0.8f, onShare)
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) { sfx(Sfx.ERROR); message = "Couldn't make ${f.name}." }
            } finally { audioProgress = null }
        }
    }

    fun cancelSongAudio() { audioJob?.cancel(); audioJob = null; audioProgress = null }

    /** [pcm] (stereo, 44.1 kHz) as `<stem>.m4a` / `.wav`: shared through [onShare], else saved to Download/GBCam/LSDj. */
    private suspend fun deliverAudio(pcm: ShortArray, stem: String, wav: Boolean, from: Float, onShare: ((Uri) -> Unit)?) {
        val rate = 44100; val name = "$stem.${if (wav) "wav" else "m4a"}"
        val data: ByteArray = withContext(Dispatchers.Default) {
            if (wav) GbApu.wav(pcm, rate)
            else java.io.File(ctx.cacheDir, "song.m4a").let { out -> SongAudio.m4a(pcm, rate, out) { audioProgress = from + it * (1 - from) }; out.readBytes().also { out.delete() } }
        }
        if (onShare != null) {
            val u = withContext(Dispatchers.IO) { Storage.uriOf(ctx, Storage.shareBytes(ctx, name, data)) }
            onShare(u)
        } else {
            withContext(Dispatchers.IO) { Storage.saveDownload(ctx, data, name, "LSDj", if (wav) "audio/x-wav" else "audio/mp4") }
            sfx(Sfx.SAVED); message = "Saved $name to Download/GBCam/LSDj."
        }
    }

    // ----- recording what plays -----
    /** Recording what's heard (songs, skips, hum) while it plays. */
    var recording by mutableStateOf(false); private set
    var recordedSecs by mutableStateOf(0.0); private set
    private val takeParts = ArrayList<ShortArray>()
    /** A finished recording waiting to be shared or saved, as stereo samples. */
    var take by mutableStateOf<ShortArray?>(null); private set

    fun toggleRecord() {
        if (!recording) { synchronized(takeParts) { takeParts.clear() }; recordedSecs = 0.0; recording = true; sfx(Sfx.CLICK); return }
        recording = false; sfx(Sfx.CLOSE)
        val parts = synchronized(takeParts) { takeParts.toList().also { takeParts.clear() } }
        val all = ShortArray(parts.sumOf { it.size }); var o = 0; parts.forEach { it.copyInto(all, o); o += it.size }
        if (all.isNotEmpty()) take = all
    }
    private fun recordChunk(pcm: ShortArray) {
        if (!recording) return
        synchronized(takeParts) { takeParts += pcm.copyOf() }; recordedSecs += pcm.size / 2 / 44100.0
    }
    fun dropTake() { take = null }

    fun keepTake(wav: Boolean, onShare: ((Uri) -> Unit)? = null) {
        val pcm = take ?: return
        if (audioJob?.isActive == true) return
        audioJob = viewModelScope.launch {
            audioProgress = 0f
            try { deliverAudio(pcm, "LSDj ${Storage.stamp()}", wav, 0f, onShare); take = null }
            catch (e: Exception) { if (e !is kotlinx.coroutines.CancellationException) { sfx(Sfx.ERROR); message = "Couldn't make the recording." } }
            finally { audioProgress = null }
        }
    }

    /** The Game Boy's own hum under songs played (off by default), heard at once. */
    var songHum by mutableStateOf(prefs.getBoolean("songHum", false)); private set
    fun toggleSongHum() {
        songHum = !songHum; prefs.edit().putBoolean("songHum", songHum).apply()
    }

    private fun noCamera(e: Exception) = e.message?.let { "No cartridge found" in it || "Can't read this cartridge" in it || "Flash cart with an SD card" in it || "isn't a Game Boy Camera" in it } == true

    // ----- settings -----
    fun selectPalette(i: Int) {
        if (palettes[i].name.isGame && !paletteName.isGame) { paletteBefore = paletteName; prefs.edit().putString("paletteBefore", paletteName).apply() }
        paletteName = palettes[i].name; prefs.edit().putString("paletteName", paletteName).apply()
    }
    /** Picked on a page: the new colours run down the screen. */
    fun washPalette(i: Int) {
        if (palettes[i].name == palette.name) { selectPalette(i); return }
        pageTurn?.swap(); pageSwap?.swap()
        if (extrasOn) pageTurn = PageTurn(PageLook.WIPE, forward = true, down = true) { selectPalette(i) } else selectPalette(i)
    }
    /** In and out of the settings' own pages. */
    fun openSettings(name: String?) {
        // The Player has no page turn to hear: leaving a Settings page sounds like closing it.
        if (name == null && settingsPage != null && playerLook) sfx(Sfx.CLOSE)
        if (name != settingsPage) turnPage(forward = name != null, menu = false) { settingsPage = name } }
    fun setCustomColor(slot: Int, rgb: Int) {
        // Editing starts from the colours on screen, so changing one colour of a built-in palette keeps the other three.
        val base = if (palette.name == customPalette.name) customPalette.colors else palette.colors
        customPalette = customPalette.copy(colors = base.toMutableList().also { it[slot] = rgb })
        prefs.edit().putString("custom", customPalette.colors.joinToString(",")).apply()
        selectPalette(palettes.size - 1)
    }
    fun updateScale(s: Int) { scale = s.coerceIn(1, 10); prefs.edit().putInt("scale", scale).apply() }
    fun updateFrame(f: FrameMode) { if (f == FrameMode.CUSTOM && around != 0L && tall(myPick)) pickAround(0L); frame = f; prefs.edit().putString("frame", f.name).apply() }
    /**
     * GB mode: the Game Boy colours, the chiptune sounds and the start-up intro, all in one switch. Off, GBCam
     * looks like a plain app and opens with just the system splash. (It used to be two switches: either one on
     * turns it on.)
     */
    var gbMode by mutableStateOf(prefs.getBoolean("gbMode", prefs.getBoolean("gbTheme", false) || prefs.getBoolean("sounds", false))); private set
    val gbTheme get() = gbMode
    /** GB mode is being switched with the block transition (ModeSwitchOverlay calls [toggleGbMode] halfway). */
    var modeSwitching by mutableStateOf(false)
    fun switchGbMode() { if (!modeSwitching) modeSwitching = true }
    /** The switch wave's ticks and landing: heard whenever GB sounds are on, going in or out of GB mode. */
    fun switchTick(level: Float) { if (gbSounds) fx.charge(0.15f + 0.8f * level) }
    fun switchLanded() {
        if (gbSounds) fx.play(Sfx.LAND); if (haptics) buzz.play(Sfx.LAND)
    }
    /** Sounds in GB mode (on by default); off keeps the look and the intro but mutes taps, loading and the chimes. */
    var gbSounds by mutableStateOf(prefs.getBoolean("gbSounds", true)); private set
    fun toggleGbSounds() { gbSounds = !gbSounds; prefs.edit().putBoolean("gbSounds", gbSounds).apply(); if (sounds) fx.play(Sfx.SAVED) }
    val sounds get() = gbMode && gbSounds && audible()
    /** Play GB sounds even with the phone on silent or vibrate (off: they follow the phone). */
    var soundsInSilent by mutableStateOf(prefs.getBoolean("soundsInSilent", false)); private set
    fun toggleSoundsInSilent() { soundsInSilent = !soundsInSilent; prefs.edit().putBoolean("soundsInSilent", soundsInSilent).apply() }
    private val audio by lazy { ctx.getSystemService(android.media.AudioManager::class.java) }
    private val power by lazy { ctx.getSystemService(android.os.PowerManager::class.java) }
    private val keyguard by lazy { ctx.getSystemService(android.app.KeyguardManager::class.java) }
    /** Never with the screen off or locked; on silent or vibrate only if [soundsInSilent]. */
    private fun audible(): Boolean {
        if (power?.isInteractive == false || keyguard?.isKeyguardLocked == true) return false
        return soundsInSilent || audio?.ringerMode == android.media.AudioManager.RINGER_MODE_NORMAL
    }
    /** GB mode's screen grid over the whole app (on by default). */
    var gbGrid by mutableStateOf(prefs.getBoolean("gbGrid", true)); private set
    /** The Player look's CRT (its own setting: the Game Boy looks' grid stays as it is). */
    var tvScreen by mutableStateOf(TvScreen.entries.getOrNull(prefs.getInt("tvScreen", TvScreen.PHOSPHOR.ordinal)) ?: TvScreen.PHOSPHOR); private set
    fun pickTvScreen(s: TvScreen) { tvScreen = s; prefs.edit().putInt("tvScreen", s.ordinal).apply(); sfx(Sfx.CLICK) }
    fun toggleGbGrid() { gbGrid = !gbGrid; prefs.edit().putBoolean("gbGrid", gbGrid).apply(); sfx(Sfx.CLICK) }
    private val fx = SoundFx().also { it.gbChannels = prefs.getBoolean("gbChannels", false) }
    /** One sound per Game Boy channel, a new one cutting off the last (see [SoundFx.gbChannels]). */
    var gbChannels by mutableStateOf(prefs.getBoolean("gbChannels", false)); private set
    fun toggleGbChannels() { gbChannels = !gbChannels; fx.gbChannels = gbChannels; prefs.edit().putBoolean("gbChannels", gbChannels).apply() }
    /** Switches the look (the home-screen icon follows once things are quiet). */
    fun toggleGbMode() { gbMode = !gbMode; prefs.edit().putBoolean("gbMode", gbMode).apply() }
    /** Which Settings page is open (by name), kept here so switching GB mode doesn't send you back to the list. */
    var settingsPage by mutableStateOf<String?>(null)
    /** The menu button and the menu on the right (default) or the left, the same in both looks. */
    var menuRight by mutableStateOf(prefs.getBoolean("menuRight", true)); private set
    fun toggleMenuSide() { menuRight = !menuRight; prefs.edit().putBoolean("menuRight", menuRight).apply(); sfx(Sfx.CLICK) }
    /** Whether the Retro mode intro plays (the theme's console's); plain mode has its own splash, [plainIntro]. */
    var introWanted by mutableStateOf(prefs.getBoolean("introOn", prefs.getString("intro", null) != IntroStyle.OFF.name)); private set
    fun toggleIntro() { introWanted = !introWanted; prefs.edit().putBoolean("introOn", introWanted).apply(); sfx(Sfx.CLICK) }
    /** The intro that plays: the theme's console, or Off. */
    val introStyle get() = if (introWanted) theme else IntroStyle.OFF
    var introText by mutableStateOf(prefs.getString("introText", null) ?: "GBCam"); private set
    /** When the showing intro started (uptime ms), or null: set at a cold start, or when played from Settings. */
    var introStartedAt by mutableStateOf<Long?>(null)
    /** Intro in the picked palette's colours instead of the console's own. */
    var introPalette by mutableStateOf(prefs.getBoolean("introPalette", false)); private set
    fun toggleIntroPalette() { introPalette = !introPalette; prefs.edit().putBoolean("introPalette", introPalette).apply() }
    fun playIntro() { introStartedAt = android.os.SystemClock.uptimeMillis() }
    /** Plays instead of the picked intro, once (a new one unlocked). */
    var introOnce by mutableStateOf<IntroStyle?>(null)
    /**
     * The consoles unlocked by what was loaded: reading a camera (Game Boy), a Color or Advance game's file, a Super
     * Game Boy border, a Player disc. Each brings its intro and theme; nothing unlocked = no Retro mode switch yet.
     */
    var unlocked by mutableStateOf(loadUnlocked()); private set
    private fun loadUnlocked(): Set<IntroStyle> {
        prefs.getStringSet("unlocked", null)?.let { s -> return s.mapNotNull { n -> IntroStyle.entries.firstOrNull { it.name == n } }.toSet() }
        // From before unlocking: what GB mode had, and the borders already kept.
        val had = (if (gbMode) setOf(IntroStyle.DMG, IntroStyle.GBC, IntroStyle.GBA) else emptySet()) +
            (if (kept.any { it.around && !it.player && !it.own }) setOf(IntroStyle.SGB) else emptySet()) +
            (if (kept.any { it.player && !it.own }) setOf(IntroStyle.GBP) else emptySet())
        prefs.edit().putStringSet("unlocked", had.map { it.name }.toSet()).apply()
        return had
    }
    /** Whether Settings shows the Retro mode switch. */
    val retroShown get() = gbMode || unlocked.isNotEmpty()
    /**
     * The console the app looks like: its colours on the bar, menu and picked bar (Retro mode) or as the accents (plain),
     * and its intro. Game Boy = the palette.
     */
    var theme by mutableStateOf(IntroStyle.entries.firstOrNull { it.name == prefs.getString("theme", null) }
        ?: (if (prefs.getBoolean("superColors", false)) IntroStyle.entries.firstOrNull { it != IntroStyle.OFF && it.name == prefs.getString("intro", null) } else null)
        ?: IntroStyle.DMG); private set
    /** The 3DS theme light or dark: as the phone, or picked. */
    var ctrDark by mutableStateOf(CtrDark.entries.firstOrNull { it.name == prefs.getString("ctrDark", null) } ?: CtrDark.AUTO); private set
    /** The Player look's photo blocks with a closed glass front ([PlayerLook.closedFront]). */
    var glassFront by mutableStateOf(prefs.getBoolean("glassFront", false).also { PlayerLook.closedFront = it }); private set
    fun pickGlassFront(on: Boolean) { glassFront = on; PlayerLook.closedFront = on; prefs.edit().putBoolean("glassFront", on).apply(); sfx(Sfx.CLICK) }
    fun pickCtrDark(d: CtrDark) { ctrDark = d; prefs.edit().putString("ctrDark", d.name).apply(); sfx(Sfx.CLICK) }
    // ----- menu music (Player theme) -----
    /** The Player theme's menu music (off by default). */
    var menuMusic by mutableStateOf(prefs.getBoolean("menuMusic", true)); private set
    fun toggleMenuMusic() { menuMusic = !menuMusic; prefs.edit().putBoolean("menuMusic", menuMusic).apply(); sfx(Sfx.CLICK) }
    /** When LSDj last did something (a song playing, recording, making audio, the Songs page opened). */
    @Volatile private var lsdjAt = 0L
    fun lsdjTouched() { lsdjAt = android.os.SystemClock.uptimeMillis() }
    /** The page on screen (for the 3DS music's mix). */
    var shownPage by mutableStateOf(Page.ALBUM)
    /** The 3D camera: counting down (1) or sliding (2), else 0 (for the 3DS music). */
    var stereoShot by mutableIntStateOf(0)
    /** When the app began building itself up after the 3DS intro ([LocalBuild]), and the ms since (-1 = not building). */
    var buildAt by mutableStateOf<Long?>(null)
    var buildT by androidx.compose.runtime.mutableLongStateOf(-1L)
    /** The dock's tiles: the menu and a tile a page. */
    private val buildTiles get() = 1 + MenuPages.shown.size
    /** Makes the build-up's sound while the intro still plays. */
    fun readyBuild() { val n = buildTiles; if (sounds) viewModelScope.launch(Dispatchers.Default) { fx.readyBuild(n) } }
    /** Nothing of the app yet, only its empty page: while the intro goes. */
    fun holdBuild() { buildPageOnly = false; buildT = 0L; buildAt = null }
    /** A page change: the page's parts bounce in, the dock stays as it is. */
    var buildPageOnly by mutableStateOf(false); private set
    /** A page of the 3DS look on its way out: what comes after it, and how far it is (MainActivity runs it). */
    var pageLeaving by mutableStateOf<(() -> Unit)?>(null); private set
    val pageOut = androidx.compose.runtime.mutableFloatStateOf(0f)
    /** It's gone: the next page, its parts bouncing in as in the build-up (without its sounds or the dock). */
    fun pageLeft() { val next = pageLeaving ?: return; pageLeaving = null; buildPageOnly = true; next(); pageOut.floatValue = 0f
        buildT = BuildTimes.PAGE.toLong(); buildAt = android.os.SystemClock.uptimeMillis() - BuildTimes.PAGE.toLong() }
    /** The app builds itself up from now, drawn and heard on one clock. */
    fun startBuild() { buildPageOnly = false; val at = android.os.SystemClock.uptimeMillis(); buildT = 0L; buildAt = at; val n = buildTiles
        if (sounds) viewModelScope.launch(Dispatchers.Default) { fx.playBuild(n) { android.os.SystemClock.uptimeMillis() - at } }
        if (haptics) buzz.build(n) }
    /** How many finished pictures are shown full size ([ShowingPicture]): the 3DS music then plays every part. */
    var showingPicture by mutableIntStateOf(0)
    /** The print view is open: one step further than a picture shown, the whole band. */
    var showingPrint by mutableIntStateOf(0)
    /** What the 3DS music plays now: a tune and the parts in it (see [CtrMusic]). */
    private fun ctrMix(): Pair<CtrMusic.Tune, Set<CtrMusic.Part>> {
        // A finished picture shown, or a colour picture coming together: the whole band, so it feels done.
        val tune = if (shownPage == Page.CAMERA) CtrMusic.Tune.CAMERA else CtrMusic.Tune.HOME
        // Gallery → a picture opened → its print view: each step brings more of the band (owner), so the print view
        // has the drums on top of what the open picture plays.
        if ((showingPrint > 0 || combining != null) && stereoShot == 0) return tune to CtrMusic.Part.entries.toSet()
        if (showingPicture > 0 && stereoShot == 0) return tune to (CtrMusic.Part.entries.toSet() - CtrMusic.Part.DRUMS)
        // Long jobs get the busy tune; a shot being stored on the Camera page doesn't (it would jump to a full sound).
        if (busy != null || (saving != null && shownPage != Page.CAMERA)) return CtrMusic.Tune.BUSY to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD, CtrMusic.Part.BEAT)
        val drums = if (stereoShot == 2) setOf(CtrMusic.Part.BEAT, CtrMusic.Part.DRUMS) else emptySet()
        if (shownPage == Page.CAMERA) {
            // Shooting R, G and B: just the drums the whole way, the finished picture brings the rest (owner). The 3D
            // countdown bass and melody, its slide the drums.
            val built = when {
                stereoShot > 0 -> setOf(CtrMusic.Part.BASS, CtrMusic.Part.LEAD)
                liveColorMode -> setOf(CtrMusic.Part.DRUMS)
                else -> emptySet()
            } + (if (liveRunning || phoneOn || camera3d) setOf(CtrMusic.Part.BEAT) else emptySet())  // the camera running: the beat starts
            return CtrMusic.Tune.CAMERA to (setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP) + built + drums)
        }
        // Settings has a quiet tune of its own, as on the console (owner).
        if (shownPage == Page.SETTINGS) return CtrMusic.Tune.CALM to setOf(CtrMusic.Part.KEYS, CtrMusic.Part.ARP, CtrMusic.Part.LEAD)
        return CtrMusic.Tune.HOME to (when (shownPage) {
            Page.FRAMES -> setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.ARP)
            Page.STEREO -> setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.ARP)
            Page.LIBRARY -> setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD, CtrMusic.Part.ARP)
            else -> setOf(CtrMusic.Part.KEYS, CtrMusic.Part.BASS, CtrMusic.Part.LEAD)
        } + drums)
    }
    private val musicTheme get() = theme == IntroStyle.GBP || theme == IntroStyle.CTR
    private val musicWanted get() = menuMusic && sounds && musicTheme && CartService.onScreen && lsdjMachine == null &&
        android.os.SystemClock.uptimeMillis() - lsdjAt > MUSIC_BACK_MS
    init {
        // One loop: renders the music the first time it's wanted, fades out quickly when it isn't, back in slowly.
        viewModelScope.launch(Dispatchers.Default) {
            var pcm: ShortArray? = null; var track: android.media.AudioTrack? = null; var pos = 0; var gain = 0.0
            val ctr = ctrMusic; val mixed = ShortArray(MenuMusic.RATE / 10 * 2); var ctrOn = false
            val chunk = MenuMusic.RATE / 10 * 2; val buf = ShortArray(chunk)
            try {
                while (isActive) {
                    if (playingSong != null || recording || audioProgress != null) lsdjTouched()
                    val want = musicWanted
                    if (!want && gain <= 0.0) ctr.reset()
                    if (!want && gain <= 0.0) { if (track?.playState == android.media.AudioTrack.PLAYSTATE_PLAYING) track.pause(); kotlinx.coroutines.delay(250); continue }
                    // The 3DS theme's own music, mixed as it goes. Switching between the two themes fades one out
                    // (wantNow false) and only then starts the other.
                    if (want && gain <= 0.0) ctrOn = theme == IntroStyle.CTR
                    val wantNow = want && ctrOn == (theme == IntroStyle.CTR)
                    val p = if (ctrOn) mixed.also { ctrMix().let { (t, parts) -> ctr.fill(it, t, parts) } } else pcm ?: MenuMusic.render().also { pcm = it }
                    val t = track ?: android.media.AudioTrack.Builder()
                        .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_GAME).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
                        .setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(MenuMusic.RATE)
                            .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_STEREO).build())
                        .setTransferMode(android.media.AudioTrack.MODE_STREAM).setBufferSizeInBytes(chunk * 2 * 3).build().also { track = it }
                    if (t.playState != android.media.AudioTrack.PLAYSTATE_PLAYING) t.play()
                    // Out in 1.5 s, in over 8 s; quiet under the app (0.7 at most).
                    val step = if (wantNow) 0.1 / (if (ctrOn) 3 else 8) else -0.1 / 1.5
                    for (i in 0 until chunk / 2) {
                        gain = (gain + step / (chunk / 2)).coerceIn(0.0, 1.0)
                        val g = 0.7 * gain * gain
                        val at = if (ctrOn) 2 * i else pos
                        for (k in 0..1) buf[2 * i + k] = (p[at + k] * g).toInt().toShort()
                        if (!ctrOn) pos = (pos + 2) % p.size
                    }
                    t.write(buf, 0, chunk)
                }
            } finally { track?.release() }
        }
    }

    fun pickTheme(t: IntroStyle) { theme = t; fx.era = t; prefs.edit().putString("theme", t.name).apply(); sfx(Sfx.CLICK) }
    // The sounds are in the theme's console's voice (SoundFx.era), however the theme changed.
    init { viewModelScope.launch { androidx.compose.runtime.snapshotFlow { theme }.collect { fx.era = it } } }
    /** The Settings row pointed out after an unlock ("retro", "theme"), or null. */
    var spotlight by mutableStateOf<String?>(null)
    private val unlocking = kotlinx.coroutines.sync.Mutex()
    /**
     * [g] unlocked: the very first turns Retro mode on. Each one plays its intro, becomes the theme (and so the intro), and
     * Settings opens on Look with the row pointed out, so it's clear where to change it back. One at a time.
     */
    fun unlock(g: IntroStyle) = viewModelScope.launch(Dispatchers.Main) {
        if (g in unlocked || g == IntroStyle.OFF) return@launch
        val first = unlocked.isEmpty()
        unlocked = unlocked + g; prefs.edit().putStringSet("unlocked", unlocked.map { it.name }.toSet()).apply()
        unlocking.withLock {
            while (busy != null || live != null || cartBusy || saving != null || modeSwitching) kotlinx.coroutines.delay(100)
            if (first && !gbMode) { switchGbMode(); kotlinx.coroutines.delay(100); while (modeSwitching) kotlinx.coroutines.delay(50) }
            theme = g; prefs.edit().putString("theme", g.name).apply()
            if (gbMode) {
                introOnce = g; playIntro(); kotlinx.coroutines.delay(50)
                while (introStartedAt != null) kotlinx.coroutines.delay(100)
                introOnce = null
            }
            // Home → Settings → Look, each turn seen.
            wantPage = Page.SETTINGS
            suspend fun settle() { for (n in 0 until 30) { kotlinx.coroutines.delay(50); if (wantPage == null && pageTurn == null && pageSwap == null) break } }
            settle(); kotlinx.coroutines.delay(250)
            if (settingsPage != "LOOK") { openSettings("LOOK"); settle() }
            kotlinx.coroutines.delay(300)
            spotlight = if (first) "retro" else "theme"
            if (theme == IntroStyle.CTR && menuMusic) ctrMusic.cue(CtrMusic.Cue.FANFARE)
            message = if (first) "Retro mode is on. Switch it off here." else "New: ${g.label} intro and theme."
            kotlinx.coroutines.delay(3200); spotlight = null
        }
    }
    /** The short plain splash when GB mode is off (on by default). */
    var plainIntro by mutableStateOf(prefs.getBoolean("plainIntro", true)); private set
    fun togglePlainIntro() { plainIntro = !plainIntro; prefs.edit().putBoolean("plainIntro", plainIntro).apply() }
    /** Whether an intro plays at a cold start. */
    val introOn get() = if (gbMode) introStyle != IntroStyle.OFF else plainIntro
    /** How high up it plays: the middle of the phone, or up where a Game Boy's screen is. */
    var introPlace by mutableStateOf(IntroPlace.entries.getOrNull(prefs.getInt("introPlace", 0)) ?: IntroPlace.MIDDLE); private set
    fun pickIntroPlace(p: IntroPlace) { introPlace = p; prefs.edit().putInt("introPlace", p.ordinal).apply(); playIntro() }
    var introSub by mutableStateOf(prefs.getString("introSub", null) ?: "vibribbonee"); private set
    fun updateIntroSub(t: String) { introSub = t.take(24); prefs.edit().putString("introSub", introSub).apply() }
    fun updateIntroText(t: String) { introText = t.take(16); prefs.edit().putString("introText", introText).apply() }
    var haptics by mutableStateOf(prefs.getBoolean("haptics", false)); private set
    private val buzz by lazy { Haptics(ctx) }
    /** The effects of the look on screen ([LookFx]): what plays where nothing else is picked. */
    internal val lookFx: LookFx get() = LookFx.of(introOnce ?: theme)
    internal val loadFx = FxPick(prefs, "loadEffect", LoadEffect.entries, { it.fits(playerLook, ctrLook) }) { lookFx.load }
    /** The playful effects are part of GB mode; outside it photos simply fade in. */
    val loadEffect: LoadEffect get() = if (!gbMode) LoadEffect.SMOOTH else loadFx.now
    /** Changes with every read, so "Random per read" picks a new effect each time and "per photo" a new mix. */
    var readSeed by mutableStateOf(System.nanoTime()); private set
    /** The effect photo [index] plays in with. */
    fun effectFor(index: Int): LoadEffect {
        val all = LoadEffect.playableFor(playerLook, ctrLook)
        val e = playing
        return when (e) {
            LoadEffect.RANDOM_READ -> all[java.util.Random(readSeed).nextInt(all.size)]
            LoadEffect.RANDOM_PHOTO -> (all - LoadEffect.PARCEL).let { it[java.util.Random(readSeed * 31 + index * 7919L).nextInt(it.size)] }
            else -> e
        }
    }
    /** The effect of what's loading now: a backup being opened can have its own ([backupEffect]). */
    private var loadingBackup: LoadEffect? = null
    /** Where an opened backup's photos come out of (the button that opened it, in root pixels); null = the port. */
    var openFrom: androidx.compose.ui.geometry.Offset? = null
    /** Where they come out of now: the button while a backup plays in. */
    val loadFrom get() = openFrom?.takeIf { loadingBackup != null }
    private val playing get() = loadingBackup ?: loadEffect
    /** This read comes in a package. */
    val parcelRead get() = gbMode && playing != LoadEffect.RANDOM_PHOTO && effectFor(0) == LoadEffect.PARCEL
    /** The last photos finish their entrance before the album takes over. */
    private suspend fun settleIn() {
        kotlinx.coroutines.delay(if (parcelRead) 200 else loadFxWait + 150)
        if (parcelRead) kotlinx.coroutines.withTimeoutOrNull(9000) { while (Parcel.busy) kotlinx.coroutines.delay(50) }
    }
    /** How long the album waits for the photos' entrances before it takes over (the longest effect that can play). */
    private val loadFxWait get() = if (!gbMode) LOAD_FX_MS else if (playing.random) FlyIn.MS else loadFxMs(playing)

    /** Opening a backup (GB mode): -1 the same effect as reads, -2 none (all at once), else a [LoadEffect] ordinal. */
    var backupEffect by mutableIntStateOf(prefs.getInt("backupEffect", -1)); private set
    /** [backupEffect] in this look: one that doesn't fit it is "Same". */
    val backupEffectNow: Int get() = backupEffect.takeIf { n -> n < 0 || LoadEffect.entries.getOrNull(n)?.fits(playerLook, ctrLook) == true } ?: -1
    fun pickBackupEffect(n: Int) { backupEffect = n; prefs.edit().putInt("backupEffect", n).apply(); sfx(Sfx.POP) }
    fun pickLoadEffect(e: LoadEffect?) { loadFx.set(e); sfx(Sfx.POP) }
    /** Every effect with a pick of its own, and all of them back to the look's ([LookFx]). */
    private val fxPicks get() = listOf(loadFx, plugFx, sendFx, bundleFx, combineFx, saveFx, deleteFx, eraseFx, reviveFx, pageFx, hitFx)
    val fxPicked: Boolean get() = fxPicks.any { it.custom }
    /** Counts them being put back, so the lists in Settings open at their start again. */
    var fxCleared by mutableIntStateOf(0); private set
    fun clearFxPicks() { fxPicks.forEach { it.set(null) }; fxCleared++; sfx(Sfx.POP) }

    /** While reading: the album filling up as photos come off the cart (by album index). */
    class LiveRead(val count: Int) { val photos = androidx.compose.runtime.mutableStateMapOf<Int, CameraSave.Photo>() }
    var live by mutableStateOf<LiveRead?>(null)

    private var lastLoadSound = 0L
    /** A read nobody tapped for (plugged in, app opened): photos come in silently, one chime when it's all done. */
    private var quietLoad = false
    /** Sounds of the load-in effects. Ticks and thunks are spaced out so several photos at once don't turn to noise. */
    fun loadSound(s: Sfx?, level: Float = 0f) {
        if (quietLoad) return
        val now = android.os.SystemClock.uptimeMillis()
        if (s != Sfx.POP) { if (now - lastLoadSound < 40) return; lastLoadSound = now }
        if (s == null) { if (sounds) fx.charge(0.15f + 0.7f * level); if (haptics) buzz.charge(0.1f + 0.3f * level) } else sfx(s)
    }

    var fastReads by mutableStateOf(prefs.getBoolean("fastReads", true).also { GbxCart.fastReads = it }); private set
    fun toggleFastReads() { fastReads = !fastReads; GbxCart.fastReads = fastReads; GbxCart.fastReadsFailed = false; prefs.edit().putBoolean("fastReads", fastReads).apply() }
    fun toggleHaptics() { haptics = !haptics; prefs.edit().putBoolean("haptics", haptics).apply(); if (haptics) buzz.play(Sfx.SAVED) }
    /** Plays the sound and the matching buzz, each if switched on. */
    private var lastSfx: Sfx? = null; private var lastSfxAt = 0L
    /** One sound per window: OPEN / CLOSE asked twice within a moment (a Cancel and its window closing) play once. */
    fun sfx(s: Sfx) {
        val now = android.os.SystemClock.uptimeMillis()
        if ((s == Sfx.OPEN || s == Sfx.CLOSE) && s == lastSfx && now - lastSfxAt < 90) return
        lastSfx = s; lastSfxAt = now
        heard?.invoke(s)
        if (sounds) fx.play(s); if (haptics) buzz.play(s)
        // The 3DS music answers on the beat: photos coming in climb a scale, things done get a fill, unlocks a fanfare.
        if (theme == IntroStyle.CTR && menuMusic) when (s) {
            Sfx.POP -> ctrMusic.cue(CtrMusic.Cue.NOTE)
            Sfx.SAVED, Sfx.PRINT -> ctrMusic.cue(CtrMusic.Cue.FILL)
            Sfx.HEAVENLY -> ctrMusic.cue(CtrMusic.Cue.FANFARE)
            Sfx.DELETED, Sfx.EXPLODE -> ctrMusic.cue(CtrMusic.Cue.DROP)
            Sfx.SHUTTER -> ctrMusic.cue(CtrMusic.Cue.SNAP)
            else -> {}
        }
    }
    /** A mosaic or a fade, heard step by step as it's drawn, in the theme's own voice. */
    fun turnSound(turn: PageTurn) { if (sounds) fx.turn(turn.look == PageLook.MOSAIC, turn.steps, turn.look.ms.toInt()) }
    init { UiSfx.play = { sfx(it) } }
    /** Every sound asked for, sounds on or not (tools/Frames.kt listens). */
    @androidx.annotation.VisibleForTesting var heard: ((Sfx) -> Unit)? = null
    // ----- sending photos between the cartridge and the library -----

    internal val bundleFx = FxPick(prefs, "bundleLook", BundleLook.entries) { lookFx.bundle }
    val bundleLook: BundleLook get() = bundleFx.now
    fun pickBundleLook(l: BundleLook?) = bundleFx.set(l)
    /** A photo grows out of its tile when it's opened, and goes back into it (GB mode). */
    var growPhotos by mutableStateOf(prefs.getBoolean("growPhotos", true)); private set
    fun pickGrowPhotos(on: Boolean) { growPhotos = on; prefs.edit().putBoolean("growPhotos", on).apply() }
    /** Move all to the library goes by truck ([TruckOverlay]); off, like any other send. */
    var moveTruck by mutableStateOf(prefs.getBoolean("moveTruck", true)); private set
    fun pickMoveTruck(on: Boolean) { moveTruck = on; prefs.edit().putBoolean("moveTruck", on).apply() }
    /** The truck plays (in the Player look it's built out of glass blocks). */
    val truckOn: Boolean get() = moveTruck
    /** What the truck does with the Library sign as it drives off. */
    var truckSign by mutableStateOf(TruckSign.entries.getOrNull(prefs.getInt("truckSign", 0)) ?: TruckSign.BUMP); private set
    fun pickTruckSign(l: TruckSign) { truckSign = l; prefs.edit().putInt("truckSign", l.ordinal).apply() }
    fun previewMove() = viewModelScope.launch {
        val p = effectPhoto
        playSend(List(4) { CameraSave.Photo(CameraSave.PREVIEW - it, -1, p.width, p.height, p.pixels, deleted = false, empty = false) }, move = false, truck = truckOn)
    }
    internal val sendFx = FxPick(prefs, "sendLook", SendLook.entries, { it in SendLook.shownIn(playerLook) }) { lookFx.send }
    val sendLookNow: SendLook get() = sendFx.now
    fun pickSendLook(l: SendLook?) = sendFx.set(l)
    internal val combineFx = FxPick(prefs, "combineLook", CombineLook.entries, { it in CombineLook.shownIn(playerLook, ctrLook) }) { lookFx.combine }
    val combineLookNow: CombineLook get() = combineFx.now
    fun pickCombineLook(l: CombineLook?) = combineFx.set(l)
    var combining by mutableStateOf<Combining?>(null)
    /** The Library page is showing: new pictures land on their own spot there instead of on the menu. */
    var onLibraryPage = false; private set
    /** Told by the screen. Switching there mid-way ends the trip to the menu; the photos arrive on the page instead. */
    fun libraryPage(on: Boolean) {
        onLibraryPage = on
        if (!on) return
        sending?.takeIf { !it.toCart && !it.toFile }?.let { sending = null; menuPeek = false; it.done.complete(Unit) }
        combining?.let { it.stays = it.stays || !it.leaving }
    }
    /**
     * Plays the combine (GB mode, not Off) and returns when it's done. On the Library page the result is still up
     * then, waiting for [landing] to put it on its spot; elsewhere it has flown onto the menu's Library item.
     */
    private suspend fun playCombine(shots: List<CameraSave.Photo>, channels: List<Int>, result: CameraSave.Photo, mix: CombineMix, frameMs: Int = 0,
                                    at: List<Pair<Int, Int>>? = null): Combining? {
        if (!gbMode || combineLookNow == CombineLook.OFF || shots.isEmpty()) return null
        val c = Combining(shots.take(MANY), channels.take(MANY), result, combineLookNow, towardRight(), mix, frameMs, stays = onLibraryPage, at = at?.take(MANY))
        if (!onLibraryPage) stillPage()
        return withContext(Dispatchers.Main) {
            combining?.done?.complete(Unit)
            landPage = Page.LIBRARY
            combining = c
            // Its own length and a little over, so no style is cut short.
            kotlinx.coroutines.withTimeoutOrNull(c.ms.toLong() + 1500) { c.done.await() }
            if (c.stays && combining === c) return@withContext c
            // Another one started meanwhile: that one lands.
            if (combining === c) { combining = null; landOnLibrary() }
            null
        }
    }
    /** Saves ([save] sets [library]); a combine still showing its result then lands it on the new entry's spot. */
    private suspend fun landing(c: Combining?, done: String = "It's in the library.", save: suspend () -> Unit) {
        val had = library.mapTo(HashSet()) { it.id }
        try {
            save()
            val new = library.firstOrNull { it.id !in had }?.id
            if (c != null && new != null) { c.landOn = new; kotlinx.coroutines.withTimeoutOrNull(1500) { c.landed.await() }; arrivals.remove(new) }
            sfx(Sfx.SAVED); message = done
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
        finally { if (c != null && combining === c) combining = null }
    }
    /** Saving to the phone plays a folder taking it in (GB mode, Look & sound → Saving). */
    internal val saveFx = run {
        // It was an on/off switch once ("saveLook"): off stays off.
        if (!prefs.getBoolean("saveLook", true)) prefs.edit().apply { if (!prefs.contains("saveStyle")) putInt("saveStyle", SaveStyle.OFF.ordinal) }.remove("saveLook").apply()
        FxPick(prefs, "saveStyle", SaveStyle.entries, { it in SaveStyle.shownIn(playerLook) }) { lookFx.save }
    }
    val saveStyleNow: SaveStyle get() = saveFx.now
    fun pickSaveStyle(s: SaveStyle?) = saveFx.set(s)
    val saveLook: Boolean get() = saveStyleNow != SaveStyle.OFF
    var saving by mutableStateOf<Saving?>(null)
    /** Settings → Effects → Printing ([PrintOverlay]). */
    var printLook by mutableStateOf(prefs.getBoolean("printLook", true)); private set
    fun pickPrintLook(on: Boolean) { printLook = on; prefs.edit().putBoolean("printLook", on).apply() }
    var printing by mutableStateOf<Printing?>(null); private set
    /** The photos coming out of a little printer; without it, just the sound. */
    private suspend fun playPrint(photos: List<CameraSave.Photo>) {
        if (!gbMode || !printLook || photos.isEmpty()) { sfx(Sfx.PRINT); return }
        val p = Printing(photos)
        printing?.done?.complete(Unit); printing = p
        try { kotlinx.coroutines.withTimeoutOrNull(5000) { p.done.await() } } finally { if (printing === p) printing = null }
    }
    /** Settings → Effects → Switching pages ([PageTurnOverlay]). */
    internal val pageFx = run {
        // Until 0.4.36 every theme change stored its own page turn here; that was never a pick.
        if (!prefs.getBoolean("pagePicks", false)) prefs.edit().putBoolean("pagePicks", true).apply {
            if (theme == IntroStyle.GBP || theme == IntroStyle.CTR || prefs.getInt("pageLook", -1) == LookFx.of(theme).page.ordinal) remove("pageLook") }.apply()
        FxPick(prefs, "pageLook", PageLook.entries) { lookFx.page }
    }
    val pageLook: PageLook get() = pageFx.now
    fun pickPageLook(l: PageLook?) {
        pageFx.set(l)
        if (pageLook != PageLook.OFF) pageTurn = PageTurn(pageLook, forward = true, steps = if (theme == IntroStyle.GBA) 16 else 4, preview = true, change = null)
    }
    var pageTurn by mutableStateOf<PageTurn?>(null)
    /** Picked in the menu: the menu itself slides the pages (GbNav). */
    var pageSwap by mutableStateOf<PageTurn?>(null)
    // The home-screen icon follows the look (plain, or Retro mode's theme). The one place it's switched: once things are
    // quiet (switching it makes the system busy for a moment), after the mode wave, an intro, an unlock or a page turn.
    init {
        viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow { gbMode to theme }.drop(1).collectLatest { (retro, t) ->
                do kotlinx.coroutines.delay(800) while (modeSwitching || introStartedAt != null || unlocking.isLocked || pageTurn != null || pageSwap != null)
                kotlinx.coroutines.withContext(Dispatchers.IO) { LauncherIcon.apply(ctx, retro, t) }
            }
        }
    }
    /** The menu closes at once, under the picture of the old page. */
    var menuShut = false
    /** Goes to another page by way of the effect; [change] always happens, right away when there's none. */
    fun turnPage(forward: Boolean, menu: Boolean, change: () -> Unit) {
        pageTurn?.swap(); pageSwap?.swap(); pageLeft()
        if (!gbMode || pageLook == PageLook.OFF) { change(); return }
        // The Player look moves between pages with its bottom buttons only, as on the console: no turn.
        if (playerLook) { change(); return }
        // 3DS: straight out and in, with a bounce.
        if (ctrLook) { if (extrasOn) pageLeaving = change else change(); return }
        val turn = PageTurn(pageLook, forward, steps = if (theme == IntroStyle.GBA) 16 else 4, change = change)
        if (menu && pageLook == PageLook.SLIDE) pageSwap = turn else { menuShut = menu; pageTurn = turn }
    }
    /** The screen grid's cell in pixels, for what's drawn over the whole app. */
    var gridCell = 4
    /** Pictures just taken, flying to the menu ([ShotOverlay]; Settings → Effects → Taking a picture). */
    val shots = androidx.compose.runtime.mutableStateListOf<Shot>()
    var shotLook by mutableStateOf(prefs.getBoolean("shotLook", true)); private set
    fun pickShotLook(on: Boolean) { shotLook = on; prefs.edit().putBoolean("shotLook", on).apply() }
    /** Where the viewfinder and the MENU button (its middle) are, in root coordinates; null while they aren't there. */
    var finder: androidx.compose.ui.geometry.Rect? = null
    var menuButton: androidx.compose.ui.geometry.Offset? = null
    /** Counts things landing on the dock (Super and Player), on [landPage]'s button or, for pictures, Library's. */
    var dockHit by androidx.compose.runtime.mutableIntStateOf(0); private set
    var dockHitPage by mutableStateOf(Page.LIBRARY); private set
    /** Knocks [p]'s dock button once (Super and Player), as each of the Player's sent blocks hits it. */
    fun knockDock(p: Page) { if (docked) { dockHitPage = p; dockHit++ } }
    /** Which side things leave by for the library: the menu's side, or with a dock the side its button is on. */
    fun towardRight(): Boolean = if (!docked) menuRight else dockIcons[landPage]?.takeIf { it.isAttached }?.let {
        it.localToRoot(androidx.compose.ui.geometry.Offset(it.size.width / 2f, 0f)).x > it.findRootCoordinates().size.width / 2f } ?: menuRight
    /** Where a dock button is (its middle, root coordinates), in the themes that have a dock. */
    fun dockAt(p: Page): androidx.compose.ui.geometry.Offset? = dockIcons[p]?.takeIf { docked && it.isAttached }
        ?.let { it.localToRoot(androidx.compose.ui.geometry.Offset(it.size.width / 2f, it.size.height / 2f)) }
    /** Counts pictures landing in the MENU button: each one knocks it. */
    var menuHit by androidx.compose.runtime.mutableIntStateOf(0); private set
    fun shotLanded(slot: Int? = null, onto: Long? = null) { if (onto != null) arrivals.remove(onto); if (slot != null || onto != null) { sfx(Sfx.LAND); sendTick(0.6f); return }; if (docked) { dockHitPage = Page.LIBRARY; dockHit++ } else menuHit++; sfx(Sfx.LAND); sendTick(0.4f) }
    /** What's being drawn on ([DrawDialog]), and where its picture is on the screen. */
    var drawing by mutableStateOf<Draw.Job?>(null)
    fun drawPhoto(p: CameraSave.Photo) { drawing = Draw.Job(p.width, p.height, p.pixels, "Draw", "Keep in library") { keepDrawing(p, it) } }
    /**
     * Draw a border in the four shades: a new one, one drawn before (changed in place), or any other border (drawn
     * on a copy, turned into four shades). Player size when [from] is one.
     */
    fun drawBorder(from: KeptFrame? = null) = viewModelScope.launch {
        sfx(Sfx.OPEN)
        val player = from?.player == true
        val w = if (player) PlayerBorders.W else SgbBorder.W; val h = if (player) PlayerBorders.H else SgbBorder.H
        val sw = if (player) PlayerBorders.SCREEN_W else 160; val sh = if (player) PlayerBorders.SCREEN_H else 144
        val hole = android.graphics.Rect((w - sw) / 2, (h - sh) / 2, (w + sw) / 2, (h + sh) / 2)
        val src = from?.let { f -> withContext(Dispatchers.IO) { keptPicture(f, PRINT_FRAME) } }
        val px = withContext(Dispatchers.Default) {
            val argb = IntArray(w * h).also { a -> src?.takeIf { it.width == w && it.height == h }?.getPixels(a, 0, w, 0, 0, w, h) }
            // Each pixel to the nearest of four greys by its brightness; a new one starts light grey.
            Draw.clear(ByteArray(w * h) { i -> if (src == null) 1 else argb[i].let { c -> if (c ushr 24 < 128) 0 else
                (3 - (((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 + 42) / 85).coerceIn(0, 3) }.toByte() }, w, hole)
        }
        val mine = from?.takeIf { it.own && it.shades }
        drawing = Draw.Job(w, h, px, if (from == null) "Draw a border" else "Draw on ${from.name}", "Keep", hole) { keepDrawnBorder(it, w, h, hole, player, mine) }
    }
    private fun keepDrawnBorder(px: ByteArray, w: Int, h: Int, hole: android.graphics.Rect, player: Boolean, replaces: KeptFrame?) = viewModelScope.launch {
        // Greys like a cartridge's frames ([PhotoRenderer.recolor] draws them in the palette); the screen's place see-through.
        val b = Bitmap.createBitmap(IntArray(w * h) { i -> if (hole.contains(i % w, i / w)) (if (player) PRINT_FRAME.argb(3) else 0) else PRINT_FRAME.argb(px[i].toInt()) }, w, h, Bitmap.Config.ARGB_8888)
        val f = keepFrame(replaces?.name ?: "Drawn border", b, around = true, shades = true, player = player, own = true)
        if (replaces != null && replaces.id != f.id) {
            // In the old one's place in the list, with its name.
            val i = kept.indexOfFirst { it.id == replaces.id }.coerceAtLeast(0); val rest = kept.filter { it.id != replaces.id && it.id != f.id }
            storeKept(rest.take(i) + f.copy(name = replaces.name) + rest.drop(i))
        }
        pickAround(f.id); sfx(Sfx.SAVED); message = "Border kept."
    }
    var drawAt: androidx.compose.ui.geometry.Rect? = null
    /** The camera's own face parts, once read off a cartridge or ROM file ([CartStamps]). */
    private var cameraStamps by mutableStateOf<List<Draw.Stamp>>(emptyList())
    /** The camera's symbols (hearts, stars, faces, arrows…), from the same cartridge or ROM. */
    private var cameraSymbols by mutableStateOf<List<Draw.Stamp>>(emptyList())
    /** Its picture stamps ([CartPics]). */
    private var cameraPics by mutableStateOf<List<Draw.Stamp>>(emptyList())
    /** Draw's stamps, by kind. */
    val stamps: List<Pair<String, List<Draw.Stamp>>> get() = listOf("Faces" to cameraStamps, "Pictures" to cameraPics, "Symbols" to cameraSymbols, "Photo!" to photoIcons, "GBCam" to Draw.OWN).filter { it.second.isNotEmpty() }
    /** Photo!'s little icons, from its main font ([VwfFont.icons]). */
    private val photoIcons: List<Draw.Stamp> by androidx.compose.runtime.derivedStateOf { photoFonts.firstOrNull()?.let(VwfFont::icons).orEmpty() }
    init { viewModelScope.launch { withContext(Dispatchers.IO) { cameraStamps = CartStamps.load(ctx); cameraPics = CartPics.load(ctx); cameraSymbols = CartSymbols.load(ctx) } } }
    /** Retro mode in the Player theme: not pixels but the console's own menus ([PlayerLook]). */
    val playerLook: Boolean get() = gbMode && (introOnce ?: theme) == IntroStyle.GBP
    /** The 3DS theme: light and rounded, with a dock. */
    val ctrLook: Boolean get() = gbMode && (introOnce ?: theme) == IntroStyle.CTR
    /** The camera's own lettering ([CartFont]), once read off a cartridge or ROM file; Retro mode uses it with [cameraFont] on. */
    var cameraFontData by mutableStateOf<ByteArray?>(null); private set
    /** Which of the camera's fonts Retro mode writes in ("Camera", "Handwritten", "Italic"), or null for the theme's own. */
    var cameraFont by mutableStateOf(prefs.getString("cameraFontName", null) ?: "Camera".takeIf { prefs.getBoolean("cameraFont", false) }); private set
    fun pickCameraFont(name: String?) { cameraFont = name; prefs.edit().putString("cameraFontName", name).apply(); sfx(Sfx.CLICK) }
    /** The camera's fonts read so far, by name. */
    val cameraFonts: List<Pair<String, ByteArray>> get() = listOfNotNull(cameraFontData?.let { "Camera" to it }) + CartFont.MORE.mapNotNull { (n, _) -> cameraMoreFonts[n]?.let { n to it } }
    /** The picked one's glyph data, if it's been read. */
    val cameraFontPicked: ByteArray? get() = cameraFont?.let { n -> cameraFonts.firstOrNull { it.first == n }?.second }
    init { viewModelScope.launch { cameraFontData = withContext(Dispatchers.IO) { CartFont.load(ctx) } } }
    /** Its other fonts ([CartFont.MORE]: handwritten, italic) by name, for Draw's Text. */
    var cameraMoreFonts by mutableStateOf<Map<String, ByteArray>>(emptyMap()); private set
    init { viewModelScope.launch { cameraMoreFonts = withContext(Dispatchers.IO) { CartFont.MORE.indices.mapNotNull { k -> CartFont.load(ctx, CartFont.moreFile(k))?.let { CartFont.MORE[k].first to it } }.toMap() } } }
    /** Every font read so far besides GBCam's, by name, in the order Draw and My border show them ([LetterFonts]). */
    val letterFonts: List<Pair<String, Map<Int, PxGlyph>>> by androidx.compose.runtime.derivedStateOf {
        (listOfNotNull(cameraFontData?.let { d -> CartFont.glyphs(d)?.let { "Camera" to it } }) +
            cameraMoreFonts.mapNotNull { (n, d) -> CartFont.glyphs(d)?.let { n to it } } +
            photoFonts.mapIndexedNotNull { k, d -> VwfFont.glyphs(d)?.let { (if (k == 0) "Photo!" else "Photo! ${k + 1}") to it } })
            .also { LetterFonts.byName = it.toMap() }
    }
    /** Photo!'s own fonts ([VwfFont]), read along with its frames; Draw's Text offers them. */
    var photoFonts by mutableStateOf<List<ByteArray>>(emptyList()); private set
    init { viewModelScope.launch { photoFonts = withContext(Dispatchers.IO) { generateSequence(0) { it + 1 }.map { CartFont.load(ctx, VwfFont.file(it)) }.takeWhile { it != null }.filterNotNull().toList() } } }
    // Kept filled from the start: borders are drawn without anything else reading it. Started only here, below
    // everything it reads ([photoFonts], [cameraMoreFonts], [cameraFontData]): the scope runs it at once, and a
    // property further down would still be unset (0.3.4 crashed on start that way).
    init { viewModelScope.launch { androidx.compose.runtime.snapshotFlow { letterFonts }.collect { } } }
    /** Its fonts sit in its first banks (4 and 6 in the builds seen); only those are looked through. */
    private suspend fun keepPhotoFonts(banks: Int, bank: (Int) -> ByteArray) {
        if (photoFonts.isNotEmpty()) return
        val got = withContext(Dispatchers.Default) { (1 until minOf(banks, 16)).flatMap { VwfFont.find(bank(it)) }.filter { VwfFont.glyphs(it) != null } }
        if (got.isEmpty()) return
        withContext(Dispatchers.IO) { got.forEachIndexed { k, d -> CartFont.store(ctx, d, VwfFont.file(k)) } }
        photoFonts = got
    }
    private suspend fun keepMoreFonts(bank: ByteArray) {
        if (cameraMoreFonts.size == CartFont.MORE.size) return
        val got = withContext(Dispatchers.Default) { CartFont.MORE.mapIndexedNotNull { k, (name, at) -> CartFont.find(bank, at)?.let { Triple(k, name, it) } } }
        if (got.isEmpty()) return
        withContext(Dispatchers.IO) { got.forEach { (k, _, d) -> CartFont.store(ctx, d, CartFont.moreFile(k)) } }
        cameraMoreFonts = got.associate { it.second to it.third }
    }
    private suspend fun keepCameraFont(bank: ByteArray) {
        if (cameraFontData != null) return
        val d = withContext(Dispatchers.Default) { CartFont.find(bank) } ?: return
        withContext(Dispatchers.IO) { CartFont.store(ctx, d) }; cameraFontData = d
    }
    // A console theme brings its own screen look for photos (ConsoleScreens.forTheme); it can be changed after.
    init { viewModelScope.launch { androidx.compose.runtime.snapshotFlow { theme }.drop(1).collect { t -> ConsoleScreens.forTheme(t, lcd)?.let { lcd = it; prefs.edit().putString("lcd", it.encode()).apply() } } } }
    /** Each camera edition's own pictures ([CartAlbum]), by edition; Library → Camera pictures… keeps them. */
    var cameraAlbum by mutableStateOf<Map<String, List<ByteArray>>>(emptyMap()); private set
    init { viewModelScope.launch { cameraAlbum = withContext(Dispatchers.IO) {
        ctx.filesDir.listFiles { f -> f.name.startsWith("album_") }.orEmpty().associate { f -> (prefs.getString("albumName:${f.name}", null) ?: "Camera") to CartAlbum.load(f) }.filterValues { it.isNotEmpty() } } } }
    private suspend fun keepAlbum(edition: String, bank: (Int) -> ByteArray) {
        if (cameraAlbum.containsKey(edition)) return
        val l = withContext(Dispatchers.Default) { CartAlbum.find(bank) }
        if (l.isEmpty()) return
        withContext(Dispatchers.IO) { CartAlbum.store(ctx, edition, l) }
        prefs.edit().putString("albumName:${CartAlbum.file(edition)}", edition).apply()
        cameraAlbum = cameraAlbum + (edition to l)
    }
    /** Copies of the camera's pictures [l] into the library (ones already there are skipped). */
    fun keepAlbumPictures(l: List<Pair<String, ByteArray>>) = viewModelScope.launch {
        val photos = l.mapIndexed { k, (ed, px) -> CameraSave.Photo(k, -1, CartAlbum.W, CartAlbum.H, px, deleted = false, empty = false, label = "$ed picture") }.filterNot(::inLibrary)
        if (photos.isEmpty()) { sfx(Sfx.CLICK); message = "They're already in the library."; return@launch }
        val now = System.currentTimeMillis()
        landing(null, if (photos.size == 1) "It's in the library." else "${photos.size} pictures in the library.") {
            library = withContext(Dispatchers.IO) { photos.forEachIndexed { k, p -> Library.add(ctx, p, now + k) }; Library.load(ctx) }
        }
    }
    private suspend fun keepSymbols(bank: ByteArray) {
        if (cameraSymbols.isNotEmpty()) return
        val l = withContext(Dispatchers.Default) { CartSymbols.find(bank) }
        if (l.isNotEmpty()) { withContext(Dispatchers.IO) { CartSymbols.store(ctx, l) }; cameraSymbols = l }
    }
    /** Its face parts and pictures (banks 0x2C and 0x2D, [two]), once per edition: another one's are added to them. */
    private suspend fun keepStamps(two: ByteArray, name: String) {
        val (faces, pics) = withContext(Dispatchers.Default) { CartStamps.find(two) to CartPics.find(two) }
        fun List<Draw.Stamp>.and(more: List<Draw.Stamp>) = this + more.filter { m -> none { it.w == m.w && it.h == m.h && it.px.contentEquals(m.px) } }
        val f = cameraStamps.and(faces); val p = cameraPics.and(pics)
        withContext(Dispatchers.IO) { if (faces.isNotEmpty()) CartStamps.store(ctx, f); if (pics.isNotEmpty()) CartPics.store(ctx, p) }
        cameraStamps = f; cameraPics = p; prefs.edit().putBoolean("cameraStamps:$name", true).apply()
    }
    /** A drawing kept as a new photo; it flies from the drawing onto its tile (or the menu). */
    private fun keepDrawing(src: CameraSave.Photo, px: ByteArray) = viewModelScope.launch {
        val p = CameraSave.Photo(98, -1, src.width, src.height, px, deleted = false, empty = false, label = "Drawing")
        try {
            val had = library.mapTo(HashSet()) { it.id }
            library = withContext(Dispatchers.IO) { Library.add(ctx, p); Library.load(ctx) }
            sfx(Sfx.SAVED); flyShot(p, drawAt, onto = library.firstOrNull { it.id !in had }?.id); message = "It's in the library."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }
    /** Where the picture being added is on the screen, while its window is open. */
    var convertAt: androidx.compose.ui.geometry.Rect? = null
    private fun flyShot(p: CameraSave.Photo, from: androidx.compose.ui.geometry.Rect? = finder, slot: Int? = null, onto: Long? = null) {
        val f = from?.takeIf { gbMode && shotLook && shots.size < MANY }
        if (f == null) { onto?.let { arrivals.remove(it) }; return }
        shots += Shot(p, f, slot, onto)
    }
    /** Where the colour shots' slots are on the viewfinder (root coordinates). */
    val slotSpots = HashMap<Int, androidx.compose.ui.geometry.Rect>()
    fun previewShot(from: androidx.compose.ui.geometry.Rect) { if (shots.size < MANY) shots += Shot(effectPhoto, from) }
    /** The smaller effects together (Settings → Effects → The rest): see MoreFx.kt. */
    var extraFx by mutableStateOf(prefs.getBoolean("extraFx", true)); private set
    val extrasOn get() = gbMode && extraFx
    var extra by mutableStateOf<Extra?>(null); private set
    fun pickExtraFx(on: Boolean) { extraFx = on; prefs.edit().putBoolean("extraFx", on).apply(); if (on) viewModelScope.launch { val p = effectPhoto; when (extrasShown++ % 3) { 0 -> playExtra(Extra.Kind.POST, listOf(p)); 1 -> playExtra(Extra.Kind.FILM, List(4) { p }); else -> playFrames(emptyList(), p) } } }
    private var extrasShown = 0
    /** The cartridge's frames on their way out of the port ([FramesOutOverlay]). */
    var framesOut by mutableStateOf<FramesOut?>(null); private set
    /** Their tiles, on the Frames page or in an open photo's row, by frame. */
    val frameSpots = HashMap<Long, androidx.compose.ui.layout.LayoutCoordinates>()
    /** A photo's window is over the page: they come out there. */
    var photoOpen by mutableStateOf(false)
    /** What that window shows and where, for what flies off it. */
    var shown: (() -> Shown?)? = null
    var keeping by mutableStateOf<Keeping?>(null); private set
    private suspend fun playKeep(from: Shown) = withContext(Dispatchers.Main) {
        val k = Keeping(from); keeping?.done?.complete(Unit); keeping = k
        kotlinx.coroutines.withTimeoutOrNull(4000) { k.done.await() }
        if (keeping === k) keeping = null
    }
    /** They're about to come: their tiles stay empty. */
    var framesDue by mutableStateOf<Set<Long>>(emptySet()); private set

    /**
     * An effect is playing that a message or Undo offer mustn't land on: they wait for this (CamApp). The one list of
     * them: a new effect goes here.
     */
    val fxPlaying: Boolean get() = sending != null || exploding.isNotEmpty() || saving != null || combining != null || framesOut != null ||
        framesDue.isNotEmpty() || printing != null || splitting != null || reviving.isNotEmpty() || wiping != null || extra != null ||
        keeping != null || shots.isNotEmpty() || arrivalPlaying.isNotEmpty() || pageTurn != null || pageSwap != null || live != null
    /** Frame [id] is still on its way to its tile. */
    fun frameComing(id: Long) = id in framesDue || framesOut?.let { f -> f.home && f.ids.indexOf(id).let { it >= 0 && !f.landed(it) } } == true
    /** The Frames page is on screen. */
    var onFramesPage = false
    /** Frames just read come out of the port; [sample] stands in for them in the preview. */
    private suspend fun playFrames(frames: List<KeptFrame>, sample: CameraSave.Photo? = null) = withContext(Dispatchers.Main) {
        if (!extrasOn) return@withContext
        val some = frames.take(FRAMES_FLY)
        try {
            framesDue = some.map { it.id }.toSet()
            // Their tiles need a moment to be there.
            if (some.isNotEmpty()) kotlinx.coroutines.delay(160)
            val out = withContext(Dispatchers.Default) { sample?.let { p -> val b = evenPixels(PhotoRenderer.render(p, palette)).asImageBitmap(); List(9) { b } } ?: tryPhoto.let { p -> some.map { f -> (if (f.around) evenPixels(framed(p, paletteWith(f), border = f), 2) else evenPixels(framed(p, mode = FrameMode.CUSTOM, mine = f, border = null))).asImageBitmap() } } }
            if (out.isEmpty() || sample == null && out.size != some.size) return@withContext
            val home = sample == null && (onFramesPage && !photoOpen || some.any { frameSpots[it.id]?.isAttached == true })
            landPage = Page.FRAMES
            val f = FramesOut(out, some.map { it.id }, home, inside = photoOpen); framesOut?.done?.complete(Unit); framesOut = f; framesDue = emptySet()
            kotlinx.coroutines.withTimeoutOrNull(f.ms.toLong() * 2 + 3000) { f.done.await() }
            if (framesOut === f) { framesOut = null; if (!home && !photoOpen) landOnLibrary() }
        } finally { framesDue = emptySet() }
    }
    /** The photos to try a look on: the cartridge's, else the library's, else the made-up one. */
    val tryPhotos: List<CameraSave.Photo> get() = save?.let { s -> s.photos.filter { !it.deleted && !it.empty } + listOfNotNull(s.gameFace, s.lastSeen) }?.ifEmpty { null }
        ?: libraryPhotos.filter { !it.deleted }.take(60).ifEmpty { listOf(effectPhoto) }
    /** The one on the Frames page now. */
    val tryPhoto: CameraSave.Photo get() = tryPhotos.let { it[previewPhoto.mod(it.size)] }
    /** So many fly at most; the rest is just there. */
    private val FRAMES_FLY get() = 24
    suspend fun playExtra(kind: Extra.Kind, photos: List<CameraSave.Photo>, at: androidx.compose.ui.geometry.Offset? = null) {
        if (!gbMode || (!extraFx && kind != Extra.Kind.GROW) || photos.isEmpty()) return
        val e = Extra(kind, photos, at)
        extra?.done?.complete(Unit); extra = e
        kotlinx.coroutines.withTimeoutOrNull(kind.ms.toLong() + 1500) { e.done.await() }
        if (extra === e) extra = null
    }
    /** [plain]: saved without its palette, frame and screen look. With a photo open a copy of its picture goes in, right there. */
    suspend fun playSave(kind: SaveFx.Kind, photos: List<CameraSave.Photo> = emptyList(), plain: Boolean = false) {
        if (!gbMode || !saveLook) return
        val s = Saving(kind, photos, saveStyleNow, shown?.takeIf { photoOpen }?.invoke()?.let { if (plain) Shown(it.at, evenPixels(PhotoRenderer.render(photos[0], PRINT_GRAYS)).asImageBitmap()) else it })
        withContext(Dispatchers.Main) {
            saving?.done?.complete(Unit)
            saving = s
            kotlinx.coroutines.withTimeoutOrNull(5000) { s.done.await() }
            if (saving === s) saving = null
        }
    }

    /** Settings → Cartridge → Find color sets: points out photos that look like the filter shots of one picture ([ColorSets]). */
    var findSets by mutableStateOf(prefs.getBoolean("findSets", true)); private set
    fun toggleFindSets() { findSets = !findSets; prefs.edit().putBoolean("findSets", findSets).apply() }
    /** The ones on the cartridge that aren't a color picture in the library yet. */
    fun colorSets(save: CameraSave): List<List<CameraSave.Photo>> {
        val made = library.filter { it.binnedAt == null }.flatMap { it.color?.layers.orEmpty().toList() }.filterNotNull()
        return ColorSets.find(save.photos.filter { !it.deleted && !it.empty }.sortedBy { it.index }).filter { l -> l.none { p -> made.any { it.contentEquals(p.pixels) } } }
    }
    /** Exposure brackets on the cartridge (not color sets), for an HDR merge, unless that merge is in the library already. */
    fun hdrSets(save: CameraSave, colors: List<List<CameraSave.Photo>>): List<List<CameraSave.Photo>> {
        // Not photos already merged or made into a colour picture.
        val made = library.filter { it.binnedAt == null }.flatMap { it.parts.orEmpty().map { p -> p.pixels } + it.color?.layers.orEmpty().filterNotNull() }
        return ColorSets.brackets(save.photos.filter { !it.deleted && !it.empty }.sortedBy { it.index })
            .filter { l -> colors.none { c -> c.any { it in l } } && l.none { p -> made.any { it.contentEquals(p.pixels) } } }
    }
    /** The mode Merge… opens on when it isn't an edit (HDR for a found bracket). */
    var mergeStart by mutableStateOf<Merge.Mode?>(null)
    /**
     * Overwritten photos (Settings → Cartridge): photos the last read had (deleted ones too) whose pictures are gone
     * from this read of the same camera, because the Game Boy took new photos over them. Shown at the end of the
     * Cartridge page with a "!", for [lostReads] reads (-1: until GBCam closes; 0: off), so they can still be kept
     * or put back. Only in memory.
     */
    var lostReads by mutableIntStateOf(prefs.getInt("lostReads", 1)); private set
    fun pickLostReads(n: Int) { lostReads = n; prefs.edit().putInt("lostReads", n).apply(); if (n == 0) lostLeft = emptyList() }
    private var lostLeft by mutableStateOf<List<Pair<CameraSave.Photo, Int>>>(emptyList())
    /** Not the ones that are back on the cartridge (Put back, or recovered some other way). */
    val lost: List<CameraSave.Photo> get() = lostLeft.map { it.first }.filter { it.pixels.contentHashCode() !in cartHashes }
    fun isLost(p: CameraSave.Photo) = p.index in CameraSave.LOST_BASE until CameraSave.LIBRARY_BASE
    /** Drops overwritten photos from the list (they're not on the cartridge, so nothing is written). */
    fun forgetLost(list: List<CameraSave.Photo>) = viewModelScope.launch {
        val keys = list.map { it.pixels.contentHashCode() }.toSet()
        animateOut(list.map { it.index }.toSet(), soft = true) { lostLeft = lostLeft.filter { it.first.pixels.contentHashCode() !in keys } }
    }
    /** Overwritten photos back onto the cartridge: once they're written they return on their new spots. */
    fun putBack(list: List<CameraSave.Photo>) = putOnCamera(list, back = true)
    private fun updateLost(prev: CameraSave?, now: CameraSave) {
        if (lostReads == 0) { lostLeft = emptyList(); return }
        fun key(p: CameraSave.Photo) = p.pixels.contentHashCode()
        val present = now.photos.filter { !it.empty }.map(::key).toSet()
        // Earlier ones count down (and go once they're back on the camera).
        val older = lostLeft.filter { (p, n) -> n != 1 && key(p) !in present }.map { (p, n) -> p to (if (n < 0) n else n - 1) }
        // Only when it's the same camera: the same Game Face, or some of the same pictures.
        val same = prev != null && ((!now.gameFace.empty && prev.gameFace.pixels.contentEquals(now.gameFace.pixels)) ||
            prev.photos.any { !it.empty && it.slot >= 0 && key(it) in present })
        val seen = older.map { key(it.first) }.toMutableSet()
        // Another cartridge (or this one wiped and refilled): the last read's photos that aren't kept in the library yet,
        // so swapping cartridges never quietly loses them. Deleted ones only count on the same camera.
        val fresh = prev?.photos.orEmpty().filter { !it.empty && it.slot >= 0 && key(it) !in present &&
            (if (same) true else !it.deleted && key(it) !in libraryHashes) && seen.add(key(it)) }
        lostLeft = (older + fresh.map { it to lostReads }).mapIndexed { i, (p, n) ->
            CameraSave.Photo(CameraSave.LOST_BASE + i, -1, p.width, p.height, p.pixels, deleted = false, empty = false,
                label = "Overwritten ${p.title.lowercase()}".takeIf { p.label == null } ?: p.label, stem = "Overwritten-${p.fileStem}") to n
        }
    }

    // ----- previews in Settings: every effect plays on one of your own photos -----

    /** The photo last opened in the viewer, for the previews. */
    var lastViewed: CameraSave.Photo? = null
    /** What the previews play on: the photo opened last, else one from the cartridge or the library, else a made-up one. */
    val effectPhoto: CameraSave.Photo get() {
        val p = lastViewed?.takeIf { !it.empty }
            ?: save?.photos?.firstOrNull { !it.deleted && !it.empty }
            ?: libraryPhotos.firstOrNull { !it.deleted && it.width == GbPicture.W && it.height == GbPicture.H }
            ?: samplePhoto
        return CameraSave.Photo(CameraSave.PREVIEW, -1, p.width, p.height, p.pixels, deleted = false, empty = false, label = p.title, color = p.color)
    }
    /** Rings and a checker in the four shades, for when there are no photos yet. */
    private val samplePhoto by lazy {
        val w = GbPicture.W; val h = GbPicture.H
        CameraSave.Photo(CameraSave.PREVIEW, -1, w, h, ByteArray(w * h) { i ->
            val x = i % w - w / 2; val y = i / w - h / 2
            val r = kotlin.math.sqrt((x * x + y * y).toDouble()).toInt()
            (if (r < 44) (r / 11) % 4 else ((i % w / 16 + i / w / 16) % 2) * 3).toByte()
        }, deleted = false, empty = false, label = "Sample")
    }
    fun previewSend() = viewModelScope.launch { playSend(listOf(effectPhoto), move = false) }
    /** Only the landing: the menu opens and is hit (with sending off there's nothing else to show). */
    fun previewLanding() = viewModelScope.launch {
        if (sendLookNow != SendLook.OFF) { playSend(listOf(effectPhoto), move = false); return@launch }
        landPage = Page.LIBRARY; askPeek(); kotlinx.coroutines.delay(400); sfx(Sfx.LAND); landOnLibrary()
    }
    /** Into the cable and through, after a hop or two (or shoves). */
    fun previewCart() = viewModelScope.launch {
        val through = kotlinx.coroutines.CompletableDeferred<Boolean>()
        launch { kotlinx.coroutines.delay(3600); through.complete(true) }
        playSend(listOf(effectPhoto), move = false, toCart = true, result = through)
    }
    /** A photo growing out of [from] and going back. */
    fun previewGrow(from: androidx.compose.ui.geometry.Offset) = viewModelScope.launch { playExtra(Extra.Kind.GROW, listOf(effectPhoto), from) }
    private var previewed = 0
    /** Several at once: an envelope, a package and a mailer in turn. */
    fun previewBundle() = viewModelScope.launch { val p = effectPhoto; playSend(List(4) { p }, move = false, count = listOf(4, 14, 24)[previewed++ % 3]) }
    fun previewPrint() = viewModelScope.launch { playPrint(listOf(effectPhoto)) }
    fun previewSave() = viewModelScope.launch { playSave(SaveFx.Kind.PHOTO, listOf(effectPhoto)) }
    fun previewCombine() = viewModelScope.launch {
        val p = effectPhoto
        // Nudged apart a little, so the colours show.
        val px = (0 until 3).map { k -> ColorCombine.shift(p.pixels, p.width, p.height, (k - 1) * 4, 0) }
        val shots = px.mapIndexed { k, it -> CameraSave.Photo(CameraSave.PREVIEW - k, -1, p.width, p.height, it, false, false, label = p.title) }
        playCombine(shots, listOf(0, 1, 2), CameraSave.Photo(CameraSave.PREVIEW, -1, p.width, p.height, p.pixels, false, false, label = p.title,
            color = ColorCombine.Layers(p.width, p.height, px + null)), CombineMix.LIGHT)
            // Only its own: another preview may be playing by now.
            ?.let { if (combining === it) combining = null }
    }

    /** Photos picked for Merge… (double exposure, HDR, panorama, animation); the dialog shows while set. */
    var merging by mutableStateOf<List<CameraSave.Photo>?>(null)
    /** Counts pop-ups that did something with the picked photos: the pages let go of them then. */
    var pickDone by androidx.compose.runtime.mutableIntStateOf(0)
    /** Merge… reopened on a kept merge or animation (its library id): Keep replaces it. */
    var mergeEditing by mutableStateOf<Long?>(null)
    /** Opens Merge… on what a kept merge or animation is made of, to change it. */
    fun editMerge(p: CameraSave.Photo) {
        val item = libraryItem(p) ?: return
        val parts = item.parts ?: return
        sfx(Sfx.OPEN); mergeEditing = item.id
        merging = parts.mapIndexed { i, part -> CameraSave.Photo(80 + i, -1, part.width, part.height, part.pixels, deleted = false, empty = false, label = "Photo ${i + 1}", color = part.color) }
    }
    /** The merge being edited, as it's kept. */
    val mergeItem: Library.Item? get() = library.firstOrNull { it.id == mergeEditing }
    /** A name someone gave it (not just the kind of merge it is). */
    private fun given(item: Library.Item?) = item?.from?.takeIf { n -> Merge.Mode.entries.none { it.label == n } }
    /** Photos that can go into a merge: the library's, then the cartridge's (each picture once; animations can't). */
    fun mergeChoices(): List<CameraSave.Photo> = (libraryPhotos.filter { !it.deleted && it.frameMs == 0 } + bulkPhotos().filter { !it.deleted })
        .distinctBy { p -> Triple(p.width, p.pixels.contentHashCode(), p.color != null) }
    /** After keeping an edited merge: the old entry goes. */
    private fun dropEdited(): Long? = mergeEditing.also { mergeEditing = null; pickDone++ }

    /** A merged picture into the library, the photos flying together first. */
    fun keepMerged(px: ByteArray, w: Int, h: Int, label: String, from: List<CameraSave.Photo>, color: ColorCombine.Layers? = null,
                   mix: CombineMix = CombineMix.AVERAGE, at: List<Pair<Int, Int>>? = null,
                   /** What flies in, when not [from] itself (a montage's pieces). */ shots: List<CameraSave.Photo>? = null) = viewModelScope.launch {
        val p = CameraSave.Photo(96, -1, w, h, px, deleted = false, empty = false, label = label, color = color)
        val old = dropEdited()
        val shown = if (old == null) (shots ?: from).let { playCombine(it, it.map { 0 }, p, mix, at = at) } else null
        landing(shown) {
            library = withContext(Dispatchers.IO) {
                // An edit keeps its place (id and date) in the library, and the name if it was given one.
                val was = library.firstOrNull { it.id == old }
                Library.addMerged(ctx, px, w, h, given(was) ?: label, from, color = color, id = old, savedAt = was?.savedAt ?: System.currentTimeMillis()); Library.load(ctx)
            }
        }
    }

    /** The photos as an animation in the library (it plays in the grid and the viewer; Split into photos undoes it). */
    fun keepAnimation(photos: List<CameraSave.Photo>, delayMs: Int) = viewModelScope.launch {
        val first = photos.firstOrNull() ?: return@launch
        val old = dropEdited()
        val shown = if (old == null) playCombine(photos, photos.map { 0 }, first, CombineMix.FLIP, delayMs) else null
        landing(shown) {
            library = withContext(Dispatchers.IO) {
                val was = library.firstOrNull { it.id == old }
                Library.addAnimation(ctx, photos, delayMs, id = old, savedAt = was?.savedAt ?: System.currentTimeMillis(), name = given(was) ?: "Animation"); Library.load(ctx)
            }
        }
    }
    /** Where a grid tile is right now (its middle, root coordinates), if it's on screen. */
    var tileAt: (Int) -> androidx.compose.ui.geometry.Offset? = { null }
    /** How many pictures at most fly together or apart. */
    private val MANY = 8
    /** A combined picture coming apart ([SplitOverlay]). */
    var splitting by mutableStateOf<Splitting?>(null); private set
    fun splitDone(s: Splitting) { s.ids.forEach { arrivals.remove(it); arrivalPlaying.remove(it) }; if (splitting === s) splitting = null }
    /**
     * [item] has been split: shows [now], its photos (each with its colour channel, or -1) flying out of its tile onto
     * their own when the Library page is open, also the ones that were there already. They're simply there otherwise.
     */
    private fun splitInto(item: Library.Item, all: List<Pair<Library.Item, Int>>, now: List<Library.Item>) {
        // A few fly (a long animation has dozens); the rest are just there.
        val each = all.distinctBy { it.first.id }; val new = each.take(MANY)
        val at = library.indexOfFirst { it.id == item.id }
        val from = tileAt(CameraSave.LIBRARY_BASE + at)
        val s = if (gbMode && combineLookNow != CombineLook.OFF && onLibraryPage && from != null && new.isNotEmpty())
            Splitting(new.map { (it, _) -> it.photo(0) }, if (new.all { it.second >= 0 }) new.map { it.second } else emptyList(), new.map { it.first.id }, item.photo(0), from) else null
        splitting?.let { splitDone(it) }
        if (s != null) { arrivalPlaying += s.ids; splitting = s }
        library = now
        each.drop(if (s == null) 0 else MANY).forEach { arrivals.remove(it.first.id) }
    }
    /** An animation or merge back into its photos: those not already in the library are added, it goes. */
    fun splitParts(id: Long) = viewModelScope.launch {
        val item = library.firstOrNull { it.id == id } ?: return@launch
        val parts = item.parts ?: return@launch
        try {
            val new = ArrayList<Pair<Library.Item, Int>>()
            val now = withContext(Dispatchers.IO) {
                var n = 0
                parts.forEachIndexed { i, part ->
                    library.firstOrNull { it.binnedAt == null && it.parts == null && (it.color == null) == (part.color == null) && it.width == part.width && it.pixels.contentEquals(part.pixels) }
                        ?.let { new += it to -1; return@forEachIndexed }
                    val now = System.currentTimeMillis() + n++
                    if (part.color != null) { new += Library.addColor(ctx, part.color, id = now * 100 + 80 + i % 10, savedAt = now) to -1; return@forEachIndexed }
                    new += Library.add(ctx, CameraSave.Photo(80 + i % 10, -1, part.width, part.height, part.pixels, deleted = false, empty = false,
                        label = if (item.frameMs > 0) "Frame ${i + 1}" else "Photo ${i + 1}"), now) to -1
                }
                Library.remove(ctx, id); Library.load(ctx)
            }
            splitInto(item, new, now)
            sfx(Sfx.SAVED); message = "Split into photos."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    /** The photos as an animated GIF at the export size, in the palette; saved to Pictures/GBCam or shared. */
    fun gifOf(photos: List<CameraSave.Photo>, delayMs: Int): ByteArray {
        // Exactly as Save draws each frame: palette, size, border and screen look. One at a time: they're big.
        val sizes = photos.distinctBy { it.width to it.height }.map { p -> exportBitmap(p).let { it.width to it.height } }
        val w = sizes.minOf { it.first }; val h = sizes.minOf { it.second }
        return Merge.gif(photos.size, w, h, delayMs) { i -> IntArray(w * h).also { exportBitmap(photos[i]).getPixels(it, 0, w, 0, 0, w, h) } }
    }
    fun saveGif(photos: List<CameraSave.Photo>, delayMs: Int) = saveFile("Saved the animation to Pictures/GBCam.", SaveFx.Kind.PHOTO, photos,
        tooBig = "Too big for this phone. Pick a smaller size.") { Storage.saveGif(ctx, gifOf(photos, delayMs), "GBCam-animation-${Storage.stamp()}") }
    suspend fun gifUri(photos: List<CameraSave.Photo>, delayMs: Int): Uri? = forShare("Too big for this phone. Pick a smaller size.") {
        Storage.uriOf(ctx, Storage.shareBytes(ctx, "GBCam-animation.gif", gifOf(photos, delayMs))) }

    /** The two shots meeting: a thump. */
    fun sendBonkSoft() { if (sounds) fx.play(Sfx.STAMP); if (haptics) buzz.hit() }
    /** Into the cartridge it hops on the cable to get through (else it shoves). */
    var sendHop by mutableStateOf(prefs.getBoolean("sendHop", true)); private set
    fun toggleSendHop() { sendHop = !sendHop; prefs.edit().putBoolean("sendHop", sendHop).apply() }
    /** Photos on their way right now ([SendOverlay] plays it). */
    var sending by mutableStateOf<Sending?>(null); private set
    /** Plays the send over the grid and waits for it (at most a few seconds). Only in GB mode, with the send on. */
    suspend fun playSend(photos: List<CameraSave.Photo>, move: Boolean, toCart: Boolean = false,
                         result: kotlinx.coroutines.Deferred<Boolean>? = null, count: Int = photos.size, toFile: Boolean = false, truck: Boolean = false,
                         /** Everything has left: their places can go, before the tiles would show again. */ left: () -> Unit = {}) {
        if (!gbMode || (sendLookNow == SendLook.OFF && !truck) || photos.isEmpty()) { withContext(Dispatchers.Main) { left() }; return }
        // From an open photo: off its picture, with the window staying open.
        if (!toCart && !toFile && photoOpen) shown?.invoke()?.let { playKeep(it); withContext(Dispatchers.Main) { left() }; return }
        // On the Library page they arrive right there ([ArrivalOverlay]).
        if (!toCart && !toFile && onLibraryPage) { withContext(Dispatchers.Main) { left() }; return }
        stillPage()
        val s = Sending(photos, move, sendLookNow == SendLook.FULL, toCart, towardRight(), sendHop, result, truck = truck, bits = sendLookNow == SendLook.BITS, vacuum = sendLookNow == SendLook.VACUUM, count = count, scoop = bundleLook == BundleLook.SCOOP, upright = bundleLook == BundleLook.HOP, toFile = toFile)
        withContext(Dispatchers.Main) {
            sending?.done?.complete(Unit)
            if (toCart) menuPeek = false
            landPage = if (toFile) Page.ALBUM else Page.LIBRARY
            sending = s
            kotlinx.coroutines.withTimeoutOrNull(if (result != null) 300_000 else if (truck) 12_000 else 6000) { s.done.await() }
            left()
            // To the library: the menu peeked open to catch it; it hits the Library item, then the menu slides shut.
            // Another one started meanwhile (the previews in Settings): that one lands.
            if (sending === s) { sending = null; if (!toCart) landOnLibrary() }
        }
    }
    /** One is still landing (another preview picked meanwhile), or the menu is still closing: the page comes to rest first. */
    private suspend fun stillPage() = withContext(Dispatchers.Main) {
        if (sending != null || combining != null) { sending?.done?.complete(Unit); combining?.done?.complete(Unit); menuPeek = false }
        kotlinx.coroutines.withTimeoutOrNull(700) { while (kotlin.math.abs(pageShift) >= 1f) kotlinx.coroutines.delay(16) }
    }
    /** GB mode: the menu slides open so a photo can fly onto its Library item ([SendOverlay], [CombineOverlay] open it). */
    var menuPeek by mutableStateOf(false)
    /** Look & sound → Open the menu: whether things going to the library open the menu to land on it (else out the side). */
    var peekMenu by mutableStateOf(prefs.getBoolean("peekMenu", true)); private set
    fun togglePeekMenu() { peekMenu = !peekMenu; prefs.edit().putBoolean("peekMenu", peekMenu).apply() }
    /** Counts landings on the menu's Library item: each one knocks it (away from the page) and puffs blocks. */
    var libraryHit by androidx.compose.runtime.mutableIntStateOf(0)
    internal val hitFx = FxPick(prefs, "hitLook", LibraryHit.entries) { lookFx.hit }
    val hitLook: LibraryHit get() = hitFx.now
    fun pickHitLook(l: LibraryHit?) = hitFx.set(l)
    /** A piece landing where it was sent (Bits): the dock button, or the menu's Library row while it peeks, knocks once. */
    fun knockLanding(toCart: Boolean) {
        if (docked) knockDock(if (toCart) Page.ALBUM else landPage)
        else if (!toCart && menuPeek && hitLook != LibraryHit.OFF) libraryHit++
    }
    private suspend fun landOnLibrary() {
        // Super and Player: it lands on the dock's button, which always bumps.
        if (docked) { dockHitPage = landPage; dockHit++; if (haptics) buzz.hit(); return }
        if (!menuPeek) return
        if (hitLook != LibraryHit.OFF) { libraryHit++; if (haptics) buzz.hit() }
        peekUntil = android.os.SystemClock.uptimeMillis() + 520
        peekJob?.join()
    }
    private var peekUntil = 0L; private var peekJob: kotlinx.coroutines.Job? = null
    /** Whether something is still on its way to the menu's item. */
    private val coming get() = sending?.toCart == false || combining != null || framesOut?.home == false
    /** Opens the menu for a landing, if that's on. */
    fun askPeek() {
        // Super and Player: things land on the menu along the bottom, which is always there.
        if (!peekMenu || docked) return
        menuPeek = true
        // The one place that closes it again, whatever was tapped meanwhile: once nothing is coming any more.
        peekUntil = android.os.SystemClock.uptimeMillis() + 700
        if (peekJob?.isActive != true) peekJob = viewModelScope.launch(Dispatchers.Main) {
            while (menuPeek && (coming || android.os.SystemClock.uptimeMillis() < peekUntil)) kotlinx.coroutines.delay(16)
            menuPeek = false
        }
    }
    /** How far the page is slid aside by the menu (px, + = right), so the flying photos can stay put on screen. */
    var pageShift by androidx.compose.runtime.mutableFloatStateOf(0f)
    /** The menu item things land on: Library, or Cartridge when photos go into an opened backup (no reader, so no port). */
    var landPage by mutableStateOf(Page.LIBRARY); private set
    /** The menu items' icons, while the menu is there. */
    val menuIcons = HashMap<Page, androidx.compose.ui.layout.LayoutCoordinates>()
    val libraryIcon get() = menuIcons[landPage]
    /** Where that icon is right now (its middle, root coordinates) while the menu is open to catch something, for photos flying into it. */
    fun libraryAt(): androidx.compose.ui.geometry.Offset? = (if (docked) dockIcons[landPage] else libraryIcon?.takeIf { menuPeek })?.takeIf { it.isAttached }
        ?.let { it.localToRoot(androidx.compose.ui.geometry.Offset(it.size.width / 2f, it.size.height / 2f)) }
    /** The bottom menu's buttons (Super and Player themes), for things landing on them. */
    val dockIcons = HashMap<Page, androidx.compose.ui.layout.LayoutCoordinates>()
    /** Whether this theme has its menu along the bottom ([dockFor]). */
    val docked get() = dockFor(introOnce ?: theme, gbMode)
    fun sendTick(level: Float) { if (sounds) fx.charge(level); if (haptics) buzz.charge(level) }
    fun sendSwell(ms: Long) { if (haptics) buzz.swell(ms) }
    fun sendLaunch() { if (sounds) fx.play(Sfx.SWISH); if (haptics) buzz.hit() }
    /** The plug-in effect's sound and buzz. */
    fun plugChime(l: PlugLook) { when (l) {
        PlugLook.RING -> { if (sounds) fx.play(Sfx.DETECTED); if (haptics) buzz.hit() }
        PlugLook.BLINK -> { if (sounds) fx.play(Sfx.POP); if (haptics) buzz.swell(300) }
        else -> { if (sounds) fx.play(Sfx.HEAVENLY); if (haptics) buzz.swell(700) }
    } }
    /** Bonked off the port: a slam and a hard double buzz. */
    fun sendBonk() { if (sounds) { fx.play(Sfx.STAMP); fx.play(Sfx.ERROR) }; if (haptics) { buzz.hit(); viewModelScope.launch { kotlinx.coroutines.delay(90); buzz.hit() } } }
    fun sendHit() { if (sounds) fx.play(Sfx.LAND); if (haptics) buzz.hit() }

    /** The Advance intro's ladder, climbing for [ms] while the letters fly in. */
    fun introLadder(ms: Long) { if (sounds) fx.ladder(ms); if (haptics) buzz.swell(ms) }
    /** Tapped away: its sound and buzz go with it. Watched to the end, the chime rings out over the app. */
    fun introSkipped() { fx.hushIntro(); buzz.stop() }
    /** The menu's page hitting its stop: a thunk and a firm knock. */
    fun navHit() { if (sounds) fx.play(Sfx.LAND); if (haptics) buzz.hit() }
    override fun onCleared() {
        stream.stop(); liveJob?.cancel(); lightOff(); fx.release() }

    // ----- Live View: the camera cart takes pictures through the reader, no Game Boy needed -----
    /** The newest picture from Live View, 128 × 112 pixels 0..3, or null when it isn't running. */
    var liveFrame by mutableStateOf<ByteArray?>(null); private set
    var liveRunning by mutableStateOf(false); private set
    /** The Camera page is on screen: the volume keys work as the shutter (MainActivity). */
    var cameraPageOpen = false
    var liveStarting by mutableStateOf(false); private set
    var liveFps by mutableStateOf(0f); private set
    /** Counts up with every picture taken, so the viewfinder can flash. */
    var liveShots by mutableStateOf(0); private set
    var liveBrightness by mutableStateOf(prefs.getInt("liveBrightness", GbPicture.DEFAULT_BRIGHTNESS)); private set
    var liveContrast by mutableStateOf(prefs.getInt("liveContrast", GbPicture.DEFAULT_CONTRAST)); private set
    var liveSharpen by mutableStateOf(prefs.getBoolean("liveSharpen", true)); private set
    fun updateLiveBrightness(v: Int) { liveBrightness = v.coerceIn(1, 16); prefs.edit().putInt("liveBrightness", liveBrightness).apply() }
    fun updateLiveContrast(v: Int) { liveContrast = v.coerceIn(1, 16); prefs.edit().putInt("liveContrast", liveContrast).apply() }
    fun toggleLiveSharpen() { liveSharpen = !liveSharpen; prefs.edit().putBoolean("liveSharpen", liveSharpen).apply(); sfx(Sfx.CLICK) }
    private var liveJob: kotlinx.coroutines.Job? = null

    fun startLive() {
        if (liveJob != null || busy != null || cartBusy) return
        cartBusy = true; liveStarting = true; sfx(Sfx.CLICK)
        liveJob = viewModelScope.launch {
            try {
                val cart = usb.open()
                readerLabel = cart.firmware?.label
                try {
                    withContext(Dispatchers.IO) {
                        CameraCart(cart).checkCamera()
                        LiveCapture(cart).use { cam ->
                            cam.start()
                            var last = System.nanoTime()
                            while (isActive) {
                                val px = cam.capture(liveBrightness, liveContrast, liveSharpen)
                                val t = System.nanoTime(); val fps = 1e9f / (t - last).coerceAtLeast(1); last = t
                                withContext(Dispatchers.Main) {
                                    if (!liveRunning) sfx(Sfx.DETECTED)
                                    liveFrame = px; liveRunning = true; liveStarting = false
                                    liveFps = if (liveFps == 0f) fps else liveFps * 0.8f + fps * 0.2f
                                }
                            }
                        }
                    }
                } finally {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { cart.close() }
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
            } catch (e: Exception) {
                sfx(Sfx.ERROR); message = e.message ?: e.toString()
            } finally {
                liveRunning = false; liveStarting = false; liveFps = 0f; liveJob = null; cartBusy = false
                refreshReader()
            }
        }
    }

    fun stopLive() {
        if (liveJob != null) { liveJob?.cancel(); sfx(Sfx.CLOSE) }
        if (phoneOn) { phoneOn = false; sfx(Sfx.CLOSE) }
    }

    // ----- the phone's own camera, with the Game Boy Camera's limits (same viewfinder, levels and Take picture) -----
    /** Which camera the Camera page looks through: the cartridge (Live View) or the phone's own. */
    var phoneSource by mutableStateOf(prefs.getBoolean("phoneSource", false) && prefs.getBoolean("phoneCamera", false)); private set
    /**
     * The phone camera is offered at all (Settings, off by default: the point is the Game Boy Camera). Off, the
     * Camera page only shows the camera cart.
     */
    /** Phone features: the phone's camera on the Camera page and pictures from the phone into the library. */
    var phoneCamera by mutableStateOf(prefs.getBoolean("phoneCamera", false)); private set
    fun togglePhoneCamera() {
        if (phoneCamera) pickSource(false)
        phoneCamera = !phoneCamera; prefs.edit().putBoolean("phoneCamera", phoneCamera).apply(); sfx(Sfx.CLICK)
    }
    /** The Camera page shows the 3D camera (3DS theme only, [StereoShootPanel]). */
    /** The Camera page's 3D: in every theme and in plain mode, once a 3D photo from a 3DS was opened. */
    val has3d: Boolean get() = stereoOn && (IntroStyle.CTR in unlocked || ctrLook)
    var camera3d by mutableStateOf(false); private set
    fun pick3d() { if (camera3d) return; stopLive(); lightOff(); liveFrame = null; camera3d = true; sfx(Sfx.CLICK) }
    /** A 3-2-1 before the 3D camera starts shooting (on unless turned off). */
    var stereoCountdown by mutableStateOf(prefs.getBoolean("stereoCountdown", true)); private set
    fun toggleStereoCountdown() { stereoCountdown = !stereoCountdown; prefs.edit().putBoolean("stereoCountdown", stereoCountdown).apply(); sfx(Sfx.CLICK) }
    fun pickSource(phone: Boolean) {
        if (camera3d) { camera3d = false; if (phone == phoneSource) { sfx(Sfx.CLICK); return } }
        if (phone == phoneSource) return
        stopLive(); lightOff(); liveFrame = null; liveColor = null; rgbShots = emptyList()
        phoneSource = phone; prefs.edit().putBoolean("phoneSource", phone).apply(); sfx(Sfx.CLICK)
    }
    /** The phone camera is wanted (the Camera page binds it while this is on). */
    var phoneOn by mutableStateOf(false); private set
    var phoneFront by mutableStateOf(prefs.getBoolean("phoneFront", false)); private set
    /** Phone camera without the phone's own clean-up (noise reduction, sharpening, its tone curve): closer to the bare sensor. */
    var phoneRaw by mutableStateOf(prefs.getBoolean("phoneRaw", false)); private set
    fun togglePhoneRaw() { phoneRaw = !phoneRaw; prefs.edit().putBoolean("phoneRaw", phoneRaw).apply(); sfx(Sfx.CLICK) }
    fun flipPhone() { if (light) { if (screenLight) light = false else lightOff() }; phoneFront = !phoneFront; prefs.edit().putBoolean("phoneFront", phoneFront).apply(); sfx(Sfx.CLICK) }
    private var phoneCam: androidx.camera.core.Camera? = null
    private var phoneLast = 0L

    fun startPhone() { if (!phoneOn) { phoneOn = true; liveStarting = true; sfx(Sfx.CLICK) } }
    /**
     * Color on the Camera page. Phone camera: each colour channel goes through the camera's dithering on its own (64
     * colours, one shot). Camera cart (its sensor only sees grey): three shots through red, green and blue filters,
     * then Combine colors.
     */
    var liveColorMode by mutableStateOf(prefs.getBoolean("liveColor", false)); private set
    fun toggleLiveColor() = pickColorStyle(if (liveColorMode) ColorStyle.OFF else if (phoneSource) ColorStyle.ONCE else ColorStyle.FILTERS)
    /** The phone camera's colour picture while Color is on: each channel as its own camera photo. */
    var liveColor by mutableStateOf<ColorCombine.Layers?>(null); private set
    /** The cart's filter shots so far (red, green, blue). */
    var rgbShots by mutableStateOf<List<ByteArray>>(emptyList()); private set
    /** Shot by shot / filters: a fourth shot without a filter for the brightness (Combine colors uses it). */
    var brightShot by mutableStateOf(prefs.getBoolean("brightShot", false)); private set
    fun toggleBrightShot() { brightShot = !brightShot; prefs.edit().putBoolean("brightShot", brightShot).apply(); rgbShots = emptyList() }
    val shotsNeeded get() = if (brightShot) 4 else 3
    /** Throws away the filter shots taken so far (they stay in the library) and starts again at red. */
    fun restartShots() { if (rgbShots.isNotEmpty()) { rgbShots = emptyList(); sfx(Sfx.CLOSE) } }
    /** A Take picture still being stored: more taps wait, so quick taps can't mix up the filter shots. */
    private var snapping = false
    /** The viewfinder streamed to the local network (see [StreamServer]); off by default, off when GBCam closes. */
    var streamUrl by mutableStateOf<String?>(null); private set
    private val stream = StreamServer(
        frame = {
            val px = liveFrame
            val color = liveColor?.takeIf { liveColorMode && phoneSource }
            when {
                color != null -> Bitmap.createScaledBitmap(Bitmap.createBitmap(color.argb(), GbPicture.W, GbPicture.H, Bitmap.Config.ARGB_8888), GbPicture.W * 4, GbPicture.H * 4, false)
                px != null -> Bitmap.createScaledBitmap(PhotoRenderer.render(CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, px, deleted = false, empty = false), palette), GbPicture.W * 4, GbPicture.H * 4, false)
                else -> null
            }
        },
        version = { System.identityHashCode(liveFrame).toLong() * 31 + System.identityHashCode(liveColor) + palette.hashCode() },
    )
    fun toggleStream() {
        if (streamUrl != null) { stream.stop(); streamUrl = null; sfx(Sfx.CLOSE); return }
        try {
            stream.start()
            streamUrl = "http://${StreamServer.address(ctx) ?: "this-phone"}:${StreamServer.PORT}"
            sfx(Sfx.CLICK)
        } catch (e: Exception) { sfx(Sfx.ERROR); message = "Couldn't start the stream." }
    }

    /** Photos for the Combine colors dialog to open with (taken from the Camera page). */
    var combineRequest by mutableStateOf<List<CameraSave.Photo>?>(null)
    /** The shots of a colour photo as photos of their own, instead of the colour photo. */
    fun keepShots(shots: List<CameraSave.Photo>) = addToLibrary(shots)

    /**
     * Phone camera speed (Camera page): [GbSpeed.GAME_BOY] waits between frames as long as the real camera would
     * take to expose and read out the same scene (see [GbSpeed]), so it slows down in the dark like the real one.
     */
    var phoneSpeed by mutableStateOf(GbSpeed.entries.getOrNull(prefs.getInt("phoneSpeed", 0)) ?: GbSpeed.GAME_BOY); private set
    fun pickPhoneSpeed(s: GbSpeed) { phoneSpeed = s; prefs.edit().putInt("phoneSpeed", s.ordinal).apply(); sfx(Sfx.CLICK) }
    /** The phone camera's own exposure (ns) and ISO for the last frame, from the capture results. */
    @Volatile var phoneExposure: Pair<Long, Int>? = null
    @Volatile private var nextPhoneFrame = 0L

    /** Colour on the Camera page: off, all three at once (phone), shot by shot through simulated or real filters. */
    var colorStyle by mutableStateOf(ColorStyle.entries.getOrNull(prefs.getInt("colorStyle", -1))
        ?: if (prefs.getBoolean("liveColor", false)) ColorStyle.ONCE else ColorStyle.OFF); private set
    fun pickColorStyle(s: ColorStyle) {
        colorStyle = s; liveColorMode = s != ColorStyle.OFF; rgbShots = emptyList()
        prefs.edit().putInt("colorStyle", s.ordinal).putBoolean("liveColor", liveColorMode).apply(); sfx(Sfx.CLICK)
    }
    /** Which shot of three is next, for the guided colour styles. */
    val guided get() = liveColorMode && (!phoneSource || colorStyle == ColorStyle.STEPS || colorStyle == ColorStyle.FILTERS)

    /** Turns a phone frame into a picture with the current levels, in grey or colour. Called off the main thread. */
    fun onPhoneFrame(f: PhoneFrames.Frame) {
        if (!phoneOn) return
        val now = android.os.SystemClock.uptimeMillis()
        if (phoneSpeed != GbSpeed.PHONE) {
            if (now < nextPhoneFrame) return
            val ms = GbSpeed.frameMs(phoneExposure) / (if (phoneSpeed == GbSpeed.DOUBLE) 2 else 1)
            nextPhoneFrame = now + ms
        }
        val style = colorStyle
        val px = when {
            // Shot by shot with simulated filters: the viewfinder shows the channel the next shot is taken through.
            liveColorMode && style == ColorStyle.STEPS && rgbShots.size < 3 -> PhoneFrames.picture(PhoneFrames.rgb(f)[rgbShots.size], liveBrightness, liveContrast, liveSharpen)
            else -> PhoneFrames.picture(PhoneFrames.luma(f), liveBrightness, liveContrast, liveSharpen)
        }
        val layers = if (!liveColorMode || style != ColorStyle.ONCE) null else PhoneFrames.rgb(f).map { PhoneFrames.picture(it, liveBrightness, liveContrast, liveSharpen) }
            .let { (r, g, b) -> ColorCombine.Layers(GbPicture.W, GbPicture.H, listOf(r, g, b, null)) }
        showPhoneFrame(px, layers)
    }
    private fun showPhoneFrame(px: ByteArray, layers: ColorCombine.Layers?) = viewModelScope.launch(Dispatchers.Main) {
        if (!phoneOn) return@launch
        liveColor = layers
        if (!liveRunning) sfx(Sfx.DETECTED)
        val t = System.nanoTime(); val fps = if (phoneLast == 0L) 0f else 1e9f / (t - phoneLast).coerceAtLeast(1); phoneLast = t
        liveFrame = px; liveRunning = true; liveStarting = false
        liveFps = if (liveFps == 0f) fps else liveFps * 0.8f + fps * 0.2f
    }
    fun onPhoneCamera(cam: androidx.camera.core.Camera?) {
        phoneCam = cam
        if (cam == null) { liveRunning = false; liveStarting = false; liveFps = 0f; phoneLast = 0L; light = false }
    }
    fun onPhoneError(text: String) { phoneOn = false; liveStarting = false; sfx(Sfx.ERROR); message = text }

    /** Keeps the picture in the viewfinder in the library. */
    fun snapLive() = viewModelScope.launch {
        if (snapping) return@launch
        if (liveFrame == null) return@launch
        snapping = true
        try {
            // Front camera with its light on: the screen goes white at full brightness, the camera settles, then the shot.
            if (screenLight && light) { screenFlash = true; kotlinx.coroutines.delay(600) }
            val px = liveFrame ?: return@launch
            snapOne(px)
        } finally { snapping = false; screenFlash = false }
    }
    /** The front camera has no flash: its light is the screen, white at full brightness while a shot is taken. */
    val screenLight: Boolean get() = phoneSource && phoneFront
    var screenFlash by mutableStateOf(false); private set
    private suspend fun snapOne(px: ByteArray) {
        sfx(Sfx.SHUTTER); liveShots++
        val layers = liveColor
        if (liveColorMode && phoneSource && colorStyle == ColorStyle.ONCE && layers != null) { keepColor(layers); return }
        if (guided) {
            // One of the filter shots (red, green, blue, and maybe one without): into its slot on the viewfinder. The last
            // opens Combine colors with all of them; only what comes out of that goes into the library.
            val shots = rgbShots + px.copyOf()
            val names = SHOT_NAMES
            val photo = CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, px.copyOf(), deleted = false, empty = false, label = names[shots.size - 1])
            flyShot(photo, slot = shots.size - 1)
            rgbShots = shots
            if (shots.size < shotsNeeded) return
            // The last one is seen going in.
            for (n in 0 until 30) if (this.shots.isEmpty()) break else kotlinx.coroutines.delay(50)
            kotlinx.coroutines.delay(150)
            rgbShots = emptyList()
            combineRequest = shots.mapIndexed { i, s -> CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, s, deleted = false, empty = false, label = names[i]) }
            return
        }
        val p = CameraSave.Photo(99, -1, GbPicture.W, GbPicture.H, px.copyOf(), deleted = false, empty = false, label = if (phoneSource) "Phone camera" else "Live View")
        flyShot(p)
        try {
            library = withContext(Dispatchers.IO) { Library.add(ctx, p); Library.load(ctx) }
            message = "Taken. It's in the library."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    // ----- your own pictures, and library photos back onto the camera -----

    /** A phone picture being turned into a camera photo (shrunk to at most 1024 px), with where it's cropped. */
    var converting by mutableStateOf<Bitmap?>(null); private set
    var convertZoom by mutableStateOf(1f)
    var convertX by mutableStateOf(0.5f)
    var convertY by mutableStateOf(0.5f)
    var convertBrightness by mutableIntStateOf(GbPicture.DEFAULT_BRIGHTNESS)
    var convertContrast by mutableIntStateOf(GbPicture.DEFAULT_CONTRAST)
    /** Add a picture… in colour: three filter layers (each dithered like a camera shot) instead of one grey photo. */
    var convertColor by mutableStateOf(false)
    fun convertLayers(src: Bitmap): ColorCombine.Layers =
        cameraChannels(src, convertZoom, convertX, convertY).map { GbPicture.fromLuma(it, convertBrightness, convertContrast) }
            .let { (r, g, b) -> ColorCombine.Layers(GbPicture.W, GbPicture.H, listOf(r, g, b, null)) }

    fun startConvert(uri: Uri) = viewModelScope.launch {
        if (dsPhoto(uri)) return@launch
        try {
            val src = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it) } }
                ?: throw java.io.IOException("That file isn't a picture GBCam can open.")
            // Already a Game Boy photo: pixel for pixel, nothing to set.
            val exact = withContext(Dispatchers.Default) {
                val px = IntArray(src.width * src.height).also { src.getPixels(it, 0, src.width, 0, 0, src.width, src.height) }
                GbExact.read(px, src.width, src.height, palettes.map { it.colors })
            }
            if (exact != null) {
                val p = CameraSave.Photo(98, -1, exact.width, exact.height, exact.pixels, deleted = false, empty = false, label = "Your picture", color = exact.color)
                if (inLibrary(p)) { sfx(Sfx.CLICK); message = "It's already in the library."; return@launch }
                landing(null) { library = withContext(Dispatchers.IO) { if (exact.color != null) Library.addColor(ctx, exact.color, null, savedAt = System.currentTimeMillis()) else Library.add(ctx, p); Library.load(ctx) } }
                return@launch
            }
            converting = withContext(Dispatchers.IO) {
                val k = 1024f / maxOf(src.width, src.height)
                if (k < 1f) Bitmap.createScaledBitmap(src, (src.width * k).toInt().coerceAtLeast(1), (src.height * k).toInt().coerceAtLeast(1), true) else src
            }
            convertBrightness = GbPicture.DEFAULT_BRIGHTNESS; convertContrast = GbPicture.DEFAULT_CONTRAST
            convertZoom = 1f; convertX = 0.5f; convertY = 0.5f
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }
    fun cancelConvert() { converting = null }

    /** Keeps the converted picture in the library, from where it can be printed, shared or put on the camera. */
    fun keepConverted() = viewModelScope.launch {
        val src = converting ?: return@launch
        if (convertColor) { val l = withContext(Dispatchers.Default) { convertLayers(src) }; converting = null; keepColor(l); return@launch }
        val px = GbPicture.fromLuma(cameraLuma(src, convertZoom, convertX, convertY), convertBrightness, convertContrast)
        val p = CameraSave.Photo(98, -1, GbPicture.W, GbPicture.H, px, deleted = false, empty = false, label = "Your picture")
        try {
            val had = library.mapTo(HashSet()) { it.id }
            library = withContext(Dispatchers.IO) { Library.add(ctx, p); Library.load(ctx) }
            // From the preview straight onto its own tile.
            converting = null; sfx(Sfx.SAVED); flyShot(p, convertAt, onto = library.firstOrNull { it.id !in had }?.id); message = "It's in the library."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    /** Slots a photo put on the camera would go into: empty ones first, then ones holding deleted photos. */
    private fun freeSlots(shown: CameraSave): List<Int> {
        val inUse = shown.photos.filter { !it.deleted && it.slot >= 0 }.map { it.slot }.toSet()
        return (0 until 30).filter { it !in inUse }.sortedBy { s -> if (shown.photos.firstOrNull { it.slot == s }?.empty != false) 0 else 1 }
    }

    /** How many deleted photos would be overwritten by putting [n] photos on the camera (for the warning). */
    /**
     * What goes on the cartridge for [list]: a colour picture as its filter shots (3, or 4 with the brightness one),
     * so a later read can combine them again; the cartridge itself only shows grey.
     */
    fun forCartridge(list: List<CameraSave.Photo>): List<CameraSave.Photo> = list.flatMap { p ->
        if (p.frames != null) return@flatMap p.stills
        val layers = p.color ?: return@flatMap listOf(p)
        layers.layers.mapIndexedNotNull { ch, px -> px?.let {
            CameraSave.Photo(p.index, -1, layers.width, layers.height, it, deleted = false, empty = false,
                label = ColorCombine.Channel.entries[ch].name.lowercase().replaceFirstChar { c -> c.uppercase() }, stem = p.fileStem + "-$ch")
        } }
    }

    fun putOverwrites(n: Int): Int {
        val shown = save ?: return 0
        return freeSlots(shown).take(n).count { s -> shown.photos.firstOrNull { it.slot == s }?.empty == false }
    }

    /**
     * Writes library photos into free slots on the camera and adds them to its album, as if the camera had taken
     * them. Each gets a copy of the info block of one of the camera's own photos (owner, checksums), so the camera
     * takes it as its own. Checks the album first, then reads the whole camera again.
     */
    /** [back] = overwritten photos: they return on their new spots, like a recovered one, instead of flying off. */
    fun putOnCamera(list: List<CameraSave.Photo>, back: Boolean = false) {
        val shown = save
        if (shown == null || (!readerPresent && fileCart == null)) { sfx(Sfx.ERROR); message = "Read the cartridge first."; return }
        val pics = list.filter { it.width == GbPicture.W && it.height == GbPicture.H }
        if (pics.isEmpty()) { sfx(Sfx.ERROR); message = "Only 128 × 112 photos fit on $cartName."; return }
        // Copies fly off to the cartridge and push into the cable for as long as the write takes.
        val written = kotlinx.coroutines.CompletableDeferred<Boolean>()
        // No room left (as of the last read): it flies to the port anyway and gets bonked off, then says so.
        val room = freeSlots(shown).size
        val toFile = fileCart != null
        val going = if (back) emptyList() else libraryPhotos.filter { lp -> pics.any { it.index == lp.index } }
        if (room < pics.size && gbMode && sendLookNow != SendLook.OFF && !toFile && going.isNotEmpty()) {
            written.complete(false)
            viewModelScope.launch {
                playSend(going, move = false, toCart = true, result = written)
                message = if (room == 0) "${cartName.replaceFirstChar { it.uppercase() }} is full: delete a photo first." else "Room for $room more on $cartName."
            }
            return
        }
        val started = runOp(if (pics.size == 1) "Putting it on $cartName…" else "Putting ${pics.size} photos on $cartName…",
            onDone = { written.complete(it) }) { cam ->
            cam.checkCamera()
            checkAlbum(cam, shown)
            val info = (0 until 30).map { CameraSave.slotOffset(it) + GbPicture.INFO_AT }
                .map { shown.data.copyOfRange(it, it + GbPicture.INFO_BYTES) }.firstOrNull { GbPicture.infoLooksValid(it) }
                ?: throw java.io.IOException("Take one picture on the Game Boy first.")
            val free = freeSlots(shown)
            if (free.size < pics.size) throw java.io.IOException(
                if (free.isEmpty()) "${cartName.replaceFirstChar { it.uppercase() }} is full: delete a photo first." else "Room for ${free.size} more on $cartName.")
            var current: CameraSave = shown
            pics.forEachIndexed { k, p ->
                cam.writeRange(CameraSave.slotOffset(free[k]), GbPicture.slotPicture(p.pixels) + info)
                current = current.withAlbum(current.albumWith(free[k]))
            }
            cam.writeAlbum(current.albumState)
            val after = CameraSave(cam.readSave(onProgress())).also { progress = null }
            saveSource = sourceLabel
            withContext(Dispatchers.Main) { save = after }
            val slots = free.take(pics.size).toSet()
            if (back) revive(after.photos.filter { it.slot in slots && !it.deleted }.map { it.index }.toSet()) else sfx(Sfx.SAVED)
            message = if (pics.size == 1) "It's on $cartName now." else "${pics.size} photos are on $cartName now."
        }
        // Into the port the reader's on; into an opened backup (written in a blink): onto Cartridge in the menu, once it worked.
        if (started) viewModelScope.launch {
            if (!toFile) playSend(going, move = false, toCart = true, result = written)
            else if (written.await()) playSend(going, move = false, toFile = true)
        }
    }

    /** Whether photos can go from the open backup onto the cartridge in the reader ([copyTo] with no file). */
    val canCopyToCart get() = fileCart != null && readerPresent
    /**
     * Photos copied into another save: a backup file ([uri]; written back where it is), or, while a backup is open,
     * the cartridge in the reader (null). Into free slots, empty ones first, like Put on cartridge.
     */
    fun copyTo(list: List<CameraSave.Photo>, uri: Uri?) {
        val pics = forCartridge(list.filter { !it.empty }).filter { it.width == GbPicture.W && it.height == GbPicture.H }
        if (pics.isEmpty()) { sfx(Sfx.ERROR); message = "Only 128 × 112 photos fit on a cartridge."; return }
        val from = save
        fun said(n: Int, where: String) = if (n == 1) "It's on $where now." else "$n photos are on $where now."
        if (uri == null) {
            val written = kotlinx.coroutines.CompletableDeferred<Boolean>()
            val started = runOp(if (pics.size == 1) "Copying it to the cartridge…" else "Copying ${pics.size} photos to the cartridge…", onFile = false, onDone = { written.complete(it) }) { cam ->
                cam.checkCamera()
                val target = CameraSave(cam.readSave(onProgress())).also { progress = null }
                val (out, slots) = withPhotos(target, pics, from)
                slots.forEach { cam.writeRange(CameraSave.slotOffset(it), out.data.copyOfRange(CameraSave.slotOffset(it), CameraSave.slotOffset(it) + GbPicture.PHOTO_BYTES)) }
                cam.writeAlbum(out.albumState)
                sfx(Sfx.SAVED); message = said(slots.size, "the cartridge")
            }
            if (started) viewModelScope.launch { playSend(list, move = false, toCart = true, result = written) }
            return
        }
        if (uri == backupUri) { sfx(Sfx.ERROR); message = "That's the backup that's open."; return }
        viewModelScope.launch {
            try {
                val data = bytes(uri)
                val target = data.takeIf { it.size >= CameraSave.SAVE_SIZE }?.let { runCatching { CameraSave(it.copyOf(CameraSave.SAVE_SIZE)) }.getOrNull() }
                    ?: throw java.io.IOException("That's not a Game Boy Camera backup.")
                val (out, slots) = withContext(Dispatchers.Default) { withPhotos(target, pics, from) }
                // A backup bigger than the save (some readers add a few bytes) keeps its tail.
                withContext(Dispatchers.IO) { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(out.data + data.drop(CameraSave.SAVE_SIZE).toByteArray()) } }
                playSave(SaveFx.Kind.BACKUP)
                sfx(Sfx.SAVED); message = said(slots.size, "that backup")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
        }
    }
    /** A camera photo's info block (owner data, its own checksums), from [s]'s first valid one. */
    private fun infoOf(s: CameraSave?) = s?.let { (0 until 30).map { CameraSave.slotOffset(it) + GbPicture.INFO_AT }
        .map { o -> it.data.copyOfRange(o, o + GbPicture.INFO_BYTES) }.firstOrNull { GbPicture.infoLooksValid(it) } }
    /** [target] with [pics] in its free slots and on its album, and the slots used. */
    private fun withPhotos(target: CameraSave, pics: List<CameraSave.Photo>, from: CameraSave?): Pair<CameraSave, List<Int>> {
        val info = infoOf(target) ?: infoOf(from) ?: throw java.io.IOException("Take one picture on the Game Boy first.")
        val free = freeSlots(target)
        if (free.size < pics.size) throw java.io.IOException(if (free.isEmpty()) "That save is full: delete a photo first." else "Room for ${free.size} more there.")
        val d = target.data.copyOf()
        pics.forEachIndexed { k, p -> (GbPicture.slotPicture(p.pixels) + info).copyInto(d, CameraSave.slotOffset(free[k])) }
        var cur = CameraSave(d)
        free.take(pics.size).forEach { cur = cur.withAlbum(cur.albumWith(it)) }
        return cur to free.take(pics.size)
    }

    /** The phone's flashlight, to light up what the camera looks at. */
    var light by mutableStateOf(false); private set
    private fun lightId(): String? = runCatching {
        val cm = ctx.getSystemService(android.hardware.camera2.CameraManager::class.java)
        cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
    }.getOrNull()
    private val torch: Boolean by lazy { lightId() != null }
    /** Whether there's a light to turn on: the phone camera's own flash while it runs, otherwise the torch. */
    val hasLight: Boolean get() = if (screenLight) true else if (phoneSource) phoneCam?.cameraInfo?.hasFlashUnit() ?: (torch && !phoneFront) else torch
    fun toggleLight() {
        if (screenLight) { light = !light; sfx(Sfx.CLICK); return }
        // While the phone camera runs, the torch belongs to it.
        phoneCam?.let { cam -> runCatching { cam.cameraControl.enableTorch(!light) }; light = !light; sfx(Sfx.CLICK); return }
        val id = lightId() ?: run { message = "This phone has no light to turn on."; return }
        try {
            ctx.getSystemService(android.hardware.camera2.CameraManager::class.java).setTorchMode(id, !light)
            light = !light; sfx(Sfx.CLICK)
        } catch (e: Exception) { message = e.message }
    }
    fun lightOff() { if (light) toggleLight() }

    /** Photos "Save all" / "Share all" act on. */
    fun bulkPhotos(): List<CameraSave.Photo> = save?.photos?.filter { !it.empty && (showDeleted || !it.deleted) } ?: emptyList()

    // ----- pictures printed to a printer emulator (a microcontroller on the link cable), over USB or from a log -----
    /** Listening to a printer adapter right now. */
    var printerListening by mutableStateOf(false); private set
    /** Pictures received since listening started. */
    var printerReceived by mutableIntStateOf(0); private set
    var printerLast by mutableStateOf<CameraSave.Photo?>(null); private set
    private var printerJob: kotlinx.coroutines.Job? = null

    private fun printerLog() = PrinterLog { w, h, px ->
        val p = CameraSave.Photo(97, -1, w, h, px, deleted = false, empty = false, label = "Printer")
        runCatching { Library.add(ctx, p, System.currentTimeMillis() + printerReceived) }
        viewModelScope.launch(Dispatchers.Main) {
            printerReceived++; printerLast = p; if (!extrasOn) sfx(Sfx.SAVED)
            library = withContext(Dispatchers.IO) { Library.load(ctx) }
        }
    }

    fun listenPrinter() {
        if (printerListening) return
        printerReceived = 0; printerLast = null; printerListening = true; sfx(Sfx.CLICK)
        printerJob = viewModelScope.launch {
            try {
                val port = usb.openSerial(PrinterLog.BAUD)
                val log = printerLog()
                try {
                    withContext(Dispatchers.IO) {
                        val buf = ByteArray(4096); val line = StringBuilder()
                        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                            val n = port.read(buf, 200)
                            for (k in 0 until n) {
                                val c = buf[k].toInt().toChar()
                                if (c == '\n' || c == '\r') { if (line.isNotEmpty()) { log.line(line.toString()); line.clear() } }
                                else if (line.length < 20000) line.append(c)
                            }
                        }
                    }
                } finally {
                    // Tiles still waiting for the end of their picture come out when you stop listening.
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { runCatching { log.flush() }; runCatching { port.close() } }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message
            } finally { printerListening = false }
        }
    }
    fun stopPrinter() { printerJob?.cancel(); printerJob = null; printerListening = false }

    /** A text log from a printer emulator (saved from a serial monitor). */
    fun importPrinterLog(uri: Uri) = viewModelScope.launch {
        printerReceived = 0; printerLast = null
        try {
            withContext(Dispatchers.IO) {
                val log = printerLog()
                ctx.contentResolver.openInputStream(uri)!!.bufferedReader().useLines { lines -> lines.forEach(log::line) }
                log.flush()
            }
            kotlinx.coroutines.delay(100)
            if (printerReceived == 0) { sfx(Sfx.ERROR); message = "No pictures in that file." }
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    /**
     * Photo!'s extra rolls (see [CameraCart.readRolls]) into the library: every photo in them that isn't there
     * already, named after its roll. Nothing on the cart changes.
     */
    // ----- the camera's own frames (read from its ROM, kept on this phone only) -----
    /** Before 0.2.65 one camera's frames were kept apart, in a file of their own: now they're with the others. */
    private fun moveCartFrames() {
        val file = java.io.File(ctx.filesDir, "cartframes.bin"); if (!file.exists()) return
        viewModelScope.launch {
            val was = prefs.getInt("cartFrame", 0).takeIf { prefs.getString("frame", null) == "CART" }
            val l = keepCartFrames(withContext(Dispatchers.IO) { file.readBytes() }, "Camera")
            was?.let { n -> l.firstOrNull { it.name == "Camera ${n + 1}" }?.let { pickMyFrame(it.id) } }
            withContext(Dispatchers.IO) { file.delete() }
        }
    }
    /** For the drawn scenes (tools/Frames.kt): a camera's frames as if just read; [asked] for, or along with its photos. */
    internal fun framesCame(two: ByteArray, asked: Boolean = false) { viewModelScope.launch { val l = keepCartFrames(two, "Camera"); if (asked) framesKept(Kept(l, l), "Camera") else playFrames(l) } }
    /** The first time a camera is read its frames come along: they take about a second. How many. */
    private suspend fun fetchCartFrames(cam: CartIo): Int {
        val title = cam.checkCamera()
        if (!CartFrames.knownTitle(title)) return 0
        if (!prefs.getBoolean("cameraStamps:${CartFrames.name(title)}", false)) runCatching { keepStamps(cam.readRomBanks(CartStamps.BANK, 2), CartFrames.name(title)) }
        if (cameraSymbols.isEmpty()) runCatching { keepSymbols(cam.readRomBanks(CartSymbols.BANK, 1)) }
        if (cameraMoreFonts.size < CartFont.MORE.size) runCatching { keepMoreFonts(cam.readRomBanks(CartFont.MORE_BANK, 1)) }
        if (cameraFontData == null) runCatching { keepCameraFont(cam.readRomBanks(CartFont.BANK, 1)) }
        // Its own pictures, once per edition (8 banks: about 3 s through the reader).
        if (!cameraAlbum.containsKey(CartFrames.name(title))) runCatching {
            val b = cam.readRomBanks(CartAlbum.FIRST_BANK, CartAlbum.BANKS)
            keepAlbum(CartFrames.name(title)) { n -> b.copyOfRange((n - CartAlbum.FIRST_BANK) * 0x4000, (n - CartAlbum.FIRST_BANK + 1) * 0x4000) }
        }
        val had = kept.size; val name = CartFrames.name(title); val l = ArrayList<KeptFrame>()
        if (!prefs.getBoolean("cameraFrames:$name", false)) l += keepCartFrames(cam.readRomBanks(CartFrames.FIRST_BANK, CartFrames.BANKS), name)
        if (!prefs.getBoolean("cameraTall:$name", false)) l += keepTallFrames(cam.readRomBanks(CartFrames.TALL_BANK, CartFrames.TALL_BANKS), name)
        val new = kept.size - had
        if (new > 0) viewModelScope.launch { playFrames(l) }
        return new
    }

    fun readRolls() = runOp("Reading Photo! rolls…", onFile = false) { cam ->
        cam.checkCamera()
        val rolls = cam.readRolls(onProgress(quiet = true))
        val new = ArrayList<CameraSave.Photo>()
        val have = Library.load(ctx)
        for ((n, data) in rolls) for (p in CameraSave(data).photos.filter { !it.deleted && !it.empty }) {
            if (have.any { it.samePicture(p) }) continue
            Library.add(ctx, CameraSave.Photo(p.index, -1, p.width, p.height, p.pixels, deleted = false, empty = false, label = "Roll $n"), System.currentTimeMillis() + new.size); new += p
        }
        val lib = Library.load(ctx)
        withContext(Dispatchers.Main) {
            library = lib
            playExtra(Extra.Kind.FILM, new)
            playSend(new.take(HOPPING).mapIndexed { i, p -> CameraSave.Photo(CameraSave.RESTORE_BASE + i, -1, p.width, p.height, p.pixels, deleted = false, empty = false) }, move = false, count = new.size)
            val added = new.size
            if (rolls.isEmpty()) { sfx(Sfx.WARNING); message = "No Photo! rolls on this cart." }
            else { sfx(Sfx.SAVED); message = "${rolls.size} roll${if (rolls.size == 1) "" else "s"}, $added new photo${if (added == 1) "" else "s"} in the library." }
        }
    }

    /** The library entry behind a library photo. */
    fun libraryItem(p: CameraSave.Photo) = if (p.stereo != null) null else library.getOrNull(p.index - CameraSave.LIBRARY_BASE)

    /** A colour picture into the library, kept as its layers; [editing] replaces that entry. */
    fun keepColor(layers: ColorCombine.Layers, editing: Long? = null, from: List<CameraSave.Photo> = emptyList(),
                  channels: List<ColorCombine.Channel> = emptyList()) = viewModelScope.launch {
        pickDone++
        val shown = if (editing == null && from.isNotEmpty()) {
            val grey = layers.layers.firstOrNull { it != null } ?: ByteArray(layers.width * layers.height)
            playCombine(from, from.indices.map { i -> channels.getOrNull(i)?.ordinal ?: 3 },
                CameraSave.Photo(97, -1, layers.width, layers.height, grey, deleted = false, empty = false, color = layers), CombineMix.LIGHT)
        } else null
        landing(shown, if (editing != null) "Updated." else "It's in the library.") {
            val at = library.firstOrNull { it.id == editing }?.savedAt ?: System.currentTimeMillis()
            library = withContext(Dispatchers.IO) { Library.addColor(ctx, layers, editing, savedAt = at); Library.load(ctx) }
        }
    }

    /** A colour picture back into its photos (those not in the library already), and the colour entry removed. */
    fun splitColor(id: Long) = viewModelScope.launch {
        val item = library.firstOrNull { it.id == id } ?: return@launch
        val c = item.color ?: return@launch
        try {
            val new = ArrayList<Pair<Library.Item, Int>>()
            val now = withContext(Dispatchers.IO) {
                var n = 0
                c.layers.forEachIndexed { ch, px ->
                    if (px == null) return@forEachIndexed
                    library.firstOrNull { it.binnedAt == null && it.color == null && it.pixels.contentEquals(px) }?.let { new += it to ch; return@forEachIndexed }
                    new += Library.add(ctx, CameraSave.Photo(90 + ch, -1, c.width, c.height, px, deleted = false, empty = false,
                        label = ColorCombine.Channel.entries[ch].label), System.currentTimeMillis() + n++) to ch
                }
                Library.remove(ctx, id); Library.load(ctx)
            }
            splitInto(item, new, now)
            sfx(Sfx.SAVED); message = "Split into photos."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    /** Renders every photo for the share sheet; returns content URIs, or null if there was nothing to share. */
    suspend fun shareAllUris(only: List<CameraSave.Photo>? = null): ArrayList<Uri>? {
        val list = only ?: bulkPhotos()
        if (list.isEmpty()) { sfx(Sfx.ERROR); message = "There are no photos to share."; return null }
        busy = "Preparing photos…"
        try { return forShare { ArrayList(Storage.shareFiles(ctx, list.map { it.fileStem to exportBitmap(it) }).map { Storage.uriOf(ctx, it) }) } } finally { busy = null }
    }

    // ----- library: photos kept on the phone -----

    private var libraryState by mutableStateOf<List<Library.Item>>(emptyList())
    private var libraryLoaded = false
    /** Every change goes through here, so entries that are new (by id) get an arrival ([arrivals]). */
    var library: List<Library.Item>
        get() = libraryState
        private set(v) {
            if (libraryLoaded && gbMode && sendLookNow != SendLook.OFF) {
                val old = libraryState.mapTo(HashSet()) { it.id }
                val now = System.currentTimeMillis()
                val fresh = v.filter { it.id !in old }.map { it.id }
                fresh.forEach { arrivals[it] = now }
                // Not seen in time (the Library page wasn't opened): just there.
                if (fresh.isNotEmpty()) viewModelScope.launch {
                    // Counted from when they've been sent off.
                    kotlinx.coroutines.delay(500); while (sending != null || combining != null || keeping != null) kotlinx.coroutines.delay(200)
                    kotlinx.coroutines.delay(ARRIVAL_WAIT_MS)
                    if (!stayWrapped) fresh.forEach { if (it !in arrivalPlaying && arrivals[it] == now) arrivals.remove(it) }
                }
            }
            libraryState = v
        }
    init { viewModelScope.launch { library = withContext(Dispatchers.IO) { Library.load(ctx) }; libraryLoaded = true } }
    init { moveCartFrames(); viewModelScope.launch(Dispatchers.IO) { KeptFrames.tidy(ctx) } }
    /**
     * The other side of a trip to the library: entries that just came in (id → when). If the Library page is open
     * (or opened within [ARRIVAL_WAIT_MS]), each one arrives there ([ArrivalOverlay]); its tile stays hidden until then.
     */
    val arrivals = androidx.compose.runtime.mutableStateMapOf<Long, Long>()
    /** Settings → Effects: what was sent stays wrapped until the Library page is opened, however long that takes. */
    var stayWrapped by mutableStateOf(prefs.getBoolean("stayWrapped", false)); private set
    fun toggleStayWrapped() { stayWrapped = !stayWrapped; prefs.edit().putBoolean("stayWrapped", stayWrapped).apply(); if (!stayWrapped && !onLibraryPage) arrivals.clear() }
    /** Arrivals [ArrivalOverlay] is playing now (the timeout leaves them be). */
    val arrivalPlaying = androidx.compose.runtime.mutableStateListOf<Long>()
    /** Grid indices of the library tiles waiting for their arrival. */
    val arrivingIdx: Set<Int> by androidx.compose.runtime.derivedStateOf {
        if (arrivals.isEmpty()) emptySet() else library.mapIndexedNotNull { i, it -> if (it.id in arrivals) CameraSave.LIBRARY_BASE + i else null }.toSet()
    }
    /** The library as photos for the grid and the viewer. */
    val libraryPhotos: List<CameraSave.Photo> by androidx.compose.runtime.derivedStateOf {
        // Numbered by place in the whole library (bin included), so [libraryItem] finds them; the bin only shows
        // with "Show deleted photos", like deleted photos on the cartridge.
        library.mapIndexed { i, it -> it.photo(i) }.filter { !it.deleted || showDeleted }
    }
    /** Whether the cartridge's album can be edited now (delete, recover…). */
    val canEditCart get() = (readerPresent || fileCart != null) && busy == null && !partial
    /** Goes up when a confirmed action on a selection is done, so the page's selection clears. */
    var selectionDone by mutableIntStateOf(0)
    val libraryHasBin get() = library.any { it.binnedAt != null }
    /** Pictures in the library (not the bin) and on the cartridge (album), for the tiles' "also there" marks. */
    val libraryHashes: Set<Int> by androidx.compose.runtime.derivedStateOf { library.filter { it.binnedAt == null }.map { it.pixels.contentHashCode() }.toSet() }
    val cartHashes: Set<Int> by androidx.compose.runtime.derivedStateOf { save?.photos?.filter { !it.deleted && !it.empty }?.map { it.pixels.contentHashCode() }?.toSet() ?: emptySet() }
    fun inLibrary(p: CameraSave.Photo) = (p.inLibrary && !p.deleted) || library.any { it.binnedAt == null && it.samePicture(p) }

    /** Keeps copies of [photos] on the phone (ones already there are skipped). */
    /** Renames a library photo; blank keeps the old name. */
    fun renameLibrary(p: CameraSave.Photo, name: String) = viewModelScope.launch {
        val item = libraryItem(p) ?: return@launch
        val n = name.trim().take(40).ifEmpty { return@launch }
        try {
            library = withContext(Dispatchers.IO) { Library.rename(ctx, item, n); Library.load(ctx) }
            sfx(Sfx.CLICK)
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    fun addToLibrary(photos: List<CameraSave.Photo>) = viewModelScope.launch {
        // Kept again while still in the bin: just take it back out.
        val fromBin = library.filter { it.binnedAt != null && photos.any { p -> !p.inLibrary && it.samePicture(p) } }
        if (fromBin.isNotEmpty()) library = withContext(Dispatchers.IO) { Library.unbin(ctx, fromBin.map { it.id }); Library.load(ctx) }
        val new = photos.filter { !it.empty && !inLibrary(it) }.distinctBy { it.pixels.contentHashCode() }
        val back = photos.filter { p -> !p.inLibrary && fromBin.any { it.samePicture(p) } }
        if (new.isEmpty() && back.isNotEmpty()) {
            playSend(back, move = false); sfx(Sfx.SAVED)
            message = if (back.size == 1) "Back in the library." else "${back.size} photos back in the library."; return@launch
        }
        if (new.isEmpty()) { sfx(Sfx.CLICK); message = if (photos.size == 1) "It's already in the library." else "They're all in the library already."; return@launch }
        try {
            library = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                new.forEachIndexed { i, p -> Library.add(ctx, p, now + i) }
                Library.load(ctx)
            }
            val all = photos.filter { it in new || it in back }
            playSend(all, move = false)
            sfx(Sfx.SAVED)
            message = if (all.size == 1) "Kept ${all[0].title} in the library." else "Kept ${all.size} photos in the library."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    /**
     * Removes from the library like a delete on the cartridge: stamped and crossed out, kept 24 h in the bin (Undo,
     * Recover, or Delete forever), then gone for good.
     */
    fun removeFromLibrary(photos: List<CameraSave.Photo>) = viewModelScope.launch {
        if (photos.any { it.stereo != null }) { binStereo(photos.filter { it.stereo != null }); return@launch }
        val targets = photos.filter { it.inLibrary && !it.deleted }
        val items = targets.mapNotNull { libraryItem(it) }
        if (items.isEmpty()) return@launch
        // No bin: gone at once, with the explosion of Delete forever.
        if (binHours == 0) {
            eraseOut(targets.map { it.index }.toSet()) {
                library = withContext(Dispatchers.IO) { items.forEach { Library.remove(ctx, it.id) }; Library.load(ctx) }
            }
            message = if (items.size == 1) "Gone for good." else "${items.size} photos are gone for good."
            return@launch
        }
        animateOut(targets.map { it.index }.toSet(), soft = true) {
            library = withContext(Dispatchers.IO) { Library.bin(ctx, items.map { it.id }); Library.load(ctx) }
        }
        forgetUndos(); libUndo = items.map { it.id }
        val how = binLabel(binHours).lowercase()
        undoOffer = if (binHours < 0) (if (items.size == 1) "In the bin." else "${items.size} photos in the bin.")
            else if (items.size == 1) "In the bin for $how." else "${items.size} photos in the bin for $how."
    }

    /** Takes library photos back out of the bin, with the same return as a recovered cartridge photo. */
    private fun unbinLibrary(ids: List<Long>) = viewModelScope.launch {
        library = withContext(Dispatchers.IO) { Library.unbin(ctx, ids); Library.load(ctx) }
        revive(library.mapIndexedNotNull { i, it -> if (it.id in ids) CameraSave.LIBRARY_BASE + i else null }.toSet())
    }

    /** Library photos in the bin, deleted for good now. */
    private fun forgetLibrary(photos: List<CameraSave.Photo>) = viewModelScope.launch {
        val items = photos.filter { it.deleted || binHours == 0 }.mapNotNull { libraryItem(it) }
        if (items.isEmpty()) return@launch
        eraseOut(photos.map { it.index }.toSet()) {
            library = withContext(Dispatchers.IO) { items.forEach { Library.remove(ctx, it.id) }; Library.load(ctx) }
        }
        message = if (items.size == 1) "Gone for good." else "${items.size} photos are gone for good."
    }

    /** The library photos the last Undo would take back out of the bin. */
    private var libUndo: List<Long>? = null

    /** 1 while the deleted photos turn up, -1 while they turn away again ([turnsUp]), otherwise 0. */
    var deletedTurn by mutableIntStateOf(0); private set
    private var turning: kotlinx.coroutines.Job? = null
    /** What the box says: already off while they turn away. */
    val showDeletedOn get() = showDeleted && deletedTurn >= 0
    fun toggleShowDeleted() {
        val on = !showDeletedOn
        prefs.edit().putBoolean("showDeleted", on).apply()
        turning?.cancel()
        if (!extrasOn) { deletedTurn = 0; showDeleted = on; return }
        sfx(Sfx.SWISH); deletedTurn = if (on) 1 else -1
        if (on) showDeleted = true
        turning = viewModelScope.launch { kotlinx.coroutines.delay(TURN_MS + if (on) 150L else 0L); showDeleted = on; deletedTurn = 0 }
    }

    fun setCustomFrame(uri: Uri) = viewModelScope.launch {
        try {
            val bmp = withContext(Dispatchers.IO) {
                ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
            } ?: throw IllegalArgumentException("That file isn't a picture.")
            // The picture itself is kept (at most 1024 on its long side), so its zoom can change later.
            val keep = withContext(Dispatchers.Default) {
                val k = 1024f / maxOf(bmp.width, bmp.height)
                if (k < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(160), (bmp.height * k).toInt().coerceAtLeast(144), true) else bmp
            }
            // A see-through hole where a Super Game Boy leaves one: a border picture.
            val border = bmp.width == SgbBorder.W && bmp.height == SgbBorder.H && bmp.getPixel(128, 112) ushr 24 < 128
            val f = keepFrame(if (border) "Border" else "My frame", if (border) bmp else keep, border)
            if (border) pickAround(f.id) else pickMyFrame(f.id)
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    private fun loadCustom(): Palette {
        val s = prefs.getString("custom", null) ?: return Palettes.defaultCustom
        val c = s.split(",").mapNotNull { it.toIntOrNull() }
        return if (c.size == 4) Palettes.defaultCustom.copy(colors = c) else Palettes.defaultCustom
    }

    /** Your own frame picture redrawn in the palette's four shades. */
    private fun app() = getApplication<Application>()

    // ----- cartridge operations -----

    /** One cartridge job at a time. Separate from [busy], which other work (preparing shares) also sets. */
    private var cartBusy = false
    /** The album is shown and usable while the rest of the save (deleted photos, empty slots) still loads. */
    var partial by mutableStateOf(false); private set

    /** Runs a cart job (one at a time); [onDone] hears whether it worked. False if another job is still running. */
    /**
     * An opened backup being edited: cartridge jobs (delete, recover, put on…) run on it instead of the cartridge,
     * through the same code ([FileCart]); [saveBackup] writes it back. Reading the cartridge closes it.
     */
    private var fileCart: FileCart? = null
    private var backupUri: Uri? = null
    var backupChanged by mutableStateOf(false); private set
    val backupOpen get() = fileCart != null
    private var opOnFile = false
    private val sourceLabel get() = if (opOnFile) "Backup, edited" else "Read from cartridge"
    /** What messages call where the photos are: "the backup" while one is open, else "the cartridge". */
    private val cartName get() = if (fileCart != null) "the backup" else "the cartridge"

    /** Writes the edited backup back over the file it came from (or, if that can't be written, a new one in Download/GBCam). */
    fun saveBackup() = viewModelScope.launch {
        val f = fileCart ?: return@launch
        try {
            val where = withContext(Dispatchers.IO) {
                val ok = backupUri?.let { u -> runCatching { ctx.contentResolver.openOutputStream(u, "wt")!!.use { it.write(f.data) }; true }.getOrDefault(false) } ?: false
                if (ok) "the file" else { Storage.saveSav(ctx, f.data, "GBCamera-${Storage.stamp()}"); "Download/GBCam" }
            }
            backupChanged = false; saveSource = "Opened from file"
            playSave(SaveFx.Kind.BACKUP)
            sfx(Sfx.SAVED); message = "Backup saved to $where."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    private fun runOp(label: String, quiet: Boolean = false, onDone: ((Boolean) -> Unit)? = null,
                      /** On the opened backup, if there is one (a read of the cartridge passes false). */
                      onFile: Boolean = fileCart != null, block: suspend (CartIo) -> Unit): Boolean {
        if (busy != null || cartBusy) return false
        cartBusy = true
        var worked = false
        val file = if (onFile) fileCart else null
        if (file != null) {
            // A backup: no reader, nothing to wait for; the same job on its bytes.
            viewModelScope.launch {
                busy = label; progress = null; opOnFile = true
                try {
                    // Like the cartridge, the file changes straight away; only if it can't be written does Save backup show.
                    val written = withContext(Dispatchers.IO) {
                        block(file)
                        backupUri?.let { u -> runCatching { ctx.contentResolver.openOutputStream(u, "wt")!!.use { it.write(file.data) }; true }.getOrDefault(false) } ?: false
                    }
                    worked = true; backupChanged = !written
                } catch (e: Exception) {
                    if (!quiet) { sfx(Sfx.ERROR); message = e.message ?: e.toString() }
                } finally {
                    opOnFile = false; busy = null; progress = null; cartBusy = false; partial = false
                    onDone?.invoke(worked)
                }
            }
            return true
        }
        viewModelScope.launch { try { job(label) {
            try {
                val cart = usb.open()
                readerLabel = cart.firmware?.label
                try {
                    withContext(Dispatchers.IO) { block(CameraCart(cart).also { it.onCamera = { cartIn = true } }) }
                    worked = true
                    // The cartridge was read: the backup (if one was open) isn't what's shown anymore.
                    if (label.startsWith("Reading") || label.startsWith("Moving all")) { fileCart = null; backupUri = null; backupChanged = false }
                } finally {
                    withContext(Dispatchers.IO) { cart.close() }
                }
            } catch (e: Exception) {
                if (noCamera(e)) cartIn = false
                // LSDj in the reader: its songs instead.
                if (e is NotACamera && LsdjSave.isLsdj(e.title) && label.startsWith("Reading photos")) { lsdjNext = quiet; return@job }
                if (!quiet) { if (e is NotACamera && (e.sgb || e.saveSize > 0)) { sfx(Sfx.WARNING); gameOffer = GameOffer(e.title, e.sgb, e.saveSize) } else { sfx(Sfx.ERROR); message = e.message ?: e.toString() } }
            } } } finally {
                cartBusy = false; partial = false; quietLoad = false
                refreshReader()
                onDone?.invoke(worked)
                lsdjNext?.let { q -> lsdjNext = null; readSongs(auto = q) }
            }
        }
        return true
    }

    /**
     * The one way a long job runs, reading or writing a cartridge or reading an SD card: the busy line and bar, kept
     * going with the screen off by [CartService], whose notification follows them and says how it ended.
     */
    private suspend fun job(label: String, block: suspend () -> Unit) {
        busy = label; progress = null
        CartService.start(ctx, label)
        val watch = viewModelScope.launch { androidx.compose.runtime.snapshotFlow { busy to progress }.collect { (b, p) -> if (b != null) CartService.update(ctx, b, p) } }
        val msgBefore = message; val undoBefore = undoOffer
        try { block() } finally {
            watch.cancel()
            CartService.stop(ctx, when {
                undoOffer != undoBefore -> undoOffer
                message != msgBefore -> message
                else -> "Done: ${label.trimEnd('…').lowercase()}."
            })
            busy = null; progress = null
        }
    }

    /**
     * Progress plus a charge-up: pulses (sound and buzz) that start faint and slow and get stronger and closer together
     * as the bar fills, until the release sound when it's done.
     */
    private fun onProgress(quiet: Boolean = false): CameraCart.Progress {
        var next = 0f
        return CameraCart.Progress { done, total ->
            val p = done.toFloat() / total
            progress = p
            if (!quiet && p >= next && p < 1f) {
                if (sounds) fx.charge(p)
                if (haptics) buzz.charge(p)
                next = p + 0.07f * (1f - p) + 0.012f
            }
        }
    }

    /** [auto]: started by plugging in or opening the app; says nothing if there's no camera in the reader. */
    /**
     * QuickDump: read everything, keep every photo in the library, then free the camera's album so you can get
     * straight back to taking pictures. The pictures stay in their slots (Show deleted / Undo / Recover still work)
     * until the camera takes new ones; the album is only changed after the library copies are written.
     */
    fun quickDump() = readCamera(dump = true)

    fun readCamera(auto: Boolean = false, dump: Boolean = false) = runOp(if (dump) "Moving all: reading photos…" else "Reading photos…", quiet = auto, onFile = false) { cam ->
        // Plugged in with GBCam on screen: the photos pop in with their sounds like a tapped read. In the background, quiet.
        quietLoad = auto && !CartService.onScreen
        readSeed = System.nanoTime()
        cam.checkCamera()
        // Photos show up as they come off the cart: the album list arrives first, then each slot in turn.
        var order: List<CameraSave.Photo>? = null
        var lr: LiveRead? = null
        val ui = kotlinx.coroutines.CoroutineScope(Dispatchers.Main)
        val data = try {
            // Album list first, then the banks with the album's photos (in album order), then everything else.
            val firstSlots = { bank0: ByteArray -> CameraSave(bank0).photos.filter { !it.deleted }.sortedBy { it.index }.map { it.slot } }
            cam.readSave(onProgress(quiet = auto || loadEffect != LoadEffect.OFF || !gbMode), firstSlots) { buf, isRead ->
                if (order == null && isRead(CameraSave.ALBUM_END - 1)) {
                    order = CameraSave(buf.copyOf()).photos.filter { !it.deleted }
                    val r = LiveRead(order!!.size).also { lr = it }
                    ui.launch { live = r }
                }
                val o = order ?: return@readSave
                val r = lr!!
                val ready = o.filter { it.index !in r.photos && isRead(CameraSave.slotOffset(it.slot)) && isRead(CameraSave.slotOffset(it.slot) + PICTURE_BYTES - 1) }
                if (ready.isNotEmpty()) {
                    val snap = CameraSave(buf.copyOf())
                    val got = ready.map { w -> snap.photos.first { it.index == w.index } }
                    val snapshot = if (r.photos.size + got.size == r.count) CameraSave(buf.copyOf()) else null
                    ui.launch {
                        got.forEach { r.photos[it.index] = it }
                        if (snapshot != null) {
                            busy = "Photos are in. Reading the rest…"
                            // Once their entrance is done, the real album takes over: photos can be opened, saved
                            // and shared while the rest loads. Cart actions wait for the whole save.
                            settleIn()
                            if (live === r) { letGo(); save = snapshot; partial = true; live = null }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) { live = null }; throw e
        }
        val s = CameraSave(data)
        // Let the last photos finish their entrance before the real album takes over.
        if (lr != null && !partial) settleIn()
        // An opened backup's photos were never on this read's cartridge: not "overwritten".
        val prev = save.takeIf { fileCart == null }
        withContext(Dispatchers.Main) { updateLost(prev, s); letGo(); save = s; live = null; partial = false }
        saveSource = sourceLabel
        // The first time: the cartridge's own frames come along (about a second), so they're there in the viewer.
        val newFrames = runCatching { fetchCartFrames(cam) }.getOrDefault(0)
        val framesNote = if (newFrames > 0) " Saved its $newFrames frames too." else ""
        unlock(IntroStyle.DMG)
        sfx(Sfx.SHUTTER)
        if (!dump) { message = "Read ${s.activeCount} photo${if (s.activeCount == 1) "" else "s"} from the cartridge.$framesNote"; return@runOp }
        val keep = s.photos.filter { !it.deleted && !it.empty && it.slot >= 0 }
        if (keep.isEmpty()) { message = "No photos on the cartridge."; return@runOp }
        withContext(Dispatchers.Main) { busy = "Moving all: keeping ${keep.size} photos…" }
        val fresh = keep.filter { !inLibrary(it) }.distinctBy { it.pixels.contentHashCode() }
        library = withContext(Dispatchers.IO) { fresh.forEach { Library.add(ctx, it) }; Library.load(ctx) }
        // Only free the album once every photo is safely in the library.
        if (keep.any { !inLibrary(it) }) throw java.io.IOException("Couldn't keep them all, cartridge not changed.")
        cam.checkCamera()
        checkAlbum(cam, s)
        val album = s.albumWithout(keep.map { it.slot }.toSet())
        cam.writeAlbum(album)
        // The photos themselves fly off to the library (their spots empty); without the send, the stamp.
        if (gbMode && (truckOn || sendLookNow != SendLook.OFF)) playSend(keep, move = true, truck = truckOn) { save = s.withAlbum(album) }
        else explodeThen(keep.map { it.index }.toSet(), s.withAlbum(album), soft = true)
        undoAlbum = s.albumState; undoSlots = keep.map { it.slot }.toSet()
        sfx(Sfx.SAVED)
        undoOffer = "${keep.size} moved to the library, cartridge free.$framesNote"
    }

    /** Backs the save up first, then frees all 30 album slots (photos are gone from the camera's view). */
    /** Photos bursting into pixels on the grid right now (by index); the grid clears them once the animation ends. */
    var exploding by mutableStateOf<Set<Int>>(emptySet())
    /** True while [exploding] is a soft delete: the photos get stamped and drop away instead of blowing up. */
    var stamping by mutableStateOf(false)

    /** Plays the explosion over [indices] and only then shows [after], so the slots burst before they empty. */
    private suspend fun explodeThen(indices: Set<Int>, after: CameraSave, soft: Boolean = false) =
        animateOut(indices, soft) { save = after }

    /** How photos go when they're deleted, and how they come back. */
    internal val deleteFx = FxPick(prefs, "deleteLook", DeleteLook.entries, { it in DeleteLook.shownIn(!playerLook && !ctrLook) }) { lookFx.delete }
    val deleteLook: DeleteLook get() = deleteFx.now
    fun pickDeleteLook(l: DeleteLook?) = deleteFx.set(l)
    internal val reviveFx = FxPick(prefs, "reviveLook", ReviveLook.entries) { lookFx.revive }
    val reviveLook: ReviveLook get() = reviveFx.now
    fun pickReviveLook(l: ReviveLook?) = reviveFx.set(l)
    /** What [exploding] looks like right now. */
    var outLook by mutableStateOf(DeleteLook.STAMP); private set

    /** The photos at [indices] (cartridge or library) go, as [look]; then [then] changes what's shown. [soft]: they can be recovered. */
    private suspend fun animateOut(indices: Set<Int>, soft: Boolean, look: DeleteLook = deleteLook, then: suspend () -> Unit) {
        withContext(Dispatchers.Main) {
            // Outside GB mode they just fade.
            val l = if (gbMode) look else if (soft) DeleteLook.STAMP else DeleteLook.EXPLODE
            if (l == DeleteLook.OFF) { sfx(Sfx.CLICK); then(); return@withContext }
            stamping = soft; outLook = l
            exploding = indices
            sfx(when (l) { DeleteLook.STAMP -> Sfx.STAMP; DeleteLook.EXPLODE -> Sfx.EXPLODE; else -> Sfx.SWISH })
            val ms = l.ms + 60L * (indices.size - 1).coerceAtMost(10)
            if (l == DeleteLook.SHRED) { repeat((ms / 90).toInt()) { sendTick(0.5f + 0.2f * (it % 2)); kotlinx.coroutines.delay(90) }; kotlinx.coroutines.delay(ms % 90) }
            else if (l == DeleteLook.POOF) { val at = (l.ms * POOF_AT).toLong(); kotlinx.coroutines.delay(at); sfx(Sfx.POP); sendTick(0.8f); kotlinx.coroutines.delay(ms - at) }
            else kotlinx.coroutines.delay(ms)
            if (l == DeleteLook.FALL) sfx(Sfx.LAND)
            then()
            exploding = emptySet()
        }
    }


    /**
     * Deletes one photo from the camera's album, like the camera's own delete. Reads the camera first: if its
     * album no longer matches what is shown, nothing is written. Backs the save up before writing.
     */
    /**
     * Checks that the album on the camera is still the one on screen, by reading just the album list (74 bytes):
     * instant, where reading the whole save takes seconds.
     */
    private fun checkAlbum(cam: CartIo, shown: CameraSave) {
        if (!albumUnchanged(cam, shown)) throw changed()
    }

    private fun albumUnchanged(cam: CartIo, shown: CameraSave) =
        cam.readRange(CameraSave.ALBUM_START, CameraSave.ALBUM_END - CameraSave.ALBUM_START)
            .contentEquals(shown.data.copyOfRange(CameraSave.ALBUM_START, CameraSave.ALBUM_END))

    /**
     * The album list can come out the same after photos are deleted and taken on the Game Boy (a new picture in the
     * slot the last one left), so the pictures themselves are compared too: 3.5 KB each, a fraction of a second.
     */
    private fun pictureUnchanged(cam: CartIo, shown: CameraSave, slot: Int): Boolean {
        val at = CameraSave.slotOffset(slot)
        return cam.readRange(at, PICTURE_BYTES).contentEquals(shown.data.copyOfRange(at, at + PICTURE_BYTES))
    }

    private fun checkPictures(cam: CartIo, shown: CameraSave, slots: Collection<Int>) {
        if (slots.any { !pictureUnchanged(cam, shown, it) }) throw changed()
    }

    private fun changed() = java.io.IOException("The cartridge changed. Read it again first.")

    /** After a delete: the album as it was, to put back with Undo, and the message offering it. */
    private var undoAlbum: ByteArray? = null
    private var undoSlots: Set<Int> = emptySet()
    private var offered by mutableStateOf<String?>(null)
    var undoOffer: String? get() = offered; set(v) { offered = v; if (v != null) goneFrames = null }

    fun deletePhoto(photo: CameraSave.Photo) = deletePhotos(listOf(photo))

    fun deletePhotos(list: List<CameraSave.Photo>) {
        // The SD card's photos: off the card, with Undo, as on the cartridge.
        if (list.any { it.stereo != null && !it.inLibrary }) { deleteCardStereo(list.filter { it.stereo != null && !it.inLibrary }); return }
        if (list.any { it.inLibrary }) { removeFromLibrary(list.filter { it.inLibrary }); return }
        forgetUndos()
        val shown = save ?: return
        val targets = list.filter { it.slot >= 0 && !it.deleted }
        if (targets.isEmpty()) return
        runOp(if (targets.size == 1) "Deleting ${targets[0].title}…" else "Deleting ${targets.size} photos…") { cam ->
            cam.checkCamera()
            checkAlbum(cam, shown)
            // Deleting every photo frees them all whatever they show; otherwise make sure each one is still the same.
            if (targets.size < shown.activeCount) checkPictures(cam, shown, targets.map { it.slot })
            val album = shown.albumWithout(targets.map { it.slot }.toSet())
            cam.writeAlbum(album)
            saveSource = sourceLabel
            withContext(Dispatchers.Main) { hold() }
            explodeThen(targets.map { it.index }.toSet(), shown.withAlbum(album), soft = true)
            undoAlbum = shown.albumState; undoSlots = targets.map { it.slot }.toSet()
            undoOffer = if (targets.size == 1) "${targets[0].title} deleted from $cartName." else "${targets.size} photos deleted from $cartName."
        }
    }

    /** Puts the album back as it was before the last delete (or the library photos last put in the bin). */
    fun undoDelete() {
        goneFrames?.let { l -> goneFrames = null; sfx(Sfx.OPEN); storeKept((kept + l).sortedBy { it.id }); return }
        libUndo?.let { ids -> libUndo = null; unbinLibrary(ids); return }
        stereoUndo?.let { k -> stereoUndo = null; unbinStereo(k); return }
        cardUndo?.let { d -> cardUndo = null; recoverCard(d); return }
        val shown = save ?: return
        val old = undoAlbum ?: return
        undoAlbum = null
        runOp("Putting them back…") { cam ->
            cam.checkCamera()
            checkAlbum(cam, shown)
            checkPictures(cam, shown, undoSlots)
            cam.writeAlbum(old)
            val after = shown.withAlbum(old)
            withContext(Dispatchers.Main) {
                save = after
                revive(after.photos.filter { it.slot in undoSlots && !it.deleted }.map { it.index }.toSet())
            }
            message = "Back on $cartName."
        }
    }

    /** Settings → Effects → Erasing everything. */
    internal val eraseFx = FxPick(prefs, "eraseLook", EraseLook.entries) { lookFx.erase }
    val eraseLook: EraseLook get() = eraseFx.now
    fun pickEraseLook(l: EraseLook?) = eraseFx.set(l)
    var wiping by mutableStateOf<Wiping?>(null); private set
    /** Everything goes at once, the way it's set; plain mode just fades. */
    private suspend fun eraseOut(indices: Set<Int>, then: suspend () -> Unit) = when {
        !gbMode || eraseLook == EraseLook.EXPLODE -> animateOut(indices, false, DeleteLook.EXPLODE, then)
        eraseLook == EraseLook.SHRED -> animateOut(indices, false, DeleteLook.SHRED, then)
        eraseLook == EraseLook.OFF -> then()
        else -> withContext(Dispatchers.Main) {
            val w = Wiping(indices); wiping = w
            kotlinx.coroutines.withTimeoutOrNull(2500) { w.swept.await() }
            then(); if (wiping === w) wiping = null
        }
    }
    fun previewDelete(index: Int) = viewModelScope.launch { animateOut(setOf(index), true) { } }
    fun previewRevive(index: Int) = viewModelScope.launch { revive(setOf(index)) }
    fun previewErase(vararg index: Int) = viewModelScope.launch { eraseOut(index.toSet()) { } }

    /** FlashGBX-style full erase: wipes everything incl. Game Face and settings. Backs up first. */
    fun eraseEverything(backup: Boolean) = runOp("Erasing save data…", onFile = false) { cam ->
        cam.checkCamera()
        if (backup) {
            Storage.saveSav(ctx, cam.readSave(onProgress()), "GBCamera-backup-${Storage.stamp()}")
            progress = null
        }
        cam.writeSave(CameraSave.erasedImage(), onProgress())
        // With a backup open, that's what is on screen, and nothing happens to it.
        val before = save
        if (fileCart == null) saveSource = sourceLabel
        if (fileCart == null) eraseOut(before?.photos?.filter { !it.deleted && it.slot >= 0 }?.map { it.index }?.toSet() ?: emptySet()) { save = CameraSave(CameraSave.erasedImage()) }
        message = if (backup) "Erased. Backup in Download/GBCam." else "Save data erased."
    }

    /** A recovered photo's index while its heavenly return plays on the grid. */
    var reviving by mutableStateOf<Set<Int>>(emptySet())
    private suspend fun revive(indices: Set<Int>) = withContext(Dispatchers.Main) {
        val l = if (gbMode) reviveLook else ReviveLook.GLOW
        if (l == ReviveLook.OFF) { sfx(Sfx.CLICK); return@withContext }
        reviving = indices
        sfx(if (l == ReviveLook.GLOW) Sfx.HEAVENLY else Sfx.SAVED)
        kotlinx.coroutines.delay(l.ms)
        reviving = emptySet()
    }


    /** Puts a deleted photo back in the album, as the newest one. Its picture never left the camera. */
    fun recoverPhoto(photo: CameraSave.Photo) = recoverPhotos(listOf(photo))

    /**
     * Puts deleted photos back. A photo still where it was just goes back in the album list. If the camera changed
     * since the read (its slot may hold a new picture by now), the phone still has the photo: it's copied into a
     * free slot and added to the album the camera has now.
     */
    fun recoverPhotos(list: List<CameraSave.Photo>) {
        if (list.any { it.stereo != null }) { recoverStereo(list.filter { it.stereo != null }); return }
        if (list.any { it.inLibrary }) { unbinLibrary(list.filter { it.inLibrary && it.deleted }.mapNotNull { libraryItem(it)?.id }); return }
        val shown = save ?: return
        val targets = list.filter { it.slot >= 0 && it.deleted && !it.empty }
        if (targets.isEmpty()) return
        runOp(if (targets.size == 1) "Recovering ${targets[0].title}…" else "Recovering ${targets.size} photos…") { cam ->
            cam.checkCamera()
            val sameAlbum = albumUnchanged(cam, shown)
            var current = if (sameAlbum) shown else shown.withAlbum(cam.readRange(CameraSave.ALBUM_START, 37))
            val chosen = mutableListOf<Int>()
            var copied = false
            for (p in targets) {
                if (current.activeCount >= 30) throw java.io.IOException("${cartName.replaceFirstChar { it.uppercase() }} is full: delete a photo first.")
                val slot = if (sameAlbum && pictureUnchanged(cam, shown, p.slot)) p.slot else {
                    val inUse = current.photos.filter { !it.deleted }.map { it.slot }.toSet()
                    val keep = if (sameAlbum) targets.map { it.slot }.toSet() else emptySet()
                    val free = (0 until 30).filter { it !in inUse && it !in chosen && it !in keep }
                    if (free.isEmpty()) throw java.io.IOException("${cartName.replaceFirstChar { it.uppercase() }} is full: delete a photo first.")
                    // Prefer a slot that was empty when read, so no deleted picture gets overwritten when it needn't be.
                    val s = free.minBy { s -> if (shown.photos.firstOrNull { it.slot == s }?.empty == true) 0 else 1 }
                    val from = CameraSave.slotOffset(p.slot)
                    // Only the photo's own bytes (picture, thumbnail, its info block and copy). The rest of a slot is
                    // shared camera data (owner info in slot 0, sensor calibration in others); overwriting it with
                    // another slot's bytes can make the camera wipe the save at its next start.
                    cam.writeRange(CameraSave.slotOffset(s), shown.data.copyOfRange(from, from + CameraSave.SLOT_PHOTO_BYTES))
                    copied = true
                    s
                }
                chosen += slot
                current = current.withAlbum(current.albumWith(slot))
            }
            cam.writeAlbum(current.albumState)
            // After copying, the rest of the phone's copy is out of date, so read the camera again.
            val after = if (copied) CameraSave(cam.readSave(onProgress())).also { progress = null } else current
            saveSource = sourceLabel
            withContext(Dispatchers.Main) {
                hold(); save = after
                revive(after.photos.filter { it.slot in chosen && !it.deleted }.map { it.index }.toSet())
            }
            message = if (targets.size == 1) "${targets[0].title} is back on $cartName." else "${targets.size} photos are back on $cartName."
        }
    }

    /** Wipes deleted photos' pictures from the camera for good: they can't be recovered after this. */
    fun forgetPhotos(list: List<CameraSave.Photo>) {
        if (list.any { it.stereo != null }) { forgetStereo(list.filter { it.stereo != null }); return }
        if (list.any { it.inLibrary }) { forgetLibrary(list.filter { it.inLibrary }); return }
        val shown = save ?: return
        val targets = list.filter { it.slot >= 0 && it.deleted }
        if (targets.isEmpty()) return
        runOp(if (targets.size == 1) "Deleting ${targets[0].title} for good…" else "Deleting ${targets.size} photos for good…") { cam ->
            cam.checkCamera()
            checkAlbum(cam, shown)
            checkPictures(cam, shown, targets.map { it.slot })
            var after = shown
            for (p in targets) {
                cam.writeRange(CameraSave.slotOffset(p.slot), ByteArray(CameraSave.SLOT_PICTURE_BYTES))
                after = after.withSlotWiped(p.slot)
            }
            saveSource = sourceLabel
            withContext(Dispatchers.Main) { hold() }
            eraseOut(targets.map { it.index }.toSet()) { save = after }
            message = if (targets.size == 1) "${targets[0].title} is gone for good." else "${targets.size} photos are gone for good."
        }
    }

    fun restoreSave(uri: Uri) = viewModelScope.launch {
        val data = try {
            withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message; return@launch }
        if (data.size != CameraSave.SAVE_SIZE) { sfx(Sfx.ERROR); message = "That file is ${data.size} bytes; a Game Boy Camera save is 131072 bytes."; return@launch }
        // Some of the backup's photos hop into the cartridge and push for as long as the write takes.
        val written = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val inIt = runCatching { CameraSave(data).photos.filter { !it.deleted && !it.empty } }.getOrDefault(emptyList())
        val pics = inIt.take(3).mapIndexed { i, p -> CameraSave.Photo(CameraSave.RESTORE_BASE + i, -1, p.width, p.height, p.pixels, deleted = false, empty = false) }
        val started = runOp("Writing save…", onFile = false, onDone = { written.complete(it) }) { cam ->
            cam.checkCamera()
            val backup = cam.readSave(onProgress())
            Storage.saveSav(ctx, backup, "GBCamera-backup-${Storage.stamp()}")
            cam.writeSave(data, onProgress())
            // The cartridge is what's shown now, unless an opened backup still has unsaved changes.
            if (!backupChanged) withContext(Dispatchers.Main) {
                fileCart = null; backupUri = null
                letGo(); save = CameraSave(data); saveSource = sourceLabel
            }
            sfx(Sfx.SAVED); message = "Save written. Old one backed up."
        }
        if (started) playSend(pics, move = false, toCart = true, result = written, count = inIt.size)
    }

    // ----- files -----

    /** The page the screen should turn to. */
    var wantPage by mutableStateOf<Page?>(null)
    /** What a file has to go around photos, when it's a game or a Super Game Boy; null for anything else. */
    private suspend fun framesIn(data: ByteArray): Kept? {
        if (SuperBorders.model(data) != 0) {
            val had = kept.map { it.id }.toSet()
            val l = withContext(Dispatchers.Default) { SuperBorders.find(data) }.map { keepFrame(it.name, Bitmap.createBitmap(it.picture, SgbBorder.W, SgbBorder.H, Bitmap.Config.ARGB_8888), around = true) }
            if (l.isEmpty()) throw java.io.IOException("Couldn't find borders in that Super Game Boy.")
            return Kept(l, l.filter { it.id !in had })
        }
        val h = data.takeIf { it.size >= 0x8000 && it.size % 0x4000 == 0 }?.let { SgbBorder.Header(it) }?.takeIf { it.game } ?: return null
        return framesOf(h) { n -> data.copyOfRange((n * 0x4000).mod(data.size), (n * 0x4000).mod(data.size) + 0x4000) }
    }
    /** A Game Boy Player disc image's borders; null when [uri] isn't a disc image. Read in place: they can be 1.4 GB. */
    private suspend fun playerIn(uri: Uri): Kept? = withContext(Dispatchers.IO) {
        ctx.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
            java.io.FileInputStream(fd.fileDescriptor).channel.use { ch ->
                val read = PlayerBorders.Reader { at, n -> val b = java.nio.ByteBuffer.allocate(n); var p = at; while (b.hasRemaining()) { val k = ch.read(b, p); if (k <= 0) break; p += k }; b.array() }
                if (!PlayerBorders.isDisc(read.read(0, 0x40))) return@withContext null
                val had = kept.map { it.id }.toSet()
                val l = PlayerBorders.find(read).map { keepFrame("Player ${it.name}", Bitmap.createBitmap(it.picture, PlayerBorders.W, PlayerBorders.H, Bitmap.Config.ARGB_8888), around = true, player = true) }
                if (l.isEmpty()) throw java.io.IOException("Couldn't find Game Boy Player borders on that disc.")
                Kept(l, l.filter { it.id !in had })
            }
        }
    }
    private suspend fun bytes(uri: Uri) = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
    /** Borders and frames out of several files at once. */
    fun openGames(uris: List<Uri>, fromCard: Boolean = false) {
        if (uris.size == 1 && !fromCard) { openSaveFile(uris[0]); return }
        if (uris.isEmpty() || busy != null) return
        viewModelScope.launch {
            val all = ArrayList<KeptFrame>(); val new = ArrayList<KeptFrame>(); var bare = 0; val gens = LinkedHashSet<IntroStyle>()
            try {
                uris.forEachIndexed { i, u ->
                    busy = "Getting borders… ${i + 1} of ${uris.size}"
                    val k = try { playerIn(u) ?: bytes(u).let { d -> Consoles.of(d)?.let { gens += it }; framesIn(d) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                    if (k == null) bare++ else { all += k.all; new += k.new }
                }
            } finally { busy = null }
            gens.sortedBy { it.ordinal }.forEach { unlock(it) }
            if (all.isEmpty()) { if (gens.all { it in unlocked }) { sfx(Sfx.ERROR) }; message = "No borders or frames in those files." } else framesKept(Kept(all.distinct(), new.distinct()), null, bare)
        }
    }

    /** Files from another app: 3D ones (several at once) to 3D photos, anything else as Open a backup… takes it. */
    fun openShared(uris: List<Uri>) = viewModelScope.launch {
        val names = uris.map { fileName(it).orEmpty() }
        val three = uris.filterIndexed { i, _ -> stereoName(names[i]) || Regex("^HNI_\\d{4}\\.JPG$", RegexOption.IGNORE_CASE).matches(names[i]) }
        // A .zip of them (as several are shared), unpacked.
        val zips = uris.filterIndexed { i, _ -> names[i].endsWith(".zip", true) }
        val unzipped = withContext(Dispatchers.IO) { zips.flatMap { u -> runCatching { unzipStereo(u) }.getOrDefault(emptyList()) } }
        if (three.isNotEmpty() || unzipped.isNotEmpty()) openStereoFiles(three + unzipped)
        // 3D TV and VR pictures and videos: by their names, or a picture by its shape; a video that doesn't say is asked about.
        val rest = uris.indices.filter { uris[it] !in three && uris[it] !in zips }
        val asked = ArrayList<Triple<Uri, String, StereoImport.Split?>>(); var other: Uri? = null
        for (i in rest) { val n = names[i]; val u = uris[i]
            val split = StereoImport.splitOf(n) ?: withContext(Dispatchers.IO) { runCatching { stereoLayout(u, n) }.getOrNull() }
            // Asked every time, with what it looks like picked: a guess can be wrong. An ordinary picture opens as before.
            when {
                StereoImport.isVideo(n) || split != null && StereoImport.isPicture(n) -> asked += Triple(u, n, split)
                else -> if (other == null) other = u
            }
        }
        if (asked.isNotEmpty()) importAsk = asked
        if (three.isEmpty() && unzipped.isEmpty() && asked.isEmpty()) other?.let { openSaveFile(it) }
    }
    /** Where a picture's or video's eyes are, by its shape or by two halves alike (a video by its picture a second in). */
    private fun stereoLayout(u: Uri, n: String): StereoImport.Split? {
        val b: android.graphics.Bitmap = when {
            StereoImport.isPicture(n) -> {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
                // Striped (interlaced) ones: a piece from the middle at full size.
                runCatching { ctx.contentResolver.openInputStream(u)!!.use { st ->
                    val rd = if (android.os.Build.VERSION.SDK_INT >= 31) android.graphics.BitmapRegionDecoder.newInstance(st) else @Suppress("DEPRECATION") android.graphics.BitmapRegionDecoder.newInstance(st, false)
                    val cw = minOf(256, o.outWidth); val ch = minOf(256, o.outHeight)
                    rd!!.decodeRegion(android.graphics.Rect((o.outWidth - cw) / 2, (o.outHeight - ch) / 2, (o.outWidth + cw) / 2, (o.outHeight + ch) / 2), null).also { rd.recycle() } }
                }.getOrNull().let { c ->
                    // Some phones can't cut a piece out: then the whole, at full size, when it isn't huge.
                    val whole = c ?: if (o.outWidth * o.outHeight <= 4_000_000) ctx.contentResolver.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it) } else null
                    whole?.let { StereoImport.interlaced(luma(it), it.width, it.height)?.let { s -> return s } } }
                o.inJustDecodeBounds = false; o.inSampleSize = (o.outWidth / 256).coerceAtLeast(1)
                ctx.contentResolver.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o) } ?: return null
            }
            StereoImport.isVideo(n) -> android.media.MediaMetadataRetriever().run { try { setDataSource(ctx, u); getScaledFrameAtTime(1_000_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 256) } finally { release() } } ?: return null
            else -> return null
        }
        StereoImport.splitByLook(luma(b), b.width, b.height)?.let { return it }
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return if (StereoImport.isRedCyan(px)) StereoImport.Split.GLASSES else null
    }
    /** A small picture of [u] (a video's a second in) for the make-3D question's wiggle. */
    internal suspend fun importPreview(u: Uri, n: String): android.graphics.Bitmap? = withContext(Dispatchers.IO) { runCatching {
        if (StereoImport.isVideo(n)) android.media.MediaMetadataRetriever().run { try { setDataSource(ctx, u); getScaledFrameAtTime(1_000_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 960, 960) } finally { release() } }
        else { val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
            // Striped ones must keep every column and row: only shrunk when far too big to show.
            o.inJustDecodeBounds = false; o.inSampleSize = if (o.outWidth > 2400) 2 else 1
            ctx.contentResolver.openInputStream(u)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o) } }
    }.getOrNull() }
    /** The 3D photos and videos in a shared `.zip`, kept as files GBCam can open. */
    private fun unzipStereo(u: Uri): List<Uri> {
        val dir = java.io.File(ctx.cacheDir, "unzip").apply { deleteRecursively(); mkdirs() }; val out = ArrayList<Uri>()
        java.util.zip.ZipInputStream(ctx.contentResolver.openInputStream(u)!!.buffered()).use { z ->
            while (true) { val e = z.nextEntry ?: break
                val name = e.name.substringAfterLast('/').replace(Regex("[\\\\:]"), "_").trimStart('.')
                if (e.isDirectory || !(stereoName(name) || Regex("^HNI_\\d{4}\\.JPG$", RegexOption.IGNORE_CASE).matches(name))) continue
                val f = java.io.File(dir, name); f.outputStream().use { z.copyTo(it) }; out += Uri.fromFile(f) }
        }
        return out
    }
    /** Pictures and videos to make 3D, with the layout each looks like (null = not told): the question (null = none). */
    internal var importAsk by mutableStateOf<List<Triple<Uri, String, StereoImport.Split?>>?>(null)
    /** [u] ([name], eyes as [split]) made into a 3DS photo or video and opened with the 3D photos. */
    internal fun importStereo(u: Uri, name: String, split: StereoImport.Split) = viewModelScope.launch {
        val stem = name.substringBeforeLast('.').ifEmpty { "3D" }
        val video = StereoImport.isVideo(name)
        var made: java.io.File? = null
        job(if (video) "Making a 3DS video…" else "Making a 3D photo…") {
            made = withContext(Dispatchers.IO) {
                val dir = java.io.File(ctx.cacheDir, "import").apply { mkdirs() }
                if (video) java.io.File(dir, "$stem.AVI").takeIf { StereoImport.video(ctx, u, split, it) { p -> progress = p } }
                else ctx.contentResolver.openInputStream(u)?.use { it.readBytes() }?.let { StereoImport.photo(it, split) }?.let { java.io.File(dir, "$stem.MPO").apply { writeBytes(it) } }
            }
        }
        val f = made
        if (f == null) { sfx(Sfx.ERROR); message = "Couldn't make it 3D." } else openStereoFiles(listOf(Uri.fromFile(f)))
    }
    fun openSaveFile(uri: Uri) = viewModelScope.launch {
        if (dsPhoto(uri, flat = true)) return@launch
        // A backup takes the Cartridge page over from an open SD card.
        sdOpen = false
        try {
            if (busy == null) {
                busy = "Getting the borders…"
                val disc = try { playerIn(uri) } finally { busy = null }
                if (disc != null) { framesKept(disc, "Game Boy Player"); return@launch }
            }
            val data = bytes(uri)
            if (LsdjSave.looksLike(data)) { openSongsFile(uri, data); return@launch }
            if (LsdjPlayer.isLsdjRom(data)) { keepLsdjRom(data); return@launch }
            // A song file: kept in GBCam (or into the open save), shown on the Songs page.
            if (fileName(uri)?.substringAfterLast('.')?.lowercase() in setOf("lsdsng", "lsdprj")) {
                if (songsOn) wantPage = Page.SONGS
                addSongs(listOf(uri)); return@launch
            }
            // An Advance game: only what it unlocks.
            if (Consoles.advance(data)) { if (IntroStyle.GBA in unlocked) message = "No borders or frames in that game."; unlock(IntroStyle.GBA); return@launch }
            // A game's file: its Super Game Boy borders and frames.
            val game = SuperBorders.model(data) != 0 || data.size >= 0x8000 && data.size % 0x4000 == 0 && SgbBorder.Header(data).game
            if (game) {
                if (busy != null) return@launch
                busy = "Getting the border…"
                val got = try { framesIn(data) } finally { busy = null }
                Consoles.of(data)?.let { unlock(it) }
                if (got != null) framesKept(got, if (SuperBorders.model(data) != 0) "Super Game Boy" else gameName(SgbBorder.Header(data)))
                else message = "No borders or frames in that game."
                return@launch
            }
            // Anything else (a log, a picture, a cut-off file) gets a plain message, not a parser error.
            val s = data.takeIf { it.size >= CameraSave.SAVE_SIZE }?.let { runCatching { CameraSave(it) }.getOrNull() }
                ?: run { sfx(Sfx.ERROR); message = "That's not a Game Boy Camera backup."; return@launch }
            fileCart = FileCart(data.copyOf().copyOf(CameraSave.SAVE_SIZE)); backupUri = uri; backupChanged = false
            // Its photos are on the Cartridge page: go there first, so they're seen coming in.
            wantPage = Page.ALBUM
            for (n in 0 until 20) { kotlinx.coroutines.delay(50); if (wantPage == null && pageTurn == null && pageSwap == null) break }
            // Plays in like a read: the album's photos one after another with the backup's load-in effect.
            val effect = when (val n = backupEffectNow) { -1 -> loadEffect; -2 -> null; else -> LoadEffect.entries.getOrNull(n) ?: loadEffect }
            val inOrder = s.photos.filter { !it.deleted }.sortedBy { it.index }
            if (gbMode && effect != null && inOrder.isNotEmpty()) {
                readSeed = System.nanoTime(); quietLoad = false; loadingBackup = effect
                val r = LiveRead(inOrder.size); live = r
                try {
                    for (p in inOrder) { r.photos[p.index] = p; kotlinx.coroutines.delay(90) }
                    settleIn()
                } finally { if (live === r) live = null; loadingBackup = null; openFrom = null }
            }
            letGo(); save = s
            saveSource = "Opened from file"
            sfx(Sfx.SHUTTER)
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    fun exportSav() = viewModelScope.launch {
        val s = save ?: return@launch
        try {
            withContext(Dispatchers.IO) { Storage.saveSav(ctx, s.data, "GBCamera-${Storage.stamp()}") }
            playSave(SaveFx.Kind.BACKUP)
            sfx(Sfx.SAVED); message = "Backup saved to Download/GBCam."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    fun exportBitmap(photo: CameraSave.Photo): Bitmap = framed(photo, scale = scale, lcd = lcd)

    /**
     * Where the photo itself sits in [exportBitmap] (fractions of its width and height): drawn once all dark and once
     * all light, without the screen look, and whatever changed is the photo. For the viewer to grow out of the tile from
     * the photo, its frame or border unfolding round it.
     */
    fun photoWindow(p: CameraSave.Photo): android.graphics.RectF = runCatching {
        fun plain(v: Byte) = CameraSave.Photo(p.index, p.slot, p.width, p.height, ByteArray(p.width * p.height) { v }, false, false)
        val a = framed(plain(0)); val b = framed(plain(3))
        var l = a.width; var t = a.height; var r = -1; var bt = -1
        for (y in 0 until a.height) for (x in 0 until a.width) if (a.getPixel(x, y) != b.getPixel(x, y)) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > bt) bt = y }
        if (r < 0) android.graphics.RectF(0f, 0f, 1f, 1f)
        else android.graphics.RectF(l.toFloat() / a.width, t.toFloat() / a.height, (r + 1f) / a.width, (bt + 1f) / a.height)
    }.getOrElse { android.graphics.RectF(0f, 0f, 1f, 1f) }

    fun savePhoto(photo: CameraSave.Photo) = if (photo.frames != null) saveGif(photo.stills, photo.frameMs)
        else saveFile("Saved ${photo.title} to Pictures/GBCam.", SaveFx.Kind.PHOTO, listOf(photo)) { Storage.savePng(ctx, exportBitmap(photo), "${photo.fileStem}-${Storage.stamp()}", "") }

    /**
     * The photo exactly as the camera stores it: 128 × 112 (Last Seen 128 × 123) at ×1, in the camera's own four
     * greys, with no palette, frame, scaling or screen look. For archiving or other tools.
     */
    fun saveOriginal(photo: CameraSave.Photo) = saveFile("Saved to Pictures/GBCam/Originals.", SaveFx.Kind.PHOTO, listOf(photo), plain = true) {
        Storage.savePng(ctx, PhotoRenderer.render(photo, PRINT_GRAYS), "${photo.fileStem}-original-${Storage.stamp()}", "Originals") }

    /** Photos waiting for Save in the preview (each shown as it will be saved), before [saveAll]. */
    var saveAsk by mutableStateOf<List<CameraSave.Photo>?>(null)
    fun askSaveAll(only: List<CameraSave.Photo>? = null) {
        val list = only ?: if (save != null) bulkPhotos() else return
        if (list.isEmpty()) { sfx(Sfx.ERROR); message = "There are no photos to save."; return }
        sfx(Sfx.OPEN); saveAsk = list
    }

    fun saveAll(only: List<CameraSave.Photo>? = null) = viewModelScope.launch {
        val list = only ?: if (save != null) bulkPhotos() else return@launch
        if (list.isEmpty()) { sfx(Sfx.ERROR); message = "There are no photos to save."; return@launch }
        busy = "Saving photos…"
        try {
            val folder = Storage.stamp().take(8)
            // Pictures already saved the same way (same photo, same look) are skipped, so Save all twice doesn't copy them.
            var skipped = 0
            val saved = withContext(Dispatchers.IO) {
                val have = Storage.savedNames(ctx)
                list.filterIndexed { i, p ->
                    val bmp = exportBitmap(p); val name = Storage.contentName(p.fileStem, bmp)
                    val new = name !in have
                    if (new) Storage.savePng(ctx, bmp, name, folder) else skipped++
                    progress = (i + 1f) / list.size
                    new
                }
            }
            busy = null; progress = null
            if (saved.isNotEmpty()) playSave(SaveFx.Kind.PHOTO, saved)
            sfx(if (saved.isEmpty()) Sfx.CLICK else Sfx.SAVED)
            message = when {
                saved.isEmpty() -> "All of them were saved already."
                skipped > 0 -> "Saved ${saved.size} new photos to Pictures/GBCam/$folder ($skipped already saved)."
                else -> "Saved ${saved.size} photos to Pictures/GBCam/$folder."
            }
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message } finally { busy = null; progress = null }
    }

    // ------------------------------------------------------------------ printing

    var printers by mutableStateOf(prefs.getString("printers", "")!!.lines().mapNotNull { SavedPrinter.decode(it) }); private set
    val found = mutableStateListOf<FoundPrinter>()
    private var discoverJob: kotlinx.coroutines.Job? = null

    private fun storePrinters(list: List<SavedPrinter>) {
        printers = list
        prefs.edit().putString("printers", list.joinToString("\n") { it.encode() }).apply()
    }

    /** [p] as it is now, where it was on the list. */
    fun savePrinter(p: SavedPrinter) = storePrinters(if (printers.any { it.id == p.id }) printers.map { if (it.id == p.id) p else it } else printers + p)
    /** Takes [p] off the list; returns where it was, for [putBackPrinter]. */
    fun removePrinter(p: SavedPrinter): Int { val at = printers.indexOfFirst { it.id == p.id }; sfx(Sfx.DELETED); storePrinters(printers.filter { it.id != p.id }); return at }
    /** Undoing a Remove: the same printer (its calibration with it) back where it was, unless it's been added again. */
    fun putBackPrinter(p: SavedPrinter, at: Int) {
        if (printers.any { it.id == p.id || it.samePlace(p) }) return
        sfx(Sfx.OPEN); storePrinters(printers.toMutableList().apply { add(at.coerceIn(0, size), p) })
    }
    /** Adding a printer by hand (not the quiet updates when it moves or its roll is detected). */
    fun addPrinter(p: SavedPrinter) { sfx(Sfx.SAVED); storePrinters(printers.filter { it.id != p.id && !it.samePlace(p) } + p) }

    /** Looking for printers on the Wi-Fi right now (20 s each time). */
    var discovering by mutableStateOf(false); private set
    fun startDiscovery() {
        if (discoverJob?.isActive == true) return
        found.clear()
        discovering = true
        discoverJob = viewModelScope.launch {
            try { runCatching {
                kotlinx.coroutines.withTimeoutOrNull(20_000) {
                    PrinterNet.discover(ctx).collect { f ->
                        if (found.none { it.serviceName == f.serviceName }) found.add(f)
                        // A saved printer seen at a new address: remember the new one.
                        printers.firstOrNull { it.serviceName == f.serviceName && (it.host != f.host || it.port != f.port) }
                            ?.let { savePrinter(it.copy(host = f.host, port = f.port)) }
                    }
                }
            } } finally { discovering = false }
        }
    }

    fun stopDiscovery() { discoverJob?.cancel(); discoverJob = null; discovering = false }

    companion object {
        /** [frameInk], [aroundInk]: in the photo's palette. */
        const val FOLLOW = "photo"
        /** The greys a cartridge's frame is kept in ([PhotoRenderer.recolor]). */
        private val PRINT_FRAME = Palette("Frame", listOf(0xFFFFFF, 0xAAAAAA, 0x555555, 0x000000))
        val PRINT_GRAYS = Palette("Print", listOf(0xFFFFFF, 0xAAAAAA, 0x555555, 0x000000), "Print")
    }

    /**
     * The picture that gets printed: the plain 1× photo with its frame (no screen effect, that is for screens),
     * always in evenly spaced grays whatever palette is shown, so each of the four shades gets its own dot pattern.
     */
    private val SMOOTH_PRINT_SCALE = 5 // 800 dots wide: more than any label, so every printer dot gets its own sample

    fun printSource(photo: CameraSave.Photo): Bitmap =
        // Smooth: the picked screen look (Game Boy when off) drawn bigger than the label, in greys, finely dithered.
        // No edge shade: it is the casing's shadow on the screen, and on paper it greys the border so it can't be cropped.
        if (printSmooth) framed(photo, PRINT_GRAYS, SMOOTH_PRINT_SCALE, if (lcd.enabled) lcd.copy(bezel = false) else lcd.copy(enabled = true, bezel = false, crt = false, screen = ScreenKind.DMG))
            .let { b -> IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height); ConsoleScreens.greys(it) }
                .let { Bitmap.createBitmap(it, b.width, b.height, Bitmap.Config.ARGB_8888) } }
        else framed(photo, PRINT_GRAYS)

    /** Asks the printer which roll or tape is loaded; null if it can't be asked or doesn't answer. */
    suspend fun detectMedia(p: SavedPrinter): MediaDetect.Result? = withContext(Dispatchers.IO) {
        runCatching {
            when {
                p.model == PrinterModel.EPSON -> null
                p.isUsb -> UsbPrinter.status(ctx, p.serviceName!!)?.let { MediaDetect.fromStatus(it, p.model) }
                else -> MediaDetect.overNetwork(PrinterNet.locate(ctx, p).first, p.model)
            }
        }.getOrNull()
    }

    var printDarkness by mutableStateOf(prefs.getInt("printDarkness", PrintJobs.DARKNESS_DEFAULT)); private set
    /** Which photo the look preview shows; wraps around the album. */
    var previewPhoto by mutableStateOf(0)

    var printSmooth by mutableStateOf(prefs.getBoolean("printSmooth", false)); private set
    fun updatePrintSmooth(on: Boolean) { printSmooth = on; prefs.edit().putBoolean("printSmooth", on).apply() }
    var printFill by mutableStateOf(prefs.getBoolean("printFill", false)); private set
    fun updatePrintFill(on: Boolean) { printFill = on; prefs.edit().putBoolean("printFill", on).apply() }
    var printGrid by mutableStateOf(prefs.getBoolean("printGrid", false)); private set
    fun updatePrintGrid(on: Boolean) { printGrid = on; prefs.edit().putBoolean("printGrid", on).apply() }
    fun updatePrintDarkness(v: Int) { printDarkness = v.coerceIn(1, PrintJobs.DARKNESS_STEPS); prefs.edit().putInt("printDarkness", printDarkness).apply() }

    /** A printer's calibration for the paper or tape it has (Calibrate in the print dialog), 1 = as built. */
    fun printScale(p: SavedPrinter): Double = prefs.getFloat(scaleKey(p), 1f).toDouble()
    // Each speed darkens the paper differently, so another speed than its usual one has its own.
    private fun scaleKey(p: SavedPrinter) = "printScale:${p.id}:${p.mediaId}" + printSpeed(p).let { if (it == p.model.speeds.firstOrNull() || p.model.speeds.isEmpty()) "" else ":${it.name}" }
    /** How fast GBCam's own prints come out of [p]. */
    fun printSpeed(p: SavedPrinter): PrintSpeed = PrintSpeed.entries.getOrNull(prefs.getInt("printSpeed:${p.id}", -1))?.takeIf { it in p.model.speeds }
        ?: p.model.speeds.firstOrNull() ?: PrintSpeed.NORMAL
    fun pickPrintSpeed(p: SavedPrinter, s: PrintSpeed) { prefs.edit().putInt("printSpeed:${p.id}", s.ordinal).apply(); printScaleTick++; sfx(Sfx.CLICK) }
    var printScaleTick by mutableIntStateOf(0); private set
    fun setPrintScale(p: SavedPrinter, s: Double) {
        prefs.edit().putFloat(scaleKey(p), s.toFloat()).apply(); printScaleTick++
        updatePrintDarkness(PrintJobs.DARKNESS_DEFAULT)
    }

    fun printPreview(photo: CameraSave.Photo, media: PrintMedia, scale: Double = 1.0): Dots {
        val b = printSource(photo)
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        if (printSmooth) {
            PrintJobs.cleanWhites(px)
            // Fine dots can scale to any size, so filling the width is just cropping the empty white at the sides.
            if (printFill) {
                val (c, cw) = PrintJobs.cropWhiteSides(px, b.width, b.height)
                return PrintJobs.layout(c, cw, b.height, media, printDarkness, false, false, scale)
            }
        }
        return PrintJobs.layout(px, b.width, b.height, media, printDarkness, printGrid && !printSmooth, printFill && !printSmooth, scale)
    }

    /** [copies] of each photo, one after the other. */
    fun print(photos: List<CameraSave.Photo>, printer: SavedPrinter, copies: Int = 1) = viewModelScope.launch {
        if (photos.isEmpty()) return@launch
        busy = "Printing…"; progress = null
        var show: kotlinx.coroutines.Job? = null
        try {
            val (host, port) = if (printer.isUsb) printer.host to printer.port else PrinterNet.locate(ctx, printer)
            if (host != printer.host || port != printer.port) savePrinter(printer.copy(host = host, port = port))
            // The paper comes out while the photos go to the printer, not after.
            show = launch { playPrint(photos.flatMap { p -> List(copies) { p } }) }
            val media = printer.media
            photos.forEachIndexed { i, p ->
                val job = withContext(Dispatchers.Default) { PrintJobs.job(printPreview(p, media, printScale(printer)), media, printSpeed(printer)) }
                repeat(copies) { n ->
                    if (printer.isUsb) UsbPrinter.send(ctx, printer.serviceName!!, job) else PrinterNet.send(host, port, job)
                    if (photos.size * copies > 1) progress = (i * copies + n + 1f) / (photos.size * copies)
                }
            }
            busy = null; progress = null
            show.join()
            val times = if (copies > 1) " ×$copies" else ""
            message = if (photos.size == 1) "Sent ${photos[0].title}$times to the ${printer.model.label}." else "Sent ${photos.size} photos$times to the ${printer.model.label}."
        } catch (e: java.net.SocketTimeoutException) {
            show?.cancel()
            sfx(Sfx.ERROR); message = "The ${printer.model.label} didn't answer."
        } catch (e: java.io.IOException) {
            show?.cancel()
            sfx(Sfx.ERROR); message = "Couldn't reach the ${printer.model.label}: ${e.message}"
        } catch (e: kotlinx.coroutines.CancellationException) { show?.cancel(); throw e
        } catch (e: Exception) {
            show?.cancel()
            sfx(Sfx.ERROR); message = "Printing failed: ${e.message ?: e.toString()}"
        } finally { busy = null; progress = null }
    }

    /** Prints a strip with a row per scale in [scales], to pick the one that shows all four shades best. */
    fun printCalibration(printer: SavedPrinter, scales: List<Double> = PrintJobs.CALIBRATE_FIRST) = viewModelScope.launch {
        busy = "Printing…"; progress = null
        try {
            val (host, port) = if (printer.isUsb) printer.host to printer.port else PrinterNet.locate(ctx, printer)
            val job = withContext(Dispatchers.Default) { PrintJobs.job(PrintJobs.calibration(printer.media, scales), printer.media, printSpeed(printer)) }
            if (printer.isUsb) UsbPrinter.send(ctx, printer.serviceName!!, job) else PrinterNet.send(host, port, job)
            sfx(Sfx.PRINT); stripSeen = null
            prefs.edit().putString(stripKey(printer), scales.joinToString(" ")).apply(); printScaleTick++
        } catch (e: Exception) {
            sfx(Sfx.ERROR); message = "Couldn't reach the ${printer.model.label}: ${e.message ?: e.toString()}"
        } finally { busy = null }
    }
    private fun stripKey(p: SavedPrinter) = scaleKey(p).replaceFirst("printScale", "printStrip")
    /** The rows of the strip printed last for [p] with this paper and speed; kept, so it can be looked at later. */
    fun lastStrip(p: SavedPrinter): List<Double>? = prefs.getString(stripKey(p), null)?.split(" ")?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == PrintJobs.DARKNESS_STEPS }
    /** What [readStrip] found on a photo of printer [of]'s strip: the strip put straight, and the best between its rows. */
    class StripSeen(val of: String, val scales: List<Double>, val picture: ImageBitmap, val best: StripPhoto.Best)
    var stripSeen by mutableStateOf<StripSeen?>(null); private set
    var readingStrip by mutableStateOf(false); private set
    fun readStrip(p: SavedPrinter, uri: Uri) = viewModelScope.launch {
        val scales = lastStrip(p) ?: return@launch
        readingStrip = true; stripSeen = null
        try {
            val got = withContext(Dispatchers.Default) {
                val b = BitmapFactory.Options().run { inJustDecodeBounds = true; ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, this) }
                    // As big as fits in memory: the printer's dots are averaged as light, not by the decoder.
                    inSampleSize = 1; while (outWidth.toLong() / inSampleSize * (outHeight / inSampleSize) > 13_000_000) inSampleSize *= 2
                    inJustDecodeBounds = false; ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, this) } } ?: throw java.io.IOException("That file isn't a picture.")
                StripPhoto.read(StripPhoto.shrink(b.width, b.height) { y, row -> b.getPixels(row, 0, b.width, 0, y, b.width, 1) }).also { b.recycle() }
            }
            when (got) {
                is StripPhoto.Result.Found -> { val f = StripPhoto.FLAT
                    stripSeen = StripSeen(p.id, scales, Bitmap.createBitmap(got.read.flat, StripPhoto.W * f, StripPhoto.H * f, Bitmap.Config.ARGB_8888).asImageBitmap(), StripPhoto.best(got.read, scales)); sfx(Sfx.DETECTED) }
                StripPhoto.Result.TooFar -> { sfx(Sfx.ERROR); message = "Too far away. Fill the photo with the strip." }
                StripPhoto.Result.None -> { sfx(Sfx.ERROR); message = "Couldn't find the strip. Get all four corners in the photo." }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: OutOfMemoryError) { sfx(Sfx.ERROR); message = "That photo is too big."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message ?: "Couldn't open that photo."
        } finally { readingStrip = false; java.io.File(ctx.cacheDir, "share/strip.jpg").delete() }
    }

    fun printAll(printer: SavedPrinter) {
        val list = bulkPhotos()
        if (list.isEmpty()) { sfx(Sfx.ERROR); message = "There are no photos to print." } else print(list, printer)
    }
}

/** How long after LSDj last did something the menu music comes back. */
private const val MUSIC_BACK_MS = 30_000L

/** Game files whose frames and borders GBCam can read (Super Game Boy borders, Photo!'s frames, the Super Game Boy's own). */
private val GAME_FILES = setOf("gb", "gbc", "sgb", "sfc", "smc")
