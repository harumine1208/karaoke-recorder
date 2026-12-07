package com.karaokerecorder.app

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun RecordingScreen(song: Song, draft: RecordingDraft, model: RecorderViewModel) {
    var elapsed by remember(draft.startedAtMs) { mutableLongStateOf(draft.elapsedMs()) }
    LaunchedEffect(draft.startedAtMs) {
        while (isActive) {
            elapsed = draft.elapsedMs()
            delay(100)
        }
    }
    val haptic = LocalHapticFeedback.current

    Surface(Modifier.fillMaxSize(), color = if (model.locked) Color.Black else MaterialTheme.colorScheme.surface) {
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
                                Column(Modifier.weight(1f)) { SignalPreview(draft.type.channels, elapsed) }
                            }
                        } else {
                            RecordingHeader(song, draft, model, elapsed)
                            SignalPreview(draft.type.channels, elapsed)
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

    model.confirmation?.let { confirmation ->
        val discard = confirmation == RecordingConfirmation.DISCARD
        AlertDialog(
            onDismissRequest = model::dismissConfirmation,
            title = { Text(if (discard) "録音を中止しますか？" else "リテイクしますか？") },
            text = { Text(if (discard) "今のテイクを破棄して曲画面に戻ります。" else "今のテイクを破棄し、同じ設定で録音をやり直します。") },
            confirmButton = { TextButton(onClick = model::confirm) { Text(if (discard) "中止する" else "やり直す") } },
            dismissButton = { TextButton(onClick = model::dismissConfirmation) { Text("録音に戻る") } },
        )
    }
}

@Composable
private fun RecordingHeader(song: Song, draft: RecordingDraft, model: RecorderViewModel, elapsed: Long) {
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(9.dp).background(RecordingRed, CircleShape))
            Text("録音中", style = MaterialTheme.typography.labelLarge, color = Color(0xFFFF7777))
            Text("シミュレーション", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            "${model.environmentLabel(draft.sessionId)} / ${model.micLabel(draft.sessionId)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SignalPreview(channels: AudioChannels, elapsed: Long) {
    val phase = elapsed / 340f
    val right = channels == AudioChannels.STEREO
    val waveform = Color(0xFFB4B4B4)
    val estimatedMb = elapsed / 1000.0 * channels.bitrateKbps / 8000
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.fillMaxWidth().height(68.dp)) {
                val center = size.height / 2
                drawLine(waveform.copy(alpha = 0.22f), Offset(0f, center), Offset(size.width, center), 1.dp.toPx())
                val bars = (size.width / 5.dp.toPx()).roundToInt().coerceAtLeast(2)
                for (index in 0 until bars) {
                    val x = size.width * (index + 0.5f) / bars
                    val amplitude = (0.12f + 0.78f * abs(sin(index * 0.49f + phase) * sin(index * 0.23f - phase))) * center
                    drawLine(waveform, Offset(x, center - amplitude), Offset(x, center + amplitude), 2.dp.toPx())
                }
            }
            Meter(if (right) "L" else "MONO", -8 + (sin(phase) * 3).roundToInt())
            if (right) Meter("R", -10 + (sin(phase + 0.8f) * 3).roundToInt())
            Text("ピーク −5 dB / クリップ 0 回", style = MaterialTheme.typography.labelSmall)
        }
    }
    Text(
        "ゲイン オート　${channels.label} 48 kHz　" + String.format(Locale.ROOT, "%.1f MB（概算）", estimatedMb),
        Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (right) {
        Text("ステレオ録音ではスマホを横向きに置く", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Meter(channel: String, db: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(channel, Modifier.width(38.dp), style = MaterialTheme.typography.labelSmall)
        LinearProgressIndicator(
            progress = { (db + 30) / 30f },
            modifier = Modifier.weight(1f),
            trackColor = Color(0xFF474747),
        )
        Text("$db dB", Modifier.width(46.dp), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun RecordControls(draft: RecordingDraft, model: RecorderViewModel, addMarker: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = addMarker) {
                Text(if (draft.markers.isEmpty()) "マーカー" else "マーカー ${draft.markers.size}")
            }
            Row {
                TextButton(onClick = model::rotate) { Text("回転") }
                TextButton(onClick = model::lock) { Text("ロック") }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            TextButton(onClick = { model.ask(RecordingConfirmation.DISCARD) }) { Text("中止") }
            OutlinedButton(onClick = { model.ask(RecordingConfirmation.RETAKE) }) { Text("リテイク") }
            Button(
                onClick = model::stop,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB72828), contentColor = Color.White),
            ) { Text("停止して保存") }
        }
    }
}
