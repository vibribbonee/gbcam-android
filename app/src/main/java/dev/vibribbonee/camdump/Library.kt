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
    class Item(val id: Long, val savedAt: Long, val from: String, val width: Int, val height: Int, val pixels: ByteArray,
               val color: ColorCombine.Layers? = null) {
        /** As a photo for the viewer, numbered after the camera's own. */
        fun photo(n: Int): CameraSave.Photo {
            val day = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(savedAt))
            return CameraSave.Photo(CameraSave.LIBRARY_BASE + n, -1, width, height, pixels, deleted = false, empty = false,
                label = "$from · $day", stem = "GBCam-library-$id", color = color)
        }
        fun samePicture(p: CameraSave.Photo) = p.width == width && p.height == height && p.pixels.contentEquals(pixels)
    }

    private const val MAGIC = "GBCL"
    /** 1: grey photos. 2: adds the colour layers (a count, then per layer: channel, strength, pixels). */
    private const val VERSION = 2

    fun encode(item: Item): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { o ->
            o.writeBytes(MAGIC); o.writeByte(VERSION)
            o.writeLong(item.id); o.writeLong(item.savedAt); o.writeUTF(item.from)
            o.writeShort(item.width); o.writeShort(item.height)
            o.write(pack(item.pixels))
            val c = item.color
            val layers = c?.layers?.withIndex()?.filter { it.value != null }.orEmpty()
            o.writeByte(layers.size)
            for ((ch, px) in layers) { o.writeByte(ch); o.writeFloat(c!!.gains[ch]); o.write(pack(px!!)) }
        }
    }.toByteArray()

    fun decode(data: ByteArray): Item? = runCatching {
        DataInputStream(data.inputStream()).use { i ->
            val magic = ByteArray(4).also { i.readFully(it) }
            val version = i.readUnsignedByte()
            if (String(magic, Charsets.US_ASCII) != MAGIC || version !in 1..VERSION) return null
            val id = i.readLong(); val at = i.readLong(); val from = i.readUTF()
            val w = i.readUnsignedShort(); val h = i.readUnsignedShort()
            if (w !in 1..256 || h !in 1..256) return null
            fun unpack(): ByteArray { val packed = ByteArray((w * h + 3) / 4).also { i.readFully(it) }
                return ByteArray(w * h) { k -> ((packed[k / 4].toInt() shr ((k % 4) * 2)) and 3).toByte() } }
            val px = unpack()
            var color: ColorCombine.Layers? = null
            if (version >= 2) {
                val n = i.readUnsignedByte()
                if (n > 0) {
                    val layers = arrayOfNulls<ByteArray>(4); val gains = FloatArray(4) { 1f }
                    repeat(n) { val ch = i.readUnsignedByte().coerceIn(0, 3); gains[ch] = i.readFloat(); layers[ch] = unpack() }
                    color = ColorCombine.Layers(w, h, layers.toList(), gains)
                }
            }
            Item(id, at, from, w, h, px, color)
        }
    }.getOrNull()

    private fun dir(ctx: Context) = File(ctx.filesDir, "library").apply { mkdirs() }

    /** Everything kept, newest first. */
    fun load(ctx: Context): List<Item> =
        dir(ctx).listFiles { f -> f.name.endsWith(".gbcl") }.orEmpty().mapNotNull { decode(it.readBytes()) }.sortedByDescending { it.savedAt }

    /** Four pixels per byte, like the camera packs them (values 0..3). */
    private fun pack(px: ByteArray) = ByteArray((px.size + 3) / 4).also { packed ->
        px.forEachIndexed { i, v -> packed[i / 4] = (packed[i / 4].toInt() or ((v.toInt() and 3) shl ((i % 4) * 2))).toByte() }
    }

    /** A colour picture: kept with its layers, [Item.pixels] its grey version. Same [id] replaces it. */
    fun addColor(ctx: Context, layers: ColorCombine.Layers, id: Long? = null, now: Long = System.currentTimeMillis(), savedAt: Long = now): Item {
        val item = Item(id ?: (now * 100 + 97), savedAt, "Color", layers.width, layers.height, layers.grey(), layers)
        File(dir(ctx), "${item.id}.gbcl").writeBytes(encode(item))
        return item
    }

    fun add(ctx: Context, p: CameraSave.Photo, now: Long = System.currentTimeMillis()): Item {
        val item = Item(now * 100 + (p.index % 100), now, p.title, p.width, p.height, p.pixels.copyOf())
        File(dir(ctx), "${item.id}.gbcl").writeBytes(encode(item))
        return item
    }

    fun remove(ctx: Context, id: Long) { File(dir(ctx), "$id.gbcl").delete() }
}
