package dev.vibribbonee.camdump

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * The home-screen icon follows the look: the smooth camera in the plain look; in Retro mode the theme's own camera
 * (Game Boy = the pixel one; Color, Advance, Super, Player their own, drawn by tools/make_console_icons.py). They're
 * launcher entries (activity aliases) for the same screen; only one is turned on at a time. Some launchers drop a
 * home-screen shortcut when the entry changes.
 */
object LauncherIcon {
    private const val PKG = "dev.vibribbonee.camdump"
    private const val MODERN = "$PKG.LauncherModern"
    private val BY_THEME = mapOf(
        IntroStyle.DMG to "$PKG.LauncherRetro", IntroStyle.GBC to "$PKG.LauncherColor", IntroStyle.GBA to "$PKG.LauncherAdvance",
        IntroStyle.SGB to "$PKG.LauncherSuper", IntroStyle.GBP to "$PKG.LauncherPlayer",
    )
    private val ALL = listOf(MODERN) + BY_THEME.values

    /** Which entry fits: plain look = the modern one, Retro mode = [theme]'s. */
    fun entryFor(retro: Boolean, theme: IntroStyle): String = if (!retro || theme == IntroStyle.CTR) MODERN else BY_THEME[theme] ?: BY_THEME.getValue(IntroStyle.DMG)

    fun apply(ctx: Context, retro: Boolean, theme: IntroStyle) {
        val pm = ctx.packageManager
        val want = entryFor(retro, theme)
        fun isOn(name: String): Boolean {
            val now = pm.getComponentEnabledSetting(ComponentName(ctx.packageName, name))
            return if (now == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) name == MODERN else now == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        fun set(name: String, on: Boolean) {
            if (isOn(name) != on) runCatching { pm.setComponentEnabledSetting(ComponentName(ctx.packageName, name),
                if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) }
        }
        // Turn the new one on before the others off, so there's always one on the home screen.
        set(want, true)
        ALL.filter { it != want }.forEach { set(it, false) }
    }
}
