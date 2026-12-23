/*
 * Ported from SameBoy's Core/apu.c (https://github.com/LIJI32/SameBoy), under its Expat License:
 *
 * Copyright (c) 2015-2026 Lior Halphon
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package dev.vibribbonee.camdump

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin

/**
 * The Game Boy's sound chip, ported line by line from SameBoy's Core/apu.c (Lior Halphon, Expat/MIT licence, see
 * README): every channel quirk, glitch and timing measured on hardware there, band-limited synthesis, the DACs fading
 * in and out and the output capacitor. A plain Game Boy is SameBoy's DMG-B, a [color] its CGB-E.
 *
 * It runs on the 2 MHz APU clock: [mCycle] once per processor M-cycle (the divider advances 4 and its bit 12, 13 in
 * double speed, fires the 512 Hz events), [divReset] when the game writes DIV. [tick] runs it alone (tests, no
 * processor). Samples come out at [rate] through [drain].
 */
class GbApu(val rate: Int = 44100, private val color: Boolean = false) {
    private val model = if (color) CGB_E else DMG_B
    private val cgb = model >= CGB_0

    /** FF10–FF3F as the game wrote them (wave RAM from 0x20). */
    private val io = IntArray(0x30)
    private fun r(reg: Int) = io[reg - 0x10]

    /** The divider (16 bits, +4 a processor M-cycle): [MiniGb] keeps it the same as its own. */
    var divCounter = 0
    /** Double speed (a Color only). */
    var doubleSpeed = false
    /** The processor's program counter (two of SameBoy's wave quirks read the address bus). */
    var pc: () -> Int = { 0 }
    private var duringDivWrite = false

    // ----- GB_apu_t -----
    private var globalEnable = false
    private var apuCycles = 0
    private val samples = IntArray(4)
    private val isActive = BooleanArray(4)
    private var divDivider = 0
    private var lfDiv = 0
    private var sweepCountdown = 0
    private var sweepCalcCountdown = 0
    private var sweepReloadTimer = 0
    private var sweepAddend = 0
    private var shadowSweep = 0
    private var unshiftedSweep = false
    private var sweepInstantDone = false
    private var ch1RestartHold = 0
    private var ch1CompletedAddend = 0
    // Squares 0, 1; volume and its countdown and envelope clock also hold the noise at 2.
    private val sqPulseLength = IntArray(2)
    private val volume = IntArray(3)
    private val volCountdown = IntArray(3)
    private val sqIndex = IntArray(2)
    private val sqSuppressed = BooleanArray(2)
    private val sqCountdown = IntArray(2)
    private val sqLength = IntArray(2)
    private val sqLengthEnabled = BooleanArray(2)
    private val sqDelay = IntArray(2)
    private val sqDidTick = BooleanArray(2)
    private val sqJustReloaded = BooleanArray(2)
    private val envLocked = BooleanArray(3)
    private val envClock = BooleanArray(3)
    private val envShouldLock = BooleanArray(3)
    private var wEnable = false
    private var wPulseLength = 0
    private var wShift = 0
    private var wLength = 0
    private var wLengthEnabled = false
    private var wCountdown = 0
    private var wIndex = 0
    private var wByte = 0
    private var wJustRead = false
    private var wPulsed = false
    private var wBugged = 0
    private var nPulseLength = 0
    private var lfsr = 0
    private var narrow = false
    private var nCounterCountdown = 0
    private var nCounter = 0
    private var nLengthEnabled = false
    private var nAlignment = 0
    private var nLfsrSample = false
    private var nDidStepCounter = false
    private var nCountdownReloaded = false
    private var nDmgDelayedStart = 0
    private var skipDivEvent = SKIP_INACTIVE
    private val pcmMask = IntArray(2)
    private var pendingEnvelopeTick = false
    private var noiseCounterActive = false
    private var noiseBackgroundCounterActive = false
    private var lfsrSteppedInNarrow = false
    private var lfsrBit7BeforeStep = false
    private var noiseStartedWithDacDisabled = false
    private var noiseFeedbackLatch = false
    private val squareClockActive = BooleanArray(2)
    private val squareDutyOutput = BooleanArray(2)

    private fun resetState() {
        globalEnable = false; apuCycles = 0; samples.fill(0); isActive.fill(false); divDivider = 0; lfDiv = 0
        sweepCountdown = 0; sweepCalcCountdown = 0; sweepReloadTimer = 0; sweepAddend = 0; shadowSweep = 0
        unshiftedSweep = false; sweepInstantDone = false; ch1RestartHold = 0; ch1CompletedAddend = 0
        sqPulseLength.fill(0); volume.fill(0); volCountdown.fill(0); sqIndex.fill(0); sqSuppressed.fill(false)
        sqCountdown.fill(0); sqLength.fill(0); sqLengthEnabled.fill(false); sqDelay.fill(0); sqDidTick.fill(false)
        sqJustReloaded.fill(false); envLocked.fill(false); envClock.fill(false); envShouldLock.fill(false)
        wEnable = false; wPulseLength = 0; wShift = 0; wLength = 0; wLengthEnabled = false; wCountdown = 0; wIndex = 0
        wByte = 0; wJustRead = false; wPulsed = false; wBugged = 0
        nPulseLength = 0; lfsr = 0; narrow = false; nCounterCountdown = 0; nCounter = 0; nLengthEnabled = false
        nAlignment = 0; nLfsrSample = false; nDidStepCounter = false; nCountdownReloaded = false; nDmgDelayedStart = 0
        skipDivEvent = SKIP_INACTIVE; pcmMask.fill(0); pendingEnvelopeTick = false
        noiseCounterActive = false; noiseBackgroundCounterActive = false; lfsrSteppedInNarrow = false
        lfsrBit7BeforeStep = false; noiseStartedWithDacDisabled = false; noiseFeedbackLatch = false
        squareClockActive.fill(false); squareDutyOutput.fill(false)
    }

    // ----- GB_apu_output_t -----
    private var sampleCycles = 0L
    private val maxCyclesPerSample = ceil(CLOCK / 2.0 / rate).toInt()
    private var cyclesSinceRender = 0
    private var sampleFraction = 0L
    private val quickCache = LongArray(QUICK_COUNT)
    private val blBuf = Array(4) { IntArray(BL_WIDTH * 2 * 2) }
    private val blPos = IntArray(4)
    private val blOutL = IntArray(4); private val blOutR = IntArray(4)
    private val blInL = IntArray(4); private val blInR = IntArray(4)
    private val blLastL = IntArray(4); private val blLastR = IntArray(4)
    private val blSilence = IntArray(4)
    private val dacDischarge = DoubleArray(4)
    private val dacDelayMult = Array(BL_WIDTH / 2) { IntArray(4) }
    private val dacDelayEnabled = IntArray(BL_WIDTH / 2)
    private var dacDelayPos = 0
    private val highpassRate = 0.999958.pow(CLOCK / rate.toDouble())
    private var hpDiffL = 0.0; private var hpDiffR = 0.0

    private var out = ShortArray(rate * 2 * 4); var samplesMade = 0; private set

    init {
        quickCache[0] = round(rate * 2.0 / CLOCK * (1 shl 28)).toLong()
        for (i in 1 until QUICK_COUNT) quickCache[i] = quickCache[0] * (i + 1)
        // As a Game Boy hands over: its start-up ding was played on channel 1 (the boot ROM's writes), and has faded
        // by now. FF26 reads F1: LSDj looks, and with F0 (a Super Game Boy, no ding) it plays 2.4 % low and slow.
        write(0x26, 0x80); write(0x11, 0x80); write(0x12, 0xF3); write(0x25, 0xF3); write(0x24, 0x77)
        write(0x13, 0x83); write(0x14, 0x87)
        repeat(CLOCK / 4 / 8) { mCycle(false) }
        write(0x13, 0xC1); write(0x14, 0x87)
        repeat(CLOCK / 4) { mCycle(false) }
        drain()
    }

