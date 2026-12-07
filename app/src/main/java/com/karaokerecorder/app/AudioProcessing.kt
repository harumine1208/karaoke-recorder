package com.karaokerecorder.app

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal const val PCM_FULL_SCALE = 32768f
internal const val DEFAULT_MANUAL_GAIN_DB = -12
internal val automaticGainRange = -36..24
internal val manualGainRange = -48..6
internal val automaticTargetRange = -42..-20
internal val limiterCeilingRange = -24..-3
internal val limiterKneeRange = 1..12
internal const val PLAYBACK_MUTE = -61
internal val playbackGainRange = PLAYBACK_MUTE..18

internal fun amplitude(db: Int) = 10f.pow(db / 20f)

internal data class CaptureDynamics(
    val targetDbfs: Int = -26,
    val ceilingDbfs: Int = -12,
    val kneeDb: Int = 6,
)

internal data class CaptureGainStats(
    val startGainDb: Int,
    val endGainDb: Int,
    val dynamics: CaptureDynamics,
    val takeGainDb: Float?,
    val limitedBlocks: Int,
    val clippedInputBlocks: Int,
)

internal data class AudioLevels(
    val leftDb: Int = -60,
    val rightDb: Int = -60,
    val peakDb: Int = -60,
    val clippedBlocks: Int = 0,
    val limitedBlocks: Int = 0,
    val gainDb: Float? = null,
)

internal class SoftLimiter(ceilingDbfs: Int, kneeDb: Int) {
    internal val kneeStart = PCM_FULL_SCALE * amplitude(ceilingDbfs - kneeDb)
    private val width = PCM_FULL_SCALE * amplitude(ceilingDbfs) - kneeStart

    // Unity gain below the knee, continuous slope at the knee, and an asymptote at the ceiling.
    fun gainFor(peak: Float): Float {
        if (peak <= kneeStart) return 1f
        val excess = peak - kneeStart
        return (kneeStart + width * (excess / (width + excess))) / peak
    }
}

internal class CaptureGainProcessor(
    private val channels: Int,
    private val sampleRate: Int,
    private val mode: GainMode,
    private val dynamics: CaptureDynamics,
    private val startGainDb: Int,
) {
    private val targetRms = amplitude(dynamics.targetDbfs).toDouble() * PCM_FULL_SCALE
    private val limiter = SoftLimiter(dynamics.ceilingDbfs, dynamics.kneeDb)
    private var automaticGain = amplitude(-12)
    private var heldPeak = 0
    private var clippedBlocks = 0
    private var limitedBlocks = 0
    private var totalInputEnergy = 0.0
    private var totalOutputEnergy = 0.0
    private var lastGainDb = startGainDb
    var lastAppliedDb: Float? = null
        private set

    fun process(samples: ShortArray, count: Int, gainDb: Int): AudioLevels {
        var inputPeak = 0
        var inputEnergy = 0.0
        for (index in 0 until count) {
            val sample = samples[index].toInt()
            inputPeak = maxOf(inputPeak, abs(sample))
            inputEnergy += sample.toDouble() * sample
        }
        if (inputPeak >= 32760) clippedBlocks++

        val rms = sqrt(inputEnergy / count)
        if (mode == GainMode.AUTO && rms > PCM_FULL_SCALE * 0.005) {
            val target = minOf((targetRms / rms).toFloat(), limiter.kneeStart / inputPeak).coerceIn(0.0625f, 4f)
            val seconds = count.toFloat() / (channels * sampleRate)
            val timeConstant = if (target < automaticGain) 0.25f else 5f
            automaticGain += (target - automaticGain) * (1f - exp(-seconds / timeConstant))
        }
        val gain = amplitude(gainDb) * if (mode == GainMode.AUTO) automaticGain else 1f
        var leftPeak = 0
        var rightPeak = 0
        var outputEnergy = 0.0
        var limited = false
        for (index in 0 until count step channels) {
            val left = samples[index].toInt()
            val right = if (channels == 2) samples[index + 1].toInt() else 0
            val limitingGain = limiter.gainFor(maxOf(abs(left), abs(right)) * gain)
            if (limitingGain < 1f) limited = true
            val frameGain = gain * limitingGain
            val outputLeft = (left * frameGain).roundToInt()
            samples[index] = outputLeft.toShort()
            leftPeak = maxOf(leftPeak, abs(outputLeft))
            outputEnergy += outputLeft.toDouble() * outputLeft
            if (channels == 2) {
                val outputRight = (right * frameGain).roundToInt()
                samples[index + 1] = outputRight.toShort()
                rightPeak = maxOf(rightPeak, abs(outputRight))
                outputEnergy += outputRight.toDouble() * outputRight
            }
        }
        if (limited) limitedBlocks++
        heldPeak = maxOf(heldPeak, leftPeak, rightPeak)
        totalInputEnergy += inputEnergy
        totalOutputEnergy += outputEnergy
        lastGainDb = gainDb
        val appliedDb = energyGainDb(inputEnergy, outputEnergy)
        if (appliedDb != null) lastAppliedDb = appliedDb
        return AudioLevels(peakDb(leftPeak), peakDb(rightPeak), peakDb(heldPeak), clippedBlocks, limitedBlocks, appliedDb)
    }

    fun stats() = CaptureGainStats(
        startGainDb, lastGainDb, dynamics, energyGainDb(totalInputEnergy, totalOutputEnergy), limitedBlocks, clippedBlocks,
    )

    private fun energyGainDb(input: Double, output: Double): Float? =
        if (input > 0 && output > 0) (10 * log10(output / input)).toFloat() else null

    private fun peakDb(peak: Int) =
        if (peak == 0) -60 else (20 * log10(peak / PCM_FULL_SCALE)).roundToInt().coerceAtLeast(-60)
}
