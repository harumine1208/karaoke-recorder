package com.karaokerecorder.app

import android.content.pm.ActivityInfo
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
                KaraokeApp(model)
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
private fun KaraokeApp(model: RecorderViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.SONGS) }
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
            SongScreen(song, model)
        }
        else -> {
            BackHandler(tab != Tab.SONGS) { tab = Tab.SONGS }
            Scaffold(
                bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                        Tab.entries.forEach { item ->
                            NavigationBarItem(
                                selected = item == tab,
                                onClick = { tab = item },
                                icon = { Icon(item.icon, contentDescription = null) },
                                label = { Text(item.label) },
                            )
                        }
                    }
                },
            ) { padding ->
                if (tab == Tab.SONGS) {
                    SongLibrary(model, Modifier.padding(padding))
                } else {
                    Column(
                        Modifier.fillMaxSize().padding(padding),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(tab.icon, contentDescription = null)
                        Text(tab.label, style = MaterialTheme.typography.headlineSmall)
                        Text("準備中", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