    /** Takes the stereo samples made so far (L, R, L, R…). */
    fun drain(): ShortArray { val res = out.copyOf(samplesMade * 2); samplesMade = 0; return res }

    /** One processor M-cycle (SameBoy's timers_run step and the GB_apu_run after it). */
    fun mCycle(fast: Boolean) {
        doubleSpeed = fast
        setDiv((divCounter + 4) and 0xFFFF)
        apuCycles += if (fast) 1 else 2
        sampleCycles += (rate.toLong() shl (if (fast) 0 else 1)) shl 1
        if (pendingEnvelopeTick) delayedEnvelopeTick()
        run(false)
    }

    /** The game wrote DIV: it goes to 0, which can fire the APU's event. */
    fun divReset() { duringDivWrite = true; setDiv(0); duringDivWrite = false }

    /** Runs alone for [cycles] clock ticks (4194304 a second), as if no game touched the divider. */
    fun tick(cycles: Int) { var n = (cycles + left) shr 2; left = (cycles + left) and 3; while (n-- > 0) mCycle(false) }
    private var left = 0

    private fun setDiv(value: Int) {
        val triggers = divCounter and value.inv()
        val bit = if (doubleSpeed) 0x2000 else 0x1000
        if (triggers and bit != 0) divEvent()
        else if (divCounter.inv() and value and bit != 0) divSecondaryEvent()
        divCounter = value
    }

    // ----- band-limited synthesis -----
    private fun blUpdate(i: Int, l: Int, rr: Int, phaseIn: Int) {
        if (l == blInL[i] && rr == blInR[i]) return
        val delay = phaseIn / BL_PHASES
        val phase = phaseIn and (BL_PHASES - 1)
        val dl = l - blInL[i]; val dr = rr - blInR[i]
        blInL[i] = l; blInR[i] = rr
        val steps = STEPS[phase]; val b = blBuf[i]
        for (k in 0 until BL_WIDTH) {
            val o = ((k + blPos[i] + delay) and (BL_WIDTH * 2 - 1)) * 2
            b[o] += dl * steps[k]; b[o + 1] += dr * steps[k]
        }
    }

    /** One channel's next output sample, scaled by [mult]: into [rl]/[rr]. */
    private var rl = 0; private var rr = 0
    private fun blRead(i: Int, mult: Int) {
        val b = blBuf[i]; val p = blPos[i] * 2
        blOutL[i] += b[p]; blOutR[i] += b[p + 1]
        b[p] = 0; b[p + 1] = 0
        blPos[i] = (blPos[i] + 1) and (BL_WIDTH * 2 - 1)
        // uint32 arithmetic, then int16, as in C.
        var ol = (((blOutL[i].toLong() * mult) and 0xFFFFFFFFL) / BL_ONE).toInt().toShort().toInt()
        var orr = (((blOutR[i].toLong() * mult) and 0xFFFFFFFFL) / BL_ONE).toInt().toShort().toInt()
        // A channel stuck at 1 or 2 units (rounding of a tone above Nyquist) is muted.
        if (abs(ol - blLastL[i]) > 4 || abs(orr - blLastR[i]) > 4) { blSilence[i] = 0; blLastL[i] = ol; blLastR[i] = orr; rl = ol; rr = orr; return }
        if (blSilence[i] == 4000) { ol = blLastL[i]; orr = blLastR[i] } else blSilence[i]++
        rl = ol; rr = orr
    }

    /** [m] is unsigned there: a negative offset wraps round, as in C. */
    private fun fractionMultiply(m: Int): Long = when {
        m == 0 -> 0L
        m in 1..QUICK_COUNT -> quickCache[m - 1]
        else -> (quickCache[0] * (m.toLong() and 0xFFFFFFFFL)) and 0xFFFFFFFFL
    }

    private fun dacEnabled(i: Int): Boolean = when (i) {
        0 -> r(NR12) and 0xF8 != 0
        1 -> r(NR22) and 0xF8 != 0
        2 -> wEnable
        else -> r(NR42) and 0xF8 != 0
    }

    private fun updateSampleInternal(index: Int, valueIn: Int, cyclesOffset: Int, force: Boolean) {
        var value = valueIn
        if (!force && value == 0 && samples[index] == 0) return
        if (!dacEnabled(index)) value = samples[index] else samples[index] = value
        var rightVolume = 0
        if (r(NR51) and (1 shl index) != 0) rightVolume = (r(NR50) and 7) + 1
        var leftVolume = 0
        if (r(NR51) and (0x10 shl index) != 0) leftVolume = ((r(NR50) shr 4) and 7) + 1
        val l = ((0xF - value * 2) * leftVolume).toShort().toInt(); val rgt = ((0xF - value * 2) * rightVolume).toShort().toInt()
        val phase = ((((sampleFraction + fractionMultiply(cyclesOffset)) and 0xFFFFFFFFL) shr 8) * BL_PHASES shr 20).toInt()
        blUpdate(index, l, rgt, phase)
    }

    private fun updateSample(index: Int, value: Int, cyclesOffset: Int) = updateSampleInternal(index, value, cyclesOffset, false)

    private fun render() {
        var outL = 0; var outR = 0
        var enabledDacs = 0
        val delayDac = !cgb && maxCyclesPerSample != 1
        for (i in 0 until 4) {
            var multiplier = CH_STEP.toDouble()
            if (!dacEnabled(i)) {
                dacDischarge[i] -= DAC_DECAY_SPEED.toDouble() / rate
                if (dacDischarge[i] < 0) { multiplier = 0.0; dacDischarge[i] = 0.0 } else multiplier *= smooth(dacDischarge[i])
            } else {
                dacDischarge[i] += DAC_ATTACK_SPEED.toDouble() / rate
                if (dacDischarge[i] > 1) dacDischarge[i] = 1.0 else multiplier *= smooth(dacDischarge[i])
            }
            if (dacEnabled(i)) enabledDacs = enabledDacs or (1 shl i)
            var mult = multiplier.toInt()
            if (delayDac) {
                // DAC gain comes after synthesis: delayed to the filter's middle so a DAC can't come on before its wave.
                val slot = dacDelayMult[dacDelayPos]
                val delayed = slot[i]; slot[i] = mult and 0xFF; mult = delayed
            }
            blRead(i, mult)
            outL = (outL + rl).toShort().toInt(); outR = (outR + rr).toShort().toInt()
        }
        if (delayDac) {
            val delayed = dacDelayEnabled[dacDelayPos]; dacDelayEnabled[dacDelayPos] = enabledDacs; enabledDacs = delayed
            dacDelayPos = (dacDelayPos + 1) % (BL_WIDTH / 2)
        }
        cyclesSinceRender = 0
        if (sampleFraction < (1L shl 28)) sampleFraction = 0 else sampleFraction -= 1L shl 28

        var fl = 0; var fr = 0
        // Before the Color the last DAC going off disconnects the mixer: the capacitor holds its charge.
        if (cgb || enabledDacs != 0) {
            fl = (outL - hpDiffL.toInt().toShort()).toShort().toInt(); fr = (outR - hpDiffR.toInt().toShort()).toShort().toInt()
            hpDiffL = outL - (outL - hpDiffL) * highpassRate
            hpDiffR = outR - (outR - hpDiffR) * highpassRate
        }
        if (samplesMade * 2 + 2 > out.size) out = out.copyOf(out.size * 2)
        out[samplesMade * 2] = (fl * GAIN).toInt().coerceIn(-32767, 32767).toShort()
        out[samplesMade * 2 + 1] = (fr * GAIN).toInt().coerceIn(-32767, 32767).toShort()
        samplesMade++
    }

