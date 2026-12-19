package dev.vibribbonee.camdump

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    var paletteIndex by mutableStateOf(prefs.getInt("palette", Palettes.DEFAULT_INDEX)); private set
    var customPalette by mutableStateOf(loadCustom()); private set
    var scale by mutableStateOf(prefs.getInt("scale", 4)); private set
    var frame by mutableStateOf(runCatching { FrameMode.valueOf(prefs.getString("frame", "NONE")!!.replace("PLAIN", "MADE")) }.getOrDefault(FrameMode.NONE)); private set
    var showDeleted by mutableStateOf(prefs.getBoolean("showDeleted", false)); private set
    var customFrame by mutableStateOf<Bitmap?>(loadFrame()); private set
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
    fun selectPalette(i: Int) { paletteIndex = i; prefs.edit().putInt("palette", i).apply() }
    fun setCustomColor(slot: Int, rgb: Int) {
        customPalette = customPalette.copy(colors = customPalette.colors.toMutableList().also { it[slot] = rgb })
        prefs.edit().putString("custom", customPalette.colors.joinToString(",")).apply()
        selectPalette(palettes.size - 1)
    }
    fun updateScale(s: Int) { scale = s.coerceIn(1, 10); prefs.edit().putInt("scale", scale).apply() }
    fun updateFrame(f: FrameMode) { frame = f; prefs.edit().putString("frame", f.name).apply() }
    var gbTheme by mutableStateOf(prefs.getBoolean("gbTheme", false)); private set
    fun toggleGbTheme() { gbTheme = !gbTheme; prefs.edit().putBoolean("gbTheme", gbTheme).apply() }

    /** Photos "Save all" / "Share all" act on. */
    fun bulkPhotos(): List<CameraSave.Photo> = save?.photos?.filter { !it.empty && (showDeleted || !it.deleted) } ?: emptyList()

    /** Renders every photo for the share sheet; returns content URIs, or null if there was nothing to share. */
    suspend fun shareAllUris(): ArrayList<Uri>? {
        val list = bulkPhotos()
        if (list.isEmpty()) { message = "There are no photos to share."; return null }
        busy = "Preparing photos…"
        try {
            val files = withContext(Dispatchers.IO) { Storage.shareFiles(ctx, list.map { it.fileStem to exportBitmap(it) }) }
            return ArrayList(files.map { androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", it) })
        } catch (e: Exception) { message = e.message; return null } finally { busy = null }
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
        } catch (e: Exception) { message = e.message }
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
                message = e.message ?: e.toString()
            } finally {
                busy = null; progress = null
                refreshReader()
            }
        }
    }

    private fun onProgress(): CameraCart.Progress = CameraCart.Progress { done, total -> progress = done.toFloat() / total }

    fun readCamera() = runOp("Reading photos…") { cam ->
        cam.checkCamera()
        val data = cam.readSave(onProgress())
        val s = CameraSave(data)
        save = s
        saveSource = "Read from cartridge"
        message = "Read ${s.activeCount} photo${if (s.activeCount == 1) "" else "s"} from the camera."
    }

    /** Backs the save up first, then frees all 30 album slots (photos are gone from the camera's view). */
    fun deleteAllPhotos() = runOp("Deleting photos…") { cam ->
        cam.checkCamera()
        val backup = cam.readSave(onProgress())
        Storage.saveSav(ctx, backup, "GBCamera-backup-${Storage.stamp()}")
        progress = null
        cam.deleteAllPhotos()
        save = CameraSave(cam.readSave(onProgress()))
        saveSource = "Read from cartridge"
        message = "All photos deleted. A backup was saved to Download/CamDump first."
    }

    /** FlashGBX-style full erase: wipes everything incl. Game Face and settings. Backs up first. */
    fun eraseEverything() = runOp("Erasing save data…") { cam ->
        cam.checkCamera()
        val backup = cam.readSave(onProgress())
        Storage.saveSav(ctx, backup, "GBCamera-backup-${Storage.stamp()}")
        cam.writeSave(CameraSave.erasedImage(), onProgress())
        save = CameraSave(CameraSave.erasedImage())
        saveSource = "Read from cartridge"
        message = "Save data erased. A backup was saved to Download/CamDump first."
    }

    fun restoreSave(uri: Uri) = viewModelScope.launch {
        val data = try {
            withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
        } catch (e: Exception) { message = e.message; return@launch }
        if (data.size != CameraSave.SAVE_SIZE) { message = "That file is ${data.size} bytes; a Game Boy Camera save is 131072 bytes."; return@launch }
        runOp("Writing save…") { cam ->
            cam.checkCamera()
            val backup = cam.readSave(onProgress())
            Storage.saveSav(ctx, backup, "GBCamera-backup-${Storage.stamp()}")
            cam.writeSave(data, onProgress())
            save = CameraSave(data)
            saveSource = "Read from cartridge"
            message = "Save written and verified. The previous save was backed up to Download/CamDump."
        }
    }

    // ----- files -----

    fun openSaveFile(uri: Uri) = viewModelScope.launch {
        try {
            val data = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
            save = CameraSave(data)
            saveSource = "Opened from file"
        } catch (e: Exception) { message = e.message }
    }

    fun exportSav() = viewModelScope.launch {
        val s = save ?: return@launch
        try {
            withContext(Dispatchers.IO) { Storage.saveSav(ctx, s.data, "GBCamera-${Storage.stamp()}") }
            message = "Saved the .sav file to Download/CamDump."
        } catch (e: Exception) { message = e.message }
    }

    fun exportBitmap(photo: CameraSave.Photo): Bitmap = PhotoRenderer.export(photo, palette, scale, frame, customFrame, flashgbxFrame, frameSpec)

    fun savePhoto(photo: CameraSave.Photo) = viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) { Storage.savePng(ctx, exportBitmap(photo), "${photo.fileStem}-${Storage.stamp()}", "") }
            message = "Saved ${photo.title} to Pictures/CamDump."
        } catch (e: Exception) { message = e.message }
    }

    fun saveAll() = viewModelScope.launch {
        val s = save ?: return@launch
        val list = bulkPhotos()
        if (list.isEmpty()) { message = "There are no photos to save."; return@launch }
        busy = "Saving photos…"
        try {
            val folder = Storage.stamp()
            withContext(Dispatchers.IO) {
                list.forEachIndexed { i, p ->
                    Storage.savePng(ctx, exportBitmap(p), p.fileStem, folder)
                    progress = (i + 1f) / list.size
                }
            }
            message = "Saved ${list.size} photos to Pictures/CamDump/$folder."
        } catch (e: Exception) { message = e.message } finally { busy = null; progress = null }
    }
}
