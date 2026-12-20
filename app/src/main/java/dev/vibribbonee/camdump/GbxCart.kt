package dev.vibribbonee.camdump

import android.util.Log
import java.io.IOException

/**
 * GBxCart RW (insideGadgets) running Lesserkuma's "L" firmware, as FlashGBX installs it.
 * Protocol ported from FlashGBX (LK_Device.py / hw_GBxCartRW.py, GPL-3.0).
 *
 * Only the Game Boy (DMG) cartridge RAM operations a Game Boy Camera needs are here.
 */
class GbxCart(private val port: Link) : AutoCloseable {

    /** The serial line to the reader (a USB serial port in the app, a fake reader in tests). */
    interface Link {
        /** Opens the port at [baud], 8N1. */
        fun open(baud: Int)
        fun write(data: ByteArray, timeoutMs: Int)
        /**
         * Reads up to [length] bytes into [buffer], waiting up to [timeoutMs]; returns 0 on timeout.
         * Over USB a read only ends early on a short packet, so asking for more than will come loses a reply
         * that is a whole number of packets (64 bytes = two 32-byte CH340 packets). Callers ask for what they expect.
         */
        fun read(buffer: ByteArray, length: Int, timeoutMs: Int): Int
        fun close()
        /** Changes the speed of an open port (for readers that don't run at [BAUD]). */
        fun baud(baud: Int) {}
    }

    /** Which reader: they all speak Lesserkuma's firmware commands, but start differently. */
    enum class Kind { GBXCART, JOEY_JR }

    data class Firmware(
        val pcbVersion: Int,
        val ofwVersion: Int,
        val cfwId: Char,
        val fwVersion: Int,
        val name: String,
        val cartPowerControl: Boolean,
    ) {
        val pcbName: String get() = PCB_NAMES[pcbVersion] ?: "PCB $pcbVersion"
        val label: String get() = "${name.ifBlank { "GBxCart RW" }} $pcbName · firmware R$ofwVersion+$cfwId$fwVersion"
        /** Live View clocks the camera from the reader: firmware L16+ and a board with the CLK pin wired (FlashGBX's IsClkConnected). */
        val canLiveView: Boolean get() = fwVersion >= 16 && pcbVersion in CLK_BOARDS
    }

    class UnsupportedFirmware(message: String) : IOException(message)

    var firmware: Firmware? = null
        private set

    private val rx = ByteArray(4096)
    private val pending = java.io.ByteArrayOutputStream()

    // ---------- raw serial ----------

    private fun write(vararg bytes: Int) = write(ByteArray(bytes.size) { bytes[it].toByte() })

    private fun write(data: ByteArray) {
        port.write(data, WRITE_TIMEOUT_MS)
    }

