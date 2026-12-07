package com.karaokerecorder.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.net.toUri
import java.util.Locale
import kotlin.math.roundToInt

private val notePattern = Regex("([A-G])([#♯b♭]?)(-?\\d{1,2})", RegexOption.IGNORE_CASE)
private val spotifyId = Regex("[A-Za-z0-9]{22}")

private fun parseNote(input: String): Int? {
    val match = notePattern.matchEntire(input.trim()) ?: return null
    val (note, accidental, octave) = match.destructured
    val base = when (note.uppercase(Locale.ROOT)) {
        "C" -> 0
        "D" -> 2
        "E" -> 4
        "F" -> 5
        "G" -> 7
        "A" -> 9
        else -> 11
    }
    val adjustment = when (accidental) {
        "#", "♯" -> 1
        "b", "B", "♭" -> -1
        else -> 0
    }
    return ((octave.toInt() + 1) * 12 + base + adjustment).takeIf { it in 0..127 }
}

@Composable
internal fun SongEditor(song: Song?, defaultArtist: String, model: RecorderViewModel, dismiss: () -> Unit) {
    var artist by rememberSaveable(song?.id) { mutableStateOf(song?.artist ?: defaultArtist) }
    var title by rememberSaveable(song?.id) { mutableStateOf(song?.title.orEmpty()) }
    var shift by rememberSaveable(song?.id) { mutableStateOf(song?.usualKeyShift?.toString().orEmpty()) }
    var highest by rememberSaveable(song?.id) { mutableStateOf(song?.originalRange?.highest?.noteLabel().orEmpty()) }
    var lowest by rememberSaveable(song?.id) { mutableStateOf(song?.originalRange?.lowest?.noteLabel().orEmpty()) }
    var source by rememberSaveable(song?.id) { mutableStateOf(song?.originalRange?.sourceNote.orEmpty()) }
    var spotify by rememberSaveable(song?.id) { mutableStateOf(song?.spotify?.url.orEmpty()) }
    val difficulty = song?.difficulty ?: Difficulty()
    var ratings by rememberSaveable(song?.id) {
        mutableStateOf(with(difficulty) {
            listOf(overall, low, high, rhythm, pace, pitch, tension, song?.completeness, song?.generalAppeal)
                .map { it?.value ?: 0 }.toIntArray()
        })
    }
    val high = parseNote(highest)
    val low = parseNote(lowest)
    val badRange = high != null && low != null && high < low
    val badHigh = (highest.isNotBlank() && high == null) || badRange
    val badLow = lowest.isNotBlank() && low == null
    val key = shift.trim().toIntOrNull()?.takeIf { it in -24..24 }
    val badKey = shift.isNotBlank() && key == null
    val track = spotify.trim().toUri().takeIf { it.scheme == "https" && it.host == "open.spotify.com" }
        ?.pathSegments?.let { parts -> parts.getOrNull(parts.indexOf("track") + 1).takeIf { "track" in parts } }
        ?.takeIf(spotifyId::matches)
    val badSpotify = spotify.isNotBlank() && track == null
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (song == null) "曲を追加" else "曲を編集") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EditorField("アーティスト", artist) { artist = it }
                EditorField("曲名", title) { title = it }
                EditorField("いつものキー（半音）", shift, badKey, if (badKey) "−24〜+24 を入力してください" else null) { shift = it }
                EditorField("原曲の最高音（例 A4）", highest, badHigh, if (badRange) "最高音は最低音以上にしてください" else null) { highest = it }
                EditorField("原曲の最低音（例 C3）", lowest, badLow) { lowest = it }
                EditorField("音域の出典メモ", source) { source = it }
                EditorField("Spotify トラックURL（任意）", spotify, badSpotify) { spotify = it }
                listOf("総合難易度", "低音", "高音", "リズム", "ペース", "ピッチ", "テンション", "完成度", "一般受け")
                    .forEachIndexed { index, label ->
                        RatingChoice(label, rating(ratings[index])) { value ->
                            ratings = ratings.copyOf().also { it[index] = value?.value ?: 0 }
                        }
                    }
            }
        },
        confirmButton = {
            TextButton(
                enabled = artist.isNotBlank() && title.isNotBlank() && !badHigh && !badLow && !badKey && !badSpotify && !model.savingLibrary,
                onClick = {
                    val current = song ?: Song(newId(), artist.trim(), title.trim())
                    val grades = ratings.map(::rating)
                    model.saveSong(current.copy(
                        artist = artist.trim(), title = title.trim(),
                        difficulty = Difficulty(grades[0], grades[1], grades[2], grades[3], grades[4], grades[5], grades[6]),
                        completeness = grades[7], generalAppeal = grades[8],
                        originalRange = VocalRange(high, low, source.trim()), usualKeyShift = key,
                        spotify = track?.let { SpotifyTrack(it, spotify.trim()) },
                    ), dismiss)
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("閉じる") } },
    )
}

