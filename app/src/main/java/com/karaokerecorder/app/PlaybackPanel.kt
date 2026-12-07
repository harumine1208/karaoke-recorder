package com.karaokerecorder.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val SEEK_MS_PER_DP = 200
private const val ACCESSIBLE_SEEK_MS = 5_000L

@Composable
internal fun PlaybackIcon(playing: Boolean) {
    val description = if (playing) "一時停止" else "再生"
    if (playing) Icon(painterResource(R.drawable.ic_pause), contentDescription = description)
    else Icon(Icons.Default.PlayArrow, contentDescription = description)
}

@Composable
internal fun PlaybackPanel(model: RecorderViewModel) {
    val state = model.playback
    val takeId = state.takeId ?: return
    var showVolume by remember { mutableStateOf(false) }
    var down by remember(takeId) { mutableFloatStateOf(0f) }
    var sliderPosition by remember(takeId) { mutableStateOf<Long?>(null) }
    val position = sliderPosition ?: state.positionMs
    Surface(
        modifier = Modifier.offset { IntOffset(0, down.roundToInt()) }
            .pointerInput(takeId) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (down >= 48.dp.toPx()) model.dismissPlayback()
                        down = 0f
                    },
                    onDragCancel = { down = 0f },
                ) { _, delta -> down = (down + delta).coerceAtLeast(0f) }
            }
            .semantics {
                customActions = listOf(CustomAccessibilityAction("再生を閉じる") {
                    model.dismissPlayback()
                    true
                })
            },
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(state.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(state.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = model::togglePlayback) { PlaybackIcon(state.playing) }
                IconButton(onClick = { showVolume = true }) {
                    Icon(painterResource(R.drawable.ic_volume), contentDescription = "再生音量")
                }
            }
            PlaybackGainNotice(model)
            if (state.durationMs > 0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(position.durationLabel(), style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = (position.toFloat() / state.durationMs).coerceIn(0f, 1f),
                        onValueChange = { sliderPosition = (it * state.durationMs).roundToLong() },
                        onValueChangeFinished = {
                            sliderPosition?.let { model.seek(takeId, it) }
                            sliderPosition = null
                        },
                        modifier = Modifier.weight(1f).height(36.dp).semantics { contentDescription = "再生位置" },
                    )
                    Text(state.durationMs.durationLabel(), style = MaterialTheme.typography.labelSmall)
                }
                SeekHandle(takeId, state, model)
            }
        }
    }
    if (showVolume) {
        AlertDialog(
            onDismissRequest = { showVolume = false },
            title = { Text("再生音量") },
            text = { Column { PlaybackVolumeControl(model) } },
            confirmButton = {
                IconButton(onClick = { showVolume = false }) { Icon(Icons.Default.Close, contentDescription = "閉じる") }
            },
        )
    }
}

@Composable
internal fun PlaybackGainNotice(model: RecorderViewModel) {
    if (model.playback.takeId == null) return
    model.playbackGainFallback?.let { fallback ->
        Text(
            fallback.message,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun SeekHandle(takeId: String, state: PlaybackState, model: RecorderViewModel) {
    val latest by rememberUpdatedState(state)
    var startPosition by remember(takeId) { mutableStateOf<Long?>(null) }
    var displacement by remember(takeId) { mutableFloatStateOf(0f) }
    var resume by remember(takeId) { mutableStateOf(false) }
    DisposableEffect(takeId) {
        onDispose { if (resume) model.resumeAfterScrub(takeId) }
    }
    val railColor = MaterialTheme.colorScheme.outline
    val handleColor = MaterialTheme.colorScheme.onSurface
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            if (displacement != 0f) {
                drawLine(
                    railColor,
                    center,
                    center + Offset(displacement.coerceIn(-center.x, center.x), 0f),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        Box(
            Modifier.size(width = 96.dp, height = 48.dp)
                .pointerInput(takeId) {
                    fun finish() {
                        if (resume) model.resumeAfterScrub(takeId)
                        resume = false
                        startPosition = null
                        displacement = 0f
                    }
                    detectHorizontalDragGestures(
                        onDragStart = {
                            startPosition = latest.positionMs
                            resume = model.beginScrub(takeId)
                        },
                        onDragEnd = ::finish,
                        onDragCancel = {
                            startPosition?.let { model.seek(takeId, it) }
                            finish()
                        },
                    ) { _, delta ->
                        displacement += delta
                        startPosition?.let { start ->
                            val changeMs = (displacement / density * SEEK_MS_PER_DP).roundToLong()
                            model.seek(takeId, start + changeMs)
                        }
                    }
                }
                .semantics {
                    contentDescription = "左右にドラッグして再生位置を移動"
                    customActions = listOf(
                        CustomAccessibilityAction("5秒戻る") {
                            model.seek(takeId, latest.positionMs - ACCESSIBLE_SEEK_MS)
                            true
                        },
                        CustomAccessibilityAction("5秒進む") {
                            model.seek(takeId, latest.positionMs + ACCESSIBLE_SEEK_MS)
                            true
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_scrub),
                contentDescription = null,
                modifier = Modifier.offset { IntOffset(displacement.roundToInt(), 0) },
                tint = handleColor,
            )
        }
    }
}
