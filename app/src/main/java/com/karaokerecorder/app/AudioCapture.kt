package com.karaokerecorder.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

internal enum class CaptureAction { SAVE, DISCARD, RETAKE }

internal data class AudioLevels(
    val leftDb: Int = -60,
    val rightDb: Int = -60,
    val peakDb: Int = -60,
    val clippedBlocks: Int = 0,
    val gainDb: Float = 0f,
)

internal data class CapturedAudio(val durationMs: Long, val settings: AudioSettings)

internal class AudioCapture(
    val file: File,
    private val type: RecordingType,
    private val gainMode: GainMode,
    initialGainDb: Int,
) {
    @Volatile var action: CaptureAction? = null
    @Volatile var gainDb = initialGainDb
    private val meter = MutableStateFlow(AudioLevels())
    val levels = meter.asStateFlow()

    private val channelCount = if (type.channels == AudioChannels.STEREO) 2 else 1
    private val sampleRate = 48_000
    private val bytesPerFrame = channelCount * Short.SIZE_BYTES
    private var frameCount = 0L
    private var firstOutputUs: Long? = null
    private var outputTrack = -1
    private var wroteSample = false

    @SuppressLint("MissingPermission") // MainActivity requests RECORD_AUDIO before starting CaptureService.
    suspend fun record(onStarted: suspend () -> Unit): CapturedAudio? = withContext(Dispatchers.IO) {
        val channelMask = if (channelCount == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0) { "${type.channels.label} 48 kHzのマイク入力を利用できません" }
        val mic = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate, channelMask,
            AudioFormat.ENCODING_PCM_16BIT, max(minBuffer * 2, bytesPerFrame * 4096),
        )
        try {
            check(mic.state == AudioRecord.STATE_INITIALIZED && mic.channelCount == channelCount) {
                "${type.channels.label}のマイク入力を開始できません"
            }
            encode(mic, onStarted)
        } finally {
            mic.release()
        }
    }

    private suspend fun encode(mic: AudioRecord, onStarted: suspend () -> Unit): CapturedAudio? {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, type.channels.bitrateKbps * 1000)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                mic.startRecording()
                check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "マイクを開始できません" }
                onStarted()
                val signal = GainProcessor(channelCount, gainMode)
                val samples = ShortArray(1024 * channelCount)
                val info = MediaCodec.BufferInfo()
                while (action == null) {
                    coroutineContext.ensureActive()
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val input = requireNotNull(codec.getInputBuffer(index))
                        val capacity = minOf(samples.size, input.capacity() / bytesPerFrame * channelCount)
                        val count = mic.read(samples, 0, capacity)
                        check(count > 0 && count % channelCount == 0) { "マイク入力が中断されました（$count）" }
                        meter.value = signal.process(samples, count, gainDb)
                        input.clear()
                        input.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples, 0, count)
                        codec.queueInputBuffer(index, 0, count * Short.SIZE_BYTES, ptsUs(), 0)
                        frameCount += count / channelCount
                    }
                    drain(codec, muxer, info)
                }
                mic.stop()
                if (action != CaptureAction.SAVE) return null
                check(frameCount > 0) { "録音が短すぎます。もう一度録音してください" }
                finish(codec, muxer, info)
                check(wroteSample) { "録音の音声データがありません" }
                muxer.stop()
                return CapturedAudio(
                    frameCount * 1000 / sampleRate,
                    AudioSettings(type.channels, gainMode, sampleRate, type.channels.bitrateKbps, meter.value.gainDb),
                )
            } finally {
                if (action == CaptureAction.DISCARD || action == CaptureAction.RETAKE) {
                    runCatching { muxer.release() }
                } else {
                    muxer.release()
                }
            }
        } finally {
            codec.release()
        }
    }

    private fun ptsUs() = frameCount * 1_000_000L / sampleRate

    private suspend fun finish(codec: MediaCodec, muxer: MediaMuxer, info: MediaCodec.BufferInfo) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 5_000
        while (true) {
            coroutineContext.ensureActive()
            check(android.os.SystemClock.elapsedRealtime() < deadline) { "音声の確定がタイムアウトしました" }
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) {
                codec.queueInputBuffer(index, 0, 0, ptsUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                break
            }
            drain(codec, muxer, info)
        }
        while (!drain(codec, muxer, info, 10_000)) {
            coroutineContext.ensureActive()
            check(android.os.SystemClock.elapsedRealtime() < deadline) { "音声の確定がタイムアウトしました" }
        }
    }

    private fun drain(codec: MediaCodec, muxer: MediaMuxer, info: MediaCodec.BufferInfo, waitUs: Long = 0): Boolean {
        while (true) {
            when (val index = codec.dequeueOutputBuffer(info, waitUs)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    outputTrack = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                }
                else -> if (index >= 0) {
                    val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val base = firstOutputUs ?: info.presentationTimeUs.also { firstOutputUs = it }
                        info.presentationTimeUs -= base
                        muxer.writeSampleData(outputTrack, requireNotNull(codec.getOutputBuffer(index)), info)
                        wroteSample = true
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (end) return true
                }
            }
        }
    }
}

private class GainProcessor(private val channels: Int, private val mode: GainMode) {
    private var automaticGain = 1f
    private var heldPeak = 0
    private var clippedBlocks = 0

    fun process(samples: ShortArray, count: Int, gainDb: Int): AudioLevels {
        var inputPeak = 0
        var squareSum = 0.0
        for (index in 0 until count) {
            val sample = samples[index].toInt()
            inputPeak = max(inputPeak, abs(sample))
            squareSum += sample.toDouble() * sample
        }
        if (inputPeak >= 32760) clippedBlocks++
        val seconds = count.toFloat() / (channels * 48_000)
        val rms = kotlin.math.sqrt(squareSum / count).toFloat() / 32768
        if (mode == GainMode.AUTO && rms > 0.005f) {
            val target = (0.125f / rms).coerceIn(0.25f, 4f)
            val timeConstant = if (target < automaticGain) 1f else 5f
            automaticGain += (target - automaticGain) * (1f - exp(-seconds / timeConstant))
        }
        val gain = automaticGain * 10f.pow(gainDb / 20f)
        val blockGain = if (mode == GainMode.AUTO && inputPeak > 0) minOf(gain, 31_000f / inputPeak) else gain
        var left = 0
        var right = 0
        var clippedOutput = false
        for (index in 0 until count) {
            val scaled = (samples[index] * blockGain).roundToInt()
            if (scaled !in -32768..32767) clippedOutput = true
            val sample = scaled.coerceIn(-32768, 32767)
            samples[index] = sample.toShort()
            if (index % channels == 0) left = max(left, abs(sample)) else right = max(right, abs(sample))
        }
        if (clippedOutput && inputPeak < 32760) clippedBlocks++
        heldPeak = max(heldPeak, max(left, right))
        return AudioLevels(db(left), db(right), db(heldPeak), clippedBlocks, 20 * log10(blockGain))
    }

    private fun db(peak: Int) = if (peak == 0) -60 else (20 * log10(peak / 32768f)).roundToInt().coerceAtLeast(-60)
}
