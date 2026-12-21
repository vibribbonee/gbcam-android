package dev.vibribbonee.camdump

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BundleTest {
    @Test fun aBiggerThingForMorePhotos() {
        assertEquals(listOf(Bundle.ENVELOPE, Bundle.ENVELOPE, Bundle.PACKAGE, Bundle.PACKAGE, Bundle.MAILER, Bundle.MAILER), listOf(2, 10, 11, 20, 21, 30).map { Bundle.of(it) })
    }

    @Test fun fullerWithMorePhotos() {
        val by = (2..30).groupBy { Bundle.of(it) }
        for ((_, counts) in by) {
            val f = counts.map { Bundle.stuffed(it) }
            assertEquals(f.sorted(), f); assertTrue(f.last() == 1f && f.first() < 0.55f)
        }
        assertEquals(1f, Bundle.stuffed(500), 0f); assertEquals(0f, Bundle.stuffed(1), 0f)
    }

    /** Wherever the photos are (a full page, one column, right at the top, all on one spot): they start on their spots and all get in. */
    @Test fun scoopsThemAllUp() {
        val screen = Size(1080f, 2200f); val photo = Size(320f, 280f); val w = 416f; val h = 364f
        val hold = Offset(332f, 88f)
        val page = (0 until 9).map { Offset(180f + it % 3 * 340f, 900f + it / 3 * 300f) }
        for (homes in listOf(page, page.take(2), listOf(page[2], page[8]), page.map { it - Offset(0f, 850f) }, List(4) { page[4] }, listOf(Offset(180f, 2150f), Offset(860f, 2150f)))) {
            val s = Scoop(homes, photo, w, h, screen, hold)
            for (i in homes.indices) {
                val at = s.at(i, homes[i], 0f, 4f)
                assertEquals(homes[i].x, at.x, 1f); assertEquals(homes[i].y, at.y, 1f)
                assertTrue("in by the end: ${s.inAt[i]}", s.inAt[i] <= Scoop.TRAVEL)
                // Its edge sticks out of the mouth until it shuts, then it's inside, within the sides.
                val end = s.at(i, homes[i], Scoop.TRAVEL, 4f)
                assertTrue(end.y - photo.height / 2 < hold.y && end.y + photo.height / 2 < hold.y + h)
                assertTrue(end.x - photo.width / 2 >= hold.x && end.x + photo.width / 2 <= hold.x + w)
                assertTrue(s.at(i, homes[i], Scoop.TRAVEL, 4f, show = 0f).y - photo.height / 2 >= hold.y - 1f)
            }
            // Ends up in the middle at the top, and never jumps sideways.
            assertEquals(hold.x + w / 2f, s.middle(Scoop.TRAVEL), 1f); assertEquals(hold.y, s.top(Scoop.TRAVEL), 1f)
            for (t in 0 until 1000 step 10) assertTrue("jump at $t", kotlin.math.abs(s.middle(t + 10f) - s.middle(t.toFloat())) < 120f)
        }
    }
}
