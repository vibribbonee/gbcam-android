package dev.vibribbonee.camdump

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Effects that belong to one console: the 3DS's presents, the Super's stars and cartoon poof.
 */

private val WRAPS = listOf(Color(0xFFF59A23), Color(0xFF2AA6E0), Color(0xFF5FBF3C), Color(0xFFE8508C))
/** When a present opens, as a part of the effect. */
internal const val PRESENT_OPENS = 0.48f

/**
 * 3DS, a photo coming in: a wrapped present hops onto its place, shakes, and pops open: lid and paper fly off and
 * the framed print springs out. [v] 0..1; [index] picks its paper.
 */
internal fun DrawScope.drawPresent(v: Float, index: Int, pic: ImageBitmap) {
    val w = size.width; val h = size.height; val mid = Offset(w / 2f, h / 2f)
    val wrap = WRAPS[index % WRAPS.size]; val ribbon = WRAPS[(index + 2) % WRAPS.size]
    val open = ((v - PRESENT_OPENS) / (1f - PRESENT_OPENS)).coerceIn(0f, 1f)
    if (open > 0f) {
        // Springs a little past its size, then settles.
        val k = 1f - (1f - (open * 1.6f).coerceAtMost(1f)).let { it * it * it } + 0.07f * sin((open * 1.6f).coerceAtMost(1f) * PI.toFloat())
        scale(0.5f + 0.5f * k, 0.5f + 0.5f * k, mid) {
            // The whole print, frame and all: the same as the finished tile's ([CtrControls.print]).
            val m = 4.dp.toPx(); val at = Offset(-m, -m); val all = Size(w + 2 * m, h + 2 * m); val a = (open * 6f).coerceAtMost(1f)
            drawRect(Color.Black.copy(alpha = 0.14f * a), at + Offset(0f, 1.5.dp.toPx()), all); drawRect(Color.White.copy(alpha = a), at, all)
            drawRect(Color(0xFFD6D6D6).copy(alpha = a), at, all, style = Stroke(1f))
            drawImage(pic, dstSize = IntSize(w.roundToInt(), h.roundToInt()), alpha = (open * 6f).coerceAtMost(1f), filterQuality = FilterQuality.Low) }
    }
    val fade = 1f - (open * 2.2f).coerceAtMost(1f)
    if (fade > 0f) {
        val hop = (v / 0.16f).coerceAtMost(1f)
        val grow = if (v < 0.16f) hop * (1.6f - 0.6f * hop) else 1f + 0.12f * open
        // Two quick shakes, harder the second time.
        val s = (v - 0.2f) / (PRESENT_OPENS - 0.2f)
        val shake = if (s in 0f..1f) sin(s * 6f * PI.toFloat()) * 5f * (0.4f + s) * (if (s in 0.42f..0.55f) 0f else 1f) else 0f
        rotate(shake, mid) { scale(grow, grow, mid) { box(wrap, ribbon, fade) } }
        rotate(shake + open * 50f * (if (index % 2 == 0) 1f else -1f), mid - Offset(0f, h * 0.9f * open)) { scale(grow, grow, mid) { lid(wrap, ribbon, fade, -h * 0.9f * open * (2f - open)) } }
    }
    // Bits of the paper, thrown up and falling.
    if (open in 0.001f..0.99f) for (k in 0 until 12) {
        val a = PI.toFloat() * (1.1f + 0.8f * k / 11f); val far = w * (0.35f + 0.25f * ((k * 7) % 5) / 4f)
        val at = mid + Offset(cos(a) * far * open * (2f - open), sin(a) * far * open * (2f - open) + h * 0.9f * open * open)
        rotate(open * 400f + k * 40f, at) { val z = w * 0.045f
            drawRoundRect((if (k % 3 == 0) Color.White else WRAPS[(index + k) % WRAPS.size]).copy(alpha = 1f - open * open), at - Offset(z, z / 2f), Size(z * 2f, z), CornerRadius(z / 3f)) }
    }
}

private fun DrawScope.box(c: Color, tie: Color, a: Float) {
    val w = size.width; val h = size.height; val r = h * 0.07f; val top = h * 0.2f; val dark = lerp(c, Color(0xFF3A2A20), 0.28f)
    for (k in 1..3) drawRoundRect(Color.Black.copy(alpha = 0.05f * a), Offset(-k * 1.5f, top + k * 2.5f), Size(w + k * 3f, h - top), CornerRadius(r + k))
    drawRoundRect(Brush.verticalGradient(listOf(lerp(c, Color.White, 0.18f).copy(alpha = a), c.copy(alpha = a)), top, h), Offset(0f, top), Size(w, h - top), CornerRadius(r))
    val b = w * 0.14f
    drawRect(Brush.horizontalGradient(listOf(lerp(tie, Color.White, 0.25f).copy(alpha = a), tie.copy(alpha = a)), w / 2f - b / 2f, w / 2f + b / 2f), Offset(w / 2f - b / 2f, top), Size(b, h - top))
    drawRoundRect(dark.copy(alpha = 0.6f * a), Offset(0f, top), Size(w, h - top), CornerRadius(r), style = Stroke(1.5f))
}

