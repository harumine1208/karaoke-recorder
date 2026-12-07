package com.karaokerecorder.app

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import java.time.OffsetDateTime
import java.util.UUID

internal enum class RecorderRotation { PORTRAIT, LANDSCAPE, REVERSE_PORTRAIT, REVERSE_LANDSCAPE }
internal enum class RecordingConfirmation { DISCARD, RETAKE }

internal data class RecordingDraft(
    val songId: String,
    val sessionId: String?,
    val type: RecordingType,
    val keyShift: Int,
    val recordedAt: OffsetDateTime = OffsetDateTime.now(),
    val startedAtMs: Long = SystemClock.elapsedRealtime(),
    val markers: List<Marker> = emptyList(),
) {
    fun elapsedMs() = SystemClock.elapsedRealtime() - startedAtMs
}

internal class RecorderViewModel : ViewModel() {
    var songs by mutableStateOf(DemoLibrary.songs)
        private set
    var recordings by mutableStateOf(DemoLibrary.recordings)
        private set
    var sessions by mutableStateOf(DemoLibrary.sessions)
        private set
    var currentSessionId by mutableStateOf<String?>(null)
        private set
    var useDemoEnvironment by mutableStateOf(true)
        private set
    var selectedSongId by mutableStateOf<String?>(null)
        private set
    var type by mutableStateOf(RecordingType.PRACTICE)
    var keyShift by mutableIntStateOf(0)
        private set
    var draft by mutableStateOf<RecordingDraft?>(null)
        private set
    var ratingRecordingId by mutableStateOf<String?>(null)
        private set
    var rotation by mutableStateOf(RecorderRotation.PORTRAIT)
        private set
    var locked by mutableStateOf(false)
        private set
    var confirmation by mutableStateOf<RecordingConfirmation?>(null)
        private set

    private val previousKeys = mutableMapOf<String, Int>()

    fun openSong(song: Song) {
        selectedSongId = song.id
        keyShift = previousKeys[song.id] ?: song.usualKeyShift ?: 0
    }

    fun closeSong() {
        selectedSongId = null
    }

    fun changeKey(semitones: Int) {
        val songId = selectedSongId ?: return
        keyShift += semitones
        previousKeys[songId] = keyShift
    }

    fun selectEnvironment(demo: Boolean) {
        if (useDemoEnvironment != demo) {
            useDemoEnvironment = demo
            currentSessionId = null
        }
    }

    fun start() {
        val songId = selectedSongId ?: return
        if (draft != null) return
        val now = OffsetDateTime.now()
        val existingSession = sessions.find { it.id == currentSessionId }
        val session = if (useDemoEnvironment) {
            existingSession ?: Session(
                id = UUID.randomUUID().toString(),
                startedAt = now,
                storeId = DemoLibrary.store.id,
                machineId = DemoLibrary.machine.id,
                micId = DemoLibrary.mic.id,
                room = "203",
            ).also {
                sessions = sessions + it
                currentSessionId = it.id
            }
        } else {
            null
        }
        draft = RecordingDraft(songId, session?.id, type, keyShift, recordedAt = now)
    }

    fun stop() {
        val active = draft ?: return
        if (locked || confirmation != null) return
        val previousTake = recordings
            .filter { it.songId == active.songId && it.type == active.type }
            .maxOfOrNull { it.takeNumber } ?: 0
        val recording = Recording(
            id = UUID.randomUUID().toString(),
            songId = active.songId,
            sessionId = active.sessionId,
            type = active.type,
            recordedAt = active.recordedAt,
            durationMs = active.elapsedMs(),
            markers = active.markers,
            keyShift = active.keyShift,
            takeNumber = previousTake + 1,
        )
        recordings = listOf(recording) + recordings
        draft = null
        if (recording.type == RecordingType.REC) openRating(recording.id)
    }

    fun ask(action: RecordingConfirmation) {
        if (draft != null && !locked) confirmation = action
    }

    fun dismissConfirmation() {
        confirmation = null
    }

    fun confirm() {
        val active = draft ?: return
        draft = when (confirmation) {
            RecordingConfirmation.DISCARD -> null
            RecordingConfirmation.RETAKE -> active.copy(
                recordedAt = OffsetDateTime.now(),
                startedAtMs = SystemClock.elapsedRealtime(),
                markers = emptyList(),
            )
            null -> return
        }
        confirmation = null
    }

    fun addMarker() {
        val active = draft ?: return
        if (locked || confirmation != null) return
        draft = active.copy(markers = active.markers + Marker(active.elapsedMs()))
    }

    fun rotate() {
        if (draft != null && !locked) {
            rotation = RecorderRotation.entries[(rotation.ordinal + 1) % RecorderRotation.entries.size]
        }
    }

    fun lock() {
        if (draft != null) locked = true
    }

    fun unlock() {
        locked = false
    }

    fun openRating(recordingId: String) {
        ratingRecordingId = recordingId
    }

    fun dismissRating() {
        ratingRecordingId = null
    }

    fun updateTake(recordingId: String, skill: Rating?, pitch: Rating?, markers: List<Marker>, purposes: Set<PracticePurpose>) {
        recordings = recordings.map {
            if (it.id == recordingId) it.copy(skillRating = skill, pitchRating = pitch, markers = markers, purposeTags = purposes) else it
        }
        dismissRating()
    }

    fun setBest(recordingId: String) {
        val recording = recordings.find { it.id == recordingId && it.type == RecordingType.REC } ?: return
        val song = songs.first { it.id == recording.songId }
        if (song.bestRecordingId == recordingId) return
        recordings = recordings.map {
            if (it.songId == song.id) it.copy(isBest = it.id == recordingId) else it
        }
        songs = songs.map {
            if (it.id == song.id) it.copy(
                bestRecordingId = recordingId,
                bestTakeHistory = it.bestTakeHistory + BestTakeChange(OffsetDateTime.now(), it.bestRecordingId, recordingId),
            ) else it
        }
    }

    fun setCompleteness(songId: String, rating: Rating?) {
        songs = songs.map {
            if (it.id == songId && it.completeness != rating) it.copy(
                completeness = rating,
                completenessHistory = it.completenessHistory + RatingChange(OffsetDateTime.now(), rating),
            ) else it
        }
    }

    fun environmentLabel(sessionId: String? = null, preview: Boolean = false): String {
        val session = sessions.find { it.id == sessionId }
        return when {
            session?.storeId == DemoLibrary.store.id || (preview && useDemoEnvironment) ->
                "${DemoLibrary.store.name} / ${DemoLibrary.machine.name}"
            else -> "環境未設定"
        }
    }

    fun micLabel(sessionId: String?) = if (sessions.any { it.id == sessionId && it.micId == DemoLibrary.mic.id }) {
        DemoLibrary.mic.name
    } else {
        "店のマイク（型番不明）"
    }
}
