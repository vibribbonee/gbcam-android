package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Test

class PageTurnTest {
    /** The page changes exactly once, however often the effect is cut short. */
    @Test fun changesOnce() {
        var n = 0
        val turn = PageTurn(PageLook.WIPE, forward = true) { n++ }
        turn.swap(); turn.swap(); turn.swap()
        assertEquals(1, n)
    }

    @Test fun previewChangesNothing() = PageTurn(PageLook.IRIS, forward = true, preview = true, change = null).swap()

    /** Stored by number: the order must stay. */
    @Test fun storedOrder() = assertEquals(listOf("SLIDE", "WIPE", "IRIS", "OFF", "MOSAIC", "FADE", "CURTAIN"), PageLook.entries.map { it.name })
}
