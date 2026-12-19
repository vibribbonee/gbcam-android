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
    )

    fun findDevice(): UsbDevice? = usb.deviceList.values.firstOrNull {
        it.vendorId == GbxCart.USB_VENDOR && it.productId == GbxCart.USB_PRODUCT
    }

    /** Opens the reader, asking for USB permission first if Android hasn't granted it yet. */
    suspend fun open(): GbxCart {
        val device = findDevice()
            ?: throw IOException("No GBxCart RW found. Plug it into the phone with a USB OTG cable or adapter.")
        if (!usb.hasPermission(device) && !requestPermission(device)) {
            throw IOException("USB access was declined. Tap Read again and allow CamDump to use the GBxCart RW.")
        }
        val driver = prober.probeDevice(device) ?: throw IOException("This USB device isn't supported.")
        val connection = usb.openDevice(device) ?: throw IOException("Couldn't open the GBxCart RW.")
        val port = driver.ports[0]
        // Byte-level trace for diagnosing a reader: adb shell setprop log.tag.CamDumpUsb DEBUG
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
        })
        try {
            cart.open()
        } catch (e: Exception) {
            try { port.close() } catch (_: Exception) {}
            throw e
        }
        return cart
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
        const val TRACE_TAG = "CamDumpUsb"
        fun hex(b: ByteArray, n: Int) = (0 until maxOf(n, 0)).joinToString("") { "%02x".format(b[it]) }.ifEmpty { "-" }
    }
}
