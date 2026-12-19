package dev.vibribbonee.camdump

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val EXPLODE_MS = 650L
const val REVIVE_MS = 1300L

class CamViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()
    private val prefs = app.getSharedPreferences("settings", 0)
    private val usb = UsbAccess(app)

    // ----- state -----
    var save by mutableStateOf<CameraSave?>(null); private set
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
    val paletteIndex: Int get() = palettes.indexOfFirst { it.name == paletteName }.takeIf { it >= 0 } ?: Palettes.DEFAULT_INDEX
    var customPalette by mutableStateOf(loadCustom()); private set
    var scale by mutableStateOf(prefs.getInt("scale", 4)); private set
    var frame by mutableStateOf(runCatching { FrameMode.valueOf(prefs.getString("frame", "NONE")!!.replace("PLAIN", "MADE")) }.getOrDefault(FrameMode.NONE)); private set
    var showDeleted by mutableStateOf(prefs.getBoolean("showDeleted", false)); private set
    var customFrame by mutableStateOf<Bitmap?>(loadFrame()); private set
    var lcd by mutableStateOf(LcdSpec.decode(prefs.getString("lcd", null))); private set
    fun updateLcd(spec: LcdSpec) { sfx(Sfx.CLICK); lcd = spec; prefs.edit().putString("lcd", spec.encode()).apply() }

    var frameSpec by mutableStateOf(FrameSpec.decode(prefs.getString("frameSpec", null))); private set

    fun updateFrameSpec(spec: FrameSpec) {
        frameSpec = spec
        prefs.edit().putString("frameSpec", spec.encode()).apply()
        updateFrame(FrameMode.MADE)
    }
    /** FlashGBX's own photo frame (res/pc_frame.png, GPL-3.0). */
    val flashgbxFrame: Bitmap? = runCatching { app.assets.open("flashgbx_frame.png").use { BitmapFactory.decodeStream(it) } }.getOrNull()

    val palettes: List<Palette> get() = Palettes.builtIn + customPalette
    val palette: Palette get() = palettes.getOrElse(paletteIndex) { Palettes.builtIn[Palettes.DEFAULT_INDEX] }

    fun refreshReader() { readerPresent = usb.findDevice() != null }

    // ----- settings -----
    fun selectPalette(i: Int) { paletteName = palettes[i].name; prefs.edit().putString("paletteName", paletteName).apply() }
    fun setCustomColor(slot: Int, rgb: Int) {
        customPalette = customPalette.copy(colors = customPalette.colors.toMutableList().also { it[slot] = rgb })
        prefs.edit().putString("custom", customPalette.colors.joinToString(",")).apply()
        selectPalette(palettes.size - 1)
    }
    fun updateScale(s: Int) { scale = s.coerceIn(1, 10); prefs.edit().putInt("scale", scale).apply() }
    fun updateFrame(f: FrameMode) { frame = f; prefs.edit().putString("frame", f.name).apply() }
    var gbTheme by mutableStateOf(prefs.getBoolean("gbTheme", false)); private set
    fun toggleGbTheme() { gbTheme = !gbTheme; prefs.edit().putBoolean("gbTheme", gbTheme).apply() }

    var sounds by mutableStateOf(prefs.getBoolean("sounds", false)); private set
    private val fx = SoundFx()
    fun toggleSounds() { sounds = !sounds; prefs.edit().putBoolean("sounds", sounds).apply(); if (sounds) fx.play(Sfx.SAVED) }
    var haptics by mutableStateOf(prefs.getBoolean("haptics", false)); private set
    private val buzz by lazy { Haptics(ctx) }
    fun toggleHaptics() { haptics = !haptics; prefs.edit().putBoolean("haptics", haptics).apply(); if (haptics) buzz.play(Sfx.SAVED) }
    /** Plays the sound and the matching buzz, each if switched on. */
    fun sfx(s: Sfx) { if (sounds) fx.play(s); if (haptics) buzz.play(s) }
    override fun onCleared() { fx.release() }

    /** Photos "Save all" / "Share all" act on. */
    fun bulkPhotos(): List<CameraSave.Photo> = save?.photos?.filter { !it.empty && (showDeleted || !it.deleted) } ?: emptyList()

    /** Renders every photo for the share sheet; returns content URIs, or null if there was nothing to share. */
    suspend fun shareAllUris(): ArrayList<Uri>? {
        val list = bulkPhotos()
        if (list.isEmpty()) { sfx(Sfx.ERROR); message = "There are no photos to share."; return null }
        busy = "Preparing photos…"
        try {
            val files = withContext(Dispatchers.IO) { Storage.shareFiles(ctx, list.map { it.fileStem to exportBitmap(it) }) }
            return ArrayList(files.map { androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", it) })
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message; return null } finally { busy = null }
    }

    fun toggleShowDeleted() { showDeleted = !showDeleted; prefs.edit().putBoolean("showDeleted", showDeleted).apply() }

    fun setCustomFrame(uri: Uri) = viewModelScope.launch {
        try {
            val bmp = withContext(Dispatchers.IO) {
                ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
            } ?: throw IllegalArgumentException("That file isn't a picture.")
            if (bmp.width < 160 || bmp.height < 144) throw IllegalArgumentException("A frame must be at least 160×144 pixels (yours is ${bmp.width}×${bmp.height}).")
            withContext(Dispatchers.IO) { Storage.customFrameFile(ctx).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            customFrame = bmp
            updateFrame(FrameMode.CUSTOM)
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    private fun loadCustom(): Palette {
        val s = prefs.getString("custom", null) ?: return Palettes.defaultCustom
        val c = s.split(",").mapNotNull { it.toIntOrNull() }
        return if (c.size == 4) Palettes.defaultCustom.copy(colors = c) else Palettes.defaultCustom
    }

    private fun loadFrame(): Bitmap? = Storage.customFrameFile(app()).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    private fun app() = getApplication<Application>()

    // ----- cartridge operations -----

    private fun runOp(label: String, block: suspend (CameraCart) -> Unit) {
        if (busy != null) return
        viewModelScope.launch {
            busy = label; progress = null
            try {
                val cart = usb.open()
                readerLabel = cart.firmware?.label
                try {
                    withContext(Dispatchers.IO) { block(CameraCart(cart)) }
                } finally {
                    withContext(Dispatchers.IO) { cart.close() }
                }
            } catch (e: Exception) {
                sfx(Sfx.ERROR); message = e.message ?: e.toString()
            } finally {
                busy = null; progress = null
                refreshReader()
            }
        }
    }

    /**
     * Progress plus a charge-up: pulses (sound and buzz) that start faint and slow and get stronger and closer together
     * as the bar fills, until the release sound when it's done.
     */
    private fun onProgress(): CameraCart.Progress {
        var next = 0f
        return CameraCart.Progress { done, total ->
            val p = done.toFloat() / total
            progress = p
            if (p >= next && p < 1f) {
                if (sounds) fx.charge(p)
                if (haptics) buzz.charge(p)
                next = p + 0.07f * (1f - p) + 0.012f
            }
        }
    }

    fun readCamera() = runOp("Reading photos…") { cam ->
        cam.checkCamera()
        val data = cam.readSave(onProgress())
        val s = CameraSave(data)
        save = s
        saveSource = "Read from cartridge"
        sfx(Sfx.SHUTTER); message = "Read ${s.activeCount} photo${if (s.activeCount == 1) "" else "s"} from the camera."
    }

    /** Backs the save up first, then frees all 30 album slots (photos are gone from the camera's view). */
    /** Photos bursting into pixels on the grid right now (by index); the grid clears them once the animation ends. */
    var exploding by mutableStateOf<Set<Int>>(emptySet())

    /** Plays the explosion over [indices] and only then shows [after], so the slots burst before they empty. */
    private suspend fun explodeThen(indices: Set<Int>, after: CameraSave) {
        withContext(Dispatchers.Main) {
            exploding = indices
            sfx(Sfx.EXPLODE)
            kotlinx.coroutines.delay(EXPLODE_MS + 60L * (indices.size - 1).coerceAtMost(10))
            save = after
            exploding = emptySet()
        }
    }

    // No backup here: deleting only marks slots free. The pictures stay on the camera until new ones are taken
    // (Show deleted photos still shows them), so a .sav copy adds nothing.
    fun deleteAllPhotos() = runOp("Deleting photos…") { cam ->
        cam.checkCamera()
        cam.deleteAllPhotos()
        val before = save
        val after = before?.let { s -> CameraSave(s.data.copyOf().also { CameraSave.ALBUM_EMPTY_BLOCK.copyInto(it, 0x11B2); CameraSave.ALBUM_EMPTY_BLOCK.copyInto(it, 0x11D7) }) }
            ?: CameraSave(cam.readSave(onProgress()))
        saveSource = "Read from cartridge"
        explodeThen(before?.photos?.filter { !it.deleted && it.slot >= 0 }?.map { it.index }?.toSet() ?: emptySet(), after)
        message = "All photos deleted. They stay viewable under Show deleted photos until you take new ones."
    }

    /**
     * Deletes one photo from the camera's album, like the camera's own delete. Reads the camera first: if its
     * album no longer matches what is shown, nothing is written. Backs the save up before writing.
     */
    fun deletePhoto(photo: CameraSave.Photo) {
        val shown = save ?: return
        if (photo.slot < 0 || photo.deleted) return
        runOp("Deleting ${photo.title}…") { cam ->
            cam.checkCamera()
            // Read first to be sure the album is still the one on screen (charging up for the blast).
            val fresh = cam.readSave(onProgress())
            val current = CameraSave(fresh)
            if (!current.sameAlbumAs(shown)) {
                throw java.io.IOException("The photos on the camera changed since they were read. Read them again, then try once more.")
            }
            progress = null
            val album = current.albumWithout(photo.slot)
            cam.writeAlbum(album)
            saveSource = "Read from cartridge"
            explodeThen(setOf(photo.index), CameraSave(fresh.copyOf().also { album.copyInto(it, 0x11B2); album.copyInto(it, 0x11D7) }))
            message = "${photo.title} deleted from the camera."
        }
    }

    /** FlashGBX-style full erase: wipes everything incl. Game Face and settings. Backs up first. */
    fun eraseEverything(backup: Boolean) = runOp("Erasing save data…") { cam ->
        cam.checkCamera()
        if (backup) {
            Storage.saveSav(ctx, cam.readSave(onProgress()), "GBCamera-backup-${Storage.stamp()}")
            progress = null
        }
        cam.writeSave(CameraSave.erasedImage(), onProgress())
        val before = save
        saveSource = "Read from cartridge"
        explodeThen(before?.photos?.filter { !it.deleted && it.slot >= 0 }?.map { it.index }?.toSet() ?: emptySet(), CameraSave(CameraSave.erasedImage()))
        message = if (backup) "Save data erased. A backup was saved to Download/CamDump first." else "Save data erased."
    }

    /** A recovered photo's index while its heavenly return plays on the grid. */
    var reviving by mutableStateOf<Int?>(null)

    /** Reads the camera and makes sure the album is still the one on screen, so nothing changes the wrong photo. */
    private fun checkedRead(cam: CameraCart, shown: CameraSave): ByteArray {
        val fresh = cam.readSave(onProgress())
        if (!CameraSave(fresh).sameAlbumAs(shown)) {
            throw java.io.IOException("The photos on the camera changed since they were read. Read them again, then try once more.")
        }
        progress = null
        return fresh
    }

    /** Puts a deleted photo back in the album, as the newest one. Its picture never left the camera. */
    fun recoverPhoto(photo: CameraSave.Photo) {
        val shown = save ?: return
        if (photo.slot < 0 || !photo.deleted) return
        if (shown.activeCount >= 30) { sfx(Sfx.ERROR); message = "The album is full: delete a photo first."; return }
        runOp("Recovering ${photo.title}…") { cam ->
            cam.checkCamera()
            val current = CameraSave(checkedRead(cam, shown))
            val album = current.albumWith(photo.slot)
            cam.writeAlbum(album)
            val after = CameraSave(current.data.copyOf().also { album.copyInto(it, 0x11B2); album.copyInto(it, 0x11D7) })
            saveSource = "Read from cartridge"
            withContext(Dispatchers.Main) {
                save = after
                reviving = after.photos.first { it.slot == photo.slot }.index
                sfx(Sfx.HEAVENLY)
                kotlinx.coroutines.delay(REVIVE_MS)
                reviving = null
            }
            message = "${photo.title} is back in the album."
        }
    }

    /** Wipes a deleted photo's picture from the camera for good: it can't be recovered after this. */
    fun forgetPhoto(photo: CameraSave.Photo) {
        val shown = save ?: return
        if (photo.slot < 0 || !photo.deleted) return
        runOp("Deleting ${photo.title} for good…") { cam ->
            cam.checkCamera()
            val current = CameraSave(checkedRead(cam, shown))
            cam.writeRange(CameraSave.slotOffset(photo.slot), ByteArray(CameraSave.SLOT_PICTURE_BYTES))
            saveSource = "Read from cartridge"
            explodeThen(setOf(photo.index), current.withSlotWiped(photo.slot))
            message = "${photo.title} is gone for good."
        }
    }

    fun restoreSave(uri: Uri) = viewModelScope.launch {
        val data = try {
            withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message; return@launch }
        if (data.size != CameraSave.SAVE_SIZE) { sfx(Sfx.ERROR); message = "That file is ${data.size} bytes; a Game Boy Camera save is 131072 bytes."; return@launch }
        runOp("Writing save…") { cam ->
            cam.checkCamera()
            val backup = cam.readSave(onProgress())
            Storage.saveSav(ctx, backup, "GBCamera-backup-${Storage.stamp()}")
            cam.writeSave(data, onProgress())
            save = CameraSave(data)
            saveSource = "Read from cartridge"
            sfx(Sfx.SAVED); message = "Save written and verified. The previous save was backed up to Download/CamDump."
        }
    }

    // ----- files -----

    fun openSaveFile(uri: Uri) = viewModelScope.launch {
        try {
            val data = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
            save = CameraSave(data)
            saveSource = "Opened from file"
            sfx(Sfx.SHUTTER)
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    fun exportSav() = viewModelScope.launch {
        val s = save ?: return@launch
        try {
            withContext(Dispatchers.IO) { Storage.saveSav(ctx, s.data, "GBCamera-${Storage.stamp()}") }
            sfx(Sfx.SAVED); message = "Saved the .sav file to Download/CamDump."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    fun exportBitmap(photo: CameraSave.Photo): Bitmap = PhotoRenderer.export(photo, palette, scale, frame, customFrame, flashgbxFrame, frameSpec, lcd)

    fun savePhoto(photo: CameraSave.Photo) = viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) { Storage.savePng(ctx, exportBitmap(photo), "${photo.fileStem}-${Storage.stamp()}", "") }
            sfx(Sfx.SAVED); message = "Saved ${photo.title} to Pictures/CamDump."
        } catch (e: Exception) { sfx(Sfx.ERROR); message = e.message }
    }

    fun saveAll() = viewModelScope.launch {
        val s = save ?: return@launch
        val list = bulkPhotos()
        if (list.isEmpty()) { sfx(Sfx.ERROR); message = "There are no photos to save."; return@launch }
        busy = "Saving photos…"
        try {
            val folder = Storage.stamp()
            withContext(Dispatchers.IO) {
                list.forEachIndexed { i, p ->
                    Storage.savePng(ctx, exportBitmap(p), p.fileStem, folder)
                    progress = (i + 1f) / list.size
                }
            }
            sfx(Sfx.SAVED); message = "Saved ${list.size} photos to Pictures/CamDump/$folder."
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

    fun savePrinter(p: SavedPrinter) = storePrinters(printers.filter { it.id != p.id } + p)
    fun removePrinter(p: SavedPrinter) { sfx(Sfx.DELETED); storePrinters(printers.filter { it.id != p.id }) }
    /** Adding a printer by hand (not the quiet updates when it moves or its roll is detected). */
    fun addPrinter(p: SavedPrinter) { sfx(Sfx.SAVED); savePrinter(p) }

    fun startDiscovery() {
        if (discoverJob?.isActive == true) return
        found.clear()
        discoverJob = viewModelScope.launch {
            runCatching {
                kotlinx.coroutines.withTimeoutOrNull(20_000) {
                    PrinterNet.discover(ctx).collect { f ->
                        if (found.none { it.serviceName == f.serviceName }) found.add(f)
                        // A saved printer seen at a new address: remember the new one.
                        printers.firstOrNull { it.serviceName == f.serviceName && (it.host != f.host || it.port != f.port) }
                            ?.let { savePrinter(it.copy(host = f.host, port = f.port)) }
                    }
                }
            }
        }
    }

    fun stopDiscovery() { discoverJob?.cancel(); discoverJob = null }

    private companion object {
        val PRINT_GRAYS = Palette("Print", listOf(0xFFFFFF, 0xAAAAAA, 0x555555, 0x000000), "Print")
    }

    /**
     * The picture that gets printed: the plain 1× photo with its frame (no screen effect, that is for screens),
     * always in evenly spaced grays whatever palette is shown, so each of the four shades gets its own dot pattern.
     */
    private val SMOOTH_PRINT_SCALE = 5 // 800 dots wide: more than any label, so every printer dot gets its own sample

    fun printSource(photo: CameraSave.Photo): Bitmap =
        // Smooth: the saved look (Game Boy screen, shadow, grain) drawn bigger than the label and finely dithered.
        // No edge shade: it is the casing's shadow on the screen, and on paper it greys the border so it can't be cropped.
        if (printSmooth) PhotoRenderer.export(photo, PRINT_GRAYS, SMOOTH_PRINT_SCALE, frame, customFrame, flashgbxFrame, frameSpec, lcd.copy(enabled = true, bezel = false))
        else PhotoRenderer.export(photo, PRINT_GRAYS, 1, frame, customFrame, flashgbxFrame, frameSpec)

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

    fun printPreview(photo: CameraSave.Photo, media: PrintMedia): Dots {
        val b = printSource(photo)
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        if (printSmooth) {
            PrintJobs.cleanWhites(px)
            // Fine dots can scale to any size, so filling the width is just cropping the empty white at the sides.
            if (printFill) {
                val (c, cw) = PrintJobs.cropWhiteSides(px, b.width, b.height)
                return PrintJobs.layout(c, cw, b.height, media, printDarkness, false, false)
            }
        }
        return PrintJobs.layout(px, b.width, b.height, media, printDarkness, printGrid && !printSmooth, printFill && !printSmooth)
    }

    fun print(photos: List<CameraSave.Photo>, printer: SavedPrinter) = viewModelScope.launch {
        if (photos.isEmpty()) return@launch
        busy = "Printing…"; progress = null
        try {
            val (host, port) = if (printer.isUsb) printer.host to printer.port else PrinterNet.locate(ctx, printer)
            if (host != printer.host || port != printer.port) savePrinter(printer.copy(host = host, port = port))
            val media = printer.media
            photos.forEachIndexed { i, p ->
                val job = withContext(Dispatchers.Default) {
                    val d = printPreview(p, media)
                    when (media) {
                        is QlMedia -> PrintJobs.brotherQl(d, media)
                        is PtTape -> PrintJobs.brotherPt(d, media)
                        is ReceiptPaper -> PrintJobs.escPos(d)
                    }
                }
                if (printer.isUsb) UsbPrinter.send(ctx, printer.serviceName!!, job) else PrinterNet.send(host, port, job)
                if (photos.size > 1) progress = (i + 1f) / photos.size
            }
            sfx(Sfx.PRINT); message = if (photos.size == 1) "Sent ${photos[0].title} to the ${printer.model.label}." else "Sent ${photos.size} photos to the ${printer.model.label}."
        } catch (e: java.net.SocketTimeoutException) {
            sfx(Sfx.ERROR); message = "The ${printer.model.label} didn't answer. Check that it is on and on this Wi-Fi."
        } catch (e: java.io.IOException) {
            sfx(Sfx.ERROR); message = "Couldn't reach the ${printer.model.label}: ${e.message}"
        } catch (e: Exception) {
            sfx(Sfx.ERROR); message = "Printing failed: ${e.message ?: e.toString()}"
        } finally { busy = null; progress = null }
    }

    fun printAll(printer: SavedPrinter) {
        val list = bulkPhotos()
        if (list.isEmpty()) { sfx(Sfx.ERROR); message = "There are no photos to print." } else print(list, printer)
    }
}
