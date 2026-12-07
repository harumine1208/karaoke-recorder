package com.karaokerecorder.app

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSerializer
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.Flow
import java.time.OffsetDateTime

@Entity(tableName = "songs")
internal data class SongRow(
    @PrimaryKey val id: String,
    val artist: String,
    val title: String,
    @Embedded(prefix = "difficulty_") val difficulty: Difficulty,
    val completeness: Rating?,
    val generalAppeal: Rating?,
    @Embedded(prefix = "range_") val originalRange: VocalRange,
    val usualKeyShift: Int?,
    val bestRecordingId: String?,
    val bestTakeHistory: List<BestTakeChange>,
    val completenessHistory: List<RatingChange<Rating?>>,
    val difficultyHistory: List<RatingChange<Difficulty>>,
    @Embedded(prefix = "spotify_") val spotify: SpotifyTrack?,
    val artworkFile: String?,
) {
    constructor(song: Song) : this(
        song.id, song.artist, song.title, song.difficulty, song.completeness, song.generalAppeal,
        song.originalRange, song.usualKeyShift, song.bestRecordingId, song.bestTakeHistory,
        song.completenessHistory, song.difficultyHistory, song.spotify, song.artworkFile,
    )

    fun model() = Song(
        id, artist, title, difficulty, completeness, generalAppeal, originalRange, usualKeyShift,
        bestRecordingId, bestTakeHistory, completenessHistory, difficultyHistory, spotify, artworkFile,
    )
}

@Entity(tableName = "microphones", indices = [Index(value = ["name"], unique = true)])
internal data class MicRow(@PrimaryKey val id: String, val name: String) {
    fun model() = Mic(id, name)
}

@Entity(
    tableName = "sessions",
    foreignKeys = [
        ForeignKey(entity = Store::class, parentColumns = ["id"], childColumns = ["storeId"]),
        ForeignKey(entity = Machine::class, parentColumns = ["id"], childColumns = ["machineId"]),
        ForeignKey(entity = MicRow::class, parentColumns = ["id"], childColumns = ["micId"]),
    ],
    indices = [Index("storeId"), Index("machineId"), Index("micId")],
)
internal data class SessionRow(
    @PrimaryKey val id: String,
    val startedAt: OffsetDateTime,
    val storeId: String?,
    val machineId: String?,
    val micId: String?,
    val environmentRating: Rating?,
) {
    fun model() = Session(id, startedAt, storeId, machineId, micId, environmentRating = environmentRating)
}

@Entity(
    tableName = "recordings",
    foreignKeys = [
        ForeignKey(entity = SongRow::class, parentColumns = ["id"], childColumns = ["songId"]),
        ForeignKey(entity = SessionRow::class, parentColumns = ["id"], childColumns = ["sessionId"]),
    ],
    indices = [
        Index(value = ["songId", "type", "takeNumber"], unique = true),
        Index("sessionId"),
        Index(value = ["filePath"], unique = true),
    ],
)
internal data class RecordingRow(
    @PrimaryKey val id: String,
    val songId: String,
    val sessionId: String?,
    val type: RecordingType,
    val recordedAt: OffsetDateTime,
    val durationMs: Long,
    val filePath: String,
    val skillRating: Rating?,
    val pitchRating: Rating?,
    val purposeTags: Set<PracticePurpose>,
    val markers: List<Marker>,
    val keyShift: Int,
    val takeNumber: Int,
    @Embedded(prefix = "audio_") val audio: AudioSettings,
) {
    constructor(take: Recording) : this(
        take.id, take.songId, take.sessionId, take.type, take.recordedAt, take.durationMs,
        requireNotNull(take.filePath), take.skillRating, take.pitchRating, take.purposeTags,
        take.markers, take.keyShift, take.takeNumber, take.audio,
    )

    fun model(bestId: String?) = Recording(
        id, songId, sessionId, type, recordedAt, durationMs, filePath, skillRating, pitchRating,
        id == bestId, purposeTags, markers, keyShift, takeNumber, audio,
    )
}

