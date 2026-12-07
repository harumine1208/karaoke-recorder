package com.karaokerecorder.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SongScreen(song: Song, model: RecorderViewModel) {
    var filter by rememberSaveable(song.id) { mutableStateOf<RecordingType?>(null) }
    var showEnvironment by rememberSaveable { mutableStateOf(false) }
    var editCompleteness by rememberSaveable { mutableStateOf(false) }
    val takes = model.recordings.filter { it.songId == song.id }.sortedByDescending { it.recordedAt.toInstant() }
    val best = takes.find { it.id == song.bestRecordingId }
    val ratingTake = takes.find { it.id == model.ratingRecordingId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("曲の詳細") },
                navigationIcon = {
                    IconButton(onClick = model::closeSong) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "全曲へ戻る")
                    }
                },
            )
        },
        bottomBar = { RecordPanel(model, openEnvironment = { showEnvironment = true }) },
    ) { padding ->
        LazyColumn(
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SongHeading(song) }
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 5.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = { editCompleteness = true }) {
                                Text("完成度 ${song.completeness.ratingLabel()}")
                            }
                            Text("一般受け ${song.generalAppeal.ratingLabel()}", Modifier.padding(end = 12.dp))
                        }
                        HorizontalDivider()
                        BestSummary(best, model)
                    }
                }
            }
            item { SongMetrics(song, model.keyShift) }
            item {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    Text("テイク", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("全部") })
                        RecordingType.entries.forEach { type ->
                            FilterChip(selected = filter == type, onClick = { filter = type }, label = { Text(type.label) })
                        }
                    }
                }
            }
            val visible = takes.filter { filter == null || it.type == filter }
            if (visible.isEmpty()) {
                item { Text("テイクはまだありません", Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }
            }
            items(visible, key = { it.id }) { take ->
                TakeRow(take, song.originalRange) { model.openRating(take.id) }
            }
            item { Box(Modifier.height(2.dp)) }
        }
    }

    if (showEnvironment) {
        AlertDialog(
            onDismissRequest = { showEnvironment = false },
            title = { Text("録音環境") },
            text = {
                Column {
                    listOf(true to "${DemoLibrary.store.name} / ${DemoLibrary.machine.name}", false to "環境未設定").forEach { (demo, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                model.selectEnvironment(demo)
                                showEnvironment = false
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = model.useDemoEnvironment == demo, onClick = null, modifier = Modifier.padding(12.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showEnvironment = false }) { Text("閉じる") } },
        )
    }
    if (editCompleteness) {
        var value by rememberSaveable(song.id) { mutableStateOf(song.completeness) }
        AlertDialog(
            onDismissRequest = { editCompleteness = false },
            title = { Text("完成度") },
            text = { RatingChoice("5段階評価", value) { value = it } },
            confirmButton = {
                TextButton(onClick = {
                    model.setCompleteness(song.id, value)
                    editCompleteness = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editCompleteness = false }) { Text("閉じる") } },
        )
    }
    if (ratingTake != null) {
        TakeDetails(ratingTake, model)
    }
}

@Composable
private fun SongHeading(song: Song) {
    val context = LocalContext.current
    val accent = when (song.artworkFile) {
        "sunny.webp" -> Color(0xFF7D9EB7)
        "thought.webp" -> Color(0xFF897385)
        "blue.webp" -> Color(0xFF5B9699)
        "bloom.webp" -> Color(0xFFAB8C66)
        else -> MaterialTheme.colorScheme.outline
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Jacket(song, 102.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(song.artist, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Text(song.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Box(Modifier.padding(top = 2.dp).width(28.dp).height(3.dp).background(accent, CircleShape))
            song.spotify?.let { track ->
                TextButton(onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, track.url.toUri()))
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "リンクを開けるアプリがありません", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Spotifyで開く") }
            }
        }
    }
}

@Composable
private fun BestSummary(best: Recording?, model: RecorderViewModel) {
    Row(
        modifier = Modifier.fillMaxWidth().then(
            if (best == null) Modifier else Modifier.clickable { model.openRating(best.id) },
        ).padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Favorite, contentDescription = null)
        Column(Modifier.weight(1f)) {
            Text("ベストテイク", style = MaterialTheme.typography.titleSmall)
            if (best == null) {
                Text("未選択", style = MaterialTheme.typography.bodySmall)
            } else {
                val environment = model.sessions.find { it.id == best.sessionId }?.environmentRating
                Text(
                    "${best.recordedAt.takeDateLabel()}　うまさ ${best.skillRating.ratingLabel()}　環境 ${environment.ratingLabel()}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (best != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

@Composable
private fun SongMetrics(song: Song, shift: Int) {
    val range = song.originalRange
    val values = with(song.difficulty) {
        listOf("低音" to low, "高音" to high, "リズム" to rhythm, "ペース" to pace, "ピッチ" to pitch, "テンション" to tension)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("総合難易度  ${song.difficulty.overall.ratingLabel()}", style = MaterialTheme.typography.titleMedium)
        values.forEach { (label, rating) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(label, Modifier.width(76.dp), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(
                    progress = { (rating?.value ?: 0) / 5f },
                    modifier = Modifier.weight(1f),
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
                Text(rating.ratingLabel(), Modifier.width(16.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
        Text(
            "最高音 ${range.highestAt(shift)?.noteLabel() ?: "—"}（原曲 ${range.highest?.noteLabel() ?: "—"}）",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "最低音 ${range.lowestAt(shift)?.noteLabel() ?: "—"}（原曲 ${range.lowest?.noteLabel() ?: "—"}）",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun TakeRow(take: Recording, range: VocalRange, open: () -> Unit) {
    val highest = range.highestAt(take.keyShift)?.noteLabel()
    val lowest = range.lowestAt(take.keyShift)?.noteLabel()
    Row(
        Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 20.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "${take.type.label} #${take.takeNumber}" + if (take.isBest) "　ベスト" else "",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                "${take.recordedAt.takeDateLabel()}　キー ${take.keyShift.keyLabel()}　${take.durationMs.durationLabel()}",
                style = MaterialTheme.typography.bodySmall,
            )
            if (lowest != null || highest != null) {
                Text("音域 ${lowest ?: "—"}〜${highest ?: "—"}", style = MaterialTheme.typography.bodySmall)
            }
        }
        Column {
            Text("うまさ ${take.skillRating.ratingLabel()}", style = MaterialTheme.typography.labelSmall)
            Text("ピッチ ${take.pitchRating.ratingLabel()}", style = MaterialTheme.typography.labelSmall)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

@Composable
private fun RecordPanel(model: RecorderViewModel, openEnvironment: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, tonalElevation = 2.dp) {
        Column(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    model.environmentLabel(preview = true),
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = openEnvironment) { Text("変更") }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                RecordingType.entries.forEach { type ->
                    FilterChip(selected = model.type == type, onClick = { model.type = type }, label = { Text(type.label) })
                }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    IconButton(onClick = { model.changeKey(-1) }, modifier = Modifier.width(35.dp)) {
                        Text("−", Modifier.semantics { contentDescription = "キーを下げる" })
                    }
                    Text("キー ${model.keyShift.keyLabel()}", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    IconButton(onClick = { model.changeKey(1) }, modifier = Modifier.width(35.dp)) {
                        Text("+", Modifier.semantics { contentDescription = "キーを上げる" })
                    }
                }
                Button(
                    onClick = model::start,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB72828), contentColor = Color.White),
                ) { Text("録音") }
            }
        }
    }
}

@Composable
private fun TakeDetails(take: Recording, model: RecorderViewModel) {
    var skill by rememberSaveable(take.id) { mutableStateOf(take.skillRating) }
    var pitch by rememberSaveable(take.id) { mutableStateOf(take.pitchRating) }
    var best by rememberSaveable(take.id) { mutableStateOf(take.isBest) }
    var purposes by rememberSaveable(take.id) { mutableStateOf(take.purposeTags.toList()) }
    var labels by rememberSaveable(take.id) { mutableStateOf(take.markers.map { it.label }) }
    var memos by rememberSaveable(take.id) { mutableStateOf(take.markers.map { it.memo }) }
    AlertDialog(
        onDismissRequest = model::dismissRating,
        title = { Text("${take.type.label} #${take.takeNumber}の評価") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                RatingChoice("うまさ", skill) { skill = it }
                RatingChoice("ピッチ", pitch) { pitch = it }
                if (take.type == RecordingType.REC) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = best, enabled = !take.isBest, onCheckedChange = { best = it })
                        Text(if (take.isBest) "現在のベスト" else "ベストにする")
                    }
                } else {
                    Text("目的タグ")
                    PracticePurpose.entries.forEach { purpose ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = purpose in purposes, onCheckedChange = { checked ->
                                purposes = if (checked) purposes + purpose else purposes - purpose
                            })
                            Text(purpose.label)
                        }
                    }
                }
                take.markers.forEachIndexed { index, marker ->
                    Text("マーカー ${marker.positionMs.durationLabel()}")
                    OutlinedTextField(
                        value = labels[index],
                        onValueChange = { label -> labels = labels.mapIndexed { i, value -> if (i == index) label else value } },
                        label = { Text("ラベル（サビ・ミスなど）") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = memos[index],
                        onValueChange = { memo -> memos = memos.mapIndexed { i, value -> if (i == index) memo else value } },
                        label = { Text("メモ") },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val markers = take.markers.mapIndexed { index, marker ->
                    marker.copy(label = labels[index], memo = memos[index])
                }
                if (best) model.setBest(take.id)
                model.updateTake(take.id, skill, pitch, markers, purposes.toSet())
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = model::dismissRating) { Text("閉じる") } },
    )
}

@Composable
private fun RatingChoice(label: String, rating: Rating?, select: (Rating?) -> Unit) {
    Column {
        Text(label)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Rating.entries.forEach { value ->
                FilterChip(
                    selected = rating == value,
                    onClick = { select(if (rating == value) null else value) },
                    label = { Text(value.value.toString()) },
                    modifier = Modifier.semantics { contentDescription = "$label ${value.value}" },
                )
            }
        }
    }
}
