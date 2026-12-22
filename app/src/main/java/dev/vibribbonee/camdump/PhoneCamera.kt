package dev.vibribbonee.camdump

import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors

/**
 * The phone's own camera with the Game Boy Camera's limits: 128 × 112, four shades, the camera's 4×4 dithering and
 * its edge boost. Frames go into the same viewfinder, controls and Take picture as Live View through the cart.
 */
object PhoneFrames {
    /**
     * One camera frame's brightness plane ([y], [w] × [h], [rowStride] bytes per row) turned upright by [rotation]
     * degrees (clockwise, as CameraX reports it), mirrored for the front camera, cropped from the middle to the
     * camera's shape and shrunk to 128 × 112 by averaging. Returns brightness per pixel, 0..255.
     */
    fun luma(y: ByteArray, w: Int, h: Int, rowStride: Int, rotation: Int, mirror: Boolean): IntArray =
        sample(w, h, rotation, mirror) { px, py -> y[py * rowStride + px].toInt() and 0xFF }

    /** One camera frame: the brightness plane and the two half-size colour planes, as CameraX hands them over. */
    class Frame(
        val y: ByteArray, val u: ByteArray, val v: ByteArray, val w: Int, val h: Int,
        val yStride: Int, val uvStride: Int, val uvPixel: Int, val rotation: Int, val mirror: Boolean,
        /** When the sensor took it (ns, the camera's clock; 0 = unknown). */
        val time: Long = 0L,
    ) {
        /** The same frame turned [deg] further clockwise (the phone was held sideways). */
        fun turned(deg: Int) = if (deg == 0) this else Frame(y, u, v, w, h, yStride, uvStride, uvPixel, (rotation + deg) % 360, mirror, time)
    }

    /**
     * How the phone is held. The app stays upright (portrait), so a frame taken sideways lies on its side: [turn]
     * degrees clockwise puts it up. What's drawn for the eyes goes the other way ([shown]).
     */
    enum class Hold(val turn: Int, val shown: Float) { UPRIGHT(0, 0f), RIGHT_UP(270, 90f), LEFT_UP(90, -90f);
        /** How far the picture's right side is up, in degrees; [x] and [y] as in [of]. */
        fun roll(x: Float, y: Float): Float = Math.toDegrees(kotlin.math.asin((when (this) { UPRIGHT -> x; RIGHT_UP -> -y; LEFT_UP -> y }).coerceIn(-1f, 1f).toDouble())).toFloat()
        companion object {
            /** [x] / [y]: how far the phone's right / top edge points up (1 = straight up). Near a corner, or lying flat, it stays as it [was]. */
            fun of(x: Float, y: Float, was: Hold): Hold { val ax = kotlin.math.abs(x); val ay = kotlin.math.abs(y)
                return when { ax > 0.5f && ax > ay + 0.2f -> if (x > 0) RIGHT_UP else LEFT_UP; ay > 0.5f && ay > ax + 0.2f -> UPRIGHT; else -> was } }
        }
    }

    fun luma(f: Frame) = luma(f.y, f.w, f.h, f.yStride, f.rotation, f.mirror)

    /** The frame's red, green and blue light (0..255 each), cropped and shrunk like [luma]. */
    fun rgb(f: Frame): Array<IntArray> {
        fun chan(k: Int) = sample(f.w, f.h, f.rotation, f.mirror) { px, py -> channel(f, px, py, k) }
        return arrayOf(chan(0), chan(1), chan(2))
    }

    /** Red (0), green (1) or blue (2) light (0..255) at the frame's pixel ([px], [py]). */
    private fun channel(f: Frame, px: Int, py: Int, k: Int): Int {
        val y = f.y[py * f.yStride + px].toInt() and 0xFF
        val c = (py / 2) * f.uvStride + (px / 2) * f.uvPixel
        val u = (f.u.getOrElse(c) { 128.toByte() }.toInt() and 0xFF) - 128
        val v = (f.v.getOrElse(c) { 128.toByte() }.toInt() and 0xFF) - 128
        return when (k) { 0 -> y + 1.402f * v; 1 -> y - 0.344f * u - 0.714f * v; else -> y + 1.772f * u }.toInt().coerceIn(0, 255)
    }

