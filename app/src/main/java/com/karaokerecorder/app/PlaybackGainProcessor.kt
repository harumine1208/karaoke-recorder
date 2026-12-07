package com.karaokerecorder.app

import android.content.SharedPreferences
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

internal const val PLAYBACK_GAIN_PREF = "playback_gain_db"

internal enum class PlaybackGainFallback(val message: String) {
    FORMAT("音声形式が非対応のため、ブースト／ピーク抑制なしで再生します"),
    DIRECT_OUTPUT("音声の直接出力中はブースト／ピーク抑制を使えないため、通常再生します"),
    PROCESSING("音声処理に失敗したため、ブースト／ピーク抑制なしで再生します"),
}

internal fun SharedPreferences.readPlaybackGainDb(): Int {
    val percent = getInt("playback_volume", 100).coerceIn(0, 100)
    val previousDb = if (percent == 0) PLAYBACK_MUTE else (20 * log10(percent / 100f)).roundToInt()
    return getInt(PLAYBACK_GAIN_PREF, previousDb).coerceIn(playbackGainRange)
}

@UnstableApi
internal class PlaybackGainProcessor(
    private val onFallback: (PlaybackGainFallback, String, Throwable?) -> Unit,
) : BaseAudioProcessor() {
    @Volatile private var requestedGain = 1f
    private var targetGain = 1f
    private var currentGain = 1f
    private var rampFrames = 0
    private var gainStep = 0f
    private var processingFailed = false
    private val limiter = SoftLimiter(ceilingDbfs = -1, kneeDb = 2)

    fun setGainDb(db: Int) {
        requestedGain = amplitude(db.coerceAtLeast(0))
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        processingFailed = false
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.bytesPerFrame <= 0) {
            onFallback(PlaybackGainFallback.FORMAT, "Unsupported decoded audio format: $inputAudioFormat", null)
            return AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    override fun onFlush() {
        targetGain = requestedGain
        currentGain = targetGain
        rampFrames = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val output = replaceOutputBuffer(inputBuffer.remaining())
        if (processingFailed) {
            output.put(inputBuffer)
        } else {
            val start = inputBuffer.position()
            try {
                process(inputBuffer, output)
            } catch (error: RuntimeException) {
                processingFailed = true
                onFallback(PlaybackGainFallback.PROCESSING, "Playback PCM processing failed: $inputAudioFormat", error)
                inputBuffer.position(start)
                output.clear()
                output.put(inputBuffer)
            }
        }
        output.flip()
    }

    private fun process(inputBuffer: ByteBuffer, output: ByteBuffer) {
        val requested = requestedGain
        if (targetGain != requested) {
            targetGain = requested
            rampFrames = (inputAudioFormat.sampleRate / 100).coerceAtLeast(1)
            gainStep = (targetGain - currentGain) / rampFrames
        }

        if (rampFrames == 0 && currentGain == 1f) {
            output.put(inputBuffer)
        } else {
            inputBuffer.order(ByteOrder.nativeOrder())
            val frameBytes = inputAudioFormat.bytesPerFrame
            require(inputBuffer.remaining() % frameBytes == 0) { "PCM buffer ends in a partial frame" }
            while (inputBuffer.hasRemaining()) {
                if (rampFrames > 0) {
                    rampFrames--
                    currentGain = if (rampFrames == 0) targetGain else currentGain + gainStep
                }
                var frameGain = currentGain
                if (frameGain > 1f) {
                    val end = inputBuffer.position() + frameBytes
                    var peak = 0
                    for (offset in inputBuffer.position() until end step Short.SIZE_BYTES) {
                        peak = maxOf(peak, abs(inputBuffer.getShort(offset).toInt()))
                    }
                    frameGain *= limiter.gainFor(peak * frameGain)
                }
                repeat(inputAudioFormat.channelCount) {
                    output.putShort((inputBuffer.short * frameGain).roundToInt().toShort())
                }
            }
        }
    }
}
