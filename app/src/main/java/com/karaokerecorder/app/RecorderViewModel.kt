package com.karaokerecorder.app

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

internal data class RecordingDraft(
    val song: Song,
    val environment: TakeEnvironment?,
    val type: RecordingType,
    val keyShift: Int,
    val gain: GainMode,
    val gainDb: Int,
    val dynamics: CaptureDynamics,
    val recordedAt: OffsetDateTime = OffsetDateTime.now(),
    val startedAtMs: Long = SystemClock.elapsedRealtime(),
    val markers: List<Marker> = emptyList(),
) {
    fun elapsedMs() = SystemClock.elapsedRealtime() - startedAtMs
}

internal data class PlaybackState(
    val takeId: String? = null,
    val title: String = "",
    val subtitle: String = "",
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
)

internal data class TakeEnvironment(
    val session: Session,
    val store: Store?,
    val machine: Machine?,
    val mic: Mic?,
) {
    fun label() = listOfNotNull(store?.name, machine?.name, mic?.name ?: DEFAULT_MIC,
        session.environmentRating?.let { "環境 ${it.value}/5" }).joinToString(" / ")
}

internal const val DEFAULT_MIC = "店のマイク（型番不明）"

internal class RecorderViewModel(private val app: Application) : AndroidViewModel(app) {
    private val database = LibraryDatabase.open(app)
    private val dao = database.library()
    private val files = TakeFiles(app)
    private val catalog = LibraryCatalog(files)
    private val prefs = app.getSharedPreferences("recorder", 0)
    private val previousKeys = mutableMapOf<String, Int>()
    private val captureIntent = Intent(app, CaptureService::class.java)
    private var selectedSessionId by mutableStateOf(prefs.getString("session", null))
    var day by mutableStateOf(LocalDate.now())
        private set
    var songs by mutableStateOf(emptyList<Song>())
        private set
    var recordings by mutableStateOf(emptyList<Recording>())
        private set
    var sessions by mutableStateOf(emptyList<Session>())
        private set
    var stores by mutableStateOf(emptyList<Store>())
        private set
    var machines by mutableStateOf(emptyList<Machine>())
        private set
    var mics by mutableStateOf(emptyList<Mic>())
        private set
    var selectedSongId by mutableStateOf<String?>(null)
        private set
    var type by mutableStateOf(RecordingType.entries.firstOrNull { it.name == prefs.getString("type", null) } ?: RecordingType.PRACTICE)
        private set
    var gainMode by mutableStateOf(if (prefs.getBoolean("auto_gain", true)) GainMode.AUTO else GainMode.MANUAL)
        private set
    private var manualDb by mutableIntStateOf(prefs.getInt("manual_db", DEFAULT_MANUAL_GAIN_DB).coerceIn(manualGainRange))
    private var autoOffsetDb by mutableIntStateOf(prefs.getInt("auto_offset_db", 0).coerceIn(automaticGainRange))
    val gainDb: Int
        get() = if ((draft?.gain ?: gainMode) == GainMode.AUTO) autoOffsetDb else manualDb
    var captureDynamics by mutableStateOf(CaptureDynamics().let { defaults ->
        CaptureDynamics(
            prefs.getInt("auto_target_dbfs", defaults.targetDbfs).coerceIn(automaticTargetRange),
            prefs.getInt("limiter_ceiling_dbfs", defaults.ceilingDbfs).coerceIn(limiterCeilingRange),
            prefs.getInt("limiter_knee_db", defaults.kneeDb).coerceIn(limiterKneeRange),
        )
    })
        private set
    var playbackVolume by mutableIntStateOf(prefs.readPlaybackVolume())
        private set
    var keyShift by mutableIntStateOf(0)
        private set
    var draft by mutableStateOf<RecordingDraft?>(null)
        private set
    var capture by mutableStateOf<AudioCapture?>(null)
        private set
    var recordingBusy by mutableStateOf(false)
        private set
    var savingLibrary by mutableStateOf(false)
        private set
    var ratingRecordingId by mutableStateOf<String?>(null)
        private set
    var landscape by mutableStateOf(prefs.getBoolean("record_landscape", false))
        private set
    var reverseOrientation by mutableStateOf(false)
        private set
    private var orientationDegrees = -1
    var locked by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var libraryReady by mutableStateOf(false)
        private set
    var pendingSave by mutableStateOf<PendingTake?>(null)
        private set
    val currentSessionId: String?
        get() = sessions.find { it.id == selectedSessionId && it.startedAt.toLocalDate() == day }?.id