@Dao
internal interface LibraryDao {
    @Query("SELECT * FROM songs")
    fun songs(): Flow<List<SongRow>>
    @Query("SELECT * FROM songs WHERE id = :id")
    suspend fun song(id: String): SongRow?
    @Query("SELECT * FROM songs WHERE artist = :artist AND title = :title LIMIT 1")
    suspend fun songByName(artist: String, title: String): SongRow?
    @Upsert
    suspend fun save(song: SongRow)
    @Query("SELECT * FROM recordings")
    fun recordings(): Flow<List<RecordingRow>>
    @Query("SELECT * FROM recordings WHERE id = :id")
    suspend fun recording(id: String): RecordingRow?
    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun deleteRecording(id: String)
    @Query("SELECT MAX(takeNumber) FROM recordings WHERE songId = :songId AND type = :type")
    suspend fun lastTakeNumber(songId: String, type: RecordingType): Int?
    @Query("SELECT filePath FROM recordings")
    suspend fun indexedPaths(): List<String>
    @Query("SELECT EXISTS(SELECT 1 FROM recordings WHERE songId = :songId AND type = :type AND takeNumber = :number)")
    suspend fun numberExists(songId: String, type: RecordingType, number: Int): Boolean
    @Insert
    suspend fun insert(recording: RecordingRow)
    @Upsert
    suspend fun update(recording: RecordingRow)
    @Query("SELECT * FROM sessions")
    fun sessions(): Flow<List<SessionRow>>
    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun session(id: String): SessionRow?
    @Insert
    suspend fun insert(session: SessionRow)
    @Query("SELECT * FROM stores ORDER BY name")
    fun stores(): Flow<List<Store>>
    @Query("SELECT id FROM stores WHERE name = :name")
    suspend fun storeId(name: String): String?
    @Insert
    suspend fun insert(store: Store)
    @Upsert
    suspend fun save(store: Store)
    @Query("SELECT * FROM machines ORDER BY name")
    fun machines(): Flow<List<Machine>>
    @Query("SELECT id FROM machines WHERE name = :name")
    suspend fun machineId(name: String): String?
    @Insert
    suspend fun insert(machine: Machine)
    @Upsert
    suspend fun save(machine: Machine)
    @Query("SELECT * FROM microphones ORDER BY name")
    fun mics(): Flow<List<MicRow>>
    @Query("SELECT id FROM microphones WHERE name = :name")
    suspend fun micId(name: String): String?
    @Insert
    suspend fun insert(mic: MicRow)
    @Upsert
    suspend fun save(mic: MicRow)
}

internal class LibraryConverters {
    private val gson = GsonBuilder()
        .registerTypeAdapter(OffsetDateTime::class.java, JsonSerializer<OffsetDateTime> { time, _, _ ->
            JsonPrimitive(time.toString())
        })
        .registerTypeAdapter(OffsetDateTime::class.java, JsonDeserializer<OffsetDateTime> { json, _, _ ->
            OffsetDateTime.parse(json.asString)
        })
        .create()

    @TypeConverter fun dateToString(value: OffsetDateTime): String = value.toString()
    @TypeConverter fun stringToDate(value: String): OffsetDateTime = OffsetDateTime.parse(value)
    @TypeConverter fun ratingToInt(value: Rating?): Int? = value?.value
    @TypeConverter fun intToRating(value: Int?): Rating? = Rating.entries.firstOrNull { it.value == value }

    @TypeConverter fun bestHistoryToString(value: List<BestTakeChange>): String = gson.toJson(value)
    @TypeConverter fun stringToBestHistory(value: String): List<BestTakeChange> = decode(value)
    @TypeConverter fun completenessHistoryToString(value: List<RatingChange<Rating?>>): String = gson.toJson(value)
    @TypeConverter fun stringToCompletenessHistory(value: String): List<RatingChange<Rating?>> =
        gson.fromJson(value, ratingHistoryType(Rating::class.java))
    @TypeConverter fun difficultyHistoryToString(value: List<RatingChange<Difficulty>>): String = gson.toJson(value)
    @TypeConverter fun stringToDifficultyHistory(value: String): List<RatingChange<Difficulty>> =
        gson.fromJson(value, ratingHistoryType(Difficulty::class.java))
    @TypeConverter fun markersToString(value: List<Marker>): String = gson.toJson(value)
    @TypeConverter fun stringToMarkers(value: String): List<Marker> = decode(value)
    @TypeConverter fun purposesToString(value: Set<PracticePurpose>): String = gson.toJson(value)
    @TypeConverter fun stringToPurposes(value: String): Set<PracticePurpose> = decode(value)

    private fun ratingHistoryType(valueType: Class<*>) = TypeToken.getParameterized(
        List::class.java, TypeToken.getParameterized(RatingChange::class.java, valueType).type,
    ).type

    private inline fun <reified T> decode(value: String): T =
        gson.fromJson(value, object : TypeToken<T>() {}.type)
}

@Database(
    entities = [SongRow::class, Store::class, Machine::class, MicRow::class, SessionRow::class, RecordingRow::class],
    version = 1,
)
@TypeConverters(LibraryConverters::class)
internal abstract class LibraryDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao

    companion object {
        fun open(context: Context) = Room.databaseBuilder(context, LibraryDatabase::class.java, "library.db").build()
    }
}
