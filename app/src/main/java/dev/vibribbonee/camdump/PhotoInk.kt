package dev.vibribbonee.camdump

/** Four colours out of a colour picture, lightest first, for what goes around it. */
object PhotoInk {
    private val made = java.util.WeakHashMap<ColorCombine.Layers, Palette>()
    @Synchronized fun of(c: ColorCombine.Layers): Palette = made.getOrPut(c) { Palette("Photo", four(c.argb())) }

    /** The averages of its lightest, lighter, darker and darkest parts. */
    internal fun four(px: IntArray): List<Int> {
        val by = px.sortedByDescending { 299 * (it shr 16 and 255) + 587 * (it shr 8 and 255) + 114 * (it and 255) }
        return listOf(0f to 0.1f, 0.3f to 0.45f, 0.55f to 0.7f, 0.9f to 1f).map { (a, b) ->
            val part = by.subList((a * by.size).toInt(), (b * by.size).toInt().coerceAtLeast((a * by.size).toInt() + 1))
            fun mean(s: Int) = part.sumOf { (it shr s and 255).toLong() }.div(part.size).toInt()
            (mean(16) shl 16) or (mean(8) shl 8) or mean(0)
        }
    }
}
