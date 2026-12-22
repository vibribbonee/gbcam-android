package dev.vibribbonee.camdump

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A saved printer. It is remembered by its network (mDNS) name, which stays the same when the printer gets a new
 * IP address; [host] is only the last address it was seen at, used if it can't be found by name.
 */
data class SavedPrinter(val model: PrinterModel, val serviceName: String?, val host: String, val port: Int, val mediaId: String) {
    val id get() = serviceName ?: "$host:$port"
    /** Plugged in by USB rather than on the network; [serviceName] is then "usb:vendor:product". */
    val isUsb get() = serviceName?.startsWith("usb:") == true
    /** The same printer reached another way: one added by address that's also found on the Wi-Fi. */
    fun samePlace(o: SavedPrinter) = !isUsb && !o.isUsb && host == o.host && port == o.port
    val media: PrintMedia get() = model.media.firstOrNull { it.id == mediaId } ?: model.media.first()

    fun encode() = listOf(model.name, serviceName ?: "", host, port, mediaId).joinToString("\t")

    companion object {
        fun decode(s: String): SavedPrinter? = runCatching {
            val f = s.split("\t")
            SavedPrinter(PrinterModel.valueOf(f[0]), f[1].ifEmpty { null }, f[2], f[3].toInt(), f[4])
        }.getOrNull()
    }
}

data class FoundPrinter(val serviceName: String, val host: String, val port: Int, val model: PrinterModel?)

object PrinterNet {
    private const val SERVICE = "_pdl-datastream._tcp."

    /** Finds printers that announce raw printing on the local network, for as long as it is collected. */
    fun discover(context: Context): Flow<FoundPrinter> = callbackFlow {
        val nsd = context.getSystemService(NsdManager::class.java)
        val queue = ConcurrentLinkedQueue<NsdServiceInfo>()
        val resolving = AtomicBoolean(false)
        fun next() {
            if (!resolving.compareAndSet(false, true)) return
            val info = queue.poll() ?: run { resolving.set(false); return }
            @Suppress("DEPRECATION")
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(s: NsdServiceInfo, code: Int) { resolving.set(false); next() }
                override fun onServiceResolved(s: NsdServiceInfo) {
                    val ty = s.attributes["ty"]?.toString(Charsets.UTF_8)
                    val host = hostOf(s)
                    if (host != null) trySend(FoundPrinter(s.serviceName, host, s.port, PrinterModel.fromTy(ty, s.serviceName)))
                    resolving.set(false); next()
                }
            })
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(type: String, code: Int) { close() }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onServiceFound(info: NsdServiceInfo) { queue.add(info); next() }
            override fun onServiceLost(info: NsdServiceInfo) {}
        }
        nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    private fun hostOf(s: NsdServiceInfo): String? =
        if (Build.VERSION.SDK_INT >= 34) s.hostAddresses.firstOrNull { it is java.net.Inet4Address }?.hostAddress ?: s.hostAddresses.firstOrNull()?.hostAddress
        else @Suppress("DEPRECATION") s.host?.hostAddress

    /** Where the printer is now: looked up by name first (it may have a new IP), else its last address. */
    suspend fun locate(context: Context, p: SavedPrinter): Pair<String, Int> {
        if (p.serviceName == null) return p.host to p.port
        val found = withTimeoutOrNull(4000) { discover(context).firstOrNull { it.serviceName == p.serviceName } }
        return found?.let { it.host to it.port } ?: (p.host to p.port)
    }

    suspend fun send(host: String, port: Int, data: ByteArray) = withContext(Dispatchers.IO) {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), 5000)
            s.soTimeout = 5000
            s.tcpNoDelay = true
            s.getOutputStream().apply { write(data); flush() }
            s.shutdownOutput()
            // Give the printer a moment to take the job before the connection closes.
            s.soTimeout = 1500
            runCatching { val buf = ByteArray(64); while (s.getInputStream().read(buf) >= 0) Unit }
        }
    }
}
