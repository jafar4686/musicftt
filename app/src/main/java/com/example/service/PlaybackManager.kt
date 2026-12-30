package com.example.service

import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.audio.AudioEngine
import com.example.model.PlaybackPositionState
import com.example.model.PlaybackState
import com.example.model.RepeatMode
import com.example.model.SoundSettings
import com.example.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PlaybackManager(
    private val context: Context,
    private val onTrackPlayStarted: (Track) -> Unit,
    private val onPlaybackMessage: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioEngine = AudioEngine(appContext)

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _positionState = MutableStateFlow(PlaybackPositionState())
    val positionState: StateFlow<PlaybackPositionState> = _positionState.asStateFlow()

    private val _soundSettings = MutableStateFlow(SoundSettings())
    val soundSettings: StateFlow<SoundSettings> = _soundSettings.asStateFlow()

    private var tickerJob: Job? = null

    fun playTrack(track: Track, queue: List<Track>) {
        val activeQueue = if (queue.any { it.id == track.id }) queue else listOf(track) + queue
        val initialDur = track.durationMs.coerceAtLeast(1000L)
        _positionState.value = PlaybackPositionState(currentPositionMs = 0L, durationMs = initialDur)
        _playbackState.update {
            it.copy(
                currentTrack = track,
                queue = activeQueue,
                isPlaying = true,
                isStopped = false,
                currentPositionMs = 0L,
                durationMs = initialDur
            )
        }

        onTrackPlayStarted(track)
        startForegroundNotification()

        audioEngine.playSource(
            uriString = track.uriString,
            speed = _soundSettings.value.playbackSpeed,
            onPrepared = { preparedDuration ->
                val resolvedDur = preparedDuration.coerceAtLeast(initialDur)
                _positionState.update { it.copy(durationMs = resolvedDur) }
                _playbackState.update {
                    it.copy(
                        isPlaying = true,
                        isStopped = false,
                        durationMs = resolvedDur
                    )
                }
                startTicker()
                updateServiceNotification()
            },
            onCompletion = {
                handleTrackCompleted()
            },
            onError = { errorMsg ->
                stopTicker()
                _positionState.update { it.copy(currentPositionMs = 0L) }
                _playbackState.update {
                    it.copy(isPlaying = false, isStopped = true, currentPositionMs = 0L)
                }
                onPlaybackMessage(errorMsg)
            }
        )
    }

    fun togglePlayPause() {
        val state = _playbackState.value
        val track = state.currentTrack ?: return

        if (state.isPlaying) {
            audioEngine.pause()
            stopTicker()
            _playbackState.update { it.copy(isPlaying = false, isStopped = false) }
            updateServiceNotification()
        } else if (state.isStopped) {
            playTrack(track, state.queue)
        } else {
            audioEngine.resume()
            _playbackState.update { it.copy(isPlaying = true, isStopped = false) }
            startTicker()
            startForegroundNotification()
        }
    }

    fun stop() {
        audioEngine.stop()
        stopTicker()
        _positionState.update { it.copy(currentPositionMs = 0L) }
        _playbackState.update {
            it.copy(
                isPlaying = false,
                isStopped = true,
                currentPositionMs = 0L
            )
        }
        stopForegroundNotification()
    }

    fun next() {
        nextInternal(fromCompletion = false)
    }

    fun previous() {
        val state = _playbackState.value
        val current = state.currentTrack ?: return
        if (_positionState.value.currentPositionMs > 3000L) {
            seekTo(0L)
            return
        }
        val queue = state.queue
        if (queue.isEmpty()) return
        val currentIndex = queue.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
        val prevIndex = if (currentIndex - 1 < 0) queue.lastIndex else currentIndex - 1
        playTrack(queue[prevIndex], queue)
    }

    fun seekTo(positionMs: Long) {
        val safePos = positionMs.coerceAtLeast(0L)
        audioEngine.seekTo(safePos)
        _positionState.update { it.copy(currentPositionMs = safePos) }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        _soundSettings.update { it.copy(playbackSpeed = clamped) }
        audioEngine.setSpeed(clamped)
    }

    fun setAutoPlayNext(enabled: Boolean) {
        _soundSettings.update { it.copy(autoPlayNext = enabled) }
    }

    fun toggleShuffle() {
        _playbackState.update { it.copy(shuffleEnabled = !it.shuffleEnabled) }
    }

    fun toggleRepeat() {
        _playbackState.update { state ->
            val nextMode = when (state.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            state.copy(repeatMode = nextMode)
        }
    }

    fun setFullPlayerVisible(visible: Boolean) {
        _playbackState.update { it.copy(isFullPlayerVisible = visible) }
    }

    fun syncTracksMetadata(updatedTracks: List<Track>) {
        _playbackState.update { state ->
            val updatedCurrent = state.currentTrack?.let { cur ->
                updatedTracks.firstOrNull { it.id == cur.id } ?: cur
            }
            val updatedQueue = if (state.queue.isEmpty()) {
                updatedTracks
            } else {
                state.queue.map { q -> updatedTracks.firstOrNull { it.id == q.id } ?: q }
            }
            state.copy(currentTrack = updatedCurrent, queue = updatedQueue)
        }
    }

    private fun handleTrackCompleted() {
        stopTicker()
        val state = _playbackState.value
        val current = state.currentTrack ?: return

        if (state.repeatMode == RepeatMode.ONE) {
            playTrack(current, state.queue)
            return
        }

        if (_soundSettings.value.autoPlayNext || state.repeatMode == RepeatMode.ALL) {
            nextInternal(fromCompletion = true)
        } else {
            _playbackState.update {
                it.copy(isPlaying = false, isStopped = true, currentPositionMs = 0L)
            }
            stopForegroundNotification()
        }
    }

    private fun nextInternal(fromCompletion: Boolean) {
        val state = _playbackState.value
        val queue = state.queue
        if (queue.isEmpty()) {
            stop()
            return
        }
        val current = state.currentTrack
        val currentIndex = if (current == null) -1 else queue.indexOfFirst { it.id == current.id }

        val nextTrack: Track? = if (state.shuffleEnabled && queue.size > 1) {
            val candidates = queue.filter { it.id != current?.id }
            candidates.randomOrNull() ?: queue.first()
        } else {
            val candidateIndex = currentIndex + 1
            when {
                candidateIndex < queue.size -> queue[candidateIndex]
                state.repeatMode == RepeatMode.ALL || !fromCompletion -> queue.first()
                else -> null
            }
        }

        if (nextTrack != null) {
            playTrack(nextTrack, queue)
        } else {
            _playbackState.update {
                it.copy(isPlaying = false, isStopped = true, currentPositionMs = 0L)
            }
            stopForegroundNotification()
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                if (audioEngine.isPlaying()) {
                    val pos = audioEngine.getCurrentPositionMs()
                    val dur = audioEngine.getDurationMs()
                    _positionState.update { state ->
                        val nextDur = if (dur > 0L) dur else state.durationMs
                        if (state.currentPositionMs == pos && state.durationMs == nextDur) {
                            state
                        } else {
                            PlaybackPositionState(
                                currentPositionMs = pos,
                                durationMs = nextDur
                            )
                        }
                    }
                }
                delay(180L)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun startForegroundNotification() {
        updateServiceNotification()
    }

    private fun updateServiceNotification() {
        val state = _playbackState.value
        val track = state.currentTrack ?: return
        val intent = Intent(appContext, MusicPlaybackService::class.java).apply {
            action = MusicPlaybackService.ACTION_UPDATE
            putExtra(MusicPlaybackService.EXTRA_TITLE, track.title)
            putExtra(MusicPlaybackService.EXTRA_ARTIST, track.artist)
            putExtra(MusicPlaybackService.EXTRA_IS_PLAYING, state.isPlaying)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(intent)
            } else {
                appContext.startService(intent)
            }
        } catch (_: Exception) {
        }
    }

    private fun stopForegroundNotification() {
        try {
            val intent = Intent(appContext, MusicPlaybackService::class.java).apply {
                action = MusicPlaybackService.ACTION_STOP_SERVICE
            }
            appContext.startService(intent)
        } catch (_: Exception) {
        }
    }

    fun release() {
        stopTicker()
        audioEngine.release()
    }
}
