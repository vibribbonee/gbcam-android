package dev.vibribbonee.camdump

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedPrinterTest {
    private val byHand = SavedPrinter(PrinterModel.QL, null, "192.0.2.11", 9100, PrinterModel.QL.media.first().id)

    @Test fun foundOnWifiIsTheOneAddedByAddress() {
        assertTrue(byHand.samePlace(byHand.copy(serviceName = "Label printer")))
    }

    @Test fun anotherPortOrUsbIsAnother() {
        assertFalse(byHand.samePlace(byHand.copy(port = 631)))
        assertFalse(byHand.samePlace(byHand.copy(serviceName = "usb:1:2")))
    }
}
