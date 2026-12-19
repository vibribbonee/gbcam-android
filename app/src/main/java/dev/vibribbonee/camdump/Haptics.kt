package dev.vibribbonee.camdump

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** A buzz to go with each sound: light ticks for taps, firm for warnings, a little pattern when something succeeds. */
class Haptics(context: Context) {
    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
    }.getOrNull()?.takeIf { it.hasVibrator() }

    fun play(s: Sfx) {
        val v = vibrator ?: return
        runCatching { v.vibrate(effect(s)) }
    }

    private fun effect(s: Sfx): VibrationEffect = when (s) {
        Sfx.CLICK -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        Sfx.OPEN, Sfx.CLOSE, Sfx.DETECTED -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
        Sfx.SHUTTER, Sfx.DELETED -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
        Sfx.SAVED -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
        // Short-short-long, like the fanfare.
        Sfx.PRINT -> VibrationEffect.createWaveform(longArrayOf(0, 30, 60, 30, 60, 120), intArrayOf(0, 140, 0, 160, 0, 220), -1)
        Sfx.WARNING -> VibrationEffect.createWaveform(longArrayOf(0, 60, 60, 60), intArrayOf(0, 200, 0, 200), -1)
        Sfx.ERROR -> VibrationEffect.createWaveform(longArrayOf(0, 160), intArrayOf(0, 255), -1)
    }
}
