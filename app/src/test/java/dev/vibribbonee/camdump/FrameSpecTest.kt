package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameSpecTest {
    @Test fun roundTripsThroughPrefs() {
        val spec = FrameSpec(2, FramePattern.STRIPES, 1, false, 0, "Summer, 2026!", "♥ a,b ♥", 3, true)
        assertEquals(spec, FrameSpec.decode(spec.encode()))
    }

    @Test fun badPrefsFallBackToDefault() {
        assertEquals(FrameSpec(), FrameSpec.decode("garbage"))
        assertEquals(FrameSpec(), FrameSpec.decode(null))
    }

    @Test fun textWidthFitsBands() {
        assertEquals(155, PixelFont.width("X".repeat(FrameSpec.maxChars(false)), 1))
        assertEquals(154, PixelFont.width("X".repeat(FrameSpec.maxChars(true)), 2))
    }
}

class FrameWindowTest {
    @org.junit.Test fun seeThroughMiddleCountsAsAWindow() {
        val opaque = IntArray(100) { 0xFF336699.toInt() }
        val holed = IntArray(100) { if (it < 40) 0x00000000 else 0xFF336699.toInt() }
        org.junit.Assert.assertEquals(0.0, PhotoRenderer.windowShare(opaque), 0.0)
        org.junit.Assert.assertEquals(0.4, PhotoRenderer.windowShare(holed), 1e-9)
    }
}
