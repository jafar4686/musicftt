package com.example.model

import androidx.annotation.DrawableRes

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

enum class TrackFilter {
    ALL,
    FAVORITES,
    MOST_PLAYED
}

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "ASD Studio",
    val durationMs: Long = 0L,
    val uriString: String,
    val albumArtUri: String? = null,
    @DrawableRes val coverResId: Int? = null,
    val playCount: Int = 0,
    val isSample: Boolean = false
)

data class PlaybackState(
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val isPlaying: Boolean = false,
    val isStopped: Boolean = true,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.ALL,
    val isFullPlayerVisible: Boolean = false
)

data class PlaybackPositionState(
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L
)

data class SoundSettings(
    val playbackSpeed: Float = 1.0f,
    val autoPlayNext: Boolean = true
)

enum class DownloadSource {
    INSTAGRAM,
    DIRECT_URL
}

enum class DownloadStatus {
    QUEUED,
    RESOLVING,
    DOWNLOADING,
    WAITING_NETWORK,
    PAUSED,
    COMPLETED,
    FAILED
}

enum class DownloadFilter {
    ALL,
    ACTIVE,
    PAUSED,
    COMPLETED
}

data class DownloadTask(
    val id: String,
    val sourceUrl: String,
    val resolvedUrl: String? = null,
    val sourceType: DownloadSource = DownloadSource.DIRECT_URL,
    val title: String,
    val artist: String = "ASD Downloads",
    val localFilePath: String? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val segmentCount: Int = 1,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val retryCount: Int = 0,
    val errorMessage: String? = null,
    val addedTrackId: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else if (status == DownloadStatus.COMPLETED) {
            1f
        } else {
            0f
        }

    val isActive: Boolean
        get() = status == DownloadStatus.QUEUED ||
            status == DownloadStatus.RESOLVING ||
            status == DownloadStatus.DOWNLOADING

    val isInFlightOrWaiting: Boolean
        get() = isActive || status == DownloadStatus.WAITING_NETWORK
}

data class DownloadPreferences(
    val maxParallelDownloads: Int = 3,
    val wifiOnly: Boolean = false,
    val autoResumeOnReconnect: Boolean = true,
    val customExtractorApiUrl: String = ""
)

data class DownloadSummary(
    val activeCount: Int = 0,
    val queuedCount: Int = 0,
    val waitingCount: Int = 0,
    val completedCount: Int = 0,
    val combinedSpeedBytesPerSec: Long = 0L
) {
    val badgeCount: Int
        get() = activeCount + queuedCount + waitingCount
}

