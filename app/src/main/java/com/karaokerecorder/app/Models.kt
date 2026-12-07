package com.karaokerecorder.app

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.OffsetDateTime

enum class Rating(val value: Int) {
    ONE(1), TWO(2), THREE(3), FOUR(4), FIVE(5)
}

data class Difficulty(
    val overall: Rating? = null,
    val low: Rating? = null,
    val high: Rating? = null,
    val rhythm: Rating? = null,
    val pace: Rating? = null,
    val pitch: Rating? = null,
    val tension: Rating? = null,
)

// MIDI note numbers give a semitone scale with middle C at 60.
data class VocalRange(val highest: Int? = null, val lowest: Int? = null, val sourceNote: String = "") {
    fun highestAt(shift: Int) = highest?.plus(shift)
    fun lowestAt(shift: Int) = lowest?.plus(shift)
}

data class SpotifyTrack(
    val trackId: String,
    val url: String,
    val album: String? = null,
    val artworkUrl: String? = null,
)

data class BestTakeChange(val at: OffsetDateTime, val previousId: String?, val recordingId: String?)
data class RatingChange<T>(val at: OffsetDateTime, val value: T)

data class Song(
    val id: String,
    val artist: String,
    val title: String,
    val difficulty: Difficulty = Difficulty(),
    val completeness: Rating? = null,
    val generalAppeal: Rating? = null,
    val originalRange: VocalRange = VocalRange(),
    val usualKeyShift: Int? = null,
    val bestRecordingId: String? = null,
    val bestTakeHistory: List<BestTakeChange> = emptyList(),
    val completenessHistory: List<RatingChange<Rating?>> = emptyList(),
    val difficultyHistory: List<RatingChange<Difficulty>> = emptyList(),
    val spotify: SpotifyTrack? = null,
    val artworkFile: String? = null,
    val tags: List<String> = emptyList(),
    val originalKey: String? = null,
    val bpm: Double? = null,
)

@Entity(tableName = "stores", indices = [Index(value = ["name"], unique = true)])
data class Store(@PrimaryKey val id: String, val name: String)
@Entity(tableName = "machines", indices = [Index(value = ["name"], unique = true)])
data class Machine(@PrimaryKey val id: String, val name: String)
enum class MicType { WIRED, WIRELESS, UNKNOWN }

data class Mic(
    val id: String,
    val name: String,
    val modelNumber: String? = null,
    val own: Boolean = false,
    val type: MicType = MicType.UNKNOWN,
    val memo: String = "",
)

data class EnvironmentRatings(
    val acoustics: Rating? = null,
    val microphone: Rating? = null,
    val comfort: Rating? = null,
)

data class Session(
    val id: String,
    val startedAt: OffsetDateTime,
    val storeId: String? = null,
    val machineId: String? = null,
    val micId: String? = null,
    val room: String? = null,
    val environmentRating: Rating? = null,
    val environmentRatings: EnvironmentRatings = EnvironmentRatings(),
    val throatCondition: Rating? = null,
    val memo: String = "",
)

enum class RecordingType(val label: String, val fileToken: String, val channels: AudioChannels) {
    PRACTICE("練習", "practice", AudioChannels.MONO),
    REC("レコ", "rec", AudioChannels.STEREO),
}

enum class GainMode(val label: String) { AUTO("オート"), MANUAL("手動") }

enum class AudioChannels(val label: String, val bitrateKbps: Int) {
    MONO("モノラル", 96), STEREO("ステレオ", 160)
}

data class AudioSettings(
    val channels: AudioChannels,
    val gainMode: GainMode = GainMode.AUTO,
    val sampleRateHz: Int = 48_000,
    val bitrateKbps: Int = channels.bitrateKbps,
    val appliedGainDb: Float? = null,
)

enum class PracticePurpose(val label: String) {
    FULL("通し"), CHORUS("サビだけ"), SECTION("部分練習"), KEY_TEST("キー試し")
}

data class Marker(val positionMs: Long, val label: String = "", val memo: String = "")

data class Recording(
    val id: String,
    val songId: String,
    val sessionId: String?,
    val type: RecordingType,
    val recordedAt: OffsetDateTime,
    val durationMs: Long,
    val filePath: String? = null,
    val skillRating: Rating? = null,
    val pitchRating: Rating? = null,
    val isBest: Boolean = false,
    val purposeTags: Set<PracticePurpose> = emptySet(),
    val markers: List<Marker> = emptyList(),
    val keyShift: Int = 0,
    val takeNumber: Int,
    val audio: AudioSettings = AudioSettings(type.channels),
    val memo: String = "",
    val phonePlacement: String? = null,
    val isPublished: Boolean = false,
    val metadataUpdatedAt: OffsetDateTime? = null,
)
