package com.karaokerecorder.app

import android.content.Context
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.Locale

internal class TakeFiles(private val context: Context) {
    private fun root(): File = File(
        checkNotNull(context.getExternalFilesDir(null)) { "外部ストレージを利用できません" },
        "KaraokeRecorder",
    )

    fun stagingFile(): File {
        val directory = File(root(), ".recording")
        check(directory.isDirectory || directory.mkdirs()) { "録音用フォルダを作成できません" }
        return File.createTempFile("audio-", ".pending", directory)
    }

    fun pathFor(song: Song, id: String): String = "${component(song.artist)}/${component(song.title)}/$id.m4a"

    fun publish(staged: File, path: String) {
        val destination = resolve(path)
        val directory = checkNotNull(destination.parentFile)
        check(directory.isDirectory || directory.mkdirs()) { "曲のフォルダを作成できません" }
        check(!destination.exists()) { "録音ファイルが既にあります" }
        Files.move(staged.toPath(), destination.toPath(), ATOMIC_MOVE)
    }

    fun resolve(path: String) = File(root(), path)

    suspend fun <T> delete(path: String, updateIndex: suspend () -> T): T {
        val file = resolve(path)
        val pathHash = MessageDigest.getInstance("SHA-256").digest(path.toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
        val staged = File(file.parentFile, ".deleting-$pathHash")
        if (file.exists()) {
            check(file.isFile && !staged.exists()) { "録音ファイルを削除できません" }
            Files.move(file.toPath(), staged.toPath(), ATOMIC_MOVE)
        }
        val result = try {
            updateIndex()
        } catch (error: Exception) {
            runCatching {
                if (staged.exists()) Files.move(staged.toPath(), file.toPath(), ATOMIC_MOVE)
            }.onFailure(error::addSuppressed)
            throw error
        }
        Files.deleteIfExists(staged.toPath())
        return result
    }

    fun catalogDirectory() = File(root(), ".catalog")

    fun recordings(): List<Pair<File, String>> {
        val base = root()
        return base.walkTopDown().onEnter { it == base || (!it.name.startsWith(".") && !Files.isSymbolicLink(it.toPath())) }
            .filter { it.isFile && it.extension.equals("m4a", ignoreCase = true) && !Files.isSymbolicLink(it.toPath()) }
            .map { it to it.relativeTo(base).invariantSeparatorsPath }.toList()
    }

    private fun component(name: String): String {
        val safe = buildString {
            for (char in name) {
                if (char <= ' ' && char != ' ' || char in "%/\\:*?\"<>|" || char == '.' && name.all { it == '.' }) {
                    append('%')
                    append(char.code.toString(16).padStart(2, '0'))
                } else {
                    append(char)
                }
            }
        }
        if (safe.toByteArray().size <= 240) return safe
        val hash = MessageDigest.getInstance("SHA-256").digest(name.toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }
        return safe.take(60).trimEnd { it.isHighSurrogate() } + "-$hash"
    }
}

internal object M4aTags {
    private const val MAX_MOVIE_BOX = 32 * 1024 * 1024
    private val latin = StandardCharsets.ISO_8859_1
    private const val DOMAIN = "com.karaokerecorder.app"
    private const val KEY = "karaoke_recording"
    private const val MOOV = 0x6d6f6f76

    data class Tags(val artist: String?, val title: String?, val date: String?, val grouping: String?, val track: Int?, val json: JsonObject?)

    fun read(file: File): Tags? = RandomAccessFile(file, "r").use { audio ->
        val box = movie(audio) ?: return@use null
        val itemList = items(box.payload) ?: return@use null
        val track = child(child(itemList, "trkn"), "data")?.takeIf { it.size >= 12 }
            ?.let { ByteBuffer.wrap(it).getShort(10).toInt() and 0xffff }
        Tags(readText(itemList, "©ART"), readText(itemList, "©nam"), readText(itemList, "©day"),
            readText(itemList, "©grp"), track, embeddedJson(itemList))
    }

