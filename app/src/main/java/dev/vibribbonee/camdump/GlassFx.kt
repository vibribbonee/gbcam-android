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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import kotlin.math.PI
import kotlin.math.abs
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloat

/*
 * The Player look's effects are glass, like its photo blocks: what the pixel looks draw as paper, cardboard or a
 * folder is a see-through blue glass box there. Drawn smooth (no cells), in the photo blocks' colours.
 */

/** Which way effects are drawn, set where the look is picked (MainActivity): draw functions can't read composition locals. */
internal object FxLook {
    /** The Player look: glass instead of pixel paper. */
    var glass = false
    /** The 3DS look: smooth and rounded (SoftFx.kt). */
    var soft = false
    /** The colour of the page that's open, on the 3DS look's envelopes, folder and van. */
    val accent: Color get() = CtrLook.accent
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
    // The front glass: faint blue and a bright rim.
    drawRoundRect(Color(0xFF2848FF).copy(alpha = 0.08f * alpha), pos, Size(w, h), r)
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
 * A little glass block carrying a piece of a picture ([pic]'s [sx], [sy], [sw] × [sh]) inside it, at [at] ([w] × [h]):
 * the pieces a photo turns into in the Player look. [turn] (radians) tips it: 0 faces you flat, more tumbles it.
 */
internal fun DrawScope.drawGlassBit(pic: androidx.compose.ui.graphics.ImageBitmap, sx: Int, sy: Int, sw: Int, sh: Int, at: Offset, w: Float, h: Float, alpha: Float, turn: Float = 0f,
    inset: Float = PlayerLook.PHOTO_K, glass: Float = 1f) =
    drawGlassCube(pic, sx, sy, sw, sh, at + Offset(w / 2f, h / 2f), w, h, turn * 0.7f, turn, alpha, inset, glass)

/**
 * The Player's glass, the one drawing every cube goes through: a block in the grid ([PlayerLook.cube]) and one that flies,
 * turns or breaks up ([drawGlassCube]). It's given the 8 corners [p] as they are on the screen (bit 0 = right, bit 1 =
 * bottom, bit 2 = back) and draws in two goes, with the picture between them: [behind], then [over]. [a] = how much glass
 * there is, [lit] 0..1 = picked (light cyan), [tint] = glass of another colour, [fine] = big enough for its glow and bands.
 */
internal class GlassShell(private val p: Array<Offset>, private val a: Float, private val lit: Float = 0f, private val tint: Color? = null, private val fine: Boolean = true, unit: Float,
    /** How much it lies as in the grid, 1 to 0 as it turns: its back edges show over the picture only there. */
    private val rest: Float = 1f) {
    // [unit]: the shorter side of its front, which every line is a part of, so they grow and shrink with it.
    private val line = maxOf(1f, unit * 0.0095f); private val slab = 0.06f
    private val round = androidx.compose.ui.graphics.PathEffect.cornerPathEffect(unit * 0.028f)
    // The blue's lightness carried over to the tint: deep blues give a deep tint, the pale edges go toward white.
    private fun g(c: Color): Color { if (tint == null) return c
        val l = (c.red + c.green + c.blue) / 1.35f; val k = l.coerceAtMost(1f); val pale = ((l - 1f) * 0.6f).coerceIn(0f, 1f)
        return Color(tint.red * k + (1f - tint.red * k) * pale, tint.green * k + (1f - tint.green * k) * pale, tint.blue * k + (1f - tint.blue * k) * pale, c.alpha) }
    /** [c], or [picked] as far as it's [lit]. */
    private fun mix(c: Long, picked: Long) = androidx.compose.ui.graphics.lerp(g(Color(c)), Color(picked), lit)
    private fun quad(a: Offset, b: Offset, c: Offset, d: Offset) = Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close() }
    /** Whether a face (its corners clockwise from outside) is turned to you. */
    private fun faces(a: Int, b: Int, c: Int, d: Int): Boolean { val f = intArrayOf(a, b, c, d); var s = 0f
        for (j in 0..3) { val m = p[f[j]]; val n = p[f[(j + 1) % 4]]; s += m.x * n.y - n.x * m.y }; return s > 0f }
    private val frontOn = faces(0, 1, 3, 2); private val backOn = faces(5, 4, 6, 7)
    /** A side: its front edge ([i], [j]), whether you see its outside, and how the light falls on it. */
    private class Wall(val i: Int, val j: Int, val on: Boolean, val light: Long)
    private val walls = listOf(Wall(0, 1, faces(4, 5, 1, 0), 0xFF8CB0FF), Wall(2, 3, faces(2, 3, 7, 6), 0xFF2448F8), Wall(0, 2, faces(4, 0, 2, 6), 0xFF5C84FF), Wall(1, 3, faces(1, 5, 7, 3), 0xFF3860FF))
    /** Light where it meets the front, deep blue at the back. */
    private fun glass(w: Wall, solid: Boolean): Brush { val k = if (solid) 1.9f else 1f
        fun c(c: Long, picked: Long, al: Float, less: Float) = mix(c, picked).copy(alpha = ((al - less * lit) * k).coerceAtMost(0.85f) * a)
        return Brush.linearGradient(listOf(c(w.light, 0xFFC8F4FF, 0.5f, 0.15f), c(0xFF2048FF, 0xFF6CD0F8, 0.32f, 0.12f), c(0xFF0C1CB0, 0xFF3CA8E8, 0.45f, 0.2f)), (p[w.i] + p[w.j]) / 2f, (p[w.i + 4] + p[w.j + 4]) / 2f) }
    private fun half(i: Int) = (p[i] + p[i + 4]) / 2f
    private val front = quad(p[0], p[1], p[3], p[2]); private val rear = quad(p[4], p[5], p[7], p[6])

    /** The glow round it, its back and the far halves of the sides you look into. */
    fun behind(d: DrawScope) = with(d) {
        if (a <= 0.01f) return@with
        val glow = mix(0xFF2458FF, 0xFF5CD0FF)
        if (fine) for (k in 3 downTo 1) { val c = glow.copy(alpha = 0.07f * (4 - k) * a); drawPath(front, c)
            drawPath(front, c, style = Stroke(k * line * 5f, join = androidx.compose.ui.graphics.StrokeJoin.Round)) }
        if (!backOn) drawPath(rear, Brush.linearGradient(listOf(mix(0xFF1C40F0, 0xFF7CD8FF).copy(alpha = (0.42f - 0.22f * lit) * a), mix(0xFF0A18A0, 0xFF3CA8E8).copy(alpha = (0.55f - 0.3f * lit) * a)), p[4], p[7]))
        for (w in walls) if (!w.on) drawPath(quad(half(w.i), half(w.j), p[w.j + 4], p[w.i + 4]), glass(w, false))
        backEdges(this, 1f)
        if (!frontOn) pane(this, 0.5f)
    }
    private fun backEdges(d: DrawScope, much: Float) = with(d) { if (much <= 0.01f) return@with
        val edge = g(Color(0xFFA8C4FF)).copy(alpha = 0.5f * a * much)
        for (i in 0..3) drawLine(edge, half(i), p[i + 4], line)
        // Closed, the back's outline goes: seen through a side it read as a line down its middle.
        if (!PlayerLook.closedFront) drawPath(rear, edge, style = Stroke(line)) }
    /** The near halves of those sides, over the picture's edges; the edges; the sides turned to you; then the front. */
    fun over(d: DrawScope) = with(d) {
        if (a <= 0.01f) return@with
        for (w in walls) if (!w.on) drawPath(quad(p[w.i], p[w.j], half(w.j), half(w.i)), glass(w, false), alpha = 0.4f)
        // Only the real edges: each corner from front to back, and round the back. (Each side is drawn in two halves,
        // round the picture; outlining the halves drew a ring halfway back that isn't an edge.)
        val edge = g(Color(0xFFA8C4FF))
        for (i in 0..3) drawLine(edge.copy(alpha = 0.7f * a), p[i], half(i), line)
        backEdges(this, rest)
        for (w in walls) if (w.on) { val f = quad(p[w.i], p[w.j], p[w.j + 4], p[w.i + 4]); drawPath(f, glass(w, true)); drawPath(f, edge.copy(alpha = 0.7f * a), style = Stroke(line)) }
        if (backOn) drawPath(rear, Brush.linearGradient(listOf(mix(0xFF1C40F0, 0xFF7CD8FF).copy(alpha = 0.8f * a), mix(0xFF0A18A0, 0xFF3CA8E8).copy(alpha = 0.9f * a)), p[5], p[6]))
        if (frontOn) pane(this, 1f)
    }
    /** The front: a faint pane with its thickness as a lighter band round its edge and a bright rim; or, with **Glass front**, one even pane catching the light. */
    private fun pane(d: DrawScope, much: Float) = with(d) {
        val a = a * much; val shut = PlayerLook.closedFront
        /** A spot on the front, 0..1 across and down. */
        fun on(x: Float, y: Float): Offset { val t = p[0] + (p[1] - p[0]) * x; val b = p[2] + (p[3] - p[2]) * x; return t + (b - t) * y }
        drawPath(front, g(Color(0xFF2848FF)).copy(alpha = (if (shut) 0.13f else 0.06f) * a))
        if (shut) {
            // A soft sheen from the top left corner, and one thin streak across it.
            drawPath(quad(on(0f, 0f), on(0.62f, 0f), on(0.2f, 1f), on(0f, 1f)), Brush.linearGradient(listOf(Color.White.copy(alpha = 0.2f * a), Color.White.copy(alpha = 0.05f * a), Color.Transparent), on(0f, 0f), on(0.5f, 0.6f)))
            drawLine(Brush.linearGradient(listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.35f * a), Color.White.copy(alpha = 0f)), on(0.72f, 0f), on(0.3f, 1f)), on(0.72f, 0f), on(0.3f, 1f), line * 1.5f)
            if (lit > 0.01f) drawPath(front, Color(0xFF8CE0FF).copy(alpha = 0.14f * lit * a))
            return@with
        }
        if (fine) {
            val sy = slab; val sx = slab * ((p[2] - p[0]).getDistance() / (p[1] - p[0]).getDistance().coerceAtLeast(1f)).coerceIn(0.2f, 5f)
            val inner = quad(on(sx, sy), on(1f - sx, sy), on(1f - sx, 1f - sy), on(sx, 1f - sy))
            drawPath(Path().apply { fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd; addPath(front); addPath(inner) }, mix(0xFF8CB4FF, 0xFFC8F4FF).copy(alpha = 0.28f * a))
            drawPath(inner, mix(0xFFB8D0FF, 0xFFE8FCFF).copy(alpha = 0.55f * a), style = Stroke(line))
        }
        drawPath(front, g(Color(0xFF4878FF)).copy(alpha = 0.45f * a), style = Stroke(line * 5f, pathEffect = round))
        fun rim(c: List<Color>, w: Float, al: Float) = drawPath(front, Brush.linearGradient(c.map { it.copy(alpha = al) }, p[0], p[3]), style = Stroke(line * w, pathEffect = round))
        rim(listOf(g(Color(0xFFD8E6FF)), g(Color(0xFF6C90FF)), g(Color(0xFF3058FF))), w = 2f, al = a)
        // Picked: a light cyan rim and a faint cyan front, the picture still clear through it.
        if (lit > 0.01f) { drawPath(front, Color(0xFF8CE0FF).copy(alpha = 0.06f * lit * a)); rim(listOf(Color(0xFFE8FCFF), Color(0xFF8CE0FF), Color(0xFF48A8E8)), w = 2.5f, al = lit * a) }
    }
}