    var playback by mutableStateOf(PlaybackState())
        private set
    private var player: MediaController? = null
    private var playbackConnectionError: Exception? = null
    private var deletingTakeId: String? = null
    private val controllerFuture = MediaController.Builder(
        app, SessionToken(app, ComponentName(app, PlaybackService::class.java)),
    ).buildAsync()

    init {
        observe { combine(dao.songs(), dao.recordings()) { songs, takes -> songs to takes }.collect { (rows, takes) ->
            songs = rows.map(SongRow::model)
            val bestBySong = rows.associate { it.id to it.bestRecordingId }
            recordings = takes.map { it.model(bestBySong[it.songId]) }
            libraryReady = true
        } }
        observe { dao.sessions().collect { sessions = it.map(SessionRow::model).sortedByDescending { s -> s.startedAt.toInstant() } } }
        observe { dao.stores().collect { stores = it } }
        observe { dao.machines().collect { machines = it } }
        observe { dao.mics().collect { mics = it.map(MicRow::model) } }
        controllerFuture.addListener({
            if (!controllerFuture.isCancelled) {
                try {
                    val controller = controllerFuture.get()
                    controller.volume = playbackVolume / 100f
                    controller.addListener(object : Player.Listener {
                        override fun onEvents(player: Player, events: Player.Events) = readPlayback()
                    })
                    player = controller
                    readPlayback()
                } catch (error: Exception) {
                    playbackConnectionError = error
                    PlaybackDiagnostics.report("プレイヤーに接続できませんでした", error, preservePrevious = true)
                }
            }
        }, ContextCompat.getMainExecutor(app))
        viewModelScope.launch {
            while (isActive) {
                if (player?.isPlaying == true) readPlayback()
                day = LocalDate.now()
                delay(250)
            }
        }
    }

