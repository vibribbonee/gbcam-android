package dev.vibribbonee.camdump

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A frame kept on this phone. A picture of your own ([around] false) becomes the 160 × 144 frame, placed by [zoom], [x] and
 * [y]; a Super Game Boy border ([around] true, 256 × 224) goes around the framed picture. [shades]: a frame off a
 * cartridge, kept in the camera's four greys and drawn in the palette, with the photo from row [top].
 * [palettes]: the colours a border's game gives its own screen.
 */
data class KeptFrame(val id: Long, val name: String, val around: Boolean, val zoom: Float = 1f, val x: Int = 0, val y: Int = 0,
                     val shades: Boolean = false, val top: Int = 16, val palettes: List<List<Int>> = emptyList(),
                     /** A Game Boy Player border ([PlayerBorders]), [PlayerBorders.W] × [PlayerBorders.H]. */
                     val player: Boolean = false,
                     /** A border of your own: a picture placed like a frame ([zoom], [x], [y]; [tiled] = repeated), or drawn ([shades]). */
                     val own: Boolean = false, val tiled: Boolean = false)

/** The frames folder: a PNG each and one list. */
object KeptFrames {
    const val MOVE = 80
    private fun dir(c: Context) = File(c.filesDir, "frames").apply { mkdirs() }
    private fun list(c: Context) = File(dir(c), "index.json")
    fun file(c: Context, id: Long) = File(dir(c), "$id.png")

    fun load(c: Context): List<KeptFrame> {
        // The one frame picture older versions kept.
        val old = File(c.filesDir, "frame.png")
        if (old.exists() && !list(c).exists()) runCatching {
            old.copyTo(file(c, 1), overwrite = true)
            store(c, listOf(KeptFrame(1, "My frame", false, c.getSharedPreferences("settings", 0).getFloat("frameZoom", 1f)))); old.delete()
        }
        return runCatching { decode(list(c).readText()) }.getOrDefault(emptyList()).filter { file(c, it.id).exists() }
    }
    fun store(c: Context, all: List<KeptFrame>) { val tmp = File(dir(c), "index.tmp"); tmp.writeText(encode(all)); tmp.renameTo(list(c)) }

    fun encode(all: List<KeptFrame>): String = JSONArray(all.map {
        JSONObject().put("id", it.id).put("name", it.name).put("around", it.around).put("zoom", it.zoom.toDouble()).put("x", it.x).put("y", it.y).put("shades", it.shades).put("top", it.top).put("player", it.player).put("own", it.own).put("tiled", it.tiled)
            .put("palettes", JSONArray(it.palettes.map { p -> JSONArray(p) }))
    }).toString()
    fun decode(s: String): List<KeptFrame> = JSONArray(s).let { a -> List(a.length()) { i -> a.getJSONObject(i).let {
        KeptFrame(it.getLong("id"), it.getString("name"), it.getBoolean("around"), it.optDouble("zoom", 1.0).toFloat(), it.optInt("x"), it.optInt("y"), it.optBoolean("shades"), it.optInt("top", 16),
            it.optJSONArray("palettes")?.let { l -> List(l.length()) { k -> l.getJSONArray(k).let { p -> List(p.length()) { n -> p.getInt(n) } } } }?.filter { p -> p.size == 4 }.orEmpty(), it.optBoolean("player"), it.optBoolean("own"), it.optBoolean("tiled"))
    } } }

    /** Pictures of deleted ones. */
    fun tidy(c: Context) { val ids = load(c).map { "${it.id}.png" }.toSet(); if (list(c).exists()) dir(c).listFiles { f -> f.name.endsWith(".png") && f.name !in ids && System.currentTimeMillis() - f.lastModified() > 60_000 }?.forEach { it.delete() } }
    fun picture(c: Context, id: Long): Bitmap? = runCatching { BitmapFactory.decodeFile(file(c, id).path) }.getOrNull()
    fun write(c: Context, id: Long, b: Bitmap) { file(c, id).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    /** [name], with a number behind it when it's taken. */
    fun freeName(name: String, taken: Collection<String>): String = if (name !in taken) name else generateSequence(2) { it + 1 }.map { "$name $it" }.first { it !in taken }
}