/**
 * A real glass cube in perspective, its middle at [c], [w] × [h] across (as deep as the smaller), turned [rx] about the
 * level and [ry] about the upright (radians): its 8 corners turned and projected, the glass of the grid's blocks
 * ([GlassShell]), and its picture ([pic]'s [sx], [sy], [sw] × [sh], or none) in its middle, as in the photo blocks.
 */
internal fun DrawScope.drawGlassCube(pic: androidx.compose.ui.graphics.ImageBitmap?, sx: Int, sy: Int, sw: Int, sh: Int, c: Offset, w: Float, h: Float, rx: Float, ry: Float, alpha: Float,
    inset: Float = PlayerLook.PHOTO_K, glass: Float = 1f,
    /**
     * Part of something bigger ([BlockEmpty]): the cube's middle in that thing's own space (x, y, z), turned with it by
     * [rx] / [ry] about [c] and seen from one eye [eyeAt] away, so every cube shows the side it really would; [ownRx] /
     * [ownRy] tumble it about its own middle first.
     */
    at: FloatArray? = null, eyeAt: Float = 0f, ownRx: Float = 0f, ownRy: Float = 0f,
    /** Glass of this colour instead of blue (a colour photo's red, green and blue shots), as light and deep as the blue. */
    tint: Color? = null) {
    if (alpha <= 0.01f || w < 1f || h < 1f) return
    val hx = w / 2f; val hy = h / 2f; val hz = minOf(w, h) / 2f
    val cx = kotlin.math.cos(rx); val sx_ = kotlin.math.sin(rx); val cy = kotlin.math.cos(ry); val sy_ = kotlin.math.sin(ry)
    // Turned: about the upright first, then the level. z grows away from you.
    fun turnBy(x: Float, y: Float, z: Float, cA: Float, sA: Float, cB: Float, sB: Float): FloatArray { val x1 = x * cB + z * sB; val z1 = -x * sB + z * cB; return floatArrayOf(x1, y * cA - z1 * sA, y * sA + z1 * cA) }
    val oc = kotlin.math.cos(ownRx); val os = kotlin.math.sin(ownRx); val pc = kotlin.math.cos(ownRy); val ps = kotlin.math.sin(ownRy)
    // Its own tumble, then (as part of something) moved to its place, then turned with the whole.
    fun turn(x: Float, y: Float, z: Float): FloatArray {
        val o = if (at == null) floatArrayOf(x, y, z) else turnBy(x, y, z, oc, os, pc, ps)
        return turnBy(o[0], o[1], o[2], cx, sx_, cy, sy_)
    }
    fun corner(x: Float, y: Float, z: Float): FloatArray = if (at == null) turn(x, y, z) else {
        val o = turnBy(x, y, z, oc, os, pc, ps); turnBy(o[0] + at[0], o[1] + at[1], o[2] + at[2], cx, sx_, cy, sy_) }
    // On its own it's as big as it's asked to be at the front, and its back a tenth smaller, as the grid's blocks.
    val part = at != null && eyeAt > 0f
    val eye = if (part) eyeAt else 9.5f * minOf(w, h); val near = if (part) eye else eye - hz
    // A photo's block leans toward the screen's middle, as the grid's do: it looks the same as it leaves its tile.
    val rest = if (at != null) 0f else (cx * cy).coerceAtLeast(0f).let { val k = it * it; k * k * k }
    val lean = if (at == null && pic != null && size.width > w * 1.8f) PlayerLook.depthShift(Offset((size.width / 2f - c.x) / (size.width / 2f), (size.height / 2f - c.y) / (size.height / 2f)), w) * rest else Offset.Zero
    fun flat(v: FloatArray): Offset { val k = near / (eye + v[2]); return c + Offset(v[0] * k, v[1] * k) + lean * ((v[2] + hz) / (2f * hz)) }
    val p = Array(8) { i -> flat(corner(if (i and 1 == 0) -hx else hx, if (i and 2 == 0) -hy else hy, if (i and 4 == 0) -hz else hz)) }
    val shell = GlassShell(p, alpha * glass, tint = tint, fine = pic != null && minOf(w, h) > 40.dp.toPx(), unit = minOf(w, h), rest = rest)
    shell.behind(this)
    if (pic != null) {
        val k = inset; val z = -hz * (1f - 2f * PlayerLook.PHOTO_DEPTH)
        val q = Array(4) { j -> flat(turn(if (j == 0 || j == 3) -hx * k else hx * k, if (j < 2) -hy * k else hy * k, z)) }
        val m = android.graphics.Matrix()
        m.setPolyToPoly(floatArrayOf(sx.toFloat(), sy.toFloat(), (sx + sw).toFloat(), sy.toFloat(), (sx + sw).toFloat(), (sy + sh).toFloat(), sx.toFloat(), (sy + sh).toFloat()), 0,
            floatArrayOf(q[0].x, q[0].y, q[1].x, q[1].y, q[2].x, q[2].y, q[3].x, q[3].y), 0, 4)
        drawContext.canvas.nativeCanvas.let { nc -> nc.save(); nc.concat(m)
            nc.clipRect(sx.toFloat(), sy.toFloat(), (sx + sw).toFloat(), (sy + sh).toFloat())
            nc.drawBitmap(pic.asAndroidBitmap(), 0f, 0f, android.graphics.Paint().apply { this.alpha = (255 * alpha).toInt(); isFilterBitmap = false }); nc.restore() }
    }
    shell.over(this)
}