    /** The whole frame as a colour picture, upright (mirrored for the front camera), every [step]th pixel. */
    fun bitmap(f: Frame, step: Int = 1): android.graphics.Bitmap {
        val w = f.w / step; val h = f.h / step
        val px = IntArray(w * h) { i -> val x = i % w * step; val y = i / w * step
            (0xFF shl 24) or (channel(f, x, y, 0) shl 16) or (channel(f, x, y, 1) shl 8) or channel(f, x, y, 2) }
        val b = android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888)
        if (f.rotation == 0 && !f.mirror) return b
        val m = android.graphics.Matrix().apply { postRotate(f.rotation.toFloat()); if (f.mirror) postScale(-1f, 1f) }
        return android.graphics.Bitmap.createBitmap(b, 0, 0, w, h, m, true)
    }

    /**
     * Shared by [luma] and [rgb]: the frame turned upright by [rotation] degrees (clockwise, as CameraX reports it),
     * mirrored for the front camera, cropped from the middle to the camera's shape and shrunk to 128 × 112 by
     * averaging four samples per pixel of [at] (frame x, y → value).
     */
    private inline fun sample(w: Int, h: Int, rotation: Int, mirror: Boolean, at: (Int, Int) -> Int): IntArray {
        val sideways = rotation == 90 || rotation == 270
        val rw = if (sideways) h else w; val rh = if (sideways) w else h
        val ow = GbPicture.W; val oh = GbPicture.H
        val cw: Float; val ch: Float
        if (rw * oh > rh * ow) { ch = rh.toFloat(); cw = ch * ow / oh } else { cw = rw.toFloat(); ch = cw * oh / ow }
        val x0 = (rw - cw) / 2f; val y0 = (rh - ch) / 2f
        val sx = cw / ow; val sy = ch / oh
        return IntArray(ow * oh) { i ->
            val ox = i % ow; val oy = i / ow
            // Four samples per output pixel: enough to keep fine detail from shimmering, cheap enough for every frame.
            var sum = 0
            for (k in 0 until 4) {
                val u0 = (x0 + (ox + 0.25f + 0.5f * (k and 1)) * sx).toInt().coerceIn(0, rw - 1)
                val v = (y0 + (oy + 0.25f + 0.5f * (k shr 1)) * sy).toInt().coerceIn(0, rh - 1)
                val u = if (mirror) rw - 1 - u0 else u0
                val px: Int; val py: Int
                when (rotation) {
                    90 -> { px = v; py = h - 1 - u }
                    180 -> { px = w - 1 - u; py = h - 1 - v }
                    270 -> { px = w - 1 - v; py = u }
                    else -> { px = u; py = v }
                }
                sum += at(px.coerceIn(0, w - 1), py.coerceIn(0, h - 1))
            }
            sum / 4
        }
    }

    /** The camera's edge boost: each pixel pushed away from its four neighbours' average, like the sensor does. */
    fun sharpen(l: IntArray, w: Int = GbPicture.W, h: Int = GbPicture.H): IntArray = IntArray(l.size) { i ->
        val x = i % w; val y = i / w
        val n = l[if (x > 0) i - 1 else i] + l[if (x < w - 1) i + 1 else i] + l[if (y > 0) i - w else i] + l[if (y < h - 1) i + w else i]
        (l[i] + (4 * l[i] - n) / 2).coerceIn(0, 255)
    }

    fun picture(luma: IntArray, brightness: Int, contrast: Int, sharpen: Boolean): ByteArray =
        GbPicture.fromLuma(if (sharpen) sharpen(luma) else luma, brightness, contrast)
}

/**
 * Runs the phone camera while [on]: binds CameraX to the screen's lifecycle and hands each frame to [onFrame] (on a
 * background thread, which can take its time: frames that arrive meanwhile are dropped). [onCamera] gets the bound camera (for the
 * torch), or null once it stops.
 */
