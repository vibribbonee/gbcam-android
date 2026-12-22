package dev.vibribbonee.camdump

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** One system, one place: pages use the shared controls, which follow the theme, never Material's own. */
class UiRulesTest {
    private val raw = listOf("Button", "OutlinedButton", "FilledTonalButton", "ElevatedButton", "TextButton", "IconButton", "FilterChip", "AssistChip", "SuggestionChip", "InputChip",
        "Switch", "Checkbox", "RadioButton", "Slider", "AlertDialog", "DropdownMenu", "OutlinedTextField", "TextField", "LinearProgressIndicator", "CircularProgressIndicator")
    /** Where the shared ones are made. */
    private val own = setOf("AppWindows.kt", "PlayerButtons.kt", "GbLook.kt", "CtrControls.kt", "PlayerLook.kt")

    @Test fun pagesUseTheSharedControls() {
        val call = Regex("(?<![\\w.])(?:androidx\\.compose\\.material3\\.)?(${raw.joinToString("|")})\\(")
        val found = File("src/main/java/dev/vibribbonee/camdump").listFiles()!!.filter { it.extension == "kt" && it.name !in own }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, l -> if (l.startsWith("import") || l.trimStart().startsWith("*") || l.trimStart().startsWith("//")) null else call.find(l)?.let { "${f.name}:${i + 1} ${it.groupValues[1]}" } } }
        assertEquals("Use AppButton, AppIconButton, PxChip, AppDialog, AppMenu, AppTextField, PxProgress…", emptyList<String>(), found)
    }
}
