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

    /** A firm knock: the menu's page hitting its stop when it slides open or lands back. */
    fun hit() {
        val v = vibrator ?: return
        runCatching { v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)) }
    }

    /** A faint swell rising over [ms], under the Advance intro's ladder. */
    fun stop() { runCatching { vibrator?.cancel() } }
    fun swell(ms: Long) {
        val v = vibrator ?: return
        val third = (ms / 3).coerceAtLeast(60)
        runCatching { v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, third, third, third), intArrayOf(0, 10, 25, 45), -1)) }
    }

    /** The 3DS build-up: a tick as each of [tiles] lands, a softer one for the page. */
    fun build(tiles: Int) {
        val v = vibrator ?: return; val times = ArrayList<Long>(); val amps = ArrayList<Int>(); var at = 0L
        for ((t, a) in (0 until tiles).map { BuildTimes.tileLands(it) to 70 } + (BuildTimes.rowLands(370f) to 45)) { if (t - at <= 0) continue
            times += t - at; amps += 0; times += 12L; amps += a; at = t + 12L }
        runCatching { v.vibrate(VibrationEffect.createWaveform(times.toLongArray(), amps.toIntArray(), -1)) }
    }

    /** One pulse of the charge-up: faint at the start of a load, strong near the end. */
    fun charge(level: Float) {
        val v = vibrator ?: return
        runCatching {
            if (v.hasAmplitudeControl()) {
                val l = level.coerceIn(0f, 1f)
                v.vibrate(VibrationEffect.createOneShot((14 + 26 * l).toLong(), (12 + 243 * l * l).toInt().coerceIn(1, 255)))
            } else if (level > 0.5f) v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        }
    }

    /**
     * The Player intro, felt along with its sound: a thump as the cube lands, a tick on every tile step, a soft one each
     * time it rocks back, a click as the band closes and a heavy thump when it drops in for the flash.
     */
    private fun playerSteps(): VibrationEffect {
        val hits = listOf(GBP_LAND - 20 to 150) + (0 until GBP_ROLLS).map { GBP_LAND + it * GBP_ROLL + GBP_ROLL * 85 / 100 to 80 } +
            GBP_ROCKS.map { it to 45 } + listOf(GBP_HOP + 200 to 110, GBP_SNAP - 20 to 255)
        val times = ArrayList<Long>(); val amps = ArrayList<Int>(); var at = 0L
        for ((t, a) in hits.sortedBy { it.first }) {
            val len = if (a >= 150) 40L else 14L
            if (t > at) { times += t - at; amps += 0 }
            times += len; amps += a; at = t + len
        }
        return VibrationEffect.createWaveform(times.toLongArray(), amps.toIntArray(), -1)
    }

    private fun effect(s: Sfx): VibrationEffect = when (s) {
        Sfx.CLICK -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        Sfx.POP -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
        Sfx.LAND -> VibrationEffect.createOneShot(12, 90)
        Sfx.SWISH -> VibrationEffect.createWaveform(longArrayOf(0, 40, 40, 40), intArrayOf(0, 20, 0, 35), -1)
        Sfx.OPEN, Sfx.CLOSE, Sfx.DETECTED -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
        // The release after the charge-up: one big hit that rings out.
        // Click and clack, then nothing: like a real shutter.
        Sfx.SHUTTER -> VibrationEffect.createWaveform(longArrayOf(0, 12, 48, 16, 40), intArrayOf(0, 255, 0, 180, 0), -1)
        Sfx.DELETED -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
        // A gentle swell that rises and floats away.
        Sfx.HEAVENLY -> VibrationEffect.createWaveform(longArrayOf(0, 120, 120, 120, 200, 300), intArrayOf(0, 20, 45, 80, 50, 15), -1)
        // Tick, tick, thud: the two slashes and the drop.
        Sfx.STAMP -> VibrationEffect.createWaveform(longArrayOf(0, 25, 75, 25, 110, 70), intArrayOf(0, 90, 0, 100, 0, 220), -1)
        // A faint build-up under the whine, the blast, and the rumble dying away.
        Sfx.EXPLODE -> VibrationEffect.createWaveform(longArrayOf(0, 180, 40, 90, 110, 160), intArrayOf(0, 30, 255, 170, 80, 25), -1)
        Sfx.SAVED -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
        // Short-short-long, like the fanfare.
        Sfx.PRINT -> VibrationEffect.createWaveform(longArrayOf(0, 30, 60, 30, 60, 120), intArrayOf(0, 140, 0, 160, 0, 220), -1)
        Sfx.WARNING -> VibrationEffect.createWaveform(longArrayOf(0, 60, 60, 60), intArrayOf(0, 200, 0, 200), -1)
        Sfx.BOOT_DMG, Sfx.BOOT_GBC, Sfx.BOOT_GBA, Sfx.BOOT_SGB -> VibrationEffect.createWaveform(longArrayOf(0, 40, 80, 60), intArrayOf(0, 60, 0, 120), -1)
        Sfx.BOOT_GBP -> playerSteps()
        Sfx.BOOT_CTR -> VibrationEffect.createWaveform(longArrayOf(0, 30, 90, 40), intArrayOf(0, 90, 0, 140), -1)
        Sfx.ERROR -> VibrationEffect.createWaveform(longArrayOf(0, 160), intArrayOf(0, 255), -1)
    }
}