    private fun observe(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            report("データを読み込めませんでした", error)
        }
    }

    fun openSong(song: Song) {
        selectedSongId = song.id
        keyShift = previousKeys[song.id] ?: lastKey(song) ?: song.usualKeyShift ?: 0
    }

    private fun lastKey(song: Song) = recordings.filter { it.songId == song.id }
        .maxByOrNull { it.recordedAt.toInstant() }?.keyShift

    fun closeSong() {
        if (!recordingBusy && pendingSave == null) {
            selectedSongId = null
            ratingRecordingId = null
        }
    }

    fun changeKey(semitones: Int) {
        val songId = selectedSongId ?: return
        keyShift = (keyShift + semitones).coerceIn(-24, 24)
        previousKeys[songId] = keyShift
    }

    fun selectType(type: RecordingType) {
        this.type = type
        prefs.edit { putString("type", type.name) }
    }

    fun selectGainMode(mode: GainMode) {
        if (draft != null || recordingBusy) return
        gainMode = mode
        prefs.edit { putBoolean("auto_gain", mode == GainMode.AUTO) }
    }

    fun setGainDb(value: Int) {
        if (locked || recordingBusy) return
        val automatic = (draft?.gain ?: gainMode) == GainMode.AUTO
        val db = value.coerceIn(if (automatic) automaticGainRange else manualGainRange)
        if (automatic) {
            autoOffsetDb = db
            prefs.edit { putInt("auto_offset_db", db) }
        } else {
            manualDb = db
            prefs.edit { putInt("manual_db", db) }
        }
        capture?.gainDb = db
    }

    fun changeCaptureDynamics(settings: CaptureDynamics) {
        if (draft != null || recordingBusy) return
        captureDynamics = CaptureDynamics(
            settings.targetDbfs.coerceIn(automaticTargetRange),
            settings.ceilingDbfs.coerceIn(limiterCeilingRange),
            settings.kneeDb.coerceIn(limiterKneeRange),
        )
        prefs.edit {
            putInt("auto_target_dbfs", captureDynamics.targetDbfs)
            putInt("limiter_ceiling_dbfs", captureDynamics.ceilingDbfs)
            putInt("limiter_knee_db", captureDynamics.kneeDb)
        }
    }

    fun changePlaybackVolume(value: Int) {
        playbackVolume = value.coerceIn(0, 100)
        player?.volume = playbackVolume / 100f
        prefs.edit { putInt(PLAYBACK_VOLUME_PREF, playbackVolume) }
    }

    fun selectEnvironment(sessionId: String?) {
        selectedSessionId = sessionId
        prefs.edit { putString("session", sessionId) }
    }

    fun resumeEnvironment(session: Session, onSaved: () -> Unit) {
        if (session.startedAt.toLocalDate() == LocalDate.now()) {
            selectEnvironment(session.id)
            onSaved()
        } else {
            val environment = environment(session.id) ?: return
            createSession(environment.store?.name.orEmpty(), environment.machine?.name.orEmpty(),
                environment.mic?.name.orEmpty(), session.environmentRating, onSaved)
        }
    }

    fun createSession(store: String, machine: String, mic: String, rating: Rating?, onSaved: () -> Unit) {
        changeLibrary("セッションを保存できませんでした") {
            val session = database.withTransaction {
                val storeId = store.trim().takeIf(String::isNotEmpty)?.let { name ->
                    dao.storeId(name) ?: newId().also { dao.insert(Store(it, name)) }
                }
                val machineId = machine.trim().takeIf(String::isNotEmpty)?.let { name ->
                    dao.machineId(name) ?: newId().also { dao.insert(Machine(it, name)) }
                }
                val micId = mic.trim().takeIf(String::isNotEmpty)?.let { name ->
                    dao.micId(name) ?: newId().also { dao.insert(MicRow(it, name)) }
                }
                val row = SessionRow(newId(), OffsetDateTime.now(), storeId, machineId, micId, rating)
                withContext(Dispatchers.IO) {
                    catalog.write(TakeEnvironment(row.model(), storeId?.let { Store(it, store.trim()) },
                        machineId?.let { Machine(it, machine.trim()) }, micId?.let { Mic(it, mic.trim()) }))
                }
                dao.insert(row)
                row
            }
            selectEnvironment(session.id)
            onSaved()
        }
    }

    fun environment(sessionId: String?): TakeEnvironment? {
        val session = sessions.find { it.id == sessionId } ?: return null
        return TakeEnvironment(
            session,
            stores.find { it.id == session.storeId },
            machines.find { it.id == session.machineId },
            mics.find { it.id == session.micId },
        )
    }

    fun environmentLabel(sessionId: String? = currentSessionId) = environment(sessionId)?.label() ?: "環境未設定"

    fun saveSong(draft: Song, onSaved: () -> Unit) {
        changeLibrary("曲を保存できませんでした") {
            val saved = database.withTransaction {
                val existing = dao.song(draft.id)?.model()
                val old = existing ?: Song(draft.id, draft.artist, draft.title)
                val now = OffsetDateTime.now()
                val updated = draft.copy(
                    bestRecordingId = old.bestRecordingId,
                    bestTakeHistory = old.bestTakeHistory,
                    completenessHistory = if (draft.completeness == old.completeness) old.completenessHistory
                        else old.completenessHistory + RatingChange(now, draft.completeness),
                    difficultyHistory = if (draft.difficulty == old.difficulty) old.difficultyHistory
                        else old.difficultyHistory + RatingChange(now, draft.difficulty),
                )
                withContext(Dispatchers.IO) { catalog.write(updated) }
                dao.save(SongRow(updated))
                updated
            }
            if (selectedSongId != saved.id || (lastKey(saved) == null && saved.id !in previousKeys)) openSong(saved)
            onSaved()
            if (recordings.any { it.songId == saved.id }) {
                synchronizeTags(saved, recordings.filter { it.songId == saved.id })
            }
        }
    }

    fun start() {
        val song = songs.find { it.id == selectedSongId } ?: return
        if (capture != null || recordingBusy || savingLibrary || pendingSave != null) return
        player?.pause()
        orientationDegrees = -1
        reverseOrientation = false
        day = LocalDate.now()
        runCapture(RecordingDraft(song, environment(currentSessionId), type, keyShift, gainMode, gainDb, captureDynamics), startService = true)
    }

    private fun runCapture(options: RecordingDraft, startService: Boolean) {
        recordingBusy = true
        viewModelScope.launch {
            var staged: File? = null
            var keepStaged = false
            var retake = false
            try {
                if (startService) ContextCompat.startForegroundService(app, captureIntent)
                withTimeout(4_000) { CaptureService.ready.first { it } }
                staged = withContext(Dispatchers.IO) { files.stagingFile() }
                val engine = AudioCapture(staged, options.type, options.gain, options.gainDb, options.dynamics)
                capture = engine
                val audio = engine.record {
                    withContext(Dispatchers.Main) {
                        draft = options.copy(recordedAt = OffsetDateTime.now(), startedAtMs = SystemClock.elapsedRealtime())
                        recordingBusy = false
                    }
                }
                retake = engine.action == CaptureAction.RETAKE
                if (audio != null) {
                    val complete = PendingTake(checkNotNull(draft), staged, audio, newId())
                    pendingSave = complete
                    keepStaged = true
                    finishSaving(complete)
                }
            } catch (error: TimeoutCancellationException) {
                report("録音サービスを開始できませんでした", error)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                report("録音できませんでした${error.message?.let { "（$it）" }.orEmpty()}", error)
            } finally {
                if (!keepStaged) withContext(NonCancellable + Dispatchers.IO) { staged?.delete() }
                capture = null
                if (!retake) {
                    app.stopService(captureIntent)
                    draft = null
                    locked = false
                    recordingBusy = false
                }
            }
            if (retake) runCapture(options.copy(gainDb = gainDb), startService = false)
        }
    }

    data class PendingTake(val draft: RecordingDraft, val file: File, val audio: CapturedAudio, val id: String)

    private suspend fun finishSaving(pending: PendingTake) {
        try {
            val (take, tagsWritten) = withContext(Dispatchers.IO) {
                val draft = pending.draft
                var tagsWritten = false
                val take = database.withTransaction {
                    val number = (dao.lastTakeNumber(draft.song.id, draft.type) ?: 0) + 1
                    val path = files.pathFor(draft.song, pending.id)
                    val take = Recording(
                        pending.id, draft.song.id, draft.environment?.session?.id, draft.type, draft.recordedAt,
                        pending.audio.durationMs, path, markers = draft.markers.filter { it.positionMs <= pending.audio.durationMs },
                        keyShift = draft.keyShift, takeNumber = number, audio = pending.audio.settings,
                    )
                    tagsWritten = M4aTags.rewrite(pending.file, draft.song, take, draft.environment, pending.audio.gainStats)
                    dao.insert(RecordingRow(take))
                    files.publish(pending.file, path)
                    take
                }
                take to tagsWritten
            }
            pendingSave = null
            previousKeys[take.songId] = take.keyShift
            if (!tagsWritten) showMessage("録音を保存しました。ファイルのタグは書き込めませんでした")
            if (take.type == RecordingType.REC) openRating(take.id)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            report("録音の保存に失敗しました。もう一度保存できます", error)
        }
    }

    fun retrySave() {
        val pending = pendingSave ?: return
        if (recordingBusy) return
        recordingBusy = true
        viewModelScope.launch {
            try {
                finishSaving(pending)
            } finally {
                recordingBusy = false
            }
        }
    }

    fun discardPending() {
        val pending = pendingSave ?: return
        if (recordingBusy) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { pending.file.delete() }
            pendingSave = null
        }
    }

    fun stop() = endCapture(CaptureAction.SAVE)
    fun discard() = endCapture(CaptureAction.DISCARD)
    fun retake() = endCapture(CaptureAction.RETAKE)

    private fun endCapture(action: CaptureAction) {
        val active = capture ?: return
        if (locked || recordingBusy || draft == null) return
        recordingBusy = true
        active.action = action
    }

    fun addMarker() {
        val active = draft ?: return
        if (!locked && !recordingBusy) {
            draft = active.copy(markers = active.markers + Marker(active.elapsedMs()))
        }
    }

    fun rotate() {
        if (draft != null && !locked && !recordingBusy) {
            landscape = !landscape
            prefs.edit { putBoolean("record_landscape", landscape) }
            reverseOrientation = false
            updateOrientation(orientationDegrees)
        }
    }

    fun updateOrientation(degrees: Int) {
        if (degrees < 0) return
        orientationDegrees = degrees
        val radians = Math.toRadians(degrees.toDouble())
        // The natural bottom in portrait and the right edge in landscape are preferred near level.
        val preferredDown = if (landscape) sin(radians) else cos(radians)
        when {
            preferredDown < -0.4 -> reverseOrientation = true
            preferredDown > 0.25 -> reverseOrientation = false
        }
    }

    fun lock() { if (draft != null && !recordingBusy) locked = true }
    fun unlock() { locked = false }
    fun openRating(recordingId: String) { ratingRecordingId = recordingId }
    fun dismissRating() { ratingRecordingId = null }

    fun shareTake(take: Recording) {
        if (take.id == deletingTakeId) return
        try {
            val file = checkNotNull(take.filePath?.let(files::resolve))
            check(file.isFile)
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.takes", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "audio/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            app.startActivity(Intent.createChooser(send, "録音を共有").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Exception) {
            report("録音を共有できませんでした", error)
        }
    }

    fun deleteTake(id: String) {
        changeLibrary("録音を削除できませんでした") {
            deletingTakeId = id
            try {
                player?.let { controller ->
                    if (controller.currentMediaItem?.mediaId == id) {
                        dismissPlayback()
                    } else {
                        val index = (0 until controller.mediaItemCount).firstOrNull { controller.getMediaItemAt(it).mediaId == id }
                        if (index != null) controller.removeMediaItem(index)
                    }
                }
                val updatedSong = withContext(NonCancellable + Dispatchers.IO) {
                    val row = dao.recording(id) ?: return@withContext null
                    val song = checkNotNull(dao.song(row.songId)).model()
                    val updated = if (song.bestRecordingId == id) {
                        song.copy(bestRecordingId = null, bestTakeHistory = song.bestTakeHistory +
                            BestTakeChange(OffsetDateTime.now(), id, null))
                    } else null
                    files.delete(row.filePath) {
                        var catalogUpdated = false
                        try {
                            database.withTransaction {
                                dao.deleteRecording(id)
                                if (updated != null) {
                                    dao.save(SongRow(updated))
                                    catalog.write(updated)
                                    catalogUpdated = true
                                }
                            }
                        } catch (error: Exception) {
                            if (catalogUpdated) runCatching { catalog.write(song) }.onFailure(error::addSuppressed)
                            throw error
                        }
                    }
                    updated
                }
                if (ratingRecordingId == id) dismissRating()
                if (updatedSong != null) {
                    synchronizeTags(updatedSong, recordings.filter { it.songId == updatedSong.id && it.id != id }.map { it.copy(isBest = false) })
                }
            } finally {
                deletingTakeId = null
            }
        }
    }

    fun updateTake(
        recordingId: String,
        skill: Rating?,
        pitch: Rating?,
        markers: List<Marker>,
        purposes: Set<PracticePurpose>,
        best: Boolean,
    ) {
        changeLibrary("テイクの評価を保存できませんでした") {
            val (song, changed) = database.withTransaction {
                val row = checkNotNull(dao.recording(recordingId))
                val old = checkNotNull(dao.song(row.songId)).model()
                val updated = row.copy(skillRating = skill, pitchRating = pitch, markers = markers, purposeTags = purposes)
                dao.update(updated)
                val promote = best && row.type == RecordingType.REC && old.bestRecordingId != row.id
                val song = if (promote) {
                    old.copy(bestRecordingId = row.id, bestTakeHistory = old.bestTakeHistory +
                        BestTakeChange(OffsetDateTime.now(), old.bestRecordingId, row.id)).also {
                        withContext(Dispatchers.IO) { catalog.write(it) }
                        dao.save(SongRow(it))
                    }
                } else old
                val previous = if (promote) old.bestRecordingId?.let { dao.recording(it) } else null
                song to listOfNotNull(updated, previous).map { it.model(song.bestRecordingId) }
            }
            dismissRating()
            synchronizeTags(song, changed)
        }
    }

    private suspend fun synchronizeTags(song: Song, takes: List<Recording>) {
        val environments = takes.associate { it.id to environment(it.sessionId) }
        val allWritten = withContext(Dispatchers.IO) {
            takes.map { take ->
                take.filePath?.let { M4aTags.rewrite(files.resolve(it), song, take, environments[take.id]) } == true
            }.all { it }
        }
        if (!allWritten) showMessage("アプリ内に保存しました。一部の音声タグは更新できませんでした")
    }

    fun restoreLibrary() {
        changeLibrary("録音フォルダを読み込めませんでした") {
            val result = withContext(Dispatchers.IO) { TakeImporter(files, database).restore() }
            showMessage("索引に ${result.imported} 件追加しました" + if (result.unreadable > 0) "。読み取れないファイル ${result.unreadable} 件" else "")
        }
    }

    private fun changeLibrary(errorMessage: String, operation: suspend () -> Unit) {
        if (savingLibrary || recordingBusy || capture != null) return
        savingLibrary = true
        viewModelScope.launch {
            try {
                operation()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                report(errorMessage, error)
            } finally {
                savingLibrary = false
            }
        }
    }

    fun play(song: Song, take: Recording, queue: List<Recording>, seekMs: Long? = null) {
        if (recordingBusy || capture != null || take.id == deletingTakeId) return
        val controller = player
        if (controller == null) {
            val error = playbackConnectionError
            if (error == null) showMessage("プレイヤーに接続できません")
            else PlaybackDiagnostics.report("プレイヤーに接続できませんでした", error, preservePrevious = true)
            return
        }
        playbackCommand {
            if (controller.currentMediaItem?.mediaId == take.id && controller.playbackState != Player.STATE_IDLE) {
                if (seekMs != null) {
                    controller.seekTo(seekMs)
                    controller.play()
                } else {
                    togglePlayback()
                }
                return
            }
            val context = if (queue.any { it.id == take.id }) queue else listOf(take)
            val items = context.mapNotNull { candidate ->
                candidate.filePath?.takeIf { candidate.id != deletingTakeId }?.let { path ->
                    MediaItem.Builder().setMediaId(candidate.id).setUri(files.resolve(path).toUri())
                        .setMediaMetadata(
                            MediaMetadata.Builder().setTitle(song.title)
                                .setArtist(song.artist).setSubtitle(takeSubtitle(candidate)).build(),
                        ).build()
                }
            }
            val index = items.indexOfFirst { it.mediaId == take.id }
            check(index >= 0) { "録音ファイルへの参照が見つかりません" }
            controller.setMediaItems(items, index, seekMs ?: 0)
            controller.prepare()
            controller.play()
        }
    }

    fun togglePlayback() {
        val controller = player ?: return
        playbackCommand {
            if (controller.playWhenReady && controller.playbackState != Player.STATE_ENDED) controller.pause()
            else {
                if (controller.playbackState == Player.STATE_ENDED) controller.seekToDefaultPosition()
                if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
                controller.play()
            }
        }
    }

    fun seek(takeId: String, positionMs: Long) {
        val controller = player ?: return
        if (controller.currentMediaItem?.mediaId != takeId || controller.duration <= 0) return
        controller.seekTo(positionMs.coerceIn(0, controller.duration))
        readPlayback()
    }

    fun beginScrub(takeId: String): Boolean {
        val controller = player ?: return false
        if (controller.currentMediaItem?.mediaId != takeId || !playback.playing) return false
        controller.pause()
        return true
    }

    fun resumeAfterScrub(takeId: String) {
        val controller = player ?: return
        if (!recordingBusy && capture == null && controller.currentMediaItem?.mediaId == takeId) controller.play()
    }

    fun dismissPlayback() {
        player?.stop()
        player?.clearMediaItems()
        readPlayback()
    }

    private fun readPlayback() {
        val controller = player ?: return
        if ((recordingBusy || capture != null) && controller.playWhenReady) controller.pause()
        val item = controller.currentMediaItem
        playback = PlaybackState(
            item?.mediaId, item?.mediaMetadata?.title.toString(), item?.mediaMetadata?.subtitle.toString(),
            controller.playWhenReady && controller.playbackState in Player.STATE_BUFFERING..Player.STATE_READY,
            controller.currentPosition.coerceAtLeast(0), controller.duration.coerceAtLeast(0),
        )
    }

    private inline fun playbackCommand(action: () -> Unit) {
        try {
            action()
        } catch (error: RuntimeException) {
            PlaybackDiagnostics.report("音声を再生できませんでした", error)
        }
    }

    fun showMessage(value: String) { message = value }
    fun clearMessage() { message = null }

    private fun report(message: String, error: Exception) {
        Log.w("Recorder", message, error)
        showMessage(message)
    }

    override fun onCleared() {
        app.stopService(captureIntent)
        MediaController.releaseFuture(controllerFuture)
        super.onCleared()
    }
}

internal fun takeSubtitle(take: Recording) =
    "${take.type.label} #${take.takeNumber}  ${take.recordedAt.takeDateLabel()}" + if (take.isBest) "  ベスト" else ""

internal fun newId() = UUID.randomUUID().toString()