    private fun updateSquareSample(index: Int, cycles: Int) {
        if (sqSuppressed[index]) return
        val duty = r(if (index == 0) NR11 else NR21) shr 6
        // Before the Color the duty bit is kept from the frequency clock; volume still changes at once.
        val output = if (!cgb) squareDutyOutput[index] else DUTIES[sqIndex[index] + duty * 8] == 1
        updateSample(index, if (output) volume[index] else 0, cycles)
    }

    private fun updateWaveSample(cycles: Int) {
        if (wIndex and 1 != 0) updateSample(WAVE, (wByte and 0xF) shr wShift, cycles)
        else updateSample(WAVE, (wByte shr 4) shr wShift, cycles)
    }

    private fun setEnvelopeClock(c: Int, value: Boolean, direction: Boolean, vol: Int) {
        if (envClock[c] == value) return
        if (value) { envClock[c] = true; envShouldLock[c] = (vol == 0xF && direction) || (vol == 0 && !direction) }
        else { envClock[c] = false; envLocked[c] = envLocked[c] || envShouldLock[c] }
    }

    private fun nrx2GlitchOnce(c: Int, value: Int, oldValue: Int) {
        if (envClock[c]) volCountdown[c] = value and 7
        var shouldTick = (value and 7 != 0) && (oldValue and 7 == 0) && !envLocked[c]
        val shouldInvert = (value and 8) xor (oldValue and 8) != 0
        if ((value and 0xF) == 8 && (oldValue and 0xF) == 8 && !envLocked[c]) shouldTick = true
        if (shouldInvert) {
            // The over-the-top way this counter's clocks are wired makes it invert in odd ways.
            if (value and 8 != 0) {
                if (oldValue and 7 == 0 && !envLocked[c]) volume[c] = volume[c] xor 0xF
                else volume[c] = (0xE - volume[c]) and 0xF
                shouldTick = false
            } else volume[c] = (0x10 - volume[c]) and 0xF
        }
        if (shouldTick) { volume[c] = (if (value and 8 != 0) volume[c] + 1 else volume[c] - 1) and 0xF }
        else if (value and 7 == 0 && envClock[c]) setEnvelopeClock(c, false, false, 0)
    }

    private fun nrx2Glitch(c: Int, value: Int, oldValue: Int) {
        if (model <= CGB_C) { nrx2GlitchOnce(c, 0xFF, oldValue); nrx2GlitchOnce(c, value, 0xFF) }
        else nrx2GlitchOnce(c, value, oldValue)
    }

    private fun tickSquareEnvelope(index: Int) {
        setEnvelopeClock(index, false, false, 0)
        if (envLocked[index]) return
        val nrx2 = r(if (index == 0) NR12 else NR22)
        if (nrx2 and 7 == 0) return
        if (doubleSpeed) {
            if (index == 0) pcmMask[0] = pcmMask[0] and (volume[0] or 0xF1)
            else pcmMask[0] = pcmMask[0] and ((volume[1] shl 4) or 0x3F)
        }
        setEnvelopeClock(index, false, false, 0)
        volume[index] = (if (nrx2 and 8 != 0) volume[index] + 1 else volume[index] - 1) and 0xFF
        if (isActive[index]) updateSquareSample(index, 0)
    }

    private fun tickNoiseEnvelope() {
        setEnvelopeClock(2, false, false, 0)
        if (envLocked[2]) return
        val nr42 = r(NR42)
        if (nr42 and 7 == 0) return
        if (doubleSpeed) pcmMask[1] = pcmMask[1] and ((volume[2] shl 4) or 0x1F)
        volume[2] = (if (nr42 and 8 != 0) volume[2] + 1 else volume[2] - 1) and 0xFF
        if (isActive[NOISE]) updateSample(NOISE, if (lfsr and 1 != 0) volume[2] else 0, 0)
    }

    private fun sweepCalculationDone(cycles: Int) {
        // APU bug: the sweep frequency is checked after adding the delta twice.
        if (ch1RestartHold == 0) shadowSweep = sqLength[0]
        if (r(NR10) and 8 != 0) sweepAddend = sweepAddend xor 0x7FF
        if (shadowSweep + sweepAddend > 0x7FF && r(NR10) and 8 == 0) {
            isActive[SQUARE1] = false
            updateSample(SQUARE1, 0, sweepCalcCountdown * 2 - cycles)
        }
        ch1CompletedAddend = sweepAddend
    }

    private fun triggerSweepCalculation() {
        if (r(NR10) and 0x70 != 0 && sweepCountdown == 7) {
            if (r(NR10) and 0x07 != 0) {
                sqLength[0] = (sweepAddend + shadowSweep + (if (r(NR10) and 8 != 0) 1 else 0)) and 0x7FF
            }
            if (ch1RestartHold == 0) sweepAddend = sqLength[0] shr (r(NR10) and 7)
            // The overflow check and the new frequency only come after a delay.
            sweepCalcCountdown = r(NR10) and 7
            sweepReloadTimer = 1 + lfDiv
            if (!doubleSpeed && duringDivWrite) sweepReloadTimer = 1
            unshiftedSweep = r(NR10) and 7 == 0
            sweepCountdown = ((r(NR10) shr 4) and 7) xor 7
            if (sweepCalcCountdown == 0) sweepInstantDone = true
        }
    }

    private fun delayedEnvelopeTick() {
        pendingEnvelopeTick = false
        if (!globalEnable) return
        run(true)
        pcmMask[0] = 0xFF; pcmMask[1] = 0xFF
        for (i in 0..1) if (envClock[i]) tickSquareEnvelope(i)
        if (envClock[2]) tickNoiseEnvelope()
    }

    private fun divEvent() {
        run(true)
        pcmMask[0] = 0xFF; pcmMask[1] = 0xFF
        if (!globalEnable) return
        if (skipDivEvent == SKIP_SKIP) { skipDivEvent = SKIP_SKIPPED; return }
        if (skipDivEvent == SKIP_SKIPPED) skipDivEvent = SKIP_INACTIVE else divDivider = (divDivider + 1) and 0xFF

        if (divDivider and 7 == 7) {
            for (i in 0..2) if (!envClock[i]) volCountdown[i] = (volCountdown[i] - 1) and 7
        }
        if (doubleSpeed && (model == CGB_D || model == CGB_E)) pendingEnvelopeTick = true
        else {
            for (i in 0..1) if (envClock[i]) tickSquareEnvelope(i)
            if (envClock[2]) tickNoiseEnvelope()
        }

        if (divDivider and 1 == 1) {
            for (i in 0..1) if (sqLengthEnabled[i] && sqPulseLength[i] != 0) {
                sqPulseLength[i]--
                if (sqPulseLength[i] == 0) { isActive[i] = false; updateSample(i, 0, 0) }
            }
            if (wLengthEnabled && wPulseLength != 0) {
                wPulseLength--
                if (wPulseLength == 0) { isActive[WAVE] = false; updateSample(WAVE, 0, 0) }
            }
            if (nLengthEnabled && nPulseLength != 0) {
                nPulseLength--
                if (nPulseLength == 0) { isActive[NOISE] = false; updateSample(NOISE, 0, 0) }
            }
        }

        if (divDivider and 3 == 3) {
            sweepCountdown = (sweepCountdown + 1) and 7
            triggerSweepCalculation()
        }
    }

    private fun divSecondaryEvent() {
        run(true)
        pcmMask[0] = 0xFF; pcmMask[1] = 0xFF
        if (!globalEnable) return
        for (i in 0..1) {
            val nrx2 = r(if (i == 0) NR12 else NR22)
            if (isActive[i] && volCountdown[i] == 0) {
                volCountdown[i] = nrx2 and 7
                setEnvelopeClock(i, volCountdown[i] != 0, nrx2 and 8 != 0, volume[i])
            }
        }
        if (isActive[NOISE] && volCountdown[2] == 0) {
            volCountdown[2] = r(NR42) and 7
            setEnvelopeClock(2, volCountdown[2] != 0, r(NR42) and 8 != 0, volume[2])
        }
    }