    private fun write(file: File, song: Song, take: Recording, environment: TakeEnvironment?, gainStats: CaptureGainStats?) {
        val summary = listOfNotNull(
            "曲: ${song.title}", "アーティスト: ${song.artist}", "種別: ${take.type.label}",
            "日時: ${take.recordedAt}", "テイク: ${take.takeNumber}", "キー: ${take.keyShift.keyLabel()}",
            take.skillRating?.let { "うまさ: ${it.value}/5" },
            take.pitchRating?.let { "ピッチ: ${it.value}/5" },
            environment?.let { "環境: ${it.label()}" },
            song.originalRange.highestAt(take.keyShift)?.let { "最高音: ${it.noteLabel()}（原曲 ${song.originalRange.highest?.noteLabel()}）" },
            song.originalRange.lowestAt(take.keyShift)?.let { "最低音: ${it.noteLabel()}（原曲 ${song.originalRange.lowest?.noteLabel()}）" },
            "ベスト: ${if (take.isBest) "はい" else "いいえ"}",
            take.purposeTags.takeIf { it.isNotEmpty() }?.joinToString(prefix = "目的: ") { it.label },
            take.markers.takeIf { it.isNotEmpty() }?.joinToString(prefix = "マーカー: ") {
                listOf(it.positionMs.durationLabel(), it.label, it.memo).filter(String::isNotBlank).joinToString(" ")
            },
            "ゲイン: ${take.audio.gainMode.label}",
            take.audio.appliedGainDb?.let { "最終適用ゲイン: ${formatGain(it)} dB" },
            "アプリ: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        ).joinToString(" / ")
        val track = if (take.takeNumber <= 65535) {
            atom("trkn", atom("data", bytes {
                writeLong(0)
                writeShort(0)
                writeShort(take.takeNumber)
                writeInt(0)
            }))
        } else byteArrayOf()
        val standard = tag("©nam", song.title) + tag("©ART", song.artist) + tag("©day", take.recordedAt.toString()) +
            tag("©grp", take.type.label) + track
        val handler = atom("hdlr", bytes {
            writeLong(0)
            writeBytes("mdirappl")
            writeLong(0)
            writeByte(0)
        })
        RandomAccessFile(file, "rw").use { audio ->
            val length = audio.length()
            val box = checkNotNull(movie(audio)) { "MP4 に moov ボックスがありません" }
            val current = TakeMetadata.snapshot(song, take, environment, gainStats)
            val oldItems = items(box.payload)
            val structured = TakeMetadata.update(oldItems?.let(::embeddedJson), current)
            val gainSummary = structured.obj("recording")?.obj("audio")?.obj("gain_processing")?.let { gain ->
                val start = gain.int("configured_start_db")
                val end = gain.int("configured_end_db")
                listOfNotNull(
                    if (start != null && end != null) "設定ゲイン: ${start.keyLabel()} → ${end.keyLabel()} dB" else null,
                    gain.int("auto_target_rms_dbfs")?.let { "自動目標 RMS: $it dBFS" },
                    gain.int("limiter_ceiling_dbfs")?.let { "録音ピーク上限: $it dBFS" },
                    gain.int("limiter_knee_db")?.let { "抑制開始: 上限の $it dB 手前" },
                    gain.float("effective_take_gain_db")?.let { "テイク全体の実効ゲイン: ${formatGain(it)} dB" },
                    gain.int("limited_blocks")?.let { "抑制ブロック数: $it" },
                    gain.int("input_clipped_blocks")?.let { "入力クリップブロック数: $it" },
                ).joinToString(separator = " / ", prefix = " / ")
            }.orEmpty()
            val comment = tag("©cmt", summary + gainSummary)
            val extra = atom("----", atom("mean", ByteArray(4) + DOMAIN.toByteArray()) +
                atom("name", ByteArray(4) + KEY.toByteArray()) + atom("data", bytes {
                    writeInt(1)
                    writeInt(0)
                    write(structured.toString().toByteArray(StandardCharsets.UTF_8))
                }))
            val otherTags = ByteArrayOutputStream()
            val owned = setOf("©nam", "©ART", "©day", "©grp", "©cmt", "trkn")
            oldItems?.let { previous ->
                for ((type, data) in children(previous)) {
                    if (type !in owned && !(type == "----" && isOwnTag(data))) otherTags.write(atom(type, data))
                }
            }
            val metadata = atom("meta", ByteArray(4) + handler + atom("ilst", standard + comment + extra + otherTags.toByteArray()))
            val (tracks, oldUserData) = without(box.payload, "udta")
            val (userData, _) = without(oldUserData ?: byteArrayOf(), "meta")
            val updated = atom("moov", tracks + atom("udta", userData + metadata))
            if (box.offset + box.size == length) {
                audio.seek(box.offset)
                audio.write(updated)
                audio.setLength(box.offset + updated.size)
            } else {
                // Keep media offsets intact when moov precedes the audio.
                audio.seek(box.offset + 4)
                audio.writeBytes("free")
                audio.seek(length)
                audio.write(updated)
            }
            audio.fd.sync()
        }
    }

    private fun formatGain(db: Float) = String.format(Locale.ROOT, "%+.1f", db)

    private data class Movie(val offset: Long, val size: Long, val payload: ByteArray)

    private fun movie(audio: RandomAccessFile): Movie? {
        val length = audio.length()
        var offset = 0L
        while (offset < length) {
            audio.seek(offset)
            val shortSize = audio.readInt().toLong() and 0xffffffffL
            val type = audio.readInt()
            val header = if (shortSize == 1L) 16 else 8
            val size = when (shortSize) {
                0L -> length - offset
                1L -> audio.readLong()
                else -> shortSize
            }
            check(size in header.toLong()..(length - offset)) { "無効な MP4 ボックス" }
            if (type == MOOV) {
                check(size <= MAX_MOVIE_BOX) { "MP4 メタデータが大きすぎます" }
                return Movie(offset, size, ByteArray((size - header).toInt()).also(audio::readFully))
            }
            offset += size
        }
        return null
    }

    private fun items(payload: ByteArray): ByteArray? {
        val meta = child(child(payload, "udta"), "meta") ?: return null
        return child(meta.copyOfRange(4, meta.size), "ilst")
    }

    private fun readText(parent: ByteArray, tag: String) =
        child(child(parent, tag), "data")?.let { content(it, 8) }

    private fun content(bytes: ByteArray?, offset: Int): String? =
        bytes?.takeIf { it.size >= offset }?.let { String(it, offset, it.size - offset, StandardCharsets.UTF_8) }

    private fun embeddedJson(payload: ByteArray): JsonObject? {
        for ((type, box) in children(payload)) {
            if (type != "----" || !isOwnTag(box)) continue
            val data = content(child(box, "data"), 8) ?: continue
            val parsed = runCatching { JsonParser.parseString(data) as? JsonObject }.getOrNull()
            if (TakeMetadata.accepts(parsed)) return parsed
        }
        return null
    }

    private fun isOwnTag(box: ByteArray) =
        content(child(box, "mean"), 4) == DOMAIN && content(child(box, "name"), 4) == KEY

    private fun child(parent: ByteArray?, type: String): ByteArray? =
        parent?.let { children(it).firstOrNull { (name, _) -> name == type }?.second }

    private fun children(boxes: ByteArray): Sequence<Pair<String, ByteArray>> = sequence {
        val input = ByteBuffer.wrap(boxes)
        while (input.hasRemaining()) {
            val offset = input.position()
            val size = input.int
            val type = ByteArray(4).also(input::get).toString(latin)
            check(size in 8..(boxes.size - offset)) { "無効な MP4 子ボックス" }
            yield(type to boxes.copyOfRange(offset + 8, offset + size))
            input.position(offset + size)
        }
    }

    fun rewrite(file: File, song: Song, take: Recording, environment: TakeEnvironment?, gainStats: CaptureGainStats? = null): Boolean {
        return runCatching {
            val replacement = File.createTempFile(".tags-", ".pending", file.parentFile)
            try {
                file.copyTo(replacement, overwrite = true)
                write(replacement, song, take, environment, gainStats)
                Files.move(replacement.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                replacement.delete()
            }
        }.onFailure { Log.w("M4aTags", "Cannot update take tags", it) }.isSuccess
    }

    private fun without(boxes: ByteArray, name: String): Pair<ByteArray, ByteArray?> {
        val input = ByteBuffer.wrap(boxes)
        val rest = ByteArrayOutputStream()
        var removed: ByteArray? = null
        while (input.hasRemaining()) {
            val offset = input.position()
            val size = input.int
            val type = ByteArray(4).also(input::get).toString(latin)
            check(size in 8..(boxes.size - offset)) { "無効な MP4 子ボックス" }
            if (type == name) removed = boxes.copyOfRange(offset + 8, offset + size)
            else rest.write(boxes, offset, size)
            input.position(offset + size)
        }
        return rest.toByteArray() to removed
    }

    private fun tag(name: String, value: String): ByteArray =
        atom(name, atom("data", bytes {
            writeInt(1)
            writeInt(0)
            write(value.toByteArray(StandardCharsets.UTF_8))
        }))

    private fun atom(name: String, payload: ByteArray) = bytes {
        writeInt(8 + payload.size)
        write(name.toByteArray(latin))
        write(payload)
    }

    private fun bytes(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { buffer -> DataOutputStream(buffer).use(write) }.toByteArray()
}
