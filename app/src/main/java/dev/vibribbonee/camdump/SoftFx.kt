package dev.vibribbonee.camdump

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/*
 * The 3DS look's effects: the same envelope, box, folder, printer and van as everywhere, drawn smooth: white rounded
 * paper and plastic with a soft shade, and the page's colour on it ([FxLook.accent]). Timing and movement are shared
 * with the pixel looks; only what's drawn differs. No cells here.
 */

private val paper = Color.White
private val shade = Color(0xFFECEFF2)
private val inner = Color(0xFFCFD5DC)
private val edge = Color(0xFFB4BBC3)
private val print = Color(0xFF9AA2AB)
private val dark = Color(0xFF4A4F56)

/** A soft shadow under something round-cornered. */
private fun DrawScope.shadow(at: Offset, sz: Size, r: Float, alpha: Float = 1f) {
    for (k in 1..3) drawRoundRect(Color.Black.copy(alpha = 0.05f * alpha), at + Offset(-k * 1.5f, k * 2.5f), Size(sz.width + k * 3f, sz.height), CornerRadius(r + k))
}

/** White plastic or paper: lighter at the top, a thin grey rim. */
internal fun DrawScope.softPlate(at: Offset, sz: Size, r: Float, top: Color = paper, bottom: Color = shade, rim: Color = edge) {
    if (sz.width <= 0f || sz.height <= 0f) return
    val c = CornerRadius(minOf(r, sz.width / 2f, sz.height / 2f))
    drawRoundRect(Brush.verticalGradient(listOf(top, bottom), at.y, at.y + sz.height), at, sz, c)
    drawRoundRect(rim, at, sz, c, style = Stroke(1.5f))
}

private fun DrawScope.sheet(p: Path, top: Color, bottom: Color, y0: Float, y1: Float) {
    drawPath(p, Brush.verticalGradient(listOf(top, bottom), y0, y1)); drawPath(p, edge, style = Stroke(1.5f, join = StrokeJoin.Round))
}

