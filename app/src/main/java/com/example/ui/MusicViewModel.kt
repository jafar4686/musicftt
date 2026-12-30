package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.model.DownloadPreferences
import com.example.model.DownloadSummary
import com.example.model.DownloadTask
import com.example.model.PlaybackPositionState
import com.example.model.PlaybackState
import com.example.model.SoundSettings
import com.example.model.Track
import com.example.service.PlaybackControllerBridge
import com.example.service.PlaybackManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class AppScreen {
    SONGS,
    DOWNLOADS,
    SETTINGS
}

class MusicViewModel(application: Application) : AndroidViewModel(application) {

    private val container = AppContainer.get(application)
    private val repository = container.musicRepository
    private val orchestrator = container.downloadOrchestrator

    private val playbackManager = PlaybackManager(
        context = application,
        onTrackPlayStarted = { track ->
            repository.recordTrackPlay(track.id)
        },
        onPlaybackMessage = { message ->
            _snackMessage.value = message
        }
    )

    val isDarkMode: StateFlow<Boolean> = repository.isDarkMode
    val tracks: StateFlow<List<Track>> = repository.tracks
    val favoriteTrackIds: StateFlow<Set<String>> = repository.favoriteTrackIds
    val totalPlayCount: StateFlow<Int> = repository.totalPlayCount
    val playbackState: StateFlow<PlaybackState> = playbackManager.playbackState
    val positionState: StateFlow<PlaybackPositionState> = playbackManager.positionState
    val soundSettings: StateFlow<SoundSettings> = playbackManager.soundSettings

    val downloadTasks: StateFlow<List<DownloadTask>> = orchestrator.tasks
    val downloadSummary: StateFlow<DownloadSummary> = orchestrator.summary
    val downloadPreferences: StateFlow<DownloadPreferences> = orchestrator.preferences

    private val _currentScreen = MutableStateFlow(AppScreen.SONGS)
    val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

    private val _showAddSongDialog = MutableStateFlow(false)
    val showAddSongDialog: StateFlow<Boolean> = _showAddSongDialog.asStateFlow()

    private val _sharedUrlDraft = MutableStateFlow("")
    val sharedUrlDraft: StateFlow<String> = _sharedUrlDraft.asStateFlow()

    private val _snackMessage = MutableStateFlow<String?>(null)
    val snackMessage: StateFlow<String?> = _snackMessage.asStateFlow()

    init {
        playbackManager.setPlaybackSpeed(repository.playbackSpeed.value)
        playbackManager.setAutoPlayNext(repository.autoPlayNext.value)

        PlaybackControllerBridge.onTogglePlayPause = { togglePlayPause() }
        PlaybackControllerBridge.onNext = { next() }
        PlaybackControllerBridge.onStop = { stopPlayback() }

        viewModelScope.launch {
            repository.initializeLibrary()
        }

        viewModelScope.launch {
            repository.tracks.collect { updated ->
                playbackManager.syncTracksMetadata(updated)
            }
        }

        viewModelScope.launch {
            container.backgroundMessage.collect { msg ->
                if (!msg.isNullOrBlank()) {
                    _snackMessage.value = msg
                    container.clearBackgroundMessage()
                }
            }
        }
    }

    fun scanDeviceAudio() {
        viewModelScope.launch {
            val count = repository.scanDeviceAudio()
            if (count > 0) {
                _snackMessage.value = "Found $count audio tracks on device"
            }
        }
    }

    fun navigateTo(screen: AppScreen) {
        _currentScreen.value = screen
    }

    fun setDarkMode(enabled: Boolean) {
        repository.setDarkMode(enabled)
    }

    fun setAutoPlayNext(enabled: Boolean) {
        repository.setAutoPlayNext(enabled)
        playbackManager.setAutoPlayNext(enabled)
    }

    fun playTrack(track: Track, queue: List<Track> = tracks.value) {
        playbackManager.playTrack(track, queue)
    }

    fun playDownloadedTask(task: DownloadTask) {
        val target = task.addedTrackId?.let { id -> tracks.value.firstOrNull { it.id == id } }
            ?: task.localFilePath?.let { path ->
                tracks.value.firstOrNull { it.uriString.endsWith(path.substringAfterLast('/')) }
            }
        if (target != null) {
            playTrack(target, tracks.value)
            playbackManager.setFullPlayerVisible(true)
        } else {
            _snackMessage.value = "Track file is not ready yet"
        }
    }