private fun DrawScope.lid(c: Color, tie: Color, a: Float, y: Float) {
    val w = size.width; val h = size.height; val o = w * 0.03f; val t = h * 0.12f; val lh = h * 0.2f; val dark = lerp(c, Color(0xFF3A2A20), 0.28f); val b = w * 0.14f
    // The bow: two loops and a knot.
    for (side in listOf(-1f, 1f)) rotate(side * 24f, Offset(w / 2f, t + y)) {
        val bw = w * 0.2f; val bh = h * 0.13f; val at = Offset(w / 2f + (if (side < 0) -bw else 0f), t + y - bh * 0.8f)
        drawOval(Brush.verticalGradient(listOf(lerp(tie, Color.White, 0.4f).copy(alpha = a), tie.copy(alpha = a)), at.y, at.y + bh), at, Size(bw, bh)); drawOval(lerp(tie, Color(0xFF3A2A20), 0.35f).copy(alpha = a), at, Size(bw, bh), style = Stroke(1.5f)) }
    drawRoundRect(Brush.verticalGradient(listOf(lerp(c, Color.White, 0.35f).copy(alpha = a), lerp(c, Color.White, 0.08f).copy(alpha = a)), t + y, t + y + lh), Offset(-o, t + y), Size(w + 2 * o, lh), CornerRadius(h * 0.05f))
    drawRect(lerp(tie, Color.White, 0.3f).copy(alpha = a), Offset(w / 2f - b / 2f, t + y), Size(b, lh))
    drawRoundRect(dark.copy(alpha = 0.6f * a), Offset(-o, t + y), Size(w + 2 * o, lh), CornerRadius(h * 0.05f), style = Stroke(1.5f))
    drawCircle(lerp(tie, Color.White, 0.3f).copy(alpha = a), h * 0.055f, Offset(w / 2f, t + y)); drawCircle(lerp(tie, Color(0xFF3A2A20), 0.35f).copy(alpha = a), h * 0.055f, Offset(w / 2f, t + y), style = Stroke(1.5f))
}

/** A cartoon star, its middle at [c], in whole blocks of [u]: yellow with a dark edge and a glint. */
internal fun DrawScope.pixelStar(c: Offset, u: Float, alpha: Float = 1f) {
    val o = Offset(kotlin.math.round(c.x / u) * u, kotlin.math.round(c.y / u) * u) - Offset(4.5f * u, 4.5f * u)
    STAR.forEachIndexed { y, row -> row.forEachIndexed { x, ch -> val col = when (ch) { '#' -> Color(0xFF3A2410); 'y' -> Color(0xFFFFD020); 'w' -> Color(0xFFFFF8D0); 'o' -> Color(0xFFF09010); else -> return@forEachIndexed }
        drawRect(col.copy(alpha = alpha), o + Offset(x * u, y * u), Size(u, u)) } }
}
private val STAR = listOf("....#....", "...#y#...", "####y####", "#wwyyyyo#", ".#yyyyo#.", "..#yyy#..", ".#yyoyo#.", ".#yo#oo#.", ".##...##.")

/** A round puff of smoke in blocks of [u], lit from the top left. */
private fun DrawScope.puff(c: Offset, r: Float, u: Float, alpha: Float) {
    fun disc(m: Offset, rr: Float, col: Color) { var y = -floor(rr / u) * u; while (y <= rr) { val half = floor(sqrt((rr * rr - y * y).coerceAtLeast(0f)) / u) * u
        if (half > 0f) drawRect(col.copy(alpha = alpha), Offset(kotlin.math.round((m.x - half) / u) * u, kotlin.math.round((m.y + y) / u) * u), Size(half * 2f, u)); y += u } }
    if (r < u) return
    disc(c, r + u, Color(0xFF50507A)); disc(c, r, Color(0xFFC0C0E0)); disc(c - Offset(r * 0.15f, r * 0.18f), r * 0.8f, Color.White)
}

/** When the squashed photo turns into smoke. */
internal const val POOF_AT = 0.36f

/** Super, a photo deleted: gone in a cartoon puff of smoke with stars flying off. [t] 0..1 of the effect, from [POOF_AT]; [at]: the photo. */
internal fun DrawScope.drawPoof(t: Float, at: Rect) {
    val q = ((t - POOF_AT) / (1f - POOF_AT)).coerceIn(0f, 1f); if (q <= 0f || q >= 1f) return
    val u = at.width / 128f * 2f; val out = 1f - (1f - q) * (1f - q)
    for (k in 0 until 9) {
        val a = 2 * PI.toFloat() * k / 8f; val d = if (k == 8) 0f else at.width * (0.16f + 0.34f * out)
        val r = at.width * (if (k == 8) 0.26f else 0.17f + 0.03f * (k % 3)) * (if (q < 0.25f) 0.6f + 1.6f * q else 1f - ((q - 0.25f) / 0.75f).let { it * it })
        puff(at.center + Offset(cos(a) * d, sin(a) * d * 0.8f - at.height * 0.15f * out), r, u, 1f)
    }
    for (k in 0 until 5) { val a = PI.toFloat() * (1.12f + 0.76f * k / 4f); val d = at.width * 0.75f * out
        if (q > 0.8f && (q * 50).toInt() % 2 == 0) continue
        pixelStar(at.center + Offset(cos(a) * d, sin(a) * d + at.height * 0.7f * q * q), u) }
}