    private fun updateLfsr(cyclesOffset: Int) {
        nLfsrSample = lfsr and 1 != 0
        if (isActive[NOISE]) updateSample(NOISE, if (nLfsrSample) volume[2] else 0, cyclesOffset)
    }

    private fun lfsrFeedback() = (lfsr xor (lfsr shr 1) xor 1) and 1 != 0

    private fun shiftLfsrWithFeedback(cyclesOffset: Int, newHighBit: Boolean) {
        lfsrBit7BeforeStep = lfsr and 0x80 != 0
        val highBitMask = if (narrow) 0x4040 else 0x4000
        lfsr = lfsr shr 1
        lfsr = if (newHighBit) lfsr or highBitMask else lfsr and highBitMask.inv()
        updateLfsr(cyclesOffset)
        lfsrSteppedInNarrow = narrow
    }

    private fun stepLfsr(cyclesOffset: Int) = shiftLfsrWithFeedback(cyclesOffset, lfsrFeedback())

    private fun clockLfsr(cyclesOffset: Int) = shiftLfsrWithFeedback(cyclesOffset, if (!cgb) noiseFeedbackLatch else lfsrFeedback())

    private fun readWaveSampleBus(): Int {
        // The idle DMG wave bus reads high.
        if (!cgb && !isActive[WAVE] && wEnable && wPulsed) return 0xFF
        return io[0x20 + (pc() and 0xF)]
    }

    /** GB_apu_run: catches the channels up by [apuCycles] 2 MHz ticks and renders the samples that are due. */
    private fun run(forceIn: Boolean) {
        val origForce = forceIn
        var force = forceIn
        while (true) {
            var cycles = apuCycles
            if (force || cycles + cyclesSinceRender >= maxCyclesPerSample || sampleCycles >= CLOCK ||
                sweepCalcCountdown != 0 || ch1RestartHold != 0 || sweepReloadTimer != 0 ||
                (model <= CGB_E && (wBugged != 0 || (wEnable && wPulsed)))) force = true
            if (!force) return

            // Renders never more than maxCyclesPerSample apart: split the run.
            var again = false
            while (cycles + cyclesSinceRender > maxCyclesPerSample) {
                if (cyclesSinceRender > maxCyclesPerSample) break
                apuCycles = maxCyclesPerSample - cyclesSinceRender
                if (apuCycles != 0) {
                    cycles -= apuCycles
                    run(true)
                    if (!origForce) { force = false; apuCycles = cycles; again = true; break }
                    continue
                }
                if (sampleCycles >= CLOCK) { sampleCycles -= CLOCK; render() }
                break
            }
            if (again) continue

            apuCycles = 0
            if (cycles == 0) {
                while (sampleCycles >= CLOCK) { sampleCycles -= CLOCK; render() }
                return
            }

            if (wBugged != 0) {
                var cyclesLeft = cycles
                while (cyclesLeft != 0) {
                    cyclesLeft--
                    wBugged--
                    if (wBugged == 0) { wByte = readWaveSampleBus(); if (isActive[WAVE]) updateWaveSample(0); break }
                }
            }

            var startCh4 = false
            if (nDmgDelayedStart != 0) {
                if (nDmgDelayedStart == cycles) { nDmgDelayedStart = 0; startCh4 = true }
                else if (nDmgDelayedStart > cycles) nDmgDelayedStart -= cycles
                else { cycles -= nDmgDelayedStart; apuCycles = nDmgDelayedStart; run(true) }
            }
            // Keeps the squares on the 1 MHz clock.
            lfDiv = lfDiv xor (cycles and 1)
            nAlignment = (nAlignment + cycles) and 0xFF

            var sweepCycles = cycles / 2
            if (cycles and 1 != 0 && lfDiv == 0) sweepCycles++

            if (sweepReloadTimer > sweepCycles) { sweepReloadTimer -= sweepCycles; sweepCycles = 0 }
            else {
                if (sweepReloadTimer != 0 && sweepCalcCountdown == 0 && sweepInstantDone) sweepCalculationDone(cycles)
                sweepInstantDone = false
                sweepCycles -= sweepReloadTimer
                sweepReloadTimer = 0
            }

            // The calculation pauses while the shift is 0.
            if (sweepCalcCountdown != 0 && (r(NR10) and 7 != 0 || unshiftedSweep)) {
                if (sweepCalcCountdown > sweepCycles) sweepCalcCountdown -= sweepCycles
                else { sweepCalcCountdown = 0; sweepCalculationDone(cycles) }
            }

            if (ch1RestartHold != 0) { if (ch1RestartHold > cycles) ch1RestartHold -= cycles else ch1RestartHold = 0 }

            for (i in 0..1) {
                // Before the Color, length or sweep ending stops the output, not the frequency clock.
                if (isActive[i] || (!cgb && squareClockActive[i])) {
                    var cyclesLeft = cycles
                    if (sqDelay[i] != 0) { if (sqDelay[i] < cyclesLeft) sqDelay[i] = 0 else sqDelay[i] -= cyclesLeft }
                    while (cyclesLeft > sqCountdown[i]) {
                        cyclesLeft -= sqCountdown[i] + 1
                        sqCountdown[i] = ((sqLength[i] xor 0x7FF) * 2 + 1) and 0xFFFF
                        sqIndex[i] = (sqIndex[i] + 1) and 7
                        val duty = r(if (i == 0) NR11 else NR21) shr 6
                        squareDutyOutput[i] = DUTIES[sqIndex[i] + duty * 8] == 1
                        sqSuppressed[i] = false
                        if (cyclesLeft == 0 && samples[i] == 0) pcmMask[0] = pcmMask[0] and (if (i == 0) 0xF0 else 0x0F)
                        sqDidTick[i] = true
                        if (isActive[i]) updateSquareSample(i, cycles - cyclesLeft)
                    }
                    sqJustReloaded[i] = cyclesLeft == 0
                    if (cyclesLeft != 0) sqCountdown[i] = (sqCountdown[i] - cyclesLeft) and 0xFFFF
                }
            }

            wJustRead = false
            if (isActive[WAVE]) {
                var cyclesLeft = cycles
                while (cyclesLeft > wCountdown) {
                    cyclesLeft -= wCountdown + 1
                    wCountdown = wLength xor 0x7FF
                    wIndex = (wIndex + 1) and 0x1F
                    wByte = io[0x20 + (wIndex shr 1)]
                    updateWaveSample(cycles - cyclesLeft)
                    wJustRead = true
                }
                if (cyclesLeft != 0) { wCountdown = (wCountdown - cyclesLeft) and 0xFFFF; wJustRead = false }
            } else if (wEnable && wPulsed && model <= CGB_E) {
                var cyclesLeft = cycles
                while (cyclesLeft > wCountdown) {
                    cyclesLeft -= wCountdown + 1
                    wCountdown = wLength xor 0x7FF
                    if (cyclesLeft != 0) wByte = readWaveSampleBus() else wBugged = 1
                }
                if (cyclesLeft != 0) wCountdown = (wCountdown - cyclesLeft) and 0xFFFF
                if (wCountdown == 0) wBugged = 2
            }

            if (noiseCounterActive || noiseBackgroundCounterActive) {
                var cyclesLeft = cycles
                var divisor = (r(NR43) and 7) shl 2
                if (divisor == 0) divisor = 2
                if (nCounterCountdown == 0) nCounterCountdown = divisor
                while (cyclesLeft >= nCounterCountdown) {
                    cyclesLeft -= nCounterCountdown
                    nCounterCountdown = divisor
                    val mask = 1 shl (r(NR43) shr 4)
                    val oldBit = nCounter and mask != 0
                    nCounter = (nCounter + 1) and 0x3FFF
                    nDidStepCounter = true
                    val newBit = nCounter and mask != 0
                    // The DMG's feedback latch clocks on the falling edge, the shift stages on the rising one.
                    if (!cgb && oldBit && !newBit && isActive[NOISE]) noiseFeedbackLatch = lfsrFeedback()
                    if (newBit && !oldBit && isActive[NOISE]) {
                        if (cyclesLeft == 0 && samples[NOISE] == 0 && !doubleSpeed) pcmMask[1] = pcmMask[1] and 0x0F
                        clockLfsr(cycles - cyclesLeft)
                    }
                }
                if (cyclesLeft != 0) {
                    if (noiseCounterActive || noiseBackgroundCounterActive) {
                        nCounterCountdown = (nCounterCountdown - cyclesLeft) and 0xFF
                        nCountdownReloaded = false
                    }
                } else nCountdownReloaded = true
            }

            cyclesSinceRender += cycles
            sampleFraction = (sampleFraction + fractionMultiply(cycles)) and 0xFFFFFFFFL
            if (sampleCycles >= CLOCK) { sampleCycles -= CLOCK; render() }
            if (startCh4) write(NR44, r(NR44) or 0x80)
            return
        }
    }

