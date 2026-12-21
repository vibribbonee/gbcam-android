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
               val color: ColorCombine.Layers? = null, val binnedAt: Long? = null,
               /** An animation's frames or a merge's photos, and ms per frame (0 = a merge). */
               val parts: List<CameraSave.Part>? = null, val frameMs: Int = 0) {
        /** As a photo for the viewer, numbered after the camera's own. */
        fun photo(n: Int): CameraSave.Photo {
            val day = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(savedAt))
            // In the bin: crossed out like a deleted photo on the cartridge, until it's gone for good.
            return CameraSave.Photo(CameraSave.LIBRARY_BASE + n, -1, width, height, pixels, deleted = binnedAt != null, empty = false,
                label = "$from · $day", stem = "GBCam-library-$id", color = color, binnedAt = binnedAt, parts = parts, frameMs = frameMs)
        }
        fun samePicture(p: CameraSave.Photo) = p.width == width && p.height == height && p.pixels.contentEquals(pixels)
    }

    private const val MAGIC = "GBCL"
    /** 1: grey photos. 2: adds the colour layers (a count, then per layer: channel, strength, pixels).
     *  3: adds the parts of an animation or merge (a count, then ms per frame (0 = merge), each part's size and pixels).
     *  4: after each part, its colour layers like in 2. */
    private const val VERSION = 4
    /** The largest side a kept picture can have (a long panorama). */
    const val MAX_SIDE = 8192

    private fun DataOutputStream.color(c: ColorCombine.Layers?) {
        val layers = c?.layers?.withIndex()?.filter { it.value != null }.orEmpty()
        writeByte(layers.size)
        for ((ch, px) in layers) { writeByte(ch); writeFloat(c!!.gains[ch]); write(pack(px!!)) }
    }
    private fun DataInputStream.pixels(n: Int): ByteArray {
        val packed = ByteArray((n + 3) / 4).also { readFully(it) }
        return ByteArray(n) { k -> ((packed[k / 4].toInt() shr ((k % 4) * 2)) and 3).toByte() }
    }
    private fun DataInputStream.color(w: Int, h: Int): ColorCombine.Layers? {
        val n = readUnsignedByte(); if (n == 0) return null
        val layers = arrayOfNulls<ByteArray>(4); val gains = FloatArray(4) { 1f }
        repeat(n) { val ch = readUnsignedByte().coerceIn(0, 3); gains[ch] = readFloat(); layers[ch] = pixels(w * h) }
        return ColorCombine.Layers(w, h, layers.toList(), gains)
    }

    fun encode(item: Item): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { o ->
            o.writeBytes(MAGIC); o.writeByte(VERSION)
            o.writeLong(item.id); o.writeLong(item.savedAt); o.writeUTF(item.from)
            o.writeShort(item.width); o.writeShort(item.height)
            o.write(pack(item.pixels))
            o.color(item.color)
            val f = item.parts.orEmpty()
            o.writeShort(f.size)
            if (f.isNotEmpty()) { o.writeShort(item.frameMs); f.forEach { o.writeShort(it.width); o.writeShort(it.height); o.write(pack(it.pixels)); o.color(it.color) } }
        }
    }.toByteArray()

    fun decode(data: ByteArray): Item? = runCatching {
        DataInputStream(data.inputStream()).use { i ->
            val magic = ByteArray(4).also { i.readFully(it) }
            val version = i.readUnsignedByte()
            if (String(magic, Charsets.US_ASCII) != MAGIC || version !in 1..VERSION) return null
            val id = i.readLong(); val at = i.readLong(); val from = i.readUTF()
            val w = i.readUnsignedShort(); val h = i.readUnsignedShort()
            if (w !in 1..MAX_SIDE || h !in 1..MAX_SIDE) return null
            val px = i.pixels(w * h)
            val color = if (version >= 2) i.color(w, h) else null
            var parts: List<CameraSave.Part>? = null; var ms = 0
            if (version >= 3) {
                val n = i.readUnsignedShort()
                if (n > 0) {
                    ms = i.readUnsignedShort()
                    parts = List(n) {
                        val pw = i.readUnsignedShort(); val ph = i.readUnsignedShort()
                        if (pw !in 1..MAX_SIDE || ph !in 1..MAX_SIDE) return null
                        CameraSave.Part(pw, ph, i.pixels(pw * ph), if (version >= 4) i.color(pw, ph) else null)
                    }
                }
            }
            Item(id, at, from, w, h, px, color, parts = parts, frameMs = ms)
        }
    }.getOrNull()

    private fun dir(ctx: Context) = File(ctx.filesDir, "library").apply { mkdirs() }

    /** Everything kept, newest first, the ones in the bin marked. Photos 24 h in the bin are deleted for good first. */
    fun load(ctx: Context, now: Long = System.currentTimeMillis()): List<Item> {
        val bin = readBin(ctx)
        val (old, keep) = bin.entries.partition { expired(it.value, now) }
        if (old.isNotEmpty()) { old.forEach { File(dir(ctx), "${it.key}.gbcl").delete() }; writeBin(ctx, keep.associate { it.key to it.value }) }
        val left = keep.associate { it.key to it.value }
        return dir(ctx).listFiles { f -> f.name.endsWith(".gbcl") }.orEmpty().mapNotNull { decode(it.readBytes()) }
            .map { if (it.id in left) Item(it.id, it.savedAt, it.from, it.width, it.height, it.pixels, it.color, left[it.id], it.parts, it.frameMs) else it }
            .sortedByDescending { it.savedAt }
    }

    // ----- the bin: removed photos stay 24 h, crossed out, so they can still be recovered -----

    /** Choices for how long the bin keeps photos, in hours: 0 = no bin (gone at once), -1 = until deleted by hand. */
    val BIN_HOURS = listOf(0, 1, 24, 168, -1)
    const val HOUR_MS = 60 * 60 * 1000L
    /** Set from the settings: how long the bin keeps photos. */
    @Volatile var binHours = 24
    fun expired(binnedAt: Long, now: Long, hours: Int = binHours) = hours >= 0 && now - binnedAt >= hours * HOUR_MS
    /** Hours left in the bin (at least 1), or null when the bin keeps photos until deleted by hand. */
    fun hoursLeft(binnedAt: Long, now: Long = System.currentTimeMillis(), hours: Int = binHours): Long? =
        if (hours < 0) null else ((hours * HOUR_MS - (now - binnedAt) + HOUR_MS - 1) / HOUR_MS).coerceAtLeast(1)

    private fun binFile(ctx: Context) = File(dir(ctx), "bin.txt")
    /** id → when it went in the bin. */
    private fun readBin(ctx: Context): Map<Long, Long> = runCatching {
        binFile(ctx).readLines().mapNotNull { l -> l.split(' ').takeIf { it.size == 2 }?.let { (a, b) -> a.toLongOrNull()?.let { id -> b.toLongOrNull()?.let { id to it } } } }.toMap()
    }.getOrDefault(emptyMap())
    private fun writeBin(ctx: Context, bin: Map<Long, Long>) {
        if (bin.isEmpty()) binFile(ctx).delete() else binFile(ctx).writeText(bin.entries.joinToString("\n") { "${it.key} ${it.value}" })
    }
    fun bin(ctx: Context, ids: Collection<Long>, now: Long = System.currentTimeMillis()) = writeBin(ctx, readBin(ctx) + ids.associateWith { now })
    fun unbin(ctx: Context, ids: Collection<Long>) = writeBin(ctx, readBin(ctx) - ids.toSet())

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

    private fun parts(from: List<CameraSave.Photo>) = from.map { CameraSave.Part(it.width, it.height, it.pixels.copyOf(), it.color) }

    /** An animation: the frames in order (all one size), [ms] each. */
    fun addAnimation(ctx: Context, frames: List<CameraSave.Photo>, ms: Int, id: Long? = null, now: Long = System.currentTimeMillis(), savedAt: Long = now,
                     name: String = "Animation"): Item {
        val first = frames[0]
        val item = Item(id ?: (now * 100 + 95), savedAt, name, first.width, first.height, first.pixels.copyOf(), parts = parts(frames), frameMs = ms.coerceAtLeast(1))
        File(dir(ctx), "${item.id}.gbcl").writeBytes(encode(item))
        return item
    }

    /** A merge (double exposure, HDR, panorama), keeping the photos it's made of so it can be split again. */
    fun addMerged(ctx: Context, px: ByteArray, w: Int, h: Int, label: String, from: List<CameraSave.Photo>, now: Long = System.currentTimeMillis(),
                  /** A merge of colour pictures, done channel by channel. */
                  color: ColorCombine.Layers? = null, id: Long? = null, savedAt: Long = now): Item {
        val item = Item(id ?: (now * 100 + 96), savedAt, label, w, h, px.copyOf(), color, parts = parts(from))
        File(dir(ctx), "${item.id}.gbcl").writeBytes(encode(item))
        return item
    }

    fun add(ctx: Context, p: CameraSave.Photo, now: Long = System.currentTimeMillis()): Item {
        val item = Item(now * 100 + (p.index % 100), now, p.title, p.width, p.height, p.pixels.copyOf())
        File(dir(ctx), "${item.id}.gbcl").writeBytes(encode(item))
        return item
    }

    /** A new name for a kept photo (what it's listed and saved under); the rest stays as it was. */
    fun rename(ctx: Context, item: Item, name: String) {
        val renamed = Item(item.id, item.savedAt, name, item.width, item.height, item.pixels, item.color, null, item.parts, item.frameMs)
        File(dir(ctx), "${item.id}.gbcl").writeBytes(encode(renamed))
    }

    fun remove(ctx: Context, id: Long) { File(dir(ctx), "$id.gbcl").delete(); unbin(ctx, listOf(id)) }
}

/** A bin time as shown in Settings: Instant, 1 h, 24 h, 7 days, Never. */
fun binLabel(hours: Int) = when (hours) { 0 -> "Instant"; -1 -> "Never"; 168 -> "7 days"; else -> "$hours h" }
