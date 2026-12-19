package dev.vibribbonee.camdump

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * The home-screen icon follows GB mode: the pixel camera with it on, the smooth one with it off. They're two
 * launcher entries (activity aliases) for the same screen; only one is turned on at a time.
 */
object LauncherIcon {
    private const val RETRO = "dev.vibribbonee.camdump.LauncherRetro"
    private const val MODERN = "dev.vibribbonee.camdump.LauncherModern"

    fun apply(ctx: Context, retro: Boolean) {
        val pm = ctx.packageManager
        fun set(name: String, on: Boolean) {
            val c = ComponentName(ctx.packageName, name)
            val want = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val now = pm.getComponentEnabledSetting(c)
            val isOn = if (now == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) name == MODERN else now == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            if (isOn != on) runCatching { pm.setComponentEnabledSetting(c, want, PackageManager.DONT_KILL_APP) }
        }
        // Turn the new one on before the old one off, so there's always one on the home screen.
        if (retro) { set(RETRO, true); set(MODERN, false) } else { set(MODERN, true); set(RETRO, false) }
    }
}
