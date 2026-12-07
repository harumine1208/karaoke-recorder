package com.karaokerecorder.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val gainProcessor = PlaybackGainProcessor(::reportGainFallback)
    private val prefs by lazy { getSharedPreferences("recorder", MODE_PRIVATE) }
    private val gainListener = SharedPreferences.OnSharedPreferenceChangeListener { preferences, key ->
        if (key == PLAYBACK_GAIN_PREF) session?.player?.let(::applyGain)
    }

    override fun onCreate() {
        super.onCreate()
        prefs.registerOnSharedPreferenceChangeListener(gainListener)
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                val sink = DefaultAudioSink.Builder(context)
                    // Keep Media3's PCM16 conversion in the pipeline before the gain processor.
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(gainProcessor))
                    .build()
                return object : ForwardingAudioSink(sink) {
                    override fun configure(format: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
                        gainFallback.value = null
                        super.configure(format, specifiedBufferSize, outputChannels)
                        if (format.sampleMimeType != MimeTypes.AUDIO_RAW) {
                            reportGainFallback(PlaybackGainFallback.DIRECT_OUTPUT, "Direct audio output: $format", null)
                        }
                    }
                }
            }
        }
        val player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        applyGain(player)
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Log.e(TAG, "Playback failed (${error.errorCodeName})", error)
            }
        })
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player).setSessionActivity(open).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    private fun applyGain(player: Player) {
        val db = prefs.readPlaybackGainDb()
        gainProcessor.setGainDb(db)
        player.volume = if (db == PLAYBACK_MUTE) 0f else amplitude(db.coerceAtMost(0))
    }

    private fun reportGainFallback(reason: PlaybackGainFallback, detail: String, error: Throwable?) {
        Log.w(TAG, detail, error)
        gainFallback.value = reason
    }

    override fun onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(gainListener)
        session?.let {
            it.player.release()
            it.release()
        }
        session = null
        gainFallback.value = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "RecorderPlayback"
        private val gainFallback = MutableStateFlow<PlaybackGainFallback?>(null)
        val playbackGainFallback = gainFallback.asStateFlow()
    }
}