/**
 * Super's effects as a paint program draws them: everything in this layer gets a one-cell [ink] outline and a hard
 * shadow two cells down and right. Off (no cost) in the other looks.
 */
internal fun androidx.compose.ui.Modifier.paintInk(on: Boolean, cell: Float, ink: Color = Color(0xFF181020)): androidx.compose.ui.Modifier =
    if (!on) this else this.then(androidx.compose.ui.Modifier.drawWithContent {
        val bounds = androidx.compose.ui.geometry.Rect(Offset.Zero, size)
        fun tinted(c: Color) = androidx.compose.ui.graphics.Paint().apply { colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(c, androidx.compose.ui.graphics.BlendMode.SrcIn) }
        drawIntoCanvas { canvas ->
            canvas.saveLayer(bounds, tinted(ink.copy(alpha = 0.35f))); canvas.translate(cell * 2, cell * 2); drawContent(); canvas.restore()
            for ((dx, dy) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) { canvas.saveLayer(bounds, tinted(ink)); canvas.translate(dx * cell, dy * cell); drawContent(); canvas.restore() }
        }
        drawContent()
    })

/**
 * Player: the mark on a deleted photo, a cross in the style of the console's clock digits: a 7 × 7 grid of square
 * cells, dark ones and lit amber ones with a soft glow, [rows] cells down from its place (for the drop as it lands).
 */