@Composable
private fun EditorField(
    label: String, value: String, error: Boolean = false, supporting: String? = null, update: (String) -> Unit,
) {
    OutlinedTextField(
        value, update, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, isError = error,
        supportingText = supporting?.let { { Text(it) } },
        keyboardOptions = if (label.contains("URL")) KeyboardOptions(keyboardType = KeyboardType.Uri) else KeyboardOptions.Default,
    )
}

@Composable
internal fun EnvironmentDialog(model: RecorderViewModel, dismiss: () -> Unit) {
    var create by rememberSaveable { mutableStateOf(false) }
    var store by rememberSaveable { mutableStateOf("") }
    var machine by rememberSaveable { mutableStateOf("") }
    var mic by rememberSaveable { mutableStateOf("") }
    var rating by rememberSaveable { mutableStateOf<Rating?>(null) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (create) "セッションを作成" else "録音環境") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (create) {
                    MasterInput("店", store, model.stores.map(Store::name)) { store = it }
                    MasterInput("機種", machine, model.machines.map(Machine::name)) { machine = it }
                    MasterInput("マイク（空欄なら店のマイク）", mic, model.mics.map(Mic::name)) { mic = it }
                    RatingChoice("環境評価", rating) { rating = it }
                } else {
                    TextButton(onClick = { model.selectEnvironment(null); dismiss() }) { Text("環境未設定で録音") }
                    model.sessions.forEach { session ->
                        val active = session.id == model.currentSessionId
                        Column(Modifier.fillMaxWidth().clickable(enabled = !model.savingLibrary) {
                            model.resumeEnvironment(session, dismiss)
                        }.padding(vertical = 8.dp)) {
                            Text(model.environmentLabel(session.id))
                            Text("${session.startedAt.takeDateLabel()}  ${if (active) "選択中" else if (session.startedAt.toLocalDate() != model.day) "引き継ぐ" else "選択"}",
                                style = MaterialTheme.typography.labelSmall)
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            if (create) {
                TextButton(enabled = !model.savingLibrary, onClick = { model.createSession(store, machine, mic, rating, dismiss) }) { Text("保存して選択") }
            } else TextButton(onClick = { create = true }) { Text("新しいセッション") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("閉じる") } },
    )
}

@Composable
private fun MasterInput(label: String, value: String, names: List<String>, update: (String) -> Unit) {
    var showNames by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value, update, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        trailingIcon = if (names.isEmpty()) null else {
            {
                TextButton(onClick = { showNames = true }) { Text("候補") }
                DropdownMenu(showNames, onDismissRequest = { showNames = false }) {
                    names.forEach { name ->
                        DropdownMenuItem(text = { Text(name) }, onClick = { update(name); showNames = false })
                    }
                }
            }
        },
    )
}

