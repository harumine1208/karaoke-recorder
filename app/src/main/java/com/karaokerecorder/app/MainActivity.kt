package com.karaokerecorder.app

import android.Manifest
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider

private val LightColors = lightColorScheme(
    primary = Color(0xFF262626), onPrimary = Color.White,
    primaryContainer = Color(0xFFE9E9E6), onPrimaryContainer = Color(0xFF202020),
    secondaryContainer = Color(0xFFE6E6E3), onSecondaryContainer = Color(0xFF232323),
    surface = Color(0xFFF7F7F5), onSurface = Color(0xFF202020),
    surfaceVariant = Color(0xFFEBEBE8), onSurfaceVariant = Color(0xFF565655),
    surfaceContainer = Color(0xFFF0F0ED), surfaceContainerHigh = Color(0xFFE9E9E6),
    surfaceContainerLowest = Color.White,
    background = Color(0xFFF7F7F5), onBackground = Color(0xFF202020),
    outline = Color(0xFF777775), outlineVariant = Color(0xFFDBDBD7),
)

private val RecordingColors = darkColorScheme(
    primary = Color(0xFFE5E5E5), onPrimary = Color(0xFF202020),
    surface = Color(0xFF141414), onSurface = Color(0xFFF0F0F0),
    surfaceVariant = Color(0xFF292929), onSurfaceVariant = Color(0xFFB8B8B8),
    surfaceContainerHigh = Color(0xFF262626), outline = Color(0xFF8E8E8E),
    background = Color(0xFF141414), onBackground = Color(0xFFF0F0F0),
)

internal val RecordingRed = Color(0xFFE64040)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val model = ViewModelProvider(this)[RecorderViewModel::class.java]
        setContent {
            val recording = model.draft != null
            val orientation = if (recording) {
                when (model.rotation) {
                    RecorderRotation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    RecorderRotation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    RecorderRotation.REVERSE_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
                    RecorderRotation.REVERSE_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                }
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            LaunchedEffect(orientation) {
                if (requestedOrientation != orientation) requestedOrientation = orientation
            }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !recording
                    isAppearanceLightNavigationBars = !recording
                }
            }
            MaterialTheme(colorScheme = if (recording) RecordingColors else LightColors) {
                val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                    if (granted) model.start() else model.showMessage("録音にはマイクの許可が必要です。端末のアプリ設定からも許可できます")
                }
                val message = model.message
                LaunchedEffect(message) {
                    if (message != null) {
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                        model.clearMessage()
                    }
                }
                KaraokeApp(model) {
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        model.start()
                    } else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    SONGS("曲", Icons.AutoMirrored.Filled.List),
    ARTISTS("アーティスト", Icons.Default.Person),
    SESSIONS("セッション", Icons.Default.DateRange),
    SETTINGS("設定", Icons.Default.Settings),
}

@Composable
private fun KaraokeApp(model: RecorderViewModel, startRecording: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(Tab.SONGS) }
    var artist by rememberSaveable { mutableStateOf<String?>(null) }
    val song = model.songs.find { it.id == model.selectedSongId }
    val active = model.draft
    when {
        active != null && song != null -> {
            BackHandler {
                model.ask(RecordingConfirmation.DISCARD)
            }
            RecordingScreen(song, active, model)
        }
        song != null -> {
            BackHandler(onBack = model::closeSong)
            SongScreen(song, model, startRecording)
        }
        else -> {
            var environment by rememberSaveable { mutableStateOf(false) }
            BackHandler(tab != Tab.SONGS) { if (artist != null) artist = null else tab = Tab.SONGS }
            Scaffold(
                bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                        Tab.entries.forEach { item ->
                            NavigationBarItem(
                                selected = item == tab,
                                onClick = { tab = item; artist = null },
                                icon = { Icon(item.icon, contentDescription = null) },
                                label = { Text(item.label) },
                            )
                        }
                    }
                },
            ) { padding ->
                val content = Modifier.padding(padding)
                when (tab) {
                    Tab.SONGS -> SongLibrary(model, content)
                    Tab.ARTISTS -> {
                        val selected = artist
                        if (selected == null) ArtistList(model, content) { artist = it }
                        else SongLibrary(model, content, selected) { artist = null }
                    }
                    Tab.SESSIONS -> SessionList(model, content) { environment = true }
                    Tab.SETTINGS -> Column(content.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("設定", style = MaterialTheme.typography.headlineLarge)
                        GainSettings(model)
                        Button(onClick = model::restoreLibrary, enabled = !model.savingLibrary && model.libraryReady) {
                            Text(if (model.savingLibrary) "読み込み中…" else "録音フォルダから索引を復元")
                        }
                    }
                }
            }
            if (environment) EnvironmentDialog(model) { environment = false }
        }
    }
    if (model.pendingSave != null && !model.recordingBusy) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("録音の保存に失敗しました") },
            text = { Text("もう一度保存するか、この録音を破棄してください。") },
            confirmButton = { TextButton(onClick = model::retrySave) { Text("保存を再試行") } },
            dismissButton = { TextButton(onClick = model::discardPending) { Text("破棄") } },
        )
    }
}
