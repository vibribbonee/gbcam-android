package dev.vibribbonee.camdump

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test fun comparesVersions() {
        assertTrue(Updater.isNewer("0.2.1", "0.2.0"))
        assertTrue(Updater.isNewer("v0.10.0", "0.9.9"))
        assertTrue(Updater.isNewer("1.0", "0.9.9"))
        assertFalse(Updater.isNewer("0.2.0", "0.2.0"))
        assertFalse(Updater.isNewer("0.2.0", "0.2.0-beta"))
        assertFalse(Updater.isNewer("0.1.9", "0.2.0"))
    }

    private fun release(url: String, digest: String) = """{"tag_name":"v0.3.0","body":"## New\n- **Faster** printing","assets":[
        {"name":"notes.txt","browser_download_url":"https://github.com/vibribbonee/gbcam-android/releases/download/v0.3.0/notes.txt","size":3,"digest":"sha256:00"},
        {"name":"camdump-0.3.0.apk","browser_download_url":"$url","size":1234,"digest":"$digest"}]}"""

    @Test fun readsTheApkFromARelease() {
        val r = Updater.parse(release("https://github.com/vibribbonee/gbcam-android/releases/download/v0.3.0/camdump-0.3.0.apk", "sha256:ABCDEF"))!!
        assertEquals("0.3.0", r.version)
        assertEquals(1234, r.size)
        assertEquals("abcdef", r.sha256)
        assertEquals("New\n• Faster printing", r.notes)
    }

    @Test fun refusesFilesFromElsewhereOrWithoutChecksum() {
        assertNull(Updater.parse(release("https://example.com/camdump.apk", "sha256:ab")))
        assertNull(Updater.parse(release("https://github.com/vibribbonee/gbcam-android/releases/download/v0.3.0/camdump-0.3.0.apk", "")))
        assertNull(Updater.parse("""{"tag_name":"v0.3.0","assets":[]}"""))
    }
}
