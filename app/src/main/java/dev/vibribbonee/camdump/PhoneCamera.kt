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
    fun luma(y: ByteArray, w: Int, h: Int, rowStride: Int, rotation: Int, mirror: Boolean): IntArray {
        val sideways = rotation == 90 || rotation == 270
        val rw = if (sideways) h else w; val rh = if (sideways) w else h
        val ow = GbPicture.W; val oh = GbPicture.H
        // The largest 128:112 window in the upright picture, centred.
        val cw: Float; val ch: Float
        if (rw * oh > rh * ow) { ch = rh.toFloat(); cw = ch * ow / oh } else { cw = rw.toFloat(); ch = cw * oh / ow }
        val x0 = (rw - cw) / 2f; val y0 = (rh - ch) / 2f
        val sx = cw / ow; val sy = ch / oh
        fun at(u: Int, v: Int): Int {
            val uu = if (mirror) rw - 1 - u else u
            val (px, py) = when (rotation) {
                90 -> v to (h - 1 - uu)
                180 -> (w - 1 - uu) to (h - 1 - v)
                270 -> (w - 1 - v) to uu
                else -> uu to v
            }
            return y[py.coerceIn(0, h - 1) * rowStride + px.coerceIn(0, w - 1)].toInt() and 0xFF
        }
        return IntArray(ow * oh) { i ->
            val ox = i % ow; val oy = i / ow
            // Four samples per output pixel: enough to keep fine detail from shimmering, cheap enough for every frame.
            var sum = 0
            for (k in 0 until 4) {
                val u = (x0 + (ox + 0.25f + 0.5f * (k and 1)) * sx).toInt().coerceIn(0, rw - 1)
                val v = (y0 + (oy + 0.25f + 0.5f * (k shr 1)) * sy).toInt().coerceIn(0, rh - 1)
                sum += at(u, v)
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
 * Runs the phone camera while [on]: binds CameraX to the screen's lifecycle, turns each frame into a Game Boy
 * Camera picture and hands it to [onFrame] (on a background thread). [onCamera] gets the bound camera (for the
 * torch), or null once it stops.
 */
@Composable
fun PhoneCameraFeed(on: Boolean, front: Boolean, picture: (IntArray) -> ByteArray, onFrame: (ByteArray) -> Unit, onCamera: (Camera?) -> Unit, onError: (String) -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(on, front) {
        if (!on) return@DisposableEffect onDispose { }
        val exec = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        var alive = true
        future.addListener({
            if (!alive) return@addListener
            try {
                val p = future.get().also { provider = it }
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                        ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                var buf = ByteArray(0)
                analysis.setAnalyzer(exec) { img ->
                    try {
                        val plane = img.planes[0]
                        val b = plane.buffer
                        if (buf.size != b.remaining()) buf = ByteArray(b.remaining())
                        b.get(buf)
                        onFrame(picture(PhoneFrames.luma(buf, img.width, img.height, plane.rowStride, img.imageInfo.rotationDegrees, front)))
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
