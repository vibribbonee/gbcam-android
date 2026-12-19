package dev.vibribbonee.camdump

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Printing over USB (straight into the phone, or through a hub next to the GBxCart).
 * The printers take exactly the same job bytes over USB as over the network: they are plain USB printer-class
 * devices with one bulk OUT endpoint.
 */
object UsbPrinter {
    private const val BROTHER = 0x04F9
    private const val EPSON = 0x04B8

    fun modelOf(d: UsbDevice): PrinterModel? = when {
        d.vendorId == BROTHER && d.productId in setOf(0x2043, 0x2044) -> PrinterModel.QL   // QL-710W, QL-720NW
        d.vendorId == BROTHER && d.productId in setOf(0x2060, 0x2065) -> PrinterModel.PT   // PT-E550W, PT-P750W
        d.vendorId == EPSON && isPrinter(d) -> PrinterModel.EPSON
        else -> null
    }

    private fun isPrinter(d: UsbDevice) = (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_PRINTER }

    /** Printers plugged in right now (known models, plus any other USB printer so the user can see it). */
    fun connected(context: Context): List<Pair<UsbDevice, PrinterModel?>> {
        val usb = context.getSystemService(UsbManager::class.java)
        return usb.deviceList.values.filter { modelOf(it) != null || isPrinter(it) }.map { it to modelOf(it) }
    }

    fun key(d: UsbDevice) = "usb:%04x:%04x".format(d.vendorId, d.productId)

    fun name(d: UsbDevice) = listOfNotNull(d.manufacturerName, d.productName).joinToString(" ").ifBlank { key(d) }

    /**
     * Asks a plugged-in Brother printer for its 32-byte status (which holds the loaded media), or null.
     * Doesn't ask for USB permission: detection happens quietly, printing asks.
     */
    suspend fun status(context: Context, key: String): ByteArray? = withContext(Dispatchers.IO) {
        val usb = context.getSystemService(UsbManager::class.java)
        val device = usb.deviceList.values.firstOrNull { key(it) == key }?.takeIf { usb.hasPermission(it) } ?: return@withContext null
        val conn = usb.openDevice(device) ?: return@withContext null
        try {
            val intf = (0 until device.interfaceCount).map { device.getInterface(it) }
                .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER } ?: return@withContext null
            val eps = (0 until intf.endpointCount).map { intf.getEndpoint(it) }.filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
            val out = eps.firstOrNull { it.direction == UsbConstants.USB_DIR_OUT } ?: return@withContext null
            val inp = eps.firstOrNull { it.direction == UsbConstants.USB_DIR_IN } ?: return@withContext null
            if (!conn.claimInterface(intf, true)) return@withContext null
            try {
                // Invalidate, initialize, status request (Brother raster command reference).
                val req = ByteArray(200) + byteArrayOf(0x1B, 0x40, 0x1B, 0x69, 0x53)
                if (conn.bulkTransfer(out, req, req.size, 2000) != req.size) return@withContext null
                val reply = ByteArray(32)
                var have = 0
                val deadline = System.currentTimeMillis() + 2000
                while (have < 32 && System.currentTimeMillis() < deadline) {
                    // Ask for exactly what is missing, so a full packet doesn't leave the read waiting.
                    val n = conn.bulkTransfer(inp, reply, have, 32 - have, 500)
                    if (n > 0) have += n
                }
                reply.takeIf { have == 32 }
            } finally { conn.releaseInterface(intf) }
        } finally { conn.close() }
    }

    suspend fun send(context: Context, key: String, data: ByteArray) {
        val usb = context.getSystemService(UsbManager::class.java)
        val device = usb.deviceList.values.firstOrNull { key(it) == key }
            ?: throw IOException("The printer isn't plugged in. Connect it by USB (a hub lets the GBxCart stay plugged in too).")
        if (!usb.hasPermission(device) && !UsbAccess(context).requestPermission(device))
            throw IOException("USB access to the printer was declined.")
        withContext(Dispatchers.IO) {
            val conn = usb.openDevice(device) ?: throw IOException("Couldn't open the printer over USB.")
            try {
                val (intf, out) = (0 until device.interfaceCount).map { device.getInterface(it) }
                    .sortedByDescending { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER }
                    .firstNotNullOfOrNull { i ->
                        (0 until i.endpointCount).map { i.getEndpoint(it) }
                            .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }
                            ?.let { i to it }
                    } ?: throw IOException("This USB device has no printer connection.")
                if (!conn.claimInterface(intf, true)) throw IOException("The printer is busy (another app may be using it).")
                try {
                    var off = 0
                    while (off < data.size) {
                        val n = minOf(16384, data.size - off)
                        val sent = conn.bulkTransfer(out, data, off, n, 10_000)
                        if (sent <= 0) throw IOException("The printer stopped taking data. Check paper or tape.")
                        off += sent
                    }
                } finally { conn.releaseInterface(intf) }
            } finally { conn.close() }
        }
    }
}
