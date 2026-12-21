package dev.vibribbonee.camdump

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.nativeCanvas

/*
 * The Player look's effects are glass, like its photo blocks: what the pixel looks draw as paper, cardboard or a
 * folder is a see-through blue glass box there. Drawn smooth (no cells), in the photo blocks' colours.
 */

/** Which way effects are drawn, set where the look is picked (MainActivity): draw functions can't read composition locals. */
internal object FxLook {
    /** The Player look: glass instead of pixel paper. */
    var glass = false
}

private val rim = Color(0xFFB8D0FF)
private val deep = Color(0xFF060E70)
private val blue = Color(0xFF1A34D0)

/**
 * A glass box at [pos] ([w] × [h]) in place of a bundle: its back, then [inside] (what's half in it), its side walls
 * and front glass. Its mouth (top, or bottom when [down]) has a glass lid that lifts off as it opens ([open] 0 = shut ..
 * 1 = open). [alpha] fades all of it.
 */
internal fun DrawScope.drawGlassBox(pos: Offset, w: Float, h: Float, open: Float, down: Boolean, alpha: Float, inside: DrawScope.() -> Unit = {}) {
    if (alpha <= 0.01f) return
    drawGlassBack(pos, w, h, alpha)
    inside()
    drawGlassFront(pos, w, h, open, down, alpha)
}

/** A glass box's back pane, up and to the right of its front: draw it before what's in the box. */
internal fun DrawScope.drawGlassBack(pos: Offset, w: Float, h: Float, alpha: Float) {
    val d = w * 0.14f; val back = Offset(pos.x + d, pos.y - d)
    drawRoundRect(Brush.linearGradient(listOf(blue.copy(alpha = 0.55f * alpha), deep.copy(alpha = 0.7f * alpha)), back, back + Offset(w, h)),
        back, Size(w, h), CornerRadius(w * 0.04f))
}

/** A glass box's walls, front glass and lid (see [drawGlassBox]): draw it after what's in the box. */
internal fun DrawScope.drawGlassFront(pos: Offset, w: Float, h: Float, open: Float, down: Boolean, alpha: Float) {
    val d = w * 0.14f
    val r = CornerRadius(w * 0.04f)
    fun quad(a: Offset, b: Offset, c: Offset, e: Offset) = Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(e.x, e.y); close() }
    // The right and the top (or bottom) walls, joining the front to the back.
    val tr = Offset(pos.x + w, pos.y); val br = Offset(pos.x + w, pos.y + h); val tl = pos; val bl = Offset(pos.x, pos.y + h)
    fun b(p: Offset) = p + Offset(d, -d)
    drawPath(quad(tr, b(tr), b(br), br), Brush.linearGradient(listOf(Color(0xFF4868F0).copy(alpha = 0.55f * alpha), deep.copy(alpha = 0.6f * alpha)), tr, b(br)))
    drawPath(quad(tl, b(tl), b(tr), tr), Brush.linearGradient(listOf(Color(0xFFA8C0FF).copy(alpha = 0.55f * alpha), blue.copy(alpha = 0.4f * alpha)), tl, b(tr)))
    for (p in listOf(quad(tr, b(tr), b(br), br), quad(tl, b(tl), b(tr), tr))) drawPath(p, rim.copy(alpha = 0.5f * alpha), style = Stroke(1.5f))
    // The front glass: faint blue, a reflection across its top left, a bright rim.
    drawRoundRect(Color(0xFF2848FF).copy(alpha = 0.08f * alpha), pos, Size(w, h), r)
    drawPath(Path().apply { moveTo(pos.x, pos.y); lineTo(pos.x + w * 0.6f, pos.y); lineTo(pos.x, pos.y + h * 0.6f); close() },
        Brush.linearGradient(listOf(Color.White.copy(alpha = 0.18f * alpha), Color.White.copy(alpha = 0.02f * alpha)), pos, pos + Offset(w * 0.3f, h * 0.3f)))
    drawRoundRect(Brush.linearGradient(listOf(Color(0xFFC8D8FF).copy(alpha = alpha), Color(0xFF5878FF).copy(alpha = alpha), Color(0xFF2840E0).copy(alpha = alpha)), pos, pos + Offset(w, h)),
        pos, Size(w, h), r, style = Stroke(w * 0.025f))
    // The lid over its mouth: in place when shut, lifting away and fading as it opens.
    val lid = 1f - open
    if (lid > 0.01f) {
        val lift = (1f - lid) * h * 0.25f
        val y = if (down) pos.y + h + lift - h * 0.06f else pos.y - lift - d
        val x = pos.x + if (down) 0f else d * 0.5f
        drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFD8E6FF).copy(alpha = 0.75f * alpha * lid), Color(0xFF5878FF).copy(alpha = 0.6f * alpha * lid)), y, y + h * 0.07f),
            Offset(x, y), Size(w, h * 0.07f + d * 0.5f), r)
    }
}

/**
 * A little glass block carrying a piece of a picture ([pic]'s [sx], [sy], [sw] × [sh]) on its front, at [at] ([w] × [h]):
 * the pieces a photo turns into in the Player look. [turn] (radians) tips it: 0 faces you flat, more tumbles it.
 */
