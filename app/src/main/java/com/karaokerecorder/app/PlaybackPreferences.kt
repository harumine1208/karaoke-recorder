package com.karaokerecorder.app

import android.content.SharedPreferences
import kotlin.math.roundToInt

internal const val PLAYBACK_VOLUME_PREF = "playback_volume_percent"

internal fun SharedPreferences.readPlaybackVolume(): Int {
    if (contains(PLAYBACK_VOLUME_PREF)) return getInt(PLAYBACK_VOLUME_PREF, 100).coerceIn(0, 100)
    if (!contains("playback_gain_db")) return getInt("playback_volume", 100).coerceIn(0, 100)
    val db = getInt("playback_gain_db", 0).coerceIn(-61, 0)
    return if (db == -61) 0 else (amplitude(db) * 100).roundToInt()
}