/** See [drawBundle]: the same parts and the same [open], [down], [full], [front] and [inside]. */
internal fun DrawScope.drawSoftBundle(kind: Bundle, pos: Offset, w0: Float, h0: Float, open: Float, down: Boolean, full: Float, front: Boolean, alpha: Float = 1f, inside: DrawScope.() -> Unit) {
    if (alpha <= 0.01f) return
    if (alpha < 0.99f) { drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint().apply { this.alpha = alpha }) }; drawSoftBundle(kind, pos, w0, h0, open, down, full, front, 1f, inside); drawIntoCanvas { it.restore() }; return }
    // It fills out a little.
    val w = w0 * (1f + 0.07f * full); val h = h0 * (1f + 0.04f * full); val x = pos.x - (w - w0) / 2f; val y = pos.y - (h - h0) / 2f
    val r = w * 0.07f; val accent = FxLook.accent
    // Drawn with the mouth on top, mirrored when it's at the bottom; what's inside never is.
    fun part(d: DrawScope.() -> Unit) = if (down) scale(1f, -1f, Offset(x + w / 2f, y + h / 2f)) { d() } else d()
    shadow(Offset(x, y), Size(w, h), r)
    if (front && kind != Bundle.PACKAGE) {
        softPlate(Offset(x, y), Size(w, h), r)
        for (k in 0 until 3) drawRoundRect(print, Offset(x + w * 0.16f, y + h * (0.5f + 0.11f * k)), Size(w * listOf(0.42f, 0.3f, 0.38f)[k], h * 0.04f), CornerRadius(h * 0.02f))
        val s = w * 0.17f; softPlate(Offset(x + w * 0.74f, y + h * 0.1f), Size(s, s), s * 0.2f, lerp(accent, paper, 0.25f), accent, lerp(accent, dark, 0.2f))
        return
    }
    /** The flap turns over its hinge, the top edge: up behind, edge on, then over the front. [tip]: its end's width. */
    fun flap(tall: Float, tip: Float) = part {
        val turned = PI.toFloat() * (1f - open); val n = h * tall * abs(cos(turned)) * (1f + 0.3f * sin(turned)); if (n < 1f) return@part
        val out = open > 0.5f; val e = w / 2f * (tip + (1f - tip) * 0.38f * sin(turned)); val dir = if (out) -1f else 1f; val cx = x + w / 2f; val b = w * 0.06f
        val p = Path().apply {
            moveTo(x + r * 0.5f, y); lineTo(cx - e - b * 0.4f, y + dir * (n - b).coerceAtLeast(0f)); quadraticTo(cx - e, y + dir * n, cx - e + b, y + dir * n)
            lineTo(cx + e - b, y + dir * n); quadraticTo(cx + e, y + dir * n, cx + e + b * 0.4f, y + dir * (n - b).coerceAtLeast(0f)); lineTo(x + w - r * 0.5f, y); close()
        }
        if (!out) drawPath(Path().apply { addPath(p, Offset(0f, h * 0.02f)) }, Color.Black.copy(alpha = 0.10f))
        if (out) sheet(p, inner, shade, y - n, y) else sheet(p, paper, shade, y, y + n)
    }
    fun back() = part { softPlate(Offset(x, y), Size(w, h), r, inner, lerp(inner, dark, 0.12f)) }
    fun mouth(dip: Float, side: Float) = part {
        val p = Path().apply {
            moveTo(x, y + r * 0.4f); lineTo(x + side, y + dip)
            if (side >= w / 2f - 1f) { } else lineTo(x + w - side, y + dip)
            lineTo(x + w, y + r * 0.4f); lineTo(x + w, y + h - r); quadraticTo(x + w, y + h, x + w - r, y + h); lineTo(x + r, y + h); quadraticTo(x, y + h, x, y + h - r); close()
        }
        sheet(p, paper, shade, y, y + h)
    }
    when (kind) {
        Bundle.ENVELOPE -> {
            if (open > 0.5f) flap(0.62f, 0.1f)
            back(); if (open > 0f) inside(); mouth(h * 0.54f, w / 2f)
            part { val v = Offset(x + w / 2f, y + h * 0.54f); drawLine(edge.copy(alpha = 0.7f), Offset(x + r * 0.4f, y + h - r * 0.4f), v, 1.5f); drawLine(edge.copy(alpha = 0.7f), Offset(x + w - r * 0.4f, y + h - r * 0.4f), v, 1.5f) }
            if (open < 0.5f) flap(0.62f, 0.1f)
            // Sealed: a round sticker on the tip.
            if (open <= 0f) part { val c = Offset(x + w / 2f, y + h * 0.58f); drawCircle(lerp(accent, dark, 0.2f), w * 0.075f, c); drawCircle(accent, w * 0.066f, c); drawCircle(Color.White.copy(alpha = 0.35f), w * 0.03f, c - Offset(w * 0.018f, w * 0.018f)) }
        }
        Bundle.MAILER -> {
            if (open > 0.5f) flap(0.26f, 0.9f)
            back(); if (open > 0f) inside(); mouth(h * 0.08f, w * 0.08f)
            part { drawRoundRect(accent, Offset(x + w * 0.08f, y + h * 0.86f), Size(w * 0.84f, h * 0.05f), CornerRadius(h * 0.025f)) }
            if (open < 0.5f) flap(0.26f, 0.9f)
        }
        Bundle.PACKAGE -> {
            val lid = h * 0.24f * open
            // Its two lids lean apart.
            if (lid > 1f) part { for (s in listOf(-1f, 1f)) { val a = x + w / 2f + s * w / 2f; val m = x + w / 2f + s * w * 0.03f; val lean = s * lid * 0.5f
                sheet(Path().apply { moveTo(a, y + 1f); lineTo(a + lean, y - lid); lineTo(m + lean, y - lid); lineTo(m, y + 1f); close() }, inner, shade, y - lid, y) } }
            inside()
            part {
                softPlate(Offset(x, y), Size(w, h), r * 0.7f, paper, Color(0xFFE0E4E9))
                // Tape down the middle once it's shut.
                if (open <= 0f) drawRect(accent.copy(alpha = 0.9f), Offset(x + w * 0.42f, y + 1f), Size(w * 0.16f, h * 0.42f))
            }
            if (!down) { softPlate(Offset(x + w * 0.56f, y + h * 0.58f), Size(w * 0.36f, h * 0.3f), r * 0.4f, paper, paper)
                for (k in 0 until 2) drawRoundRect(print, Offset(x + w * 0.61f, y + h * (0.66f + 0.09f * k)), Size(w * (0.25f - 0.07f * k), h * 0.035f), CornerRadius(h * 0.02f)) }
        }
    }
}