internal fun DrawScope.amberCross(rows: Float = 0f, alpha: Float = 1f) {
    val n = 7; val cell = minOf(size.width, size.height) * 0.62f / n; val gap = cell * 0.16f
    val o = Offset((size.width - cell * n) / 2f, (size.height - cell * n) / 2f + rows * cell)
    drawRect(Color(0xFF0C0804).copy(alpha = 0.55f * alpha), o - Offset(gap, gap), Size(cell * n + 2 * gap, cell * n + 2 * gap))
    for (y in 0 until n) for (x in 0 until n) {
        val lit = x == y || x == n - 1 - y
        val at = o + Offset(x * cell + gap / 2, y * cell + gap / 2); val s = cell - gap
        if (lit) {
            drawRect(Color(0xFFFFB020).copy(alpha = 0.28f * alpha), at - Offset(gap, gap), Size(s + 2 * gap, s + 2 * gap))
            drawRect(Brush.verticalGradient(listOf(Color(0xFFFFE680), Color(0xFFFFB828), Color(0xFFE88A10)), at.y, at.y + s), at, Size(s, s), alpha = alpha)
        } else drawRect(Color(0xFF2A1E0C).copy(alpha = 0.85f * alpha), at, Size(s, s))
    }
}

/**
 * One cube of something built out of blocks (the Player look, after the way the GameCube's menus made things out of
 * cubes): its middle [at], [w] × [h], how much [glass] it has (the brighter ones draw the shape's lines), and its own
 * turn [rx] / [ry] on top of the shape's.
 */