@Composable
internal fun GainSettings(model: RecorderViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Text("録音ゲイン", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GainMode.entries.forEach { mode ->
            FilterChip(selected = model.gainMode == mode, onClick = { model.selectGainMode(mode) }, label = { Text(mode.label) })
        }
    }
    RecordingGainControl(model, model.gainMode)
    TextButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "録音の詳細設定を閉じる" else "録音の詳細設定")
    }
    if (expanded) {
        val dynamics = model.captureDynamics
        val enabled = !model.recordingBusy
        if (model.gainMode == GainMode.AUTO) {
            DbControl("自動ゲインの目標（RMS）", "${dynamics.targetDbfs} dBFS", dynamics.targetDbfs, automaticTargetRange, enabled) {
                model.changeCaptureDynamics(model.captureDynamics.copy(targetDbfs = it))
            }
        }
        DbControl("録音ピークの上限", "${dynamics.ceilingDbfs} dBFS", dynamics.ceilingDbfs, limiterCeilingRange, enabled) {
            model.changeCaptureDynamics(model.captureDynamics.copy(ceilingDbfs = it))
        }
        DbControl("リミッターのかかり始め", "上限の ${dynamics.kneeDb} dB 手前", dynamics.kneeDb, limiterKneeRange, enabled) {
            model.changeCaptureDynamics(model.captureDynamics.copy(kneeDb = it))
        }
    }
}

@Composable
internal fun RecordingGainControl(model: RecorderViewModel, mode: GainMode) {
    val label = if (mode == GainMode.AUTO) "自動ゲイン補正" else "固定ゲイン"
    val range = if (mode == GainMode.AUTO) automaticGainRange else manualGainRange
    DbControl(label, "${model.gainDb.keyLabel()} dB", model.gainDb, range, !model.recordingBusy, model::setGainDb)
}

@Composable
internal fun PlaybackVolumeControl(model: RecorderViewModel) {
    val db = model.playbackGainDb
    val display = if (db == PLAYBACK_MUTE) "ミュート（−∞ dB）" else {
        val percent = amplitude(db) * 100
        val percentLabel = if (percent < 1) String.format(Locale.ROOT, "%.1f", percent) else percent.roundToInt().toString()
        "${db.keyLabel()} dB（$percentLabel%）"
    }
    DbControl("再生音量", display, db, playbackGainRange, onChange = model::changePlaybackGain)
    PlaybackGainNotice(model)
}

@Composable
private fun DbControl(
    label: String,
    display: String,
    value: Int,
    range: IntRange,
    enabled: Boolean = true,
    onChange: (Int) -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                Text(display, style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(
                onClick = { onChange(value - 1) }, enabled = enabled && value > range.first,
                modifier = Modifier.semantics { contentDescription = "$label を下げる" },
            ) { Text("−") }
            IconButton(
                onClick = { onChange(value + 1) }, enabled = enabled && value < range.last,
                modifier = Modifier.semantics { contentDescription = "$label を上げる" },
            ) { Text("+") }
        }
        Slider(
            value = value.toFloat(), onValueChange = { onChange(it.roundToInt()) }, enabled = enabled,
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

@Composable
internal fun ArtistList(model: RecorderViewModel, modifier: Modifier, open: (String) -> Unit) {
    val grouped = model.songs.groupingBy(Song::artist).eachCount().toSortedMap()
    LazyColumn(modifier.fillMaxSize()) {
        item { Text("アーティスト", Modifier.padding(20.dp), style = MaterialTheme.typography.headlineLarge) }
        items(grouped.keys.toList()) { artist ->
            Row(Modifier.fillMaxWidth().clickable { open(artist) }.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(artist, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text("${grouped.getValue(artist)} 曲")
            }
            HorizontalDivider(Modifier.padding(horizontal = 20.dp))
        }
    }
}

@Composable
internal fun SessionList(model: RecorderViewModel, modifier: Modifier, manage: () -> Unit) {
    LazyColumn(modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("セッション", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
                    IconButton(onClick = manage) { Icon(Icons.Default.Settings, contentDescription = "録音環境を選ぶ") }
                }
            }
        }
        items(model.sessions, key = { it.id }) { session ->
            val takes = model.recordings.filter { it.sessionId == session.id }
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                Text("${session.startedAt.takeDateLabel()}  ${model.environmentLabel(session.id)}", style = MaterialTheme.typography.titleMedium)
                takes.sortedBy { it.recordedAt.toInstant() }.mapNotNull { take ->
                    model.songs.find { it.id == take.songId }
                }.distinctBy(Song::id).forEach { song ->
                    TextButton(onClick = { model.openSong(song) }) { Text(song.title) }
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 20.dp))
        }
    }
}

internal fun rating(value: Int?) = Rating.entries.firstOrNull { it.value == value }
