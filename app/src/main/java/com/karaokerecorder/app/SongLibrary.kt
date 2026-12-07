package com.karaokerecorder.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.Collator
import java.time.OffsetDateTime
import java.util.Locale
import kotlin.math.roundToInt

private data class LibraryEntry(val song: Song, val takes: List<Recording>) {
    val lastTake = takes.maxOfOrNull { it.recordedAt.toInstant() }
}

private enum class SongSort(val label: String, val value: (LibraryEntry) -> Long?) {
    RECENT("最終録音日", { it.lastTake?.toEpochMilli() }),
    DIFFICULTY("総合難易度", { it.song.difficulty.overall?.value?.toLong() }),
    COMPLETENESS("完成度", { it.song.completeness?.value?.toLong() }),
    APPEAL("一般受け", { it.song.generalAppeal?.value?.toLong() }),
    LOW("低音", { it.song.difficulty.low?.value?.toLong() }),
    HIGH("高音", { it.song.difficulty.high?.value?.toLong() }),
    RHYTHM("リズム", { it.song.difficulty.rhythm?.value?.toLong() }),
    PACE("ペース", { it.song.difficulty.pace?.value?.toLong() }),
    PITCH("ピッチ", { it.song.difficulty.pitch?.value?.toLong() }),
    TENSION("テンション", { it.song.difficulty.tension?.value?.toLong() }),
    HIGHEST("換算後の最高音", { it.song.originalRange.highestAt(it.song.usualKeyShift ?: 0)?.toLong() }),
    LOWEST("換算後の最低音", { it.song.originalRange.lowestAt(it.song.usualKeyShift ?: 0)?.toLong() }),
    RANGE("音域の広さ", {
        val range = it.song.originalRange
        if (range.highest != null && range.lowest != null) (range.highest - range.lowest).toLong() else null
    }),
    COUNT("録音数", { it.takes.size.toLong() }),
    BEST("ベストのうまさ", { it.takes.find { take -> take.id == it.song.bestRecordingId }?.skillRating?.value?.toLong() }),
    TITLE("曲名", { null }),
}

private val ratingNames = listOf("総合難易度", "完成度", "一般受け")
private val allRatings = intArrayOf(1, 5, 1, 5, 1, 5)

@Composable
internal fun SongLibrary(model: RecorderViewModel, modifier: Modifier = Modifier, artist: String? = null, back: () -> Unit = {}) {
    var addSong by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(SongSort.RECENT) }
    var ascending by rememberSaveable { mutableStateOf(false) }
    var ranges by rememberSaveable { mutableStateOf(allRatings) }
    var older by rememberSaveable { mutableStateOf(false) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var showSort by rememberSaveable { mutableStateOf(false) }
    val collator = remember { Collator.getInstance(Locale.JAPANESE) }
    val now = OffsetDateTime.now()
    val takesBySong = remember(model.recordings) { model.recordings.groupBy { it.songId } }
    val results = model.songs.filter { artist == null || it.artist == artist }.map { LibraryEntry(it, takesBySong[it.id].orEmpty()) }
        .filter {
            it.song.title.contains(query.trim(), ignoreCase = true) ||
                it.song.artist.contains(query.trim(), ignoreCase = true)
        }
        .filter {
            val ratings = listOf(it.song.difficulty.overall, it.song.completeness, it.song.generalAppeal)
            ratings.withIndex().all { (index, rating) ->
                val range = ranges[index * 2]..ranges[index * 2 + 1]
                range == 1..5 || (rating != null && rating.value in range)
            } && (!older || it.lastTake == null || it.lastTake.isBefore(now.minusDays(30).toInstant()))
        }
        .sortedWith { first, second ->
            val left = sort.value(first)
            val right = sort.value(second)
            val byTitle = collator.compare(first.song.title, second.song.title)
            when {
                sort == SongSort.TITLE -> if (ascending) byTitle else -byTitle
                left == right -> byTitle
                left == null -> 1
                right == null -> -1
                ascending -> left.compareTo(right)
                else -> right.compareTo(left)
            }
        }

    LazyColumn(modifier.fillMaxSize()) {
        item {
            Column(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (artist != null) {
                        IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "アーティスト一覧") }
                    }
                    Text(artist ?: "全曲", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { addSong = true }, enabled = model.libraryReady) {
                        Icon(Icons.Default.Add, contentDescription = "曲を追加")
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("曲名・アーティストで検索") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    shape = MaterialTheme.shapes.medium,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("${results.size} 曲", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Box {
                        TextButton(onClick = { showSort = true }) {
                            Text(sort.label)
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
                        }
                        DropdownMenu(expanded = showSort, onDismissRequest = { showSort = false }) {
                            SongSort.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    onClick = {
                                        sort = option
                                        ascending = option == SongSort.TITLE
                                        showSort = false
                                    },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(if (ascending) "降順にする" else "昇順にする") },
                                onClick = {
                                    ascending = !ascending
                                    showSort = false
                                },
                            )
                        }
                    }
                    val filtered = older || !ranges.contentEquals(allRatings)
                    IconButton(
                        onClick = { showFilters = true },
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = if (filtered) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        ),
                    ) {
                        Icon(painterResource(R.drawable.ic_tune), contentDescription = if (filtered) "絞り込み中" else "絞り込み")
                    }
                }
            }
        }
        if (results.isEmpty()) {
            item {
                val empty = when {
                    !model.libraryReady -> "曲を読み込み中…"
                    model.songs.isEmpty() -> "曲を追加すると録音を始められます"
                    else -> "条件に合う曲がありません"
                }
                Text(empty, Modifier.padding(20.dp))
            }
        }
        items(results, key = { it.song.id }) { entry ->
            LibraryRow(entry) { model.openSong(entry.song) }
        }
    }

    if (addSong) SongEditor(null, artist.orEmpty(), model) { addSong = false }
    if (showFilters) {
        RatingFilters(ranges, older, onDismiss = { showFilters = false }) { applied, old ->
            ranges = applied
            older = old
            showFilters = false
        }
    }
}

@Composable
private fun LibraryRow(entry: LibraryEntry, open: () -> Unit) {
    val song = entry.song
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 20.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Jacket(song, 56.dp)
            Column(Modifier.weight(1f)) {
                Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.width(62.dp)) {
                Text("難易度 ${song.difficulty.overall.ratingLabel()}", style = MaterialTheme.typography.labelSmall)
                Text("完成度 ${song.completeness.ratingLabel()}", style = MaterialTheme.typography.labelSmall)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(Modifier.padding(horizontal = 20.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RatingFilters(
    ranges: IntArray,
    older: Boolean,
    onDismiss: () -> Unit,
    onApply: (IntArray, Boolean) -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf(ranges.copyOf()) }
    var oldOnly by rememberSaveable { mutableStateOf(older) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("絞り込み") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                ratingNames.forEachIndexed { i, name ->
                    val start = draft[i * 2]
                    val end = draft[i * 2 + 1]
                    Text("$name  $start〜$end")
                    RangeSlider(
                        value = start.toFloat()..end.toFloat(),
                        onValueChange = {
                            draft = draft.copyOf().apply {
                                this[i * 2] = it.start.roundToInt()
                                this[i * 2 + 1] = it.endInclusive.roundToInt()
                            }
                        },
                        steps = 3,
                        valueRange = 1f..5f,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = oldOnly, onCheckedChange = { oldOnly = it })
                    Text("30日以上録っていない曲")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(draft, oldOnly) }) { Text("適用") } },
        dismissButton = { TextButton(onClick = { onApply(allRatings, false) }) { Text("リセット") } },
    )
}
