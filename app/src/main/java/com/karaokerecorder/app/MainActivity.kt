package com.karaokerecorder.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.view.OrientationEventListener
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider

private val RecorderColors = darkColorScheme(
    primary = Color(0xFFE5E5E5), onPrimary = Color(0xFF202020),
    primaryContainer = Color(0xFF383838), onPrimaryContainer = Color(0xFFF0F0F0),
    secondaryContainer = Color(0xFF383838), onSecondaryContainer = Color(0xFFF0F0F0),
    surface = Color(0xFF141414), onSurface = Color(0xFFF0F0F0),
    surfaceVariant = Color(0xFF292929), onSurfaceVariant = Color(0xFFB8B8B8),
    surfaceContainerLowest = Color(0xFF101010), surfaceContainer = Color(0xFF202020),
    surfaceContainerHigh = Color(0xFF282828), outline = Color(0xFF8E8E8E),
    background = Color(0xFF141414), onBackground = Color(0xFFF0F0F0),
)

internal val RecordingRed = Color(0xFFE64040)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val systemBars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = systemBars, navigationBarStyle = systemBars)
        val model = ViewModelProvider(this)[RecorderViewModel::class.java]
        setContent {
            val recording = model.draft != null
            val orientation = when {
                !recording -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                model.landscape && model.reverseOrientation -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                model.landscape -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                model.reverseOrientation -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
                else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            if (recording) {
                DisposableEffect(model) {
                    val sensor = object : OrientationEventListener(this@MainActivity) {
                        override fun onOrientationChanged(orientation: Int) = model.updateOrientation(orientation)
                    }
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME && sensor.canDetectOrientation()) sensor.enable()
                        if (event == Lifecycle.Event.ON_PAUSE) sensor.disable()
                    }
                    lifecycle.addObserver(observer)
                    onDispose {
                        lifecycle.removeObserver(observer)
                        sensor.disable()
                    }
                }
            }
            LaunchedEffect(orientation) {
                if (requestedOrientation != orientation) requestedOrientation = orientation
            }
            val keepScreenOn = recording || model.playback.playing
            SideEffect {
                if (keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            MaterialTheme(colorScheme = RecorderColors) {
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
                val playbackFailure by PlaybackDiagnostics.failure.collectAsState()
                playbackFailure?.let { PlaybackFailureDialog(it) }
            }
        }
    }
}

@Composable
private fun PlaybackFailureDialog(details: String) {
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    AlertDialog(
        onDismissRequest = PlaybackDiagnostics::clear,
        title = { Text("再生エラー") },
        text = { Text(details, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = PlaybackDiagnostics::clear) { Text("閉じる") }
        },
        dismissButton = {
            TextButton(onClick = { clipboard?.setPrimaryClip(ClipData.newPlainText("再生エラー", details)) }) {
                Text("詳細をコピー")
            }
        },
    )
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
            BackHandler(onBack = model::discard)
            RecordingScreen(song, active, model)
        }
        else -> {
            var environment by rememberSaveable { mutableStateOf(false) }
            BackHandler(song != null || tab != Tab.SONGS) {
                when {
                    song != null -> model.closeSong()
                    artist != null -> artist = null
                    else -> tab = Tab.SONGS
                }
            }
            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    Column {
                        PlaybackPanel(model)
                        if (song != null) {
                            RecordPanel(model, openEnvironment = { environment = true }, startRecording)
                        } else {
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
                        }
                    }
                },
            ) { padding ->
                val content = Modifier.padding(padding)
                if (song != null) {
                    SongScreen(song, model, content)
                } else {
                    LibraryScreen(model, tab, artist, { artist = it }, content) { environment = true }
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

@Composable
private fun LibraryScreen(
    model: RecorderViewModel,
    tab: Tab,
    artist: String?,
    selectArtist: (String?) -> Unit,
    modifier: Modifier,
    openEnvironment: () -> Unit,
) {
    val content = modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
    when (tab) {
        Tab.SONGS -> SongLibrary(model, content)
        Tab.ARTISTS -> {
            if (artist == null) ArtistList(model, content, selectArtist)
            else SongLibrary(model, content, artist) { selectArtist(null) }
        }
        Tab.SESSIONS -> SessionList(model, content, openEnvironment)
        Tab.SETTINGS -> Column(content.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("設定", style = MaterialTheme.typography.headlineLarge)
            GainSettings(model)
            PlaybackVolumeControl(model)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (model.savingLibrary) "読み込み中…" else "録音フォルダから索引を復元", Modifier.weight(1f))
                IconButton(onClick = model::restoreLibrary, enabled = !model.savingLibrary && model.libraryReady) {
                    Icon(Icons.Default.Refresh, contentDescription = "録音フォルダから索引を復元")
                }
            }
        }
    }
}
