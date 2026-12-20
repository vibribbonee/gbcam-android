package dev.vibribbonee.camdump

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import kotlin.concurrent.thread

/**
 * The Camera page's viewfinder on the local network, so a computer can use it as a camera: an MJPEG stream (the
 * kind OBS's media source, VLC and browsers show; OBS's virtual camera passes it on to Discord and other apps).
 *
 * - `/` a page with the picture, `/stream` the MJPEG stream, `/frame.jpg` one picture.
 *
 * [frame] gives the current picture (null while nothing runs) and [version] changes whenever it does; each client
 * gets a new JPEG only when the picture changed. Plain HTTP on the Wi-Fi, only while the switch is on.
 */
class StreamServer(private val frame: () -> Bitmap?, private val version: () -> Long) {
    private var server: ServerSocket? = null
    @Volatile private var running = false

    fun start(port: Int = PORT) {
        if (running) return
        val s = ServerSocket(port).also { it.reuseAddress = true }
        server = s; running = true
        thread(name = "GBCam stream", isDaemon = true) {
            while (running) {
                val client = try { s.accept() } catch (_: SocketException) { break }
                thread(name = "GBCam stream client", isDaemon = true) { serve(client) }
            }
        }
    }

    fun stop() { running = false; runCatching { server?.close() }; server = null }

    private fun serve(c: Socket) = c.use {
        runCatching {
            c.soTimeout = 10_000
            val request = c.getInputStream().bufferedReader().readLine().orEmpty()
            val path = request.split(" ").getOrNull(1).orEmpty()
            val out = c.getOutputStream()
            when {
                path.startsWith("/stream") -> stream(out)
                path.startsWith("/frame") -> {
                    val jpg = jpeg() ?: ByteArray(0)
                    out.write(header("image/jpeg", jpg.size)); out.write(jpg)
                }
                else -> {
                    val html = PAGE.toByteArray()
                    out.write(header("text/html; charset=utf-8", html.size)); out.write(html)
                }
            }
            out.flush()
        }
    }

    private fun stream(out: OutputStream) {
        out.write(("HTTP/1.0 200 OK\r\nCache-Control: no-cache\r\nConnection: close\r\n" +
            "Content-Type: multipart/x-mixed-replace; boundary=$BOUNDARY\r\n\r\n").toByteArray())
        var sent = -1L; var lastSend = 0L
        while (running) {
            val v = version(); val now = System.currentTimeMillis()
            // New picture, or a repeat every second so clients that wait for data don't time out.
            if (v != sent || now - lastSend > 1000) {
                val jpg = jpeg()
                if (jpg != null) {
                    out.write("--$BOUNDARY\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpg.size}\r\n\r\n".toByteArray())
                    out.write(jpg); out.write("\r\n".toByteArray()); out.flush()
                    sent = v; lastSend = now
                }
            }
            Thread.sleep(15)
        }
    }

    private fun jpeg(): ByteArray? = frame()?.let { b -> ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray() }

    private fun header(type: String, len: Int) =
        "HTTP/1.0 200 OK\r\nContent-Type: $type\r\nContent-Length: $len\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n".toByteArray()

    companion object {
        const val PORT = 8080
        private const val BOUNDARY = "gbcamframe"
        private val PAGE = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width"><title>GBCam</title>
<style>html,body{margin:0;height:100%;background:#000;display:flex;align-items:center;justify-content:center}
img{width:100vw;height:100vh;object-fit:contain;image-rendering:pixelated}</style></head>
<body><img src="/stream" alt="GBCam"></body></html>"""

        /** This phone's address on the Wi-Fi (or any network it's on), for the link to show. */
        fun address(ctx: Context): String? {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val props = cm.getLinkProperties(cm.activeNetwork) ?: return null
            return props.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        }
    }
}