@Composable
@androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
fun PhoneCameraFeed(on: Boolean, front: Boolean, onFrame: (PhoneFrames.Frame) -> Unit, onCamera: (Camera?) -> Unit, onError: (String) -> Unit,
                    /** Ask the phone not to clean up the picture: noise reduction, sharpening, hot-pixel and lens-shading fixes off, a straight tone curve. */
                    unprocessed: Boolean = false,
                    /** The phone's exposure time (ns) and ISO per frame, for the Game Boy speed. */
                    onExposure: (Long, Int) -> Unit = { _, _ -> }) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(on, front, unprocessed) {
        if (!on) return@DisposableEffect onDispose { }
        val exec = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        var alive = true
        future.addListener({
            if (!alive) return@addListener
            try {
                val p = future.get().also { provider = it }
                val builder = ImageAnalysis.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                        ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                val ext = androidx.camera.camera2.interop.Camera2Interop.Extender(builder)
                if (unprocessed) {
                    // As close to the sensor as a normal camera stream gets: phones that can't do a mode just ignore it.
                    // (True RAW is Bayer data in a separate, slow stream on some phones only.)
                    ext.setCaptureRequestOption(android.hardware.camera2.CaptureRequest.NOISE_REDUCTION_MODE, android.hardware.camera2.CameraMetadata.NOISE_REDUCTION_MODE_OFF)
                    ext.setCaptureRequestOption(android.hardware.camera2.CaptureRequest.EDGE_MODE, android.hardware.camera2.CameraMetadata.EDGE_MODE_OFF)
                    ext.setCaptureRequestOption(android.hardware.camera2.CaptureRequest.HOT_PIXEL_MODE, android.hardware.camera2.CameraMetadata.HOT_PIXEL_MODE_OFF)
                    // No lens-shading fix (the corners darken, as on a bare sensor) and a straight tone curve: light in = level out.
                    ext.setCaptureRequestOption(android.hardware.camera2.CaptureRequest.SHADING_MODE, android.hardware.camera2.CameraMetadata.SHADING_MODE_OFF)
                    ext.setCaptureRequestOption(android.hardware.camera2.CaptureRequest.TONEMAP_MODE, android.hardware.camera2.CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
                    val line = floatArrayOf(0f, 0f, 1f, 1f)
                    ext.setCaptureRequestOption(android.hardware.camera2.CaptureRequest.TONEMAP_CURVE, android.hardware.camera2.params.TonemapCurve(line, line, line))
                }
                ext.setSessionCaptureCallback(
                    object : android.hardware.camera2.CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(session: android.hardware.camera2.CameraCaptureSession,
                                                        request: android.hardware.camera2.CaptureRequest, result: android.hardware.camera2.TotalCaptureResult) {
                            val ns = result.get(android.hardware.camera2.CaptureResult.SENSOR_EXPOSURE_TIME) ?: return
                            val iso = result.get(android.hardware.camera2.CaptureResult.SENSOR_SENSITIVITY) ?: return
                            onExposure(ns, iso)
                        }
                    })
                val analysis = builder.build()
                analysis.setAnalyzer(exec) { img ->
                    try {
                        val (yp, up, vp) = img.planes
                        fun bytes(b: java.nio.ByteBuffer) = ByteArray(b.remaining()).also { b.get(it) }
                        onFrame(PhoneFrames.Frame(bytes(yp.buffer), bytes(up.buffer), bytes(vp.buffer), img.width, img.height,
                            yp.rowStride, up.rowStride, up.pixelStride, img.imageInfo.rotationDegrees, front, img.imageInfo.timestamp))
                    } catch (_: Exception) {
                    } finally { img.close() }
                }
                p.unbindAll()
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                onCamera(p.bindToLifecycle(owner, selector, analysis))
            } catch (e: Exception) {
                onError(if (front) "This phone's front camera couldn't start." else "The phone's camera couldn't start: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            alive = false
            provider?.unbindAll()
            exec.shutdown()
            onCamera(null)
        }
    }
}