    fun togglePlayPause() {
        val current = playbackState.value.currentTrack
        if (current == null) {
            val first = tracks.value.firstOrNull()
            if (first != null) {
                playTrack(first, tracks.value)
            }
        } else {
            playbackManager.togglePlayPause()
        }
    }

    fun stopPlayback() {
        playbackManager.stop()
    }

    fun next() {
        playbackManager.next()
    }

    fun previous() {
        playbackManager.previous()
    }

    fun seekTo(positionMs: Long) {
        playbackManager.seekTo(positionMs)
    }

    fun setPlaybackSpeed(speed: Float) {
        repository.setPlaybackSpeed(speed)
        playbackManager.setPlaybackSpeed(speed)
    }

    fun toggleShuffle() {
        playbackManager.toggleShuffle()
    }

    fun toggleRepeat() {
        playbackManager.toggleRepeat()
    }

    fun setFullPlayerVisible(visible: Boolean) {
        playbackManager.setFullPlayerVisible(visible)
    }

    fun toggleFavorite(trackId: String) {
        repository.toggleFavorite(trackId)
    }

    fun openAddSongDialog(prefillUrl: String = "") {
        _sharedUrlDraft.value = prefillUrl
        _showAddSongDialog.value = true
    }

    fun closeAddSongDialog() {
        _showAddSongDialog.value = false
        _sharedUrlDraft.value = ""
    }

    fun handleIncomingSharedText(text: String) {
        if (text.isNotBlank()) {
            _currentScreen.value = AppScreen.DOWNLOADS
            openAddSongDialog(prefillUrl = text)
        }
    }

    fun queueDownloads(urls: List<String>, title: String, artist: String) {
        closeAddSongDialog()
        if (urls.isEmpty()) {
            _snackMessage.value = "Please enter a valid Instagram or audio link"
            return
        }
        var queued = 0
        urls.forEach { url ->
            val created = orchestrator.enqueueLink(
                rawUrl = url,
                title = if (urls.size == 1) title else "",
                artist = if (urls.size == 1) artist else ""
            )
            if (created != null) queued++
        }
        if (queued > 0) {
            _currentScreen.value = AppScreen.DOWNLOADS
            _snackMessage.value = if (queued == 1) {
                "Added to background download queue"
            } else {
                "Queued $queued parallel downloads"
            }
        } else {
            _snackMessage.value = "No valid http:// or https:// links found"
        }
    }

    fun pauseDownload(taskId: String) = orchestrator.pauseTask(taskId)
    fun resumeDownload(taskId: String) = orchestrator.resumeTask(taskId)
    fun retryDownload(taskId: String) = orchestrator.retryTask(taskId)
    fun cancelDownload(taskId: String) = orchestrator.cancelAndRemoveTask(taskId)
    fun pauseAllDownloads() = orchestrator.pauseAll()
    fun resumeAllDownloads() = orchestrator.resumeAll()
    fun clearCompletedDownloads() = orchestrator.clearCompleted()

    fun setWifiOnlyDownloads(enabled: Boolean) {
        orchestrator.updatePreferences { it.copy(wifiOnly = enabled) }
    }

    fun setAutoResumeDownloads(enabled: Boolean) {
        orchestrator.updatePreferences { it.copy(autoResumeOnReconnect = enabled) }
    }

    fun setMaxParallelDownloads(limit: Int) {
        orchestrator.updatePreferences { it.copy(maxParallelDownloads = limit) }
        _snackMessage.value = "Simultaneous downloads set to $limit"
    }

    fun saveExtractorApiUrl(url: String) {
        orchestrator.updatePreferences { it.copy(customExtractorApiUrl = url.trim()) }
        _snackMessage.value = if (url.isBlank()) {
            "Cleared custom Instagram extractor URL"
        } else {
            "Saved Instagram extractor endpoint"
        }
    }

    fun addPickedAudio(uri: Uri) {
        val added = repository.addPickedAudioUri(uri)
        playTrack(added, tracks.value)
        _snackMessage.value = "Added \"${added.title}\""
    }

    fun resetPlayCounts() {
        repository.resetPlayCounts()
        _snackMessage.value = "Play counters reset"
    }

    fun clearSnackMessage() {
        _snackMessage.value = null
    }

    override fun onCleared() {
        super.onCleared()
        PlaybackControllerBridge.onTogglePlayPause = null
        PlaybackControllerBridge.onNext = null
        PlaybackControllerBridge.onStop = null
        playbackManager.release()
    }
}

fun formatDuration(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%02d:%02d".format(minutes, seconds)
}