internal fun DrawScope.drawGlassBit(pic: androidx.compose.ui.graphics.ImageBitmap, sx: Int, sy: Int, sw: Int, sh: Int, at: Offset, w: Float, h: Float, alpha: Float, turn: Float = 0f) =
    drawGlassCube(pic, sx, sy, sw, sh, at + Offset(w / 2f, h / 2f), w, h, turn * 0.7f, turn, alpha)

/**
 * A real glass cube in perspective, its middle at [c], [w] × [h] across (as deep as the smaller), turned [rx] about the
 * level and [ry] about the upright (radians): its 8 corners turned and projected, the faces that face you drawn as
 * glass, lit from the top left, and its picture ([pic]'s [sx], [sy], [sw] × [sh], or none) warped onto its front.
 */
internal fun DrawScope.drawGlassCube(pic: androidx.compose.ui.graphics.ImageBitmap?, sx: Int, sy: Int, sw: Int, sh: Int, c: Offset, w: Float, h: Float, rx: Float, ry: Float, alpha: Float) {
    if (alpha <= 0.01f || w < 1f || h < 1f) return
    val hx = w / 2f; val hy = h / 2f; val hz = minOf(w, h) / 2f
    val cx = kotlin.math.cos(rx); val sx_ = kotlin.math.sin(rx); val cy = kotlin.math.cos(ry); val sy_ = kotlin.math.sin(ry)
    // Turned: about the upright first, then the level. z grows away from you.
    fun turn(x: Float, y: Float, z: Float): FloatArray { val x1 = x * cy + z * sy_; val z1 = -x * sy_ + z * cy; return floatArrayOf(x1, y * cx - z1 * sx_, y * sx_ + z1 * cx) }
    val eye = 7f * maxOf(w, h)
    val v = Array(8) { i -> turn(if (i and 1 == 0) -hx else hx, if (i and 2 == 0) -hy else hy, if (i and 4 == 0) -hz else hz) }
    val p = Array(8) { i -> val k = eye / (eye + v[i][2]); Offset(c.x + v[i][0] * k, c.y + v[i][1] * k) }
    // Faces as corners top left, top right, bottom right, bottom left (seen from outside), and which way each faces.
    val faces = arrayOf(intArrayOf(0, 1, 3, 2) to floatArrayOf(0f, 0f, -1f), intArrayOf(5, 4, 6, 7) to floatArrayOf(0f, 0f, 1f),
        intArrayOf(1, 5, 7, 3) to floatArrayOf(1f, 0f, 0f), intArrayOf(4, 0, 2, 6) to floatArrayOf(-1f, 0f, 0f),
        intArrayOf(4, 5, 1, 0) to floatArrayOf(0f, -1f, 0f), intArrayOf(2, 3, 7, 6) to floatArrayOf(0f, 1f, 0f))
    fun path(f: IntArray) = Path().apply { moveTo(p[f[0]].x, p[f[0]].y); for (j in 1..3) lineTo(p[f[j]].x, p[f[j]].y); close() }
    fun facing(f: IntArray, n: FloatArray): Pair<Boolean, Float> {
        val m = turn(n[0], n[1], n[2]); val mid = FloatArray(3) { a -> f.sumOf { v[it][a].toDouble() }.toFloat() / 4f }
        // Toward the eye (at 0, 0, -eye), and how much light from the top left falls on it.
        return ((m[0] * mid[0] + m[1] * mid[1] + m[2] * (mid[2] + eye)) < 0f) to (0.5f + 0.5f * (-0.5f * m[0] - 0.7f * m[1] - 0.5f * m[2])).coerceIn(0f, 1f)
    }
    val seen = faces.map { (f, n) -> Triple(f, n, facing(f, n)) }
    // The far faces first, faint through the glass, then the near ones.
    for ((f, _, fc) in seen) if (!fc.first) drawPath(path(f), deep.copy(alpha = 0.45f * alpha))
    for ((f, n, fc) in seen) { if (!fc.first) continue
        val lit = fc.second
        if (n[2] < 0f && pic != null) {
            val m = android.graphics.Matrix()
            m.setPolyToPoly(floatArrayOf(sx.toFloat(), sy.toFloat(), (sx + sw).toFloat(), sy.toFloat(), (sx + sw).toFloat(), (sy + sh).toFloat(), sx.toFloat(), (sy + sh).toFloat()), 0,
                floatArrayOf(p[f[0]].x, p[f[0]].y, p[f[1]].x, p[f[1]].y, p[f[2]].x, p[f[2]].y, p[f[3]].x, p[f[3]].y), 0, 4)
            drawContext.canvas.nativeCanvas.let { nc -> nc.save(); nc.clipPath(path(f).asAndroidPath()); nc.concat(m)
                nc.drawBitmap(pic.asAndroidBitmap(), 0f, 0f, android.graphics.Paint().apply { this.alpha = (255 * alpha).toInt(); isFilterBitmap = false }); nc.restore() }
            drawPath(path(f), Color.White.copy(alpha = 0.12f * lit * alpha))
        } else drawPath(path(f), androidx.compose.ui.graphics.lerp(blue, Color(0xFFC8D8FF), lit).copy(alpha = (0.35f + 0.35f * lit) * alpha))
        drawPath(path(f), rim.copy(alpha = (0.5f + 0.45f * lit) * alpha), style = Stroke(maxOf(1f, minOf(w, h) * 0.05f)))
    }
}
