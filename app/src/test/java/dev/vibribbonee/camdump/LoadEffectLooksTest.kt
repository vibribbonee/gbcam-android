package dev.vibribbonee.camdump

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadEffectLooksTest {
    private val looks = listOf(false to false, true to false, false to true)

    @Test fun packageAndRandomFitEveryLook() = looks.forEach { (p, c) ->
        for (e in listOf(LoadEffect.PARCEL, LoadEffect.RANDOM_READ, LoadEffect.RANDOM_PHOTO)) assertTrue("$e $p $c", e in LoadEffect.choicesFor(p, c))
    }

    @Test fun gameBoyLooksKeepEveryTileEffect() {
        val all = LoadEffect.choicesFor(false, false)
        assertTrue(LoadEffect.choices.all { it in all || it == LoadEffect.PRESENT })
        assertFalse(LoadEffect.SMOOTH in all)
    }

    @Test fun presentsAreOnlyFor3ds() = looks.forEach { (p, c) ->
        org.junit.Assert.assertEquals("$p $c", c, LoadEffect.PRESENT in LoadEffect.choicesFor(p, c))
    }

    @Test fun threeDsHasNoPixelTricks() {
        val ctr = LoadEffect.choicesFor(false, true)
        for (e in listOf(LoadEffect.PIXELS, LoadEffect.TETRIS, LoadEffect.MOSAIC, LoadEffect.SCANLINE, LoadEffect.PRINTER, LoadEffect.BITS, LoadEffect.FADE)) assertFalse("$e", e in ctr)
        assertTrue(LoadEffect.SMOOTH in ctr)
    }

    @Test fun randomPicksOnlyFittingOnes() = looks.forEach { (p, c) ->
        assertTrue(LoadEffect.playableFor(p, c).all { it.fits(p, c) && !it.random })
    }
}
