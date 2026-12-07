package com.karaokerecorder.app

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.io.FileNotFoundException
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val noteNames = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
private val takeDate = DateTimeFormatter.ofPattern("M/d HH:mm", Locale.JAPAN)

internal fun Int.keyLabel() = if (this > 0) "+$this" else toString()
internal fun Int.noteLabel() = noteNames[Math.floorMod(this, 12)] + (Math.floorDiv(this, 12) - 1)
internal fun Rating?.ratingLabel() = this?.value?.toString() ?: "—"
internal fun OffsetDateTime.takeDateLabel(): String = format(takeDate)
internal fun Long.durationLabel(): String {
    val seconds = this / 1000
    return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}

@Composable
internal fun Jacket(song: Song, size: Dp) {
    val assets = LocalContext.current.assets
    val bitmap = remember(assets, song.artworkFile) {
        song.artworkFile?.let { path ->
            try {
                assets.open("artwork/$path").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
            } catch (_: FileNotFoundException) {
                null
            }
        }
    }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap == null) {
            Icon(Icons.AutoMirrored.Filled.List, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Image(bitmap, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
    }
}