    private fun apuInit() {
        resetState()
        lfDiv = 1
        wShift = 4
        // Turned on while DIV's bit 4 (5 in double speed) is set, the first DIV event is skipped.
        if (divCounter and (if (doubleSpeed) 0x2000 else 0x1000) != 0) { skipDivEvent = SKIP_SKIP; divDivider = 1 }
        sqCountdown[0] = 0xFFFF; sqCountdown[1] = 0xFFFF
    }

    fun read(reg: Int): Int {
        run(true)
        if (reg == NR52) {
            var value = 0
            for (i in 0 until 4) { value = value shr 1; if (isActive[i]) value = value or 0x8 }
            if (globalEnable) value = value or 0x80
            return value or 0x70
        }
        var rg = reg
        if (rg in 0x30..0x3F && isActive[WAVE]) {
            if (!cgb && !wJustRead) return 0xFF
            rg = 0x30 + wIndex / 2
        }
        return r(rg) or (if (rg >= 0x30) 0 else READ_MASK[rg - 0x10])
    }

    /** The Color's PCM12 / PCM34 (FF76, FF77): what the channels put out now. */
    fun pcm(reg: Int): Int {
        run(true)
        return if (reg == 0x76) ((if (isActive[SQUARE2]) samples[SQUARE2] shl 4 else 0) or (if (isActive[SQUARE1]) samples[SQUARE1] else 0)) and 0xFF
        else ((if (isActive[NOISE]) samples[NOISE] shl 4 else 0) or (if (isActive[WAVE]) samples[WAVE] else 0)) and 0xFF
    }

    private fun nr10WriteGlitch(value: Int) {
        if (model <= CGB_C) {
            if (sweepReloadTimer == 1 && lfDiv == 0) {
                if (doubleSpeed) sweepCalcCountdown = intArrayOf(7, 7, 5, 7, 3, 3, 5, 7)[sweepCalcCountdown and 7]
            } else if (sweepReloadTimer > 1) {
                if (doubleSpeed) sweepCalcCountdown = value and 7
            } else if (sweepCalcCountdown != 0) {
                var zombieStep = false
                if (r(NR10) and 7 == 0) zombieStep = (lfDiv xor (if (doubleSpeed) 1 else 0)) != 0
                else if (doubleSpeed && sweepCalcCountdown == 1) zombieStep = true
                if (zombieStep) {
                    sweepCalcCountdown--
                    if (sweepCalcCountdown <= 1) { sweepCalcCountdown = 0; sweepCalculationDone(0) }
                }
            }
        } else {
            if (sweepReloadTimer == 2) {
                // The countdown just reloaded: reload it again.
                sweepCalcCountdown = value and 7
                if (sweepCalcCountdown == 0) sweepReloadTimer = 0
            }
            if (value and 7 != 0 && r(NR10) and 7 == 0 && lfDiv == 0 && sweepCalcCountdown > 1) {
                sweepCalcCountdown--
                if (sweepCalcCountdown == 0) sweepCalculationDone(0)
            }
        }
    }

    private fun prepareNoiseStart() {
        if (!cgb) noiseFeedbackLatch = false
        noiseCounterActive = r(NR42) and 0xF8 != 0
        val wasStartedWithDacDisabled = noiseStartedWithDacDisabled
        noiseStartedWithDacDisabled = !noiseCounterActive
        var divisor = r(NR43) and 7
        val wasBackgroundCounting = noiseBackgroundCounterActive
        noiseBackgroundCounterActive = true
        var instantStep = false
        var div1Glitch = false

        if (divisor > 1 && nCounterCountdown == 1) nCounter = (nCounter + 1) and 0x3FFF
        else if (divisor > 1 && nCounterCountdown == 2 && isActive[NOISE] && model <= CGB_C && doubleSpeed) nCounter = (nCounter + 1) and 0x3FFF
        else if (nCounterCountdown == 2 && nAlignment and 3 == 0 && isActive[NOISE]) {
            if (divisor == 0) divisor = 8
            else if (divisor == 1) {
                if (!nDidStepCounter) div1Glitch = true
                val mask = 1 shl (r(NR43) shr 4)
                val oldBit = nCounter and mask != 0
                nCounter = (nCounter + 1) and 0x3FFF
                val newBit = nCounter and mask != 0
                if (newBit && !oldBit) instantStep = true
            }
        }
        var cc = if (divisor == 0) 6 else divisor * 4 + 6
        if (nAlignment and 1 != 0) {
            if (divisor == 0) {
                if (model <= CGB_C) cc++ else if (wasBackgroundCounting) cc-- else cc++
            } else {
                if (nAlignment and 2 != 0) { if (divisor == 1 && !isActive[NOISE]) cc++ else cc -= 3 }
                else { cc--; if (divisor == 1 && isActive[NOISE]) cc -= 4 }
            }
        } else {
            if (divisor != 0) {
                if (nAlignment and 2 != 0) { if (doubleSpeed && model <= CGB_C && divisor == 1) cc += 2 else cc -= 2 }
                else if (divisor > 1 && (!doubleSpeed || model > CGB_C)) cc -= 4
                else if (divisor == 1 && isActive[NOISE] && r(NR43) and 0xF0 == 0) cc -= 4
            } else if (doubleSpeed && model <= CGB_C) cc += 2
        }
        // Background counting glitches.
        if (divisor > 1) {
            if (!noiseCounterActive && nAlignment and 3 == 0) cc += 4
        } else if (wasBackgroundCounting && !isActive[NOISE] && nAlignment and 3 == 0) {
            if (divisor == 0) { if (wasStartedWithDacDisabled) cc += 28 } else cc -= 4
        }
        if (divisor == 0 && model <= CGB_C && wasBackgroundCounting && !isActive[NOISE] && doubleSpeed) cc--
        if (div1Glitch) cc -= 4
        nCounterCountdown = cc and 0xFF

        lfsr = if (divisor == 0 && isActive[NOISE] && nAlignment and 3 == 3) 0x0055 else 0
        if (instantStep) stepLfsr(0)
    }

