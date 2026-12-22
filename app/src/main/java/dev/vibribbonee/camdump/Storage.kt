package dev.vibribbonee.camdump

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves into the phone's shared Pictures/GBCam and Download/GBCam folders (no permission needed on Android 10+). */
object Storage {
    const val FOLDER = "GBCam"

    fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    /** The names (without .png) of the pictures GBCam already saved, in any of its folders. */
    fun savedNames(context: Context): Set<String> = runCatching {
        context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media.DISPLAY_NAME),
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?", arrayOf("${Environment.DIRECTORY_PICTURES}/$FOLDER/%"), null)?.use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0).removeSuffix(".png")) }
        }.orEmpty()
    }.getOrDefault(emptySet())

    /** A name that's the same every time the same picture is saved the same way, so Save all can skip it. */
    fun contentName(stem: String, bitmap: Bitmap): String {
        val px = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
        return "$stem-%08x".format(px.contentHashCode() xor (bitmap.width * 31 + bitmap.height))
    }

    fun savePng(context: Context, bitmap: Bitmap, name: String, subfolder: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER/$subfolder")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Couldn't create the picture file")
        resolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    fun saveSav(context: Context, data: ByteArray, name: String): Uri = saveDownload(context, data, "$name.sav")

    /** [data] as [fileName] in Download/GBCam, or a folder in it ([sub]). */
    fun saveDownload(context: Context, data: ByteArray, fileName: String, sub: String = "", mime: String = "application/octet-stream"): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER" + if (sub.isEmpty()) "" else "/$sub")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Couldn't create the save file")
        resolver.openOutputStream(uri)!!.use { it.write(data) }
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    data class Taken(val name: String, val uri: Uri, val at: Long, val size: Long)
    /** The 3D photos GBCam took (Download/GBCam/3D, `.MPO`): ones thrown away with another app are gone from it. */
    fun taken3d(context: Context): List<Taken> = runCatching {
        val c = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        context.contentResolver.query(c, arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.DATE_ADDED, MediaStore.Downloads.SIZE),
            "${MediaStore.Downloads.RELATIVE_PATH} = ?", arrayOf("${Environment.DIRECTORY_DOWNLOADS}/$FOLDER/3D/"), null)?.use { q -> buildList {
            while (q.moveToNext()) { val n = q.getString(1) ?: continue
                if (n.endsWith(".mpo", true)) add(Taken(n, android.content.ContentUris.withAppendedId(c, q.getLong(0)), q.getLong(2) * 1000, q.getLong(3))) } } }
    }.getOrNull().orEmpty()

    /** A file of GBCam's as a link another app can read (the share sheet's): the one place it's made. */
    fun uriOf(context: Context, f: File): android.net.Uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", f)

    /** The one folder share sheets read from, emptied first: what was shared before goes. */
    fun shareDir(context: Context): File = File(context.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }

    /** Several PNGs for one share sheet; replaces whatever was shared before. */
    fun shareFiles(context: Context, items: List<Pair<String, Bitmap>>): List<File> {
        val dir = shareDir(context)
        return items.map { (name, bmp) -> File(dir, "$name.png").also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    }

    /** An animated GIF to Pictures/GBCam. */
    fun saveGif(context: Context, data: ByteArray, name: String): Uri = saveImage(context, data, "$name.gif", "image/gif")

    /**
     * Picture bytes made elsewhere (a GIF, a JPEG) as [fileName] in Pictures/GBCam, or a folder in it ([sub]); a video
     * (a `video/` [mime]) the same way in Movies/GBCam.
     */
    fun saveImage(context: Context, data: ByteArray, fileName: String, mime: String, sub: String = ""): Uri {
        val video = mime.startsWith("video/")
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES}/$FOLDER" + if (sub.isEmpty()) "" else "/$sub")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("Couldn't create the file")
        resolver.openOutputStream(uri)!!.use { it.write(data) }
        values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    /** A file for one share sheet, in the share folder. */
    fun shareBytes(context: Context, name: String, data: ByteArray): File {
        val dir = shareDir(context)
        return File(dir, name).also { it.writeBytes(data) }
    }
}
