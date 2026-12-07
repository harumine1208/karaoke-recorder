package com.karaokerecorder.app

import android.util.Log
import androidx.media3.common.PlaybackException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// The session and the activity run in the same process. Capture the exception before Media3
// sends it to the controller, where the original nested causes may no longer be available.
internal object PlaybackDiagnostics {
    private val details = MutableStateFlow<String?>(null)
    val failure = details.asStateFlow()

    fun report(stage: String, error: Throwable, preservePrevious: Boolean = false) {
        Log.e("RecorderPlayback", stage, error)
        val report = buildString {
            appendLine(stage)
            if (error is PlaybackException) appendLine(error.errorCodeName)
            append(generateSequence(error) { it.cause }.take(8).joinToString("\n"))
        }
        if (preservePrevious) details.compareAndSet(null, report) else details.value = report
    }

    fun clear() {
        details.value = null
    }
}