    /** NR43 writes glitch the LFSR, differently per revision: the deterministic variants SameBoy emulates. */
    private fun nr43Write(new: Int) {
        val oldNarrow = narrow
        narrow = new and 8 != 0
        val old = r(NR43)
        io[NR43 - 0x10] = new
        if ((old and 0xF0) == (new and 0xF0)) return

        var effectiveCounter = nCounter
        if (model <= CGB_C && nCountdownReloaded) effectiveCounter = effectiveCounter or ((effectiveCounter - 1) and 0x3FFF)
        val oldBit = (effectiveCounter shr (old shr 4)) and 1 != 0
        val glitchValue = (old and 0x7F) or (new and 0x80)
        val glitchBit = (effectiveCounter shr (glitchValue shr 4)) and 1 != 0
        val newBit = (effectiveCounter shr (new shr 4)) and 1 != 0
        val forceGlitch = false

        if (!cgb && oldBit && !glitchBit) noiseFeedbackLatch = lfsrFeedback()

        if ((oldBit == newBit && newBit != glitchBit) || forceGlitch) {
            if (newBit) {
                // Category 1 (CGB-E; the CGB-D map isn't needed: no emulated model has it).
                if (model >= CGB_E) {
                    if (new and 0x80 == 0) stepLfsr(0)
                    else {
                        val t1 = (old shr 4) and 7; val t2 = (new shr 4) and 7
                        if ((t1 xor 7) + t2 > 7 || ((t1 xor 7) and t2) != 0) {
                            // Bit 8 copied to bit 7.
                            lfsr = (lfsr and 0x80.inv()) or ((lfsr shr 1) and 0x80)
                            if ((t1 == 0 || t1 == 4) && t2 == 3) { lfsr = lfsr and ((lfsr shr 1) or 0x545); updateLfsr(0) }
                            else if (t1 == 2 && t2 == 3) {
                                var mask = 0x555
                                if (lfsr and 0xC == 0xC) mask = mask or 8
                                if (lfsr and 0xC00 == 0xC00) mask = mask or 0x800
                                lfsr = lfsr and ((lfsr shr 1) or mask); updateLfsr(0)
                            }
                            if (!narrow && oldNarrow && lfsrSteppedInNarrow) lfsr = if (lfsrBit7BeforeStep) lfsr or 0x40 else lfsr and 0x40.inv()
                            lfsr = lfsr or (if (narrow) 0x4040 else 0x4000)
                            lfsrSteppedInNarrow = narrow
                        }
                    }
                }
            } else {
                // Category 2.
                if (model >= CGB_E) {
                    val glitch = if (new and 0x80 != 0) CAT2_MAP[((old and 0x70) shr 1) or ((new and 0x70) shr 4)] else 0
                    when (glitch) {
                        1, 6 -> {
                            stepLfsr(0)
                            if (glitch == 6) {
                                if ((narrow && (lfsr and 0x71) == 0x20) || (lfsr and 0x71) == 0x61) lfsr = lfsr and 0x20.inv()
                                if ((lfsr and 0x7001) == 0x2000 || (lfsr and 0x7001) == 0x6001) lfsr = lfsr and 0x2000.inv()
                            }
                            if (lfsr and 3 == 2) lfsr = lfsr and 2.inv()
                        }
                        2 -> { val prev = lfsr; stepLfsr(0); lfsr = lfsr and (prev or 1) }
                        5, 3 -> {
                            if (glitch == 5) {
                                if (lfsr and 3 == 2) lfsr = lfsr and (if (narrow) 0x4040 else 0x4000).inv()
                                if (lfsr and 0x19 == 8) lfsr = lfsr and 8.inv()
                            }
                            lfsr = (lfsr and 1.inv()) or ((lfsr shr 1) and 1)
                            updateLfsr(0)
                            lfsrSteppedInNarrow = narrow
                        }
                        4 -> { val prev = lfsr; stepLfsr(0); lfsr = lfsr and (prev or (if (narrow) 0x2022 else 0x2002).inv()) }
                        else -> stepLfsr(0)
                    }
                } else clockLfsr(0)
            }
        } else if (!oldBit && newBit) {
            if (model <= CGB_C) {
                val previousNarrow = narrow
                narrow = true
                clockLfsr(0)
                narrow = previousNarrow
                if ((new and 0xF0) <= 0x20 && glitchBit && effectiveCounter and 8 == 0) {
                    stepLfsr(0)
                    lfsr = lfsr and (if (narrow) 0x4040 else 0x4000).inv()
                    lfsr = lfsr or ((lfsr and (if (narrow) 0x2020 else 0x2000)) shl 1)
                }
            } else stepLfsr(0)
        } else if (model <= CGB_C) {
            if ((new and 0xF0) <= 0x20 && !glitchBit && !newBit && !oldBit && effectiveCounter and 8 != 0) stepLfsr(0)
        }
        lfsr = lfsr and 0xFFFF
        if (!cgb && glitchBit && !newBit) noiseFeedbackLatch = lfsrFeedback()
    }

