package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelIconsTest {
    @Test fun everyIconIsSevenBySeven() {
        PixelIcons.src.forEach { (name, art) ->
            val rows = art.split(Regex(" +"))
            assertEquals("$name rows", 7, rows.size)
            rows.forEach { assertEquals("$name row '$it'", 7, it.length) }
        }
    }

    @Test fun everyIconDrawsSomething() {
        PixelIcons.src.keys.forEach { assertTrue(it, PixelIcons.get(it)!!.any { b -> b }) }
    }
}
