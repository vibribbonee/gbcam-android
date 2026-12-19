package dev.vibribbonee.camdump

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * Finds out which roll or tape is loaded in a Brother printer.
 *
 * Over Wi-Fi the printers don't answer status requests on the print port, but they report the loaded media by
 * SNMP in the standard Printer-MIB (prtInputMediaName), e.g. `62mm / 2.4"`, as Brother's own app reads it.
 * Over USB they answer the regular 32-byte status request.
 */
object MediaDetect {
    /** Printer-MIB prtInputMediaName for the first input (the roll or tape cassette). */
    const val MEDIA_NAME_OID = "1.3.6.1.2.1.43.8.2.1.12.1.1"

    /** What the printer said and the matching media, if CamDump knows it. */
    data class Result(val reported: String, val media: PrintMedia?)

    /** Asks a network printer by SNMP; null if it doesn't answer. */
    fun overNetwork(host: String, model: PrinterModel): Result? {
        val name = Snmp.getString(host, MEDIA_NAME_OID) ?: return null
        return Result(name.trim(), fromName(name, model))
    }

    /**
     * Matches a reported media name such as `62mm / 2.4"`, `29mm x 90mm / 1.1" x 3.5"` or `24mm` to CamDump's media.
     * A name with no length is a continuous roll (or tape).
     */
    fun fromName(name: String, model: PrinterModel): PrintMedia? {
        val m = Regex("""(\d+(?:\.\d+)?)\s*mm(?:\s*[x×]\s*(\d+(?:\.\d+)?)\s*mm)?""", RegexOption.IGNORE_CASE).find(name) ?: return null
        val width = m.groupValues[1].toDouble()
        val length = m.groupValues[2].toDoubleOrNull() ?: 0.0
        return match(model, width, length)
    }

    /** Parses a Brother 32-byte status reply (USB): width at byte 10, media type at 11, length at 17. */
    fun fromStatus(status: ByteArray, model: PrinterModel): Result? {
        if (status.size < 32 || status[0] != 0x80.toByte()) return null
        val width = status[10].toInt() and 0xFF
        val type = status[11].toInt() and 0xFF
        val length = status[17].toInt() and 0xFF
        if (width == 0) return Result("No media", null)
        val dieCut = model == PrinterModel.QL && type == 0x0B
        val reported = if (dieCut && length > 0) "${width}mm x ${length}mm" else "${width}mm"
        return Result(reported, match(model, width.toDouble(), if (dieCut) length.toDouble() else 0.0))
    }

    private fun match(model: PrinterModel, width: Double, length: Double): PrintMedia? = when (model) {
        PrinterModel.QL -> QlMedia.all
            .filter { kotlin.math.abs(it.widthMm - width) <= 1 && (if (length == 0.0) it.endless else !it.endless && kotlin.math.abs(it.lengthMm - length) <= 1) }
            .minByOrNull { kotlin.math.abs(it.widthMm - width) + kotlin.math.abs(it.lengthMm - length) }
        // 3.5 mm tape reports itself as 4 mm.
        PrinterModel.PT -> PtTape.all.firstOrNull { kotlin.math.abs(it.widthMm - width) < 0.6 }
        PrinterModel.EPSON -> null
    }
}

/** Just enough SNMPv1 to read one string value (community "public"), as BER over UDP. */
object Snmp {
    fun getString(host: String, oid: String, timeoutMs: Int = 1500, tries: Int = 2): String? {
        val id = (System.nanoTime() and 0x3FFFFFFF).toInt()
        val request = encodeGet(oid, id)
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            val address = InetAddress.getByName(host)
            repeat(tries) {
                socket.send(DatagramPacket(request, request.size, address, 161))
                val buf = ByteArray(1500)
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                    decodeString(buf.copyOf(packet.length), id)?.let { return it }
                } catch (_: SocketTimeoutException) { /* try again */ }
            }
        }
        return null
    }

    fun encodeGet(oid: String, requestId: Int, community: String = "public"): ByteArray {
        val varbind = tlv(0x30, tlv(0x06, encodeOid(oid)) + byteArrayOf(0x05, 0x00))
        val pdu = tlv(0xA0, int(requestId) + int(0) + int(0) + tlv(0x30, varbind))
        return tlv(0x30, int(0) + tlv(0x04, community.toByteArray(Charsets.US_ASCII)) + pdu)
    }

    /** The string in a GetResponse to [requestId]; null for an error, another request or a non-string value. */
    fun decodeString(packet: ByteArray, requestId: Int): String? = runCatching {
        val msg = Tlv.read(packet, 0).takeIf { it.tag == 0x30 } ?: return null
        val (version, community, pdu) = msg.children(packet).take(3).also { if (it.size < 3) return null }
        if (version.tag != 0x02 || community.tag != 0x04 || pdu.tag != 0xA2) return null
        val parts = pdu.children(packet)
        if (parts.size < 4 || parts[0].int(packet) != requestId || parts[1].int(packet) != 0) return null
        val value = parts[3].children(packet).firstOrNull()?.children(packet)?.getOrNull(1) ?: return null
        if (value.tag != 0x04) return null
        String(packet, value.start, value.length, Charsets.UTF_8)
    }.getOrNull()

    private class Tlv(val tag: Int, val start: Int, val length: Int) {
        val end get() = start + length
        fun children(b: ByteArray): List<Tlv> {
            val out = mutableListOf<Tlv>()
            var pos = start
            while (pos < end) read(b, pos).also { out += it; pos = it.end }
            return out
        }
        fun int(b: ByteArray): Int { var v = 0; for (i in start until end) v = (v shl 8) or (b[i].toInt() and 0xFF); return v }

        companion object {
            fun read(b: ByteArray, at: Int): Tlv {
                val tag = b[at].toInt() and 0xFF
                var pos = at + 1
                var len = b[pos++].toInt() and 0xFF
                if (len and 0x80 != 0) {
                    val n = len and 0x7F
                    require(n in 1..3)
                    len = 0
                    repeat(n) { len = (len shl 8) or (b[pos++].toInt() and 0xFF) }
                }
                require(pos + len <= b.size)
                return Tlv(tag, pos, len)
            }
        }
    }

    private fun tlv(tag: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        when {
            body.size < 0x80 -> out.write(body.size)
            body.size < 0x100 -> { out.write(0x81); out.write(body.size) }
            else -> { out.write(0x82); out.write(body.size shr 8); out.write(body.size and 0xFF) }
        }
        out.write(body)
        return out.toByteArray()
    }

    private fun int(v: Int): ByteArray {
        var bytes = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        // Shortest two's complement form.
        while (bytes.size > 1 && ((bytes[0].toInt() == 0 && bytes[1].toInt() >= 0) || (bytes[0].toInt() == -1 && bytes[1].toInt() < 0))) bytes = bytes.copyOfRange(1, bytes.size)
        return tlv(0x02, bytes)
    }

    private fun encodeOid(oid: String): ByteArray {
        val parts = oid.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((parts[0] * 40 + parts[1]).toInt())
        for (p in parts.drop(2)) {
            val groups = mutableListOf<Int>()
            var v = p
            do { groups += (v and 0x7F).toInt(); v = v shr 7 } while (v > 0)
            for (i in groups.indices.reversed()) out.write(groups[i] or if (i > 0) 0x80 else 0)
        }
        return out.toByteArray()
    }
}