internal class Block(val at: Offset, val w: Float, val h: Float, val glass: Float = 0.6f, val rx: Float = 0f, val ry: Float = 0f)

/**
 * Draws [blocks] as glass cubes, in their order. [built] 0..1: they fly in one after another from all round and settle
 * into place, tumbling; [apart] 0..1: they're thrown out again, falling and fading. The same [seed] scatters them the
 * same way every frame.
 */
internal fun DrawScope.drawBlocks(blocks: List<Block>, built: Float = 1f, apart: Float = 0f, alpha: Float = 1f, seed: Int = 0) {
    if (alpha <= 0.01f || blocks.isEmpty()) return
    val n = blocks.size; val reach = minOf(size.width, size.height) * 0.55f
    for ((i, b) in blocks.withIndex()) {
        val r = java.util.Random(seed * 7919L + i * 104729L)
        val ang = r.nextFloat() * 2f * PI_F; val far = reach * (0.6f + 0.6f * r.nextFloat()); val spin = (if (r.nextBoolean()) 1f else -1f) * (2f + 2f * r.nextFloat())
        var c = b.at; var rx = 0.12f + b.rx; var ry = 0.22f + b.ry; var a = alpha
        if (built < 1f) {
            // One after another; each lands with a little overshoot.
            val u = ((built - 0.6f * i / n) / 0.4f).coerceIn(0f, 1f)
            if (u <= 0f) continue
            val e = 1f - (1f - u) * (1f - u) * (1f - u)
            c += Offset(kotlin.math.cos(ang), kotlin.math.sin(ang)) * (far * (1f - e)); rx += spin * (1f - e); ry += spin * 0.7f * (1f - e)
            a *= (u * 3f).coerceAtMost(1f)
        }
        if (apart > 0f) {
            val v = apart.coerceAtMost(1f); val ang2 = ang + 1.3f
            c += Offset(kotlin.math.cos(ang2), kotlin.math.sin(ang2) - 0.6f) * (far * 0.8f * v) + Offset(0f, v * v * reach)
            rx += spin * v; ry -= spin * 0.6f * v; a *= 1f - v
        }
        drawGlassCube(null, 0, 0, 0, 0, c, b.w, b.h, rx, ry, a, glass = b.glass)
    }
}
private const val PI_F = PI.toFloat()

