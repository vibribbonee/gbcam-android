package dev.vibribbonee.camdump

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Photos kept on the phone: the camera's own pixel data (not a PNG), so they can still be shown in any palette, frame
 * and size, printed and shared, after the camera has been erased or the photo deleted. One small file per photo in
 * the app's private storage (128×112 pixels plus a few bytes).
 */
object Library {
    class Item(val id: Long, val savedAt: Long, val from: String, val width: Int, val height: Int, val pixels: ByteArray) {
        /** As a photo for the viewer, numbered after the camera's own. */
        fun photo(n: Int): CameraSave.Photo {
            val day = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(savedAt))
            return CameraSave.Photo(CameraSave.LIBRARY_BASE + n, -1, width, height, pixels, deleted = false, empty = false,
                label = "$from · $day", stem = "GBCam-library-$id")
        }
        fun samePicture(p: CameraSave.Photo) = p.width == width && p.height == height && p.pixels.contentEquals(pixels)
    }

    private const val MAGIC = "GBCL"
    private const val VERSION = 1

    fun encode(item: Item): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { o ->
            o.writeBytes(MAGIC); o.writeByte(VERSION)
            o.writeLong(item.id); o.writeLong(item.savedAt); o.writeUTF(item.from)
            o.writeShort(item.width); o.writeShort(item.height)
            // Four pixels per byte, like the camera packs them (values 0..3).
            val packed = ByteArray((item.pixels.size + 3) / 4)
            item.pixels.forEachIndexed { i, v -> packed[i / 4] = (packed[i / 4].toInt() or ((v.toInt() and 3) shl ((i % 4) * 2))).toByte() }
            o.write(packed)
        }
    }.toByteArray()

    fun decode(data: ByteArray): Item? = runCatching {
        DataInputStream(data.inputStream()).use { i ->
            val magic = ByteArray(4).also { i.readFully(it) }
            if (String(magic, Charsets.US_ASCII) != MAGIC || i.readUnsignedByte() != VERSION) return null
            val id = i.readLong(); val at = i.readLong(); val from = i.readUTF()
            val w = i.readUnsignedShort(); val h = i.readUnsignedShort()
            if (w !in 1..256 || h !in 1..256) return null
            val packed = ByteArray((w * h + 3) / 4).also { i.readFully(it) }
            Item(id, at, from, w, h, ByteArray(w * h) { k -> ((packed[k / 4].toInt() shr ((k % 4) * 2)) and 3).toByte() })
        }
    }.getOrNull()

    private fun dir(ctx: Context) = File(ctx.filesDir, "library").apply { mkdirs() }

    /** Everything kept, newest first. */
    fun load(ctx: Context): List<Item> =
        dir(ctx).listFiles { f -> f.name.endsWith(".gbcl") }.orEmpty().mapNotNull { decode(it.readBytes()) }.sortedByDescending { it.savedAt }

    fun add(ctx: Context, p: CameraSave.Photo, now: Long = System.currentTimeMillis()): Item {
        val item = Item(now * 100 + (p.index % 100), now, p.title, p.width, p.height, p.pixels.copyOf())
        File(dir(ctx), "${item.id}.gbcl").writeBytes(encode(item))
        return item
    }

    fun remove(ctx: Context, id: Long) { File(dir(ctx), "$id.gbcl").delete() }
}
