package com.karaokerecorder.app

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.util.Log
import androidx.room.withTransaction
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.coroutines.coroutineContext

internal class TakeImporter(private val files: TakeFiles, private val database: LibraryDatabase) {
    data class Result(val imported: Int, val unreadable: Int)
    private data class Candidate(val song: Song, val take: Recording, val updatedAt: OffsetDateTime, val environment: TakeEnvironment?)
    private val dao = database.library()

    suspend fun restore(): Result {
        var imported = 0
        var unreadable = 0
        val catalog = LibraryCatalog(files)
        val restoredSongs = catalog.readSongs().filter { dao.song(it.id) == null }
        for (song in restoredSongs) dao.save(SongRow(song.copy(bestRecordingId = null)))
        for (session in catalog.readSessions()) database.withTransaction { indexEnvironment(session) }
        val indexed = dao.indexedPaths().toHashSet()
        val candidates = files.recordings().filterNot { (_, path) -> path in indexed }.mapNotNull { (file, path) ->
            coroutineContext.ensureActive()
            try {
                read(file, path)
            } catch (error: Exception) {
                Log.w("TakeImporter", "Cannot read an audio file", error)
                unreadable++
                null
            }
        }
        // The newest snapshot provides song settings when an entire index is rebuilt.
        for (candidate in candidates.sortedByDescending { it.updatedAt.toInstant() }) {
            try {
                if (database.withTransaction { index(candidate) }) imported++
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("TakeImporter", "Cannot index an audio file", error)
                unreadable++
            }
        }
        for (snapshot in restoredSongs) {
            val best = snapshot.bestRecordingId?.let { dao.recording(it) } ?: continue
            if (best.type == RecordingType.REC && best.songId == snapshot.id) {
                val song = dao.song(snapshot.id)?.model() ?: continue
                dao.save(SongRow(song.copy(bestRecordingId = best.id)))
            }
        }
        return Result(imported, unreadable)
    }

    private suspend fun index(candidate: Candidate): Boolean {
        val take = candidate.take
        val existing = dao.recording(take.id)
        if (existing != null) {
            if (files.resolve(existing.filePath).exists()) return false
            dao.update(existing.copy(filePath = requireNotNull(take.filePath)))
            return true
        }
        val sourceSong = candidate.song
        val song = dao.song(sourceSong.id)?.model()
            ?: sourceSong.takeIf { take.id.startsWith("import-") }?.let { dao.songByName(it.artist, it.title)?.model() }
            ?: sourceSong.copy(bestRecordingId = null).also { dao.save(SongRow(it)) }
        val environment = candidate.environment
        if (environment != null) indexEnvironment(environment)
        val requested = take.takeNumber
        val number = if (requested in 1 until Int.MAX_VALUE && !dao.numberExists(song.id, take.type, requested)) requested
            else (dao.lastTakeNumber(song.id, take.type) ?: 0) + 1
        dao.insert(RecordingRow(take.copy(songId = song.id, takeNumber = number)))
        if (take.type == RecordingType.REC && take.isBest && song.bestRecordingId == null) {
            dao.save(SongRow(song.copy(bestRecordingId = take.id)))
        }
        return true
    }

    private suspend fun indexEnvironment(environment: TakeEnvironment) {
        if (dao.session(environment.session.id) == null) {
            val store = environment.store?.let { store -> dao.storeId(store.name) ?: store.id.also { dao.save(store) } }
            val machine = environment.machine?.let { machine -> dao.machineId(machine.name) ?: machine.id.also { dao.save(machine) } }
            val mic = environment.mic?.let { mic -> dao.micId(mic.name) ?: mic.id.also { dao.save(MicRow(it, mic.name)) } }
            val session = environment.session
            dao.insert(SessionRow(session.id, session.startedAt, store, machine, mic, session.environmentRating))
        }
    }