/**
 * A bundle built out of blocks, in place of the paper one ([drawBundle] in the Player look): a wall of glass cubes, an
 * envelope's flap a V of brighter ones (its address side a stamp), a package's tape a bright stripe, a mailer's a bright
 * row. Its mouth's row (the top, or the bottom when [down]) tips back and lifts off as it [open]s. [inside] goes behind
 * the wall. [built] / [apart] as in [drawBlocks].
 */
internal fun DrawScope.drawBlockBundle(kind: Bundle, pos: Offset, w0: Float, h0: Float, open: Float, down: Boolean, full: Float, front: Boolean,
                                       alpha: Float, built: Float, apart: Float, inside: DrawScope.() -> Unit) {
    val k = 1f + 0.06f * full; val w = w0 * k; val h = h0 * k; val at = pos - Offset((w - w0) / 2, (h - h0) / 2)
    if (open > 0f || built >= 1f) inside()
    val cols = when (kind) { Bundle.ENVELOPE -> 9; Bundle.PACKAGE -> 8; else -> 7 }
    val bw = w / cols; val rows = (h / bw).roundToIntSafe().coerceIn(3, 14); val bh = h / rows
    fun bright(x: Int, y: Int): Boolean = when (kind) {
        Bundle.ENVELOPE -> if (front) (x == cols - 2 && y == 1) else {
            val vy = (1f - abs(x + 0.5f - cols / 2f) / (cols / 2f)) * rows * 0.6f
            abs(y + 0.5f - vy) < 0.75f
        }
        Bundle.PACKAGE -> x == cols / 2 || y == 0
        else -> y == 1
    }
    val list = ArrayList<Block>(cols * rows)
    // Built from the far end to the mouth, so the lid comes last.
    for (y in rows - 1 downTo 0) for (x in 0 until cols) {
        val sy = if (down) rows - 1 - y else y
        var c = at + Offset((x + 0.5f) * bw, (sy + 0.5f) * bh); var rx = 0f; var g = if (bright(x, y)) 1f else 0.8f
        if (y == 0 && open > 0f) { c += Offset(0f, (if (down) 1f else -1f) * open * bh * 1.4f); rx = (if (down) -1f else 1f) * open * 1.2f; g *= 1f - 0.3f * open }
        list += Block(c, bw * 0.96f, bh * 0.96f, g, rx)
    }
    drawBlocks(list, built, apart, alpha, seed = kind.ordinal + 1)
}
private fun Float.roundToIntSafe() = if (isNaN()) 3 else kotlin.math.round(this).toInt()

/** Shapes the empty page's cubes make ([BlockEmpty]): a flat envelope with its flap, and a question mark. */
private val EMPTY_SHAPES = listOf(
    listOf("###########", "##.......##", "#.#.....#.#", "#..#...#..#", "#...#.#...#", "#....#....#", "#.........#", "###########"),
    listOf("..#####..", ".##...##.", ".....###.", "....##...", "...##....", "...##....", ".........", "...##....", "...##...."))
private fun emptyPoints(rows: List<String>): List<Offset> {
    val w = rows.maxOf { it.length }; val h = rows.size
    return rows.flatMapIndexed { y, r -> r.mapIndexedNotNull { x, ch -> if (ch == '#') Offset(x - (w - 1) / 2f, y - (h - 1) / 2f) else null } }
        // Around the middle in order, so cubes in one shape go to the nearest part of the next.
        .sortedBy { kotlin.math.atan2(it.y.toDouble(), it.x.toDouble()) }
}

/**
 * Nothing in the library, the Player look: glass cubes fly in and build a flat envelope (as the GameCube's menus built
 * things out of cubes), then keep playing as its "Press Start" did: a wave runs through them and the whole wall rocks
 * and tilts in depth. Tap it (or wait a while) and they fly round into a question mark, then back.
 */