    fun write(reg: Int, valueIn: Int) {
        var value = valueIn and 0xFF
        run(true)
        if (!globalEnable && reg != NR52 && reg < 0x30 && (cgb || (reg != NR11 && reg != NR21 && reg != NR31 && reg != NR41))) return

        var rg = reg
        if (rg in 0x30..0x3F && isActive[WAVE]) {
            if (!cgb && !wJustRead) return
            rg = 0x30 + wIndex / 2
        }

        var reconnectDac = false
        if (!cgb && (rg == NR12 || rg == NR22 || rg == NR30 || rg == NR42)) {
            reconnectDac = true
            for (i in 0 until 4) reconnectDac = reconnectDac && !dacEnabled(i)
        }

        when (rg) {
            NR50, NR51 -> {
                io[rg - 0x10] = value
                // These change the output of all four channels: re-put each one's current sample.
                for (i in 3 downTo 0) updateSampleInternal(i, samples[i], 0, true)
            }
            NR52 -> {
                val oldLengths = intArrayOf(sqPulseLength[0], sqPulseLength[1], wPulseLength, nPulseLength)
                if (value and 0x80 != 0 && !globalEnable) { apuInit(); globalEnable = true }
                else if (value and 0x80 == 0 && globalEnable) {
                    for (i in 3 downTo 0) updateSample(i, 0, 0)
                    resetState()
                    for (i in 0 until 0x20) io[i] = 0
                    globalEnable = false
                }
                if (!cgb && value and 0x80 != 0) {
                    sqPulseLength[0] = oldLengths[0]; sqPulseLength[1] = oldLengths[1]; wPulseLength = oldLengths[2]; nPulseLength = oldLengths[3]
                }
            }
            NR10 -> {
                if (sweepCalcCountdown != 0 || sweepReloadTimer != 0) nr10WriteGlitch(value)
                var oldNegate = r(NR10) and 8 != 0
                io[NR10 - 0x10] = value
                if (model <= CGB_C) oldNegate = true
                if (shadowSweep + ch1CompletedAddend + (if (oldNegate) 1 else 0) > 0x7FF && value and 8 == 0) {
                    isActive[SQUARE1] = false; updateSample(SQUARE1, 0, 0)
                }
                triggerSweepCalculation()
            }
            NR11, NR21 -> {
                val index = if (rg == NR21) SQUARE2 else SQUARE1
                sqPulseLength[index] = 0x40 - (value and 0x3F)
                if (!globalEnable) value = value and 0x3F
            }
            NR12, NR22 -> {
                val index = if (rg == NR22) SQUARE2 else SQUARE1
                if (value and 0xF8 == 0) {
                    // This turns the DAC off.
                    io[rg - 0x10] = value
                    isActive[index] = false
                    squareClockActive[index] = false
                    updateSample(index, 0, 0)
                } else if (isActive[index]) {
                    nrx2Glitch(index, value, r(rg))
                    updateSquareSample(index, 0)
                }
            }
            NR13, NR23 -> {
                val index = if (rg == NR23) SQUARE2 else SQUARE1
                sqLength[index] = (sqLength[index] and 0xFF.inv()) or value
                if (sqJustReloaded[index]) sqCountdown[index] = ((sqLength[index] xor 0x7FF) * 2 + 1) and 0xFFFF
            }
            NR14, NR24 -> writeNrx4(rg, value)
            NR30 -> {
                wEnable = value and 0x80 != 0
                if (!wEnable) {
                    wPulsed = false
                    if (isActive[WAVE]) {
                        if (wCountdown == 0 && model <= CGB_E) wByte = io[0x20 + (pc() and 0xF)]
                        else if (wJustRead && model <= CGB_C) wByte = io[0x20 + (NR30 and 0xF)]
                    }
                    isActive[WAVE] = false
                    updateSample(WAVE, 0, 0)
                }
            }
            NR31 -> wPulseLength = 0x100 - value
            NR32 -> {
                wShift = intArrayOf(4, 0, 1, 2)[(value shr 5) and 3]
                if (isActive[WAVE]) updateWaveSample(0)
            }
            NR33 -> {
                wLength = (wLength and 0xFF.inv()) or value
                if (wBugged == 1) wCountdown = wLength xor 0x7FF
            }
            NR34 -> writeNr34(value)
            NR41 -> nPulseLength = 0x40 - (value and 0x3F)
            NR42 -> {
                if (value and 0xF8 == 0) {
                    // This turns the DAC off.
                    if (isActive[NOISE] && r(NR43) and 7 != 0) {
                        if (nCounterCountdown <= 2) nCounter++
                        noiseBackgroundCounterActive = false
                    }
                    // The DMG keeps its phase but stops counting, even after length ran out.
                    if (!cgb) noiseBackgroundCounterActive = false
                    io[rg - 0x10] = value
                    isActive[NOISE] = false
                    updateSample(NOISE, 0, 0)
                    noiseCounterActive = false
                } else if (isActive[NOISE]) {
                    nrx2Glitch(2, value, r(rg))
                    updateSample(NOISE, if (nLfsrSample) volume[2] else 0, 0)
                }
            }
            NR43 -> {
                if (nCountdownReloaded) {
                    var divisor = (value and 7) shl 2
                    if (divisor == 0) divisor = 2
                    nCounterCountdown = divisor + (if (divisor == 2) 0 else (if (model > CGB_C) intArrayOf(2, 1, 0, 3) else intArrayOf(2, 1, 4, 3))[nAlignment and 3])
                }
                if (model <= CGB_C) {
                    if (nCountdownReloaded) {
                        val oldBit = (nCounter shr (r(NR43) shr 4)) and 1 != 0
                        val glitchBit = (nCounter shr 7) and 1 != 0
                        val newBit = (nCounter shr (value shr 4)) and 1 != 0
                        if (!oldBit && newBit && glitchBit) {
                            val previous = (nCounter - 1) and 0x3FFF
                            val oB = (previous shr (r(NR43) shr 4)) and 1 != 0
                            val gB = (previous shr 7) and 1 != 0
                            val nB = (previous shr (value shr 4)) and 1 != 0
                            if (oB && !nB && gB) stepLfsr(0)
                        }
                    }
                    nr43Write(0xFF)
                }
                nr43Write(value)
            }
            NR44 -> {
                if (value and 0x80 != 0) {
                    envLocked[2] = false; envClock[2] = false
                    if (!cgb && nAlignment and 3 != 0) nDmgDelayedStart = 6
                    else {
                        lfsr = 0
                        prepareNoiseStart()
                        volume[2] = r(NR42) shr 4
                        nLfsrSample = false
                        volCountdown[2] = r(NR42) and 7
                        nDidStepCounter = nAlignment and 3 == 2
                        if (r(NR42) and 0xF8 != 0) { isActive[NOISE] = true; updateSample(NOISE, 0, 0) }
                        if (nPulseLength == 0) { nPulseLength = 0x40; nLengthEnabled = false }
                    }
                }
                // APU glitch: enabling length while the divider's low bit is 1 ticks it once.
                if (value and 0x40 != 0 && !nLengthEnabled && divDivider and 1 != 0 && nPulseLength != 0) {
                    nPulseLength--
                    if (nPulseLength == 0) {
                        if (value and 0x80 != 0) nPulseLength = 0x3F else { isActive[NOISE] = false; updateSample(NOISE, 0, 0) }
                    }
                }
                nLengthEnabled = value and 0x40 != 0
            }
        }
        if (rg in 0x10..0x3F) io[rg - 0x10] = value
        if (reconnectDac) {
            // The full DAC level goes back on the held capacitor at once.
            for (i in 0 until 4) if (dacEnabled(i)) dacDischarge[i] = 1.0
        }
    }

    private fun writeNrx4(rg: Int, value: Int) {
        val index = if (rg == NR24) SQUARE2 else SQUARE1
        val nrx2 = if (index == SQUARE1) NR12 else NR22
        val wasActive = isActive[index]
        // A length going from >= $700 to < $700 just before it's used: SameBoy steps the sample back (write timing).
        if (value and 0x80 == 0 && isActive[index] && (r(rg) and 7) == 7 && (value and 7) != 7) {
            if (model == CGB_E || model == CGB_D || sqCountdown[index] and 1 != 0) {
                if (sqDidTick[index] && sqCountdown[index] shr 1 == (sqLength[index] xor 0x7FF)) {
                    sqIndex[index] = (sqIndex[index] - 1) and 7
                    sqSuppressed[index] = false
                }
            }
        }
        val oldSampleLength = sqLength[index]
        sqLength[index] = (sqLength[index] and 0xFF) or ((value and 7) shl 8)
        if (sqJustReloaded[index]) sqCountdown[index] = ((sqLength[index] xor 0x7FF) * 2 + 1) and 0xFFFF
        if (value and 0x80 != 0) {
            squareClockActive[index] = r(nrx2) and 0xF8 != 0
            // The sample index stays when channels 1 and 2 restart: only turning the APU off resets it.
            envLocked[index] = false; envClock[index] = false
            sqDidTick[index] = false
            var forceUnsuppressed = false
            if (!isActive[index]) {
                if (model == CGB_E || model == CGB_D) {
                    if (value and 4 == 0 && (((sqCountdown[index] - sqDelay[index]) / 2) and 0x400) == 0) {
                        sqIndex[index] = (sqIndex[index] + 1) and 7
                        forceUnsuppressed = true
                    }
                }
                sqDelay[index] = (6 + lfDiv * (if (model < CGB_D && doubleSpeed) 1 else -1)) and 0xFF
                sqCountdown[index] = ((sqLength[index] xor 0x7FF) * 2 + sqDelay[index]) and 0xFFFF
            } else {
                var extraDelay = 0
                if (model == CGB_E || model == CGB_D) {
                    if (!sqJustReloaded[index] && value and 4 == 0 && (((sqCountdown[index] - 1 - sqDelay[index]) / 2) and 0x400) == 0) {
                        sqIndex[index] = (sqIndex[index] + 1) and 7
                        sqSuppressed[index] = false
                    } else if (sqLength[index] == 0x7FF && oldSampleLength != 0x7FF && sqSuppressed[index]) extraDelay += 2
                }
                // Already playing, the sound starts 2 ticks earlier.
                sqDelay[index] = (4 - lfDiv + extraDelay) and 0xFF
                sqCountdown[index] = ((sqLength[index] xor 0x7FF) * 2 + sqDelay[index]) and 0xFFFF
            }
            volume[index] = r(nrx2) shr 4
            // The restart's volume change is heard at once (on the sound already playing).
            if (isActive[index]) updateSquareSample(index, 0)
            volCountdown[index] = r(nrx2) and 7
            if (r(nrx2) and 0xF8 != 0 && !isActive[index]) {
                isActive[index] = true
                updateSample(index, 0, 0)
                sqSuppressed[index] = !forceUnsuppressed
            }
            if (sqPulseLength[index] == 0) { sqPulseLength[index] = 0x40; sqLengthEnabled[index] = false }

            if (index == SQUARE1) {
                sweepInstantDone = false
                shadowSweep = 0
                ch1CompletedAddend = 0
                if (r(NR10) and 7 != 0) {
                    // APU bug: with a shift, the overflow check also happens on trigger.
                    sweepCalcCountdown = r(NR10) and 7
                    sweepReloadTimer = if ((lfDiv xor (if (doubleSpeed) 0 else 1)) != 0 && model <= CGB_C) 3 else 2
                    unshiftedSweep = false
                    if (!wasActive) sweepReloadTimer++
                    sweepAddend = sqLength[0] shr (r(NR10) and 7)
                } else sweepAddend = 0
                ch1RestartHold = 2 - lfDiv + (if (cgb && model != CGB_D) 2 else 0)
                sweepCountdown = ((r(NR10) shr 4) and 7) xor 7
            }
        }
        // APU glitch: enabling length while the divider's low bit is 1 ticks it once.
        if ((value and 0x40 != 0 || (cgb && model <= CGB_B)) && !sqLengthEnabled[index] && divDivider and 1 != 0 && sqPulseLength[index] != 0) {
            sqPulseLength[index]--
            if (sqPulseLength[index] == 0) {
                if (value and 0x80 != 0) sqPulseLength[index] = 0x3F else { isActive[index] = false; updateSample(index, 0, 0) }
            }
        }
        sqLengthEnabled[index] = value and 0x40 != 0
    }