    private fun read(file: File, path: String): Candidate {
        val tags = runCatching { M4aTags.read(file) }.getOrNull()
        val data = tags?.json
        val info = data?.obj("recording")
        val audio = info?.obj("audio")
        val sourceSong = data?.obj("song")
        val hierarchy = path.split('/')
        val media = audioInfo(file)
        val artist = sourceSong?.string("artist")?.nonEmpty() ?: tags?.artist?.nonEmpty()
            ?: media.artist?.nonEmpty() ?: hierarchy.getOrNull(hierarchy.size - 3) ?: "アーティスト不明"
        val title = sourceSong?.string("title")?.nonEmpty() ?: tags?.title?.nonEmpty()
            ?: media.title?.nonEmpty() ?: hierarchy.getOrNull(hierarchy.size - 2) ?: file.nameWithoutExtension
        val song = songFromSnapshot(sourceSong, artist, title)
        val recordedAt = date(data?.string("recorded_at")) ?: date(tags?.date) ?: date(media.date)
            ?: Instant.ofEpochMilli(file.lastModified()).atZone(ZoneId.systemDefault()).toOffsetDateTime()
        val environment = data?.obj("session")?.let { environmentFromSnapshot(it, recordedAt) }
        val channels = if (media.channels >= 2) AudioChannels.STEREO else AudioChannels.MONO
        val type = RecordingType.entries.firstOrNull { info?.string("type") == it.fileToken || tags?.grouping == it.label }
            ?: if (channels == AudioChannels.STEREO) RecordingType.REC else RecordingType.PRACTICE
        val markers = info?.array("markers")?.filterIsInstance<JsonObject>()?.mapNotNull {
            val position = it.long("position_ms")?.takeIf { ms -> ms in 0..media.durationMs } ?: return@mapNotNull null
            Marker(position, it.string("label").orEmpty(), it.string("memo").orEmpty())
        }.orEmpty()
        val purposes = info?.array("purpose_tags")?.filterIsInstance<JsonPrimitive>()?.mapNotNull { item ->
            PracticePurpose.entries.firstOrNull { it.name == item.asString }
        }.orEmpty().toSet()
        val take = Recording(
            data?.string("recording_id")?.nonEmpty() ?: stableId("file:$path"), song.id, environment?.session?.id,
            type, recordedAt, info?.long("duration_ms")?.takeIf { it > 0 } ?: media.durationMs, path,
            rating(info?.int("skill_rating")), rating(info?.int("pitch_rating")), info?.bool("is_best") ?: false,
            purposes, markers, info?.int("key_shift")?.coerceIn(-24, 24) ?: 0, info?.int("take") ?: tags?.track ?: 0,
            AudioSettings(channels, if (audio?.string("gain_mode") == "manual") GainMode.MANUAL else GainMode.AUTO,
                media.sampleRate, audio?.int("bitrate_kbps")?.takeIf { it > 0 } ?: channels.bitrateKbps, audio?.float("applied_gain_db")),
        )
        return Candidate(song, take, date(data?.string("metadata_updated_at")) ?: recordedAt, environment)
    }

    private data class AudioInfo(val durationMs: Long, val channels: Int, val sampleRate: Int, val artist: String?, val title: String?, val date: String?)

    private fun audioInfo(file: File): AudioInfo {
        val extractor = MediaExtractor()
        val retriever = MediaMetadataRetriever()
        try {
            extractor.setDataSource(file.absolutePath)
            val format = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                .first { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: format.getLong(MediaFormat.KEY_DURATION) / 1000
            check(duration > 0) { "音声の長さが不明です" }
            return AudioInfo(
                duration, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE),
            )
        } finally {
            extractor.release()
            retriever.release()
        }
    }

}

internal fun songFromSnapshot(sourceSong: JsonObject?, artist: String, title: String): Song {
    val difficulty = sourceSong?.obj("difficulty")
    val range = sourceSong?.obj("range_original")
    return Song(
        sourceSong?.string("id")?.nonEmpty() ?: stableId("song:$artist\n$title"), artist, title,
        Difficulty(rating(difficulty?.int("overall")), rating(difficulty?.int("low")),
            rating(difficulty?.int("high")), rating(difficulty?.int("rhythm")), rating(difficulty?.int("pace")),
            rating(difficulty?.int("pitch")), rating(difficulty?.int("tension"))),
        rating(sourceSong?.int("completeness")), rating(sourceSong?.int("general_appeal")),
        VocalRange(range?.int("highest_midi")?.takeIf { it in 0..127 }, range?.int("lowest_midi")?.takeIf { it in 0..127 },
            range?.string("source_note").orEmpty()),
        sourceSong?.int("usual_key_shift")?.takeIf { it in -24..24 },
        spotify = sourceSong?.obj("spotify")?.let { spotify ->
            val id = spotify.string("track_id")
            val url = spotify.string("url")
            if (id != null && url != null) SpotifyTrack(id, url) else null
        },
    )
}

internal fun environmentFromSnapshot(data: JsonObject, recordedAt: OffsetDateTime): TakeEnvironment? {
    val id = data.string("id")?.nonEmpty() ?: return null
    val store = data.obj("store")?.let { item -> item.string("name")?.nonEmpty()?.let { Store(item.string("id") ?: stableId("store:$it"), it) } }
    val machine = data.obj("machine")?.let { item -> item.string("name")?.nonEmpty()?.let { Machine(item.string("id") ?: stableId("machine:$it"), it) } }
    val mic = data.obj("mic")?.let { item -> item.string("name")?.nonEmpty()?.takeIf { it != DEFAULT_MIC }?.let { Mic(item.string("id") ?: stableId("mic:$it"), it) } }
    val session = Session(id, date(data.string("started_at")) ?: recordedAt, store?.id, machine?.id, mic?.id,
        environmentRating = rating(data.int("environment_rating")))
    return TakeEnvironment(session, store, machine, mic)
}

private fun date(value: String?): OffsetDateTime? = value?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
private fun String.nonEmpty(): String? = takeIf(String::isNotBlank)
private fun stableId(key: String) = "import-" + UUID.nameUUIDFromBytes(key.toByteArray())
