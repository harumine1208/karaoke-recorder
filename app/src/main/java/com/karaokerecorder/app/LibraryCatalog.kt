package com.karaokerecorder.app

import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.time.OffsetDateTime

// Catalog entries also cover songs and sessions without an audio file yet.
internal class LibraryCatalog(private val files: TakeFiles) {
    private val schema = "karaoke-recorder/catalog"
    private val converter = LibraryConverters()

    fun write(song: Song) {
        val snapshot = TakeMetadata.songSnapshot(song)
        snapshot.add("best_take_history", JsonParser.parseString(converter.bestHistoryToString(song.bestTakeHistory)))
        snapshot.add("completeness_history", JsonParser.parseString(converter.completenessHistoryToString(song.completenessHistory)))
        snapshot.add("difficulty_history", JsonParser.parseString(converter.difficultyHistoryToString(song.difficultyHistory)))
        write("song", song.id, snapshot)
    }

    fun write(environment: TakeEnvironment) {
        write("session", environment.session.id, TakeMetadata.sessionSnapshot(environment))
    }

    fun readSongs(): List<Song> = readAll("song") { data ->
        val artist = requireNotNull(data.string("artist"))
        val title = requireNotNull(data.string("title"))
        songFromSnapshot(data, artist, title).copy(
            bestRecordingId = data.string("best_recording_id"),
            bestTakeHistory = data.array("best_take_history")?.let { converter.stringToBestHistory(it.toString()) }.orEmpty(),
            completenessHistory = data.array("completeness_history")?.let { converter.stringToCompletenessHistory(it.toString()) }.orEmpty(),
            difficultyHistory = data.array("difficulty_history")?.let { converter.stringToDifficultyHistory(it.toString()) }.orEmpty(),
        )
    }

    fun readSessions(): List<TakeEnvironment> = readAll("session") {
        requireNotNull(environmentFromSnapshot(it, OffsetDateTime.now()))
    }

    private fun write(kind: String, id: String, snapshot: JsonObject) {
        val directory = File(files.catalogDirectory(), kind)
        check(directory.isDirectory || directory.mkdirs()) { "曲・環境の保存先を作成できません" }
        val name = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(directory, "$name.json")
        val old = if (file.exists()) read(file) else null
        val envelope = json("schema" to schema, "schema_version" to maxOf(1, old?.int("schema_version") ?: 1),
            "kind" to kind, "data" to snapshot)
        val content = if (old == null) envelope else TakeMetadata.merge(old, envelope)
        val temp = File.createTempFile(".catalog-", ".pending", directory)
        try {
            FileOutputStream(temp).use {
                it.write(content.toString().toByteArray())
                it.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private fun <T> readAll(kind: String, decode: (JsonObject) -> T): List<T> =
        File(files.catalogDirectory(), kind).listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { file ->
            runCatching {
                val content = read(file)
                if (content?.string("kind") != kind) null else content.obj("data")?.let(decode)
            }.onFailure { Log.w("LibraryCatalog", "Cannot read a library entry", it) }.getOrNull()
        }

    private fun read(file: File): JsonObject? {
        check(file.length() in 1..(4L * 1024 * 1024)) { "曲・環境データのサイズが範囲外です" }
        val objectValue = JsonParser.parseString(file.readText()) as? JsonObject ?: return null
        return objectValue.takeIf { it.string("schema") == schema && (it.int("schema_version") ?: 0) >= 1 }
    }
}