/** The save folder's back with its tab ([y] = its top); what falls in goes over it. */
internal fun DrawScope.softFolderBack(at: Offset, w: Float, h: Float) {
    val c = FxLook.accent; val r = w * 0.06f; shadow(at, Size(w, h), r)
    val back = lerp(c, dark, 0.22f)
    drawRoundRect(back, at - Offset(0f, h * 0.12f), Size(w * 0.42f, h * 0.4f), CornerRadius(r)); drawRoundRect(back, at, Size(w, h), CornerRadius(r))
}

/** Its front, from [front] down. */
internal fun DrawScope.softFolderFront(at: Offset, w: Float, h: Float, front: Float) {
    val c = FxLook.accent
    softPlate(Offset(at.x, front), Size(w, at.y + h - front), w * 0.06f, lerp(c, Color.White, 0.35f), c, lerp(c, dark, 0.2f))
}

/** A white printer at [at]: a slot at [slot], a light that's on when [lit]. */
internal fun DrawScope.softPrinter(at: Offset, w: Float, h: Float, slot: Float, lit: Boolean) {
    val r = h * 0.22f; shadow(at, Size(w, h * 1.2f), r)
    softPlate(at, Size(w, h * 1.3f), r)
    softPlate(at + Offset(w * 0.03f, h * 0.58f), Size(w * 0.94f, h), r * 0.7f, shade, inner)
    drawRoundRect(dark, Offset(at.x + w * 0.14f, slot - h * 0.05f), Size(w * 0.72f, h * 0.1f), CornerRadius(h * 0.05f))
    val c = Offset(at.x + w * 0.12f, at.y + h * 0.42f)
    if (lit) drawCircle(FxLook.accent.copy(alpha = 0.3f), h * 0.12f, c)
    drawCircle(if (lit) FxLook.accent else inner, h * 0.065f, c)
    softPlate(Offset(at.x + w * 0.78f, at.y + h * 0.36f), Size(w * 0.12f, h * 0.12f), h * 0.06f)
}

/** A print: the picture on white photo paper, rounded a little. */
internal fun DrawScope.softPaper(at: Offset, sz: Size) { shadow(at, sz, 6f); drawRoundRect(Color.White, at, sz, CornerRadius(6f)); drawRoundRect(edge.copy(alpha = 0.6f), at, sz, CornerRadius(6f), style = Stroke(1.2f)) }

/** A four-pointed twinkle. */
internal fun DrawScope.softStar(c: Offset, r: Float, color: Color) {
    val k = 0.18f
    drawPath(Path().apply { moveTo(c.x, c.y - r)
        quadraticTo(c.x + r * k, c.y - r * k, c.x + r, c.y); quadraticTo(c.x + r * k, c.y + r * k, c.x, c.y + r)
        quadraticTo(c.x - r * k, c.y + r * k, c.x - r, c.y); quadraticTo(c.x - r * k, c.y - r * k, c.x, c.y - r); close() }, color)
}

