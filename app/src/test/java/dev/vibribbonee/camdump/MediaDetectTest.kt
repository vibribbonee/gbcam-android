package dev.vibribbonee.camdump

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaDetectTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // Captured from a QL-710W with a 62 mm roll: the GET for prtInputMediaName and its answer.
    private val request = hex("302D020100040670 75626C6963A02002 0474E70881020100 0201003012301006 0C2B060102012B08 0201 0C0101 0500")
    private val response = hex("3038020100040670 75626C6963A22B02 0474E70881020100 020100301D301B06 0C2B060102012B08 02010C0101040B36 326D6D202F20322E 3422")

    @Test fun encodesTheSameRequestAsNetSnmp() {
        assertArrayEquals(request, Snmp.encodeGet(MediaDetect.MEDIA_NAME_OID, 0x74E70881))
    }

    @Test fun decodesARealPrinterReply() {
        assertEquals("62mm / 2.4\"", Snmp.decodeString(response, 0x74E70881))
        assertNull("another request's answer", Snmp.decodeString(response, 1))
    }

    @Test fun matchesReportedNamesToMedia() {
        assertEquals("62", MediaDetect.fromName("62mm / 2.4\"", PrinterModel.QL)?.id)
        assertEquals("29x90", MediaDetect.fromName("29mm x 90mm / 1.1\" x 3.5\"", PrinterModel.QL)?.id)
        assertEquals("39x90", MediaDetect.fromName("38mm x 90mm", PrinterModel.QL)?.id)
        assertEquals("60x86", MediaDetect.fromName("60mm x 86mm", PrinterModel.QL)?.id)
        assertEquals("24", MediaDetect.fromName("24mm", PrinterModel.PT)?.id)
        assertEquals("3.5", MediaDetect.fromName("3.5mm", PrinterModel.PT)?.id)
        assertNull(MediaDetect.fromName("Media", PrinterModel.QL))
        assertNull(MediaDetect.fromName("45mm", PrinterModel.QL))
    }

    private fun status(width: Int, type: Int, length: Int) = ByteArray(32).also {
        it[0] = 0x80.toByte(); it[1] = 0x20; it[2] = 0x42; it[10] = width.toByte(); it[11] = type.toByte(); it[17] = length.toByte()
    }

    @Test fun readsTheUsbStatusReply() {
        assertEquals("62", MediaDetect.fromStatus(status(62, 0x0A, 0), PrinterModel.QL)?.media?.id)
        assertEquals("62x29", MediaDetect.fromStatus(status(62, 0x0B, 29), PrinterModel.QL)?.media?.id)
        assertEquals("12", MediaDetect.fromStatus(status(12, 0x01, 0), PrinterModel.PT)?.media?.id)
        assertEquals("3.5", MediaDetect.fromStatus(status(4, 0x01, 0), PrinterModel.PT)?.media?.id)
        assertNull(MediaDetect.fromStatus(status(0, 0, 0), PrinterModel.QL)?.media)
    }
}
