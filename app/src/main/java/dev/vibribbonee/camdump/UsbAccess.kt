package dev.vibribbonee.camdump

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.Ch34xSerialDriver
import com.hoho.android.usbserial.driver.ProbeTable
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.IOException
import kotlin.coroutines.resume

/** Finds the GBxCart RW on the USB-C/OTG port and opens it. */
class UsbAccess(private val context: Context) {
    private val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val prober = UsbSerialProber(
        ProbeTable().addProduct(GbxCart.USB_VENDOR, GbxCart.USB_PRODUCT, Ch34xSerialDriver::class.java)
            .addProduct(GbxCart.JOEY_VENDOR, GbxCart.JOEY_PRODUCT, CdcAcmSerialDriver::class.java)
            .addProduct(GbxCart.GBFLASH_CDC_VENDOR, GbxCart.GBFLASH_CDC_PRODUCT, CdcAcmSerialDriver::class.java)
    )

    /** A cart reader: GBxCart RW or GBFlash (CH340), Joey Jr, or GBFlash in its CDC mode. */
    fun findDevice(): UsbDevice? = usb.deviceList.values.firstOrNull { kindOf(it) != null }

    private fun kindOf(d: UsbDevice) = when {
        d.vendorId == GbxCart.USB_VENDOR && d.productId == GbxCart.USB_PRODUCT -> GbxCart.Kind.GBXCART
        d.vendorId == GbxCart.GBFLASH_CDC_VENDOR && d.productId == GbxCart.GBFLASH_CDC_PRODUCT -> GbxCart.Kind.GBXCART
        d.vendorId == GbxCart.JOEY_VENDOR && d.productId == GbxCart.JOEY_PRODUCT -> GbxCart.Kind.JOEY_JR
        else -> null
    }

    /** Opens the reader, asking for USB permission first if Android hasn't granted it yet. */
    suspend fun open(): GbxCart {
        val device = findDevice()
            ?: throw IOException("No cart reader found.")
        if (!usb.hasPermission(device) && !requestPermission(device)) {
            throw IOException("USB access declined.")
        }
        val driver = prober.probeDevice(device) ?: throw IOException("This USB device isn't supported.")
        val connection = usb.openDevice(device) ?: throw IOException("Couldn't open the reader.")
        val port = driver.ports[0]
        // Byte-level trace for diagnosing a reader: adb shell setprop log.tag.GBCamUsb DEBUG
        val trace = Log.isLoggable(TRACE_TAG, Log.DEBUG)
        val cart = GbxCart(object : GbxCart.Link {
            override fun open(baud: Int) {
                port.open(connection)
                port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            }
            override fun write(data: ByteArray, timeoutMs: Int) {
                if (trace) Log.d(TRACE_TAG, "TX ${hex(data, data.size)}")
                port.write(data, timeoutMs)
            }
            override fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int {
                val start = System.nanoTime()
                val n = port.read(buffer, length, timeoutMs)
                if (trace) Log.d(TRACE_TAG, "RX ${hex(buffer, n)} (${n}B, waited ${(System.nanoTime() - start) / 1_000_000}/${timeoutMs} ms)")
                return n
            }
            override fun close() = port.close()
            override fun baud(baud: Int) = port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        })
        try {
            cart.open(kindOf(device) ?: GbxCart.Kind.GBXCART)
        } catch (e: Exception) {
            try { port.close() } catch (_: Exception) {}
            throw e
        }
        return cart
    }

    /**
     * Opens a printer emulator (any USB serial adapter: CH340, FTDI, CP210x, Arduino's own) for reading at [baud].
     * Prefers one that isn't the GBxCart RW; a CH340 clone Arduino has the same IDs, so that's taken if it's all there is.
     */
    suspend fun openSerial(baud: Int): UsbSerialPort {
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usb)
            .sortedBy { if (it.device.vendorId == GbxCart.USB_VENDOR && it.device.productId == GbxCart.USB_PRODUCT) 1 else 0 }
        val driver = drivers.firstOrNull() ?: throw IOException("No printer adapter found.")
        if (!usb.hasPermission(driver.device) && !requestPermission(driver.device)) throw IOException("USB access declined.")
        val connection = usb.openDevice(driver.device) ?: throw IOException("Couldn't open the adapter.")
        val port = driver.ports[0]
        port.open(connection)
        port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        // Arduinos reset when DTR goes up and then print a banner; harmless, the decoder skips it.
        runCatching { port.dtr = true; port.rts = true }
        return port
    }

    suspend fun requestPermission(device: UsbDevice): Boolean = suspendCancellableCoroutine { cont ->
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                context.unregisterReceiver(this)
                if (cont.isActive) cont.resume(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        val intent = Intent(ACTION).setPackage(context.packageName)
        val pi = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        usb.requestPermission(device, pi)
        cont.invokeOnCancellation { try { context.unregisterReceiver(receiver) } catch (_: Exception) {} }
    }

    private companion object {
        const val ACTION = "dev.vibribbonee.camdump.USB_PERMISSION"
        const val TRACE_TAG = "GBCamUsb"
        fun hex(b: ByteArray, n: Int) = (0 until maxOf(n, 0)).joinToString("") { "%02x".format(b[it]) }.ifEmpty { "-" }
    }
}