/** A round-ended cross over a deleted photo: [down] 0..1 = it comes from above and lands. */
internal fun DrawScope.softCross(down: Float = 1f) {
    val r = size.minDimension * 0.24f; val c = center - Offset(0f, (1f - down) * size.height * 0.7f); val k = size.minDimension * 0.11f
    for ((w, col) in listOf(k * 1.5f to Color.White, k to Color(0xFFE2504A))) for (s in listOf(-1f, 1f))
        drawLine(col.copy(alpha = down.coerceIn(0f, 1f)), c + Offset(-r * s, -r), c + Offset(r * s, r), w, StrokeCap.Round)
}

// ----- the parts every effect is drawn with: whole cells in the pixel looks, smooth in the 3DS look -----

/** On the pixel grid, except in the 3DS look: things move and grow smoothly there. */
internal fun fxSnap(v: Float, cell: Float) = if (FxLook.soft) v else kotlin.math.round(v / cell) * cell

/** A filled box; rounded in the 3DS look. */
internal fun DrawScope.fxRect(c: Color, at: Offset, sz: Size, cell: Float) {
    if (!FxLook.soft) { drawRect(c, at, sz); return }
    if (sz.width <= 0f || sz.height <= 0f) return
    drawRoundRect(c, at, sz, CornerRadius(minOf(minOf(sz.width, sz.height) * 0.3f, 5 * cell)))
}

/** A speck of dust, smoke or confetti, [z] across, its top left at [at]; round in the 3DS look. */
internal fun DrawScope.fxDot(c: Color, at: Offset, z: Float) = if (FxLook.soft) drawCircle(c, z * 0.6f, at + Offset(z / 2f, z / 2f)) else drawRect(c, at, Size(z, z))

/** A piece of [pic] on its own; its corners are rounded in the 3DS look once it's [loose]. */
internal fun DrawScope.fxPiece(pic: ImageBitmap, sx: Int, sy: Int, sw: Int, sh: Int, at: Offset, w: Float, h: Float, alpha: Float = 1f, loose: Boolean = true) {
    // Still in its place it overlaps the next one a pixel, so no lines show between them.
    val over = if (FxLook.soft && !loose) 1 else 0
    fun piece() = drawImage(pic, IntOffset(sx, sy), IntSize(sw, sh), IntOffset(at.x.toInt(), at.y.toInt()), IntSize(w.toInt().coerceAtLeast(1) + over, h.toInt().coerceAtLeast(1) + over), alpha = alpha, filterQuality = FilterQuality.Low)
    if (FxLook.soft && loose) clipPath(Path().apply { addRoundRect(RoundRect(Rect(at, Size(w, h)), CornerRadius(minOf(w, h) * 0.25f))) }) { piece() } else piece()
}

/** The 3DS look's print: [pic] in a white paper edge, like the photos on its pages. */
internal fun DrawScope.softPrint(pic: ImageBitmap, at: Offset, sz: Size) {
    val b = sz.width * 0.045f; softPaper(at - Offset(b, b), Size(sz.width + 2 * b, sz.height + 2 * b))
    drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(at.x.toInt(), at.y.toInt()), IntSize(sz.width.toInt().coerceAtLeast(1), sz.height.toInt().coerceAtLeast(1)), filterQuality = FilterQuality.Low)
}

/** [text] with its middle at [c], [h] high, narrowed to [squeeze] of its width. */
internal fun DrawScope.softText(text: String, c: Offset, h: Float, squeeze: Float, color: Color) = drawIntoCanvas { cv ->
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = h; textScaleX = squeeze.coerceAtLeast(0.02f); textAlign = android.graphics.Paint.Align.CENTER
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); this.color = android.graphics.Color.argb((color.alpha * 255).toInt(), (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt()) }
    cv.nativeCanvas.drawText(text, c.x, c.y - (p.ascent() + p.descent()) / 2f, p)
}