    /** Reads exactly [count] bytes or throws. */
    private fun read(count: Int, timeoutMs: Int = READ_TIMEOUT_MS): ByteArray {
        val out = ByteArray(count)
        var have = 0
        // Drain bytes left from a previous over-read first.
        if (pending.size() > 0) {
            val p = pending.toByteArray()
            val n = minOf(p.size, count)
            System.arraycopy(p, 0, out, 0, n)
            have = n
            pending.reset()
            if (p.size > n) pending.write(p, n, p.size - n)
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (have < count) {
            val left = (deadline - System.currentTimeMillis()).toInt()
            if (left <= 0) throw IOException("Timed out: got $have of $count bytes from the GBxCart RW")
            // Exactly what is still missing (at least one packet), so the USB read ends when it has arrived.
            val n = port.read(rx, (count - have).coerceIn(PACKET, rx.size), left.coerceAtLeast(1))
            if (n <= 0) continue
            val take = minOf(n, count - have)
            System.arraycopy(rx, 0, out, have, take)
            have += take
            if (n > take) pending.write(rx, take, n - take)
        }
        return out
    }

    private fun read1(timeoutMs: Int = READ_TIMEOUT_MS): Int = read(1, timeoutMs)[0].toInt() and 0xFF

    /** Reads one byte the firmware may or may not send; 0 if nothing arrives within [timeoutMs]. */
    private fun readOptional1(timeoutMs: Int): Int = try { read1(timeoutMs) } catch (_: IOException) { 0 }

    /** Discards anything waiting on the line. */
    private fun drain(quietMs: Int = 50) {
        pending.reset()
        while (port.read(rx, PACKET, quietMs) > 0) { /* discard */ }
    }

    private fun waitAck(timeoutMs: Int = READ_TIMEOUT_MS) {
        val v = read1(timeoutMs)
        if (v != 0x01 && v != 0x03) throw IOException("Unexpected reply 0x%02X from the GBxCart RW".format(v))
    }

    private fun cmdAck(cmd: Int) { write(cmd); waitAck() }

    // ---------- connection ----------

    private var kind = Kind.GBXCART

    /**
     * GBxCart RW at 1 Mbaud. A CH340 reader that doesn't answer like one is tried again at 2 Mbaud, as a GBFlash
     * (same commands, same USB chip). A Joey Jr (with Lesserkuma's firmware) first gets its own hello and is switched
     * into those commands. Both of these are from FlashGBX's drivers, not tried on the hardware yet.
     */
    fun open(kind: Kind = Kind.GBXCART) {
        this.kind = kind
        if (kind == Kind.JOEY_JR) {
            port.open(FAST_BAUD)
            write(byteArrayOf(0x55, 0xAA.toByte()))
            val hello = ByteArray(64); val n = port.read(hello, hello.size, 500)
            if (!String(hello, 0, maxOf(n, 0), Charsets.US_ASCII).contains("Joey")) throw IOException("The Joey Jr didn't answer.")
            write("LK".toByteArray())
            Thread.sleep(100); drain()
            sync(); firmware = loadFirmware()
            return
        }
        port.open(BAUD)
        sync()
        firmware = try { loadFirmware() } catch (e: UnsupportedFirmware) { throw e } catch (e: IOException) {
            port.baud(FAST_BAUD)
            sync()
            try { loadFirmware() } catch (_: Exception) { throw e }
        }
    }

    /** GBxCartSerial.Synchronize(): flush any half-finished command in the firmware. */
    private fun sync() {
        write(byteArrayOf(0xFF.toByte(), 0x18, 0xFF.toByte(), 0x18, 0xFF.toByte(), 0x18))
        Thread.sleep(200)
        drain()
    }

    private fun loadFirmware(): Firmware {
        write(OFW_PCB_VER)
        val pcb = read1(300)
        write(OFW_FW_VER)
        val ofw = read1()
        if ((pcb == 2 && ofw == 2) || (pcb >= 5 && ofw == 0)) {
            throw IOException("The connected device didn't answer like a GBxCart RW.")
        }
        if (pcb < 5 && ofw > 0) {
            throw UnsupportedFirmware("Your GBxCart RW runs the original insideGadgets firmware. Update it once with FlashGBX on a computer (it installs the needed firmware), then try again.")
        }

        write(QUERY_FW_INFO)
        val size = read1()
        if (size != 8) {
            throw UnsupportedFirmware("Your GBxCart RW runs the original insideGadgets firmware. Update it once with FlashGBX on a computer (it installs the needed firmware), then try again.")
        }
        val info = read(8)
        val cfwId = info[0].toInt().toChar()
        val fwVer = ((info[1].toInt() and 0xFF) shl 8) or (info[2].toInt() and 0xFF)
        val pcbVer = info[3].toInt() and 0xFF
        var name = ""
        var powerCtrl = false
        if (cfwId == 'L' && fwVer >= 12) {
            val nameLen = read1()
            if (nameLen > 0) name = String(read(nameLen), Charsets.UTF_8).replace("\u0000", "").trim()
            powerCtrl = (read1() and 1) == 1
            // Bootloader/serial-number flags. Firmware before this byte existed doesn't send it, so don't insist.
            val boot = readOptional1(OPTIONAL_BYTE_MS)
            if (boot and 2 != 0 && fwVer >= 16) {
                // Device serial number follows; read and ignore it.
                write(GET_DEVICE_SERIAL)
                val len = read1()
                if (len > 0) read(len)
            }
        }
        if (cfwId != 'L' || fwVer < 12) {
            throw UnsupportedFirmware("Firmware $cfwId$fwVer is too old. Update your GBxCart RW with FlashGBX on a computer, then try again.")
        }
        return Firmware(pcbVer, ofw, cfwId, fwVer, name, powerCtrl)
    }

    override fun close() {
        try { cartPowerOff() } catch (_: Exception) {}
        // The Joey Jr goes back to its own mode.
        if (kind == Kind.JOEY_JR) try { write("KL".toByteArray()) } catch (_: Exception) {}
        try { port.close() } catch (_: Exception) {}
    }

    // ---------- firmware variables ----------

    private fun setVar(v: Var, value: Long) {
        val b = ByteArray(10)
        b[0] = SET_VARIABLE.toByte()
        b[1] = v.size.toByte()
        putInt(b, 2, v.key.toLong())
        putInt(b, 6, value)
        write(b)
        waitAck()
    }

    private fun putInt(b: ByteArray, at: Int, value: Long) {
        b[at] = (value ushr 24).toByte(); b[at + 1] = (value ushr 16).toByte()
        b[at + 2] = (value ushr 8).toByte(); b[at + 3] = value.toByte()
    }

    // ---------- cartridge ----------

    fun setModeDmg() {
        cmdAck(SET_MODE_DMG)
        cmdAck(SET_VOLTAGE_5V)
        setVar(Var.DMG_READ_METHOD, 1)
        setVar(Var.CART_MODE, 1)
        setVar(Var.ADDRESS, 0)
        cartPowerOn()
    }

    private fun cartPowerOn() {
        if (firmware?.cartPowerControl != true) return
        write(QUERY_CART_PWR)
        if (read1() != 0) return
        cmdAck(SET_MODE_DMG)
        // FlashGBX workaround: the GBxCart RW sometimes sends stray bytes after power-on; the last one is the ACK.
        write(CART_PWR_ON)
        Thread.sleep(200)
        var last = -1
        var tries = 10
        while (tries-- > 0) {
            val n = port.read(rx, PACKET, 100)
            if (n > 0) { last = rx[n - 1].toInt() and 0xFF; if (last == 1) break }
            else if (last != -1) { write(QUERY_CART_PWR); Thread.sleep(50) }
        }
        pending.reset()
        if (last != 1) drain()
        // FlashGBX then confirms the power state and resets the mapper before the first access.
        write(QUERY_CART_PWR)
        readOptional1(READ_TIMEOUT_MS)
        cmdAck(DMG_MBC_RESET)
    }

    fun cartPowerOff() {
        if (firmware?.cartPowerControl == true) cmdAck(CART_PWR_OFF) else cmdAck(SET_ADDR_AS_INPUTS)
    }

    /** Write one byte to a cartridge (mapper) address. */
    fun cartWrite(address: Int, value: Int) {
        val b = ByteArray(6)
        b[0] = DMG_CART_WRITE.toByte()
        putInt(b, 1, address.toLong())
        b[5] = value.toByte()
        write(b)
        waitAck()
    }

    fun readRom(address: Int, length: Int): ByteArray =
        readChunks(address.toLong(), length, accessMode = 1) // MODE_ROM_READ

    /** Reads [length] bytes from the cartridge RAM window (0xA000 + [address]). */
    fun readRam(address: Int, length: Int, onChunk: ((Int) -> Unit)? = null): ByteArray {
        try {
            return readChunks(0xA000L + address, length, accessMode = 3, csPulse = true, onChunk = onChunk) // MODE_RAM_READ
        } finally {
            setVar(Var.DMG_READ_CS_PULSE, 0)
        }
    }

    /**
     * Reads [length] bytes in [MAX_READ]-byte chunks. Without flow control a chunk can come back short;
     * then the line is cleared, the address set again and that chunk read again, up to [CHUNK_TRIES] times.
     */
    private fun readChunks(address: Long, length: Int, accessMode: Int, csPulse: Boolean = false, onChunk: ((Int) -> Unit)? = null): ByteArray {
        val out = ByteArray(length)
        var pos = 0
        var size = -1
        fun setUp(at: Long, n: Int) {
            setVar(Var.TRANSFER_SIZE, n.toLong()); size = n
            setVar(Var.ADDRESS, at)
            setVar(Var.DMG_ACCESS_MODE, accessMode.toLong())
            if (csPulse) setVar(Var.DMG_READ_CS_PULSE, 1)
        }
        setUp(address, minOf(length, readSize))
        while (pos < length) {
            var n = minOf(length - pos, readSize)
            var tries = 0
            var bigTries = 0
            while (true) {
                try {
                    if (n != size) { setVar(Var.TRANSFER_SIZE, n.toLong()); size = n }
                    write(DMG_CART_READ)
                    System.arraycopy(read(n, CHUNK_TIMEOUT_MS), 0, out, pos, n)
                    break
                } catch (e: IOException) {
                    if (n > MAX_READ && ++bigTries < 2) {
                        // One hiccup at the big size: clear the line and try that chunk once more.
                        drain(); setUp(address + pos, n)
                        continue
                    }
                    if (n > MAX_READ) {
                        // Big transfers lost bytes: go back to the safe size until the next full read.
                        runCatching { Log.w("GBCamUsb", "Reads of $n bytes lost data (${e.message}); using $MAX_READ for the rest of this read") }
                        fastReadsFailed = true
                        n = MAX_READ
                        drain(); setUp(address + pos, n)
                        continue
                    }
                    if (++tries >= CHUNK_TRIES) {
                        throw IOException("Reading at 0x%04X failed ${tries}x: ${e.message}".format(address + pos), e)
                    }
                    drain()
                    setUp(address + pos, n)
                }
            }
            pos += n
            onChunk?.invoke(pos)
        }
        return out
    }

    fun writeRam(address: Int, data: ByteArray) {
        var size = minOf(data.size, MAX_WRITE)
        setVar(Var.TRANSFER_SIZE, size.toLong())
        setVar(Var.ADDRESS, 0xA000L + address)
        setVar(Var.DMG_ACCESS_MODE, 4) // MODE_RAM_WRITE
        setVar(Var.DMG_WRITE_CS_PULSE, 1)
        try {
            var pos = 0
            while (pos < data.size) {
                val n = minOf(data.size - pos, MAX_WRITE)
                if (n != size) { setVar(Var.TRANSFER_SIZE, n.toLong()); size = n }
                write(DMG_CART_WRITE_SRAM)
                write(data.copyOfRange(pos, pos + n))
                waitAck()
                pos += n
            }
        } finally {
            setVar(Var.ADDRESS, 0)
            setVar(Var.DMG_WRITE_CS_PULSE, 0)
        }
    }

    /** Prepares the mapper for save RAM access, as FlashGBX's save backup routine does. */
    fun beginRamAccess() {
        setVar(Var.STATUS_REGISTER_MASK, 0x80)
        setVar(Var.STATUS_REGISTER_VALUE, 0x80)
        cmdAck(DMG_MBC_RESET)
        cmdAck(SET_MODE_DMG)
        setVar(Var.DMG_WRITE_CS_PULSE, 0)
        setVar(Var.DMG_READ_CS_PULSE, 0)
        cartWrite(0x0000, 0x0A) // RAM enable
    }

    fun selectRamBank(bank: Int) {
        setVar(Var.DMG_WRITE_CS_PULSE, 0)
        cartWrite(0x4000, bank and 0xFF)
    }

    fun endRamAccess() {
        cartWrite(0x0000, 0x00) // RAM disable
    }

    private enum class Var(val size: Int, val key: Int) {
        ADDRESS(4, 0x00),
        TRANSFER_SIZE(2, 0x00),
        STATUS_REGISTER_MASK(2, 0x05),
        STATUS_REGISTER_VALUE(2, 0x06),
        CART_MODE(1, 0x00),
        DMG_ACCESS_MODE(1, 0x01),
        DMG_READ_CS_PULSE(1, 0x08),
        DMG_WRITE_CS_PULSE(1, 0x09),
        DMG_READ_METHOD(1, 0x0B),
        AUTO_POWEROFF_TIME(4, 0x01),
        AUTO_POWEROFF_ENABLED(1, 0x0F),
    }

    // ---------- Live View (FlashGBX PocketCameraCapture) ----------

    private fun getVar(v: Var): Long {
        val b = ByteArray(6)
        b[0] = GET_VARIABLE.toByte(); b[1] = v.size.toByte(); putInt(b, 2, v.key.toLong())
        write(b)
        val r = read(4)
        return ((r[0].toLong() and 0xFF) shl 24) or ((r[1].toLong() and 0xFF) shl 16) or ((r[2].toLong() and 0xFF) shl 8) or (r[3].toLong() and 0xFF)
    }

    /** What [beginLive] changed, to put back afterwards. */
    class LiveState internal constructor(internal val autoOffTime: Long, internal val autoOffEnabled: Long)

    /** Keeps the cart powered (no auto power off) and sets the chip-select pulses the camera registers need. */
    fun beginLive(): LiveState {
        val state = LiveState(getVar(Var.AUTO_POWEROFF_TIME), getVar(Var.AUTO_POWEROFF_ENABLED))
        setVar(Var.AUTO_POWEROFF_ENABLED, 0)
        setVar(Var.AUTO_POWEROFF_TIME, 0)
        setVar(Var.DMG_WRITE_CS_PULSE, 0)
        setVar(Var.DMG_READ_CS_PULSE, 0)
        return state
    }

    fun endLive(state: LiveState) {
        setVar(Var.AUTO_POWEROFF_TIME, state.autoOffTime)
        setVar(Var.AUTO_POWEROFF_ENABLED, state.autoOffEnabled)
    }

    /** Toggles the cartridge clock [count] times at [mhz] MHz (firmware L16+), and waits until it's done. */
    fun clockToggle(count: Long, mhz: Int = 1) {
        val b = ByteArray(6)
        b[0] = CLK_TOGGLE.toByte(); putInt(b, 1, count); b[5] = mhz.toByte()
        write(b)
        waitAck(timeoutMs = (CLOCK_ACK_MS + count / (mhz.coerceAtLeast(1) * 1000L)).toInt())
    }

    companion object {
        const val USB_VENDOR = 0x1A86
        const val USB_PRODUCT = 0x7523
        const val BAUD = 1_000_000
        /** GBFlash and Joey Jr. */
        const val FAST_BAUD = 2_000_000
        /** Joey Jr (STM32 USB serial) and GBFlash in its CDC mode. */
        const val JOEY_VENDOR = 0x0483; const val JOEY_PRODUCT = 0x5740
        const val GBFLASH_CDC_VENDOR = 0x16C0; const val GBFLASH_CDC_PRODUCT = 0x27DD

        // At 1 Mbaud without flow control FlashGBX limits GBxCart RW save transfers to 64-byte reads.
        private const val MAX_READ = 64
        /**
         * Reads try bigger transfers (far fewer round trips: a full save in about 2 s instead of 6). Lost bytes show up
         * as a short read, and then reads drop back to [MAX_READ] until the next full read.
         */
        private const val FAST_READ = 512
        /** Off in settings ("Fast reading"), or forced off for testing with `adb shell setprop log.tag.GBCamSlowReads DEBUG`. */
        @Volatile var fastReads = true
        @Volatile var fastReadsFailed = false
        private val readSize get() =
            if (fastReads && !fastReadsFailed && !runCatching { Log.isLoggable("GBCamSlowReads", Log.DEBUG) }.getOrDefault(false)) FAST_READ else MAX_READ
        private const val MAX_WRITE = 64
        private const val READ_TIMEOUT_MS = 2000
        private const val WRITE_TIMEOUT_MS = 2000
        // 64 bytes take under 1 ms at 1 Mbaud; anything still missing after this is lost, not late.
        private const val CHUNK_TIMEOUT_MS = 300
        private const val CHUNK_TRIES = 4
        private const val OPTIONAL_BYTE_MS = 100
        /** CH340 bulk packet size. */
        private const val PACKET = 32

        private const val OFW_FW_VER = 0x56
        private const val OFW_PCB_VER = 0x68
        private const val QUERY_FW_INFO = 0xA1
        private const val SET_MODE_DMG = 0xA3
        private const val SET_VOLTAGE_5V = 0xA5
        private const val SET_VARIABLE = 0xA6
        private const val SET_ADDR_AS_INPUTS = 0xA8
        private const val DMG_CART_READ = 0xB1
        private const val DMG_CART_WRITE = 0xB2
        private const val DMG_CART_WRITE_SRAM = 0xB3
        private const val DMG_MBC_RESET = 0xB4
        private const val CART_PWR_ON = 0xF2
        private const val CART_PWR_OFF = 0xF3
        private const val QUERY_CART_PWR = 0xF4
        private const val GET_DEVICE_SERIAL = 0xFD

        private val CLK_BOARDS = setOf(5, 6, 101)
        private const val CLK_TOGGLE = 0xA9
        private const val GET_VARIABLE = 0xAD
        private const val CLOCK_ACK_MS = 1500
        private val PCB_NAMES = mapOf(5 to "v1.4", 6 to "v1.4a/b/c", 100 to "Mini v1.0", 101 to "Mini")
    }
}