    private fun writeNr34(value: Int) {
        wLength = (wLength and 0xFF) or ((value and 7) shl 8)
        if (value and 0x80 != 0) {
            wPulsed = true
            // DMG bug: retriggering 1 cycle before the APU reads wave RAM corrupts it.
            if (!cgb && isActive[WAVE] && wCountdown == 0) {
                val offset = ((wIndex + 1) shr 1) and 0xF
                if (offset < 4) io[0x20] = io[0x20 + offset]
                else {
                    val a = io[0x20]; val b = io[0x20 + (offset and 3.inv())]; val c = io[0x20 + offset]
                    io[0x20 + (offset and 3.inv())] = (a and b) or (a and c) or (b and c)
                    for (k in 0 until 4) io[0x20 + k] = io[0x20 + (offset and 3.inv()) + k]
                }
            }
            wIndex = 0
            if (isActive[WAVE] && wCountdown == 0) wByte = io[0x20]
            if (wEnable) { isActive[WAVE] = true; updateSample(WAVE, (wByte shr 4) shr wShift, 0) }
            wCountdown = (wLength xor 0x7FF) + 3
            if (wPulseLength == 0) { wPulseLength = 0x100; wLengthEnabled = false }
            // The sample doesn't change yet (checked on hardware).
        }
        if ((value and 0x40 != 0 || (cgb && model <= CGB_B)) && !wLengthEnabled && divDivider and 1 != 0 && wPulseLength != 0) {
            wPulseLength--
            if (wPulseLength == 0) {
                if (value and 0x80 != 0) wPulseLength = 0xFF else { isActive[WAVE] = false; updateSample(WAVE, 0, 0) }
            }
        }
        wLengthEnabled = value and 0x40 != 0
    }

    companion object {
        private const val CLOCK = 0x400000
        private const val DMG_B = 0x002
        private const val CGB_0 = 0x200
        private const val CGB_B = 0x202
        private const val CGB_C = 0x203
        private const val CGB_D = 0x204
        private const val CGB_E = 0x205
        private const val SQUARE1 = 0; private const val SQUARE2 = 1; private const val WAVE = 2; private const val NOISE = 3
        private const val NR10 = 0x10; private const val NR11 = 0x11; private const val NR12 = 0x12; private const val NR13 = 0x13; private const val NR14 = 0x14
        private const val NR21 = 0x16; private const val NR22 = 0x17; private const val NR23 = 0x18; private const val NR24 = 0x19
        private const val NR30 = 0x1A; private const val NR31 = 0x1B; private const val NR32 = 0x1C; private const val NR33 = 0x1D; private const val NR34 = 0x1E
        private const val NR41 = 0x20; private const val NR42 = 0x21; private const val NR43 = 0x22; private const val NR44 = 0x23
        private const val NR50 = 0x24; private const val NR51 = 0x25; private const val NR52 = 0x26
        private const val SKIP_INACTIVE = 0; private const val SKIP_SKIPPED = 1; private const val SKIP_SKIP = 2
        private const val BL_WIDTH = 64
        private const val BL_PHASES = 256
        private const val BL_ONE = 0x10000L
        private const val QUICK_COUNT = 64
        private const val DAC_DECAY_SPEED = 20000
        private const val DAC_ATTACK_SPEED = 20000
        private const val MAX_CH_AMP = 0xFF0
        private const val CH_STEP = MAX_CH_AMP / 0xF / 8
        /** SameBoy's output is at most about half scale: brought up to where GBCam's sound was (and the hum is set for). */
        private const val GAIN = 1.5
        private val DUTIES = intArrayOf(0, 0, 0, 0, 0, 0, 0, 1, 1, 0, 0, 0, 0, 0, 0, 1, 1, 0, 0, 0, 0, 1, 1, 1, 0, 1, 1, 1, 1, 1, 1, 0)
        private val READ_MASK = intArrayOf(0x80, 0x3F, 0x00, 0xFF, 0xBF, 0xFF, 0x3F, 0x00, 0xFF, 0xBF, 0x7F, 0xFF, 0x9F, 0xFF, 0xBF,
            0xFF, 0xFF, 0x00, 0x00, 0xBF, 0x00, 0x00, 0x70, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF)
        /** NR43 category 2 glitches on a CGB-E, by old and new shift (octal positions as in SameBoy). */
        private val CAT2_MAP = IntArray(64).also { m ->
            fun s(o: Int, v: Int) { m[o] = v }
            s(0x02, 4); s(0x03, 2); s(0x04, 2); s(0x05, 2)
            s(0x0A, 2); s(0x0B, 4); s(0x0C, 2); s(0x0D, 2)
            s(0x10, 1); s(0x11, 2); s(0x13, 1); s(0x14, 5); s(0x15, 3)
            s(0x1C, 2); s(0x1D, 2)
            s(0x21, 2); s(0x22, 2); s(0x23, 2)
            s(0x28, 6); s(0x2A, 2); s(0x2B, 2)
        }
        private fun smooth(x: Double) = 3 * x * x - 2 * x * x * x

        /** Band-limited steps (after blargg's bl-synth): a Blackman-windowed sinc, per phase, summing to 1. */
        private val STEPS: Array<IntArray> by lazy {
            val masterSize = BL_WIDTH * BL_PHASES
            val master = DoubleArray(masterSize)
            val toAngle = Math.PI / BL_PHASES * (15.0 / 16.0)
            var sum = 0.0
            for (i in 0 until masterSize) {
                val a0 = 7938 / 18608.0; val a1 = 9240 / 18608.0; val a2 = 1430 / 18608.0
                val windowAngle = (2.0 * Math.PI * i) / masterSize
                val window = a0 - a1 * cos(windowAngle) + a2 * cos(2 * windowAngle)
                val angle = (i - masterSize / 2) * toAngle
                master[i] = (if (angle == 0.0) 1.0 else sin(angle) / angle) * window
                sum += master[i]
            }
            for (i in 0 until masterSize) master[i] /= sum
            Array(BL_PHASES) { phase ->
                var error = BL_ONE.toInt()
                val row = IntArray(BL_WIDTH)
                for (i in 0 until BL_WIDTH) {
                    var s = 0.0
                    for (j in 0 until BL_PHASES) { val index = i * BL_PHASES - phase + j; if (index >= 0) s += master[index] }
                    val cur = (s * BL_ONE).toInt()
                    error -= cur; row[i] = cur
                }
                row[BL_WIDTH / 2] += error
                row
            }
        }

        /** 16-bit stereo PCM as a WAV file. */
        fun wav(pcm: ShortArray, rate: Int): ByteArray {
            val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
                .putInt(rate).putInt(rate * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
            pcm.forEach { b.putShort(it) }
            return b.array()
        }
    }
}
