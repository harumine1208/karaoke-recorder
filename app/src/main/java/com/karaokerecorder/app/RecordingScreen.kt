package com.karaokerecorder.app

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

@Composable
internal fun RecordingScreen(song: Song, draft: RecordingDraft, model: RecorderViewModel) {
    var elapsed by remember(draft.startedAtMs) { mutableLongStateOf(draft.elapsedMs()) }
    LaunchedEffect(draft.startedAtMs) {
        while (isActive) {
            elapsed = draft.elapsedMs()
            delay(100)
        }
    }
    val levels = model.capture?.levels?.collectAsState()?.value ?: AudioLevels()
    val haptic = LocalHapticFeedback.current

    Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = MaterialTheme.colorScheme.onSurface) {
        if (model.locked) {
            Box(
                Modifier.fillMaxSize()
                    .combinedClickable(
                        onClick = {},
                        onLongClickLabel = "操作ロックを解除",
                        onLongClick = model::unlock,
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(elapsed.durationLabel(), fontFamily = FontFamily.Monospace, color = Color(0xFFA3A3A3))
                    Text("長押しでロック解除", style = MaterialTheme.typography.bodySmall, color = Color(0xFF8A8A8A))
                }
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                val wide = maxWidth >= 560.dp && maxWidth > maxHeight
                Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 10.dp)) {
                        if (wide) {
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Column(Modifier.weight(1f)) { RecordingHeader(song, draft, model, elapsed) }
                                Column(Modifier.weight(1f)) {
                                    SignalPreview(draft, elapsed, levels)
                                    RecordingGainControl(model, draft.gain)
                                }
                            }
                        } else {
                            RecordingHeader(song, draft, model, elapsed)
                            SignalPreview(draft, elapsed, levels)
                            RecordingGainControl(model, draft.gain)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    RecordControls(draft, model) {
                        model.addMarker()
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                }
            }
        }
    }

}

@Composable
private fun RecordingHeader(song: Song, draft: RecordingDraft, model: RecorderViewModel, elapsed: Long) {
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(9.dp).background(RecordingRed, CircleShape))
            Text(if (model.recordingBusy) "処理中…" else "録音中", style = MaterialTheme.typography.labelLarge, color = Color(0xFFFF7777))
        }
        Text(
            elapsed.durationLabel(),
            style = MaterialTheme.typography.displayMedium,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
        )
        Text(song.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("${song.artist}　${draft.type.label} / キー ${draft.keyShift.keyLabel()}", style = MaterialTheme.typography.bodyMedium)
        Text(
            draft.environment?.label() ?: "環境未設定",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SignalPreview(draft: RecordingDraft, elapsed: Long, levels: AudioLevels) {
    val channels = draft.type.channels
    val stereo = channels == AudioChannels.STEREO
    val estimatedMb = elapsed / 1000.0 * channels.bitrateKbps / 8000
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Meter(if (stereo) "L" else "MONO", levels.leftDb)
            if (stereo) Meter("R", levels.rightDb)
            Text("ピーク ${levels.peakDb} dBFS / 入力クリップ ${levels.clippedBlocks} / ピーク抑制 ${levels.limitedBlocks}",
                style = MaterialTheme.typography.labelSmall,
                color = if (levels.clippedBlocks > 0) Color(0xFFFF7777) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val appliedGain = levels.gainDb?.let { String.format(Locale.ROOT, "%+.1f dB", it) } ?: "—"
    Text(
        "適用ゲイン ${draft.gain.label} $appliedGain　" + String.format(Locale.ROOT, "%s 48 kHz　%.1f MB（概算）",
            channels.label, estimatedMb),
        Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (stereo) Text("ステレオ録音ではスマホを横向きに置く", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Meter(channel: String, db: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(channel, Modifier.width(38.dp), style = MaterialTheme.typography.labelSmall)
        LinearProgressIndicator(
            progress = { ((db + 60) / 60f).coerceIn(0f, 1f) },
            modifier = Modifier.weight(1f),
            trackColor = Color(0xFF474747),
        )
        Text("$db dB", Modifier.width(46.dp), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun RecordControls(draft: RecordingDraft, model: RecorderViewModel, addMarker: () -> Unit) {
    val enabled = !model.recordingBusy
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = addMarker, enabled = enabled) {
            Icon(Icons.Default.Place, contentDescription = "マーカーを追加（${draft.markers.size}件）")
        }
        IconButton(onClick = model::rotate, enabled = enabled) {
            Icon(painterResource(R.drawable.ic_rotate), contentDescription = if (model.landscape) "縦向きに切替" else "横向きに切替")
        }
        IconButton(onClick = model::lock, enabled = enabled) {
            Icon(Icons.Default.Lock, contentDescription = "操作をロック")
        }
        IconButton(onClick = model::discard, enabled = enabled) {
            Icon(Icons.Default.Close, contentDescription = "録音を中止")
        }
        IconButton(onClick = model::retake, enabled = enabled) {
            Icon(Icons.Default.Refresh, contentDescription = "リテイク")
        }
        FilledIconButton(
            onClick = model::stop,
            enabled = enabled,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFFB72828), contentColor = Color.White),
        ) {
            Icon(painterResource(R.drawable.ic_stop), contentDescription = "停止して保存")
        }
    }
}