@androidx.compose.runtime.Composable
internal fun BlockEmpty(vm: CamViewModel) {
    val shapes = androidx.compose.runtime.remember { EMPTY_SHAPES.map(::emptyPoints) }
    // [from] → [to] as [m] goes 0..1; -1 is scattered (they fly in from all round at first).
    var from by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    var to by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val m = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    var taps by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // One turn of the idle play; everything in it moves at whole multiples of it, so it loops without a seam.
    val clock by androidx.compose.animation.core.rememberInfiniteTransition(label = "play").animateFloat(0f, 6.2832f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(12000, easing = androidx.compose.animation.core.LinearEasing)), label = "play")
    androidx.compose.runtime.LaunchedEffect(taps) {
        suspend fun go(next: Int) { from = to; to = next; m.snapTo(0f); m.animateTo(1f, androidx.compose.animation.core.tween(1100)) }
        if (taps == 0) { kotlinx.coroutines.delay(300); m.animateTo(1f, androidx.compose.animation.core.tween(1300)) }
        else { vm.sfx(Sfx.SWISH); go(1); kotlinx.coroutines.delay(1600); vm.sfx(Sfx.SWISH); go(0) }
        // Left alone, it plays by itself now and then (quietly).
        while (true) { kotlinx.coroutines.delay(14000); go(1); kotlinx.coroutines.delay(1600); go(0) }
    }
    androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.size(200.dp, 160.dp)
        .clickable(androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClickLabel = "Again") { if (m.value >= 1f) taps++ }) {
        val b = minOf(size.width / 13f, size.height / 11f); val mid = Offset(size.width / 2f, size.height / 2f)
        val a = if (from < 0) null else shapes[from]; val z = shapes[to]
        val n = maxOf(a?.size ?: 0, z.size); val f = m.value
        // The wall rocks about its upright and tilts about its level, as one solid thing seen from one eye.
        val rx = 0.12f + 0.16f * kotlin.math.sin(2f * clock + 1f); val ry = 0.22f + 0.32f * kotlin.math.sin(clock)
        val cx = kotlin.math.cos(rx); val sx = kotlin.math.sin(rx); val cy = kotlin.math.cos(ry); val sy = kotlin.math.sin(ry)
        val eye = b * 16f
        class Cube(val at: FloatArray, val depth: Float, val spin: Float, val alpha: Float)
        val cubes = ArrayList<Cube>(n)
        for (i in 0 until n) {
            val r = java.util.Random(i * 104729L + 11)
            val start = a?.getOrNull(i)?.let { it * b } ?: a?.let { it[i % it.size] * b }
                ?: r.nextFloat().let { ang -> Offset(kotlin.math.cos(ang * 6.2832f), kotlin.math.sin(ang * 6.2832f)) * (size.minDimension * (0.9f + 0.5f * r.nextFloat())) }
            val end = z.getOrNull(i)?.let { it * b } ?: (z[i % z.size] * b)
            // One after another, each with a little overshoot; up and over in an arc.
            val u = ((f - 0.35f * i / n) / 0.65f).coerceIn(0f, 1f)
            val e = if (u >= 1f) 1f else 1f - (1f - u) * (1f - u) * (1f - u) * (1f - 2.2f * u)
            val p = start + (end - start) * e + Offset(0f, -kotlin.math.sin(u * 3.1416f) * b * 2.5f)
            // Cubes only one shape has fade in or out on the way.
            val alpha = when { i >= z.size -> 1f - u; a != null && i >= a.size -> u; a == null -> (u * 3f).coerceAtMost(1f); else -> 1f }
            // The wave: each cube pops out toward you as it passes, running across from corner to corner.
            val phase = 3f * clock - (p.x * 0.55f + p.y * 0.4f) / b
            val pop = kotlin.math.sin(phase).coerceAtLeast(0f).let { it * it } * b * 0.8f
            val at = floatArrayOf(p.x, p.y, -pop)
            val z1 = -at[0] * sy + at[2] * cy
            cubes += Cube(at, at[1] * sx + z1 * cx, (1f - e) * (if (i % 2 == 0) 2.4f else -2.4f), alpha)
        }
        // Far ones first, so nearer glass draws over them.
        for (c in cubes.sortedByDescending { it.depth })
            drawGlassCube(null, 0, 0, 0, 0, mid, b * 0.94f, b * 0.94f, rx, ry, c.alpha, glass = 0.8f, at = c.at, eyeAt = eye, ownRx = c.spin, ownRy = c.spin * 0.7f)
    }
}
