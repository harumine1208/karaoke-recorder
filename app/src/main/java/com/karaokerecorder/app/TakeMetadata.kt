package com.karaokerecorder.app

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.time.OffsetDateTime

internal object TakeMetadata {
    const val SCHEMA = "karaoke-recorder/recording"
    private const val VERSION = 1

    fun snapshot(song: Song, take: Recording, environment: TakeEnvironment?, gainStats: CaptureGainStats? = null): JsonObject = json(
        "schema" to SCHEMA,
        "schema_version" to VERSION,
        "app_version" to BuildConfig.VERSION_NAME,
        "version_code" to BuildConfig.VERSION_CODE,
        "recording_id" to take.id,
        "recorded_at" to take.recordedAt.toString(),
        "metadata_updated_at" to OffsetDateTime.now().toString(),
        "song" to songSnapshot(song),
        "session" to environment?.let(::sessionSnapshot),
        "recording" to json(
            "type" to take.type.fileToken, "take" to take.takeNumber, "duration_ms" to take.durationMs,
            "key_shift" to take.keyShift, "skill_rating" to take.skillRating?.value, "pitch_rating" to take.pitchRating?.value,
            "is_best" to take.isBest,
            "purpose_tags" to JsonArray().apply { take.purposeTags.sortedBy { it.ordinal }.forEach { add(it.name) } },
            "markers" to JsonArray().apply {
                take.markers.forEach { add(json("position_ms" to it.positionMs, "label" to it.label, "memo" to it.memo)) }
            },
            "audio" to with(take.audio) {
                json("channels" to channels.name.lowercase(), "sample_rate_hz" to sampleRateHz, "bitrate_kbps" to bitrateKbps,
                    "gain_mode" to gainMode.name.lowercase(), "applied_gain_db" to appliedGainDb).apply {
                    // Omit this object on later index-based edits so the parameters measured at capture survive the merge.
                    gainStats?.let {
                        add("gain_processing", json(
                            "configured_start_db" to it.startGainDb,
                            "configured_end_db" to it.endGainDb,
                            "auto_target_rms_dbfs" to it.dynamics.targetDbfs.takeIf { gainMode == GainMode.AUTO },
                            "limiter_ceiling_dbfs" to it.dynamics.ceilingDbfs,
                            "limiter_knee_db" to it.dynamics.kneeDb,
                            "effective_take_gain_db" to it.takeGainDb,
                            "limited_blocks" to it.limitedBlocks,
                            "input_clipped_blocks" to it.clippedInputBlocks,
                        ))
                    }
                }
            },
        ),
    )

    fun songSnapshot(song: Song) = json(
        "id" to song.id, "artist" to song.artist, "title" to song.title,
        "usual_key_shift" to song.usualKeyShift, "best_recording_id" to song.bestRecordingId,
        "difficulty" to with(song.difficulty) {
            json("overall" to overall?.value, "low" to low?.value, "high" to high?.value, "rhythm" to rhythm?.value,
                "pace" to pace?.value, "pitch" to pitch?.value, "tension" to tension?.value)
        },
        "completeness" to song.completeness?.value, "general_appeal" to song.generalAppeal?.value,
        "range_original" to with(song.originalRange) {
            json("highest_midi" to highest, "lowest_midi" to lowest, "source_note" to sourceNote)
        },
        "spotify" to song.spotify?.let { json("track_id" to it.trackId, "url" to it.url) },
    )

    fun sessionSnapshot(session: TakeEnvironment) =
        json(
            "id" to session.session.id, "started_at" to session.session.startedAt.toString(),
            "store" to session.store?.let { json("id" to it.id, "name" to it.name) },
            "machine" to session.machine?.let { json("id" to it.id, "name" to it.name) },
            "mic" to json("id" to session.mic?.id, "name" to (session.mic?.name ?: DEFAULT_MIC)),
            "environment_rating" to session.session.environmentRating?.value,
        )

    fun accepts(existing: JsonObject?) =
        existing?.string("schema") == SCHEMA && (existing.int("schema_version") ?: 0) >= VERSION

    fun update(existing: JsonObject?, current: JsonObject): JsonObject {
        if (!accepts(existing)) return current
        val base = checkNotNull(existing)
        current.addProperty("schema_version", maxOf(VERSION, base.int("schema_version") ?: VERSION))
        return merge(base, current)
    }

    fun merge(existing: JsonObject, current: JsonObject): JsonObject = existing.deepCopy().apply {
        for ((key, value) in current.entrySet()) {
            val previous = get(key)
            val merged = when {
                previous is JsonObject && value is JsonObject -> merge(previous, value)
                key == "markers" && previous is JsonArray && value is JsonArray -> mergeMarkers(previous, value)
                key == "purpose_tags" && previous is JsonArray && value is JsonArray -> {
                    val known = PracticePurpose.entries.map { it.name }.toSet()
                    value.deepCopy().apply {
                        previous.filterNot { it.isJsonPrimitive && it.asJsonPrimitive.isString && it.asString in known }
                            .forEach { add(it.deepCopy()) }
                    }
                }
                else -> value.deepCopy()
            }
            add(key, merged)
        }
    }

    private fun mergeMarkers(previous: JsonArray, current: JsonArray) = JsonArray().apply {
        val old = previous.filterIsInstance<JsonObject>().groupBy { it.long("position_ms") }
        val seen = mutableMapOf<Long?, Int>()
        current.filterIsInstance<JsonObject>().forEach { marker ->
            val position = marker.long("position_ms")
            val index = seen.getOrDefault(position, 0)
            seen[position] = index + 1
            add(old[position]?.getOrNull(index)?.let { merge(it, marker) } ?: marker.deepCopy())
        }
        previous.filter { it !is JsonObject || it.long("position_ms") == null }.forEach { add(it.deepCopy()) }
    }
}

internal fun json(vararg fields: Pair<String, Any?>) = JsonObject().apply {
    for ((name, value) in fields) {
        add(name, when (value) {
            is String -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is JsonElement -> value
            null -> JsonNull.INSTANCE
            else -> error("Unsupported JSON value")
        })
    }
}

internal fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject
internal fun JsonObject.array(key: String): JsonArray? = get(key) as? JsonArray
internal fun JsonObject.string(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.asString
internal fun JsonObject.long(key: String): Long? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isNumber }?.asString?.toLongOrNull()
internal fun JsonObject.int(key: String): Int? =
    long(key)?.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE }?.toInt()
internal fun JsonObject.float(key: String): Float? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isNumber }?.asString?.toFloatOrNull()?.takeIf(Float::isFinite)
internal fun JsonObject.bool(key: String): Boolean? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean
