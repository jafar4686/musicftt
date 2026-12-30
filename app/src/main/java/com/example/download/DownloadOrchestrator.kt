package com.example.download

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import com.example.data.DownloadQueueStore
import com.example.model.DownloadPreferences
import com.example.model.DownloadSource
import com.example.model.DownloadStatus
import com.example.model.DownloadSummary
import com.example.model.DownloadTask
import com.example.service.MusicDownloadService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class DownloadOrchestrator(
    context: Context,
    private val onDownloadCompleted: (task: DownloadTask, file: File, durationMs: Long) -> String,
    private val onEventMessage: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = DownloadQueueStore(appContext)
    private val engine = ParallelDownloadEngine(appContext)
    private val resolver = InstagramLinkResolver(engine.httpClient)

    private val _tasks = MutableStateFlow(store.loadTasks())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    private val _preferences = MutableStateFlow(store.loadPreferences())
    val preferences: StateFlow<DownloadPreferences> = _preferences.asStateFlow()

    private val _summary = MutableStateFlow(computeSummary(_tasks.value))
    val summary: StateFlow<DownloadSummary> = _summary.asStateFlow()

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private var lastServiceUpdateMs = 0L
    private var lastDiskPersistMs = 0L
    private var networkCallbackRegistered = false

    private val connectivityManager =
        appContext.getSystemService(ConnectivityManager::class.java)

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scope.launch {
                delay(700L) // allow DNS/TLS to stabilize on reconnect
                if (_preferences.value.autoResumeOnReconnect && canDownloadOnCurrentNetwork()) {
                    resumeWaitingTasksInternal()
                }
            }
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (_preferences.value.wifiOnly && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                pauseActiveForNetwork("Waiting for Wi-Fi connection")
            } else if (_preferences.value.autoResumeOnReconnect && canDownloadOnCurrentNetwork()) {
                resumeWaitingTasksInternal()
            }
        }

        override fun onLost(network: Network) {
            if (!isNetworkConnected()) {
                pauseActiveForNetwork("Offline — progress saved, waiting to resume")
            }
        }
    }

    init {
        registerNetworkCallback()
        reconcileQueueOnStartup()
    }

    fun enqueueLink(
        rawUrl: String,
        title: String,
        artist: String
    ): DownloadTask? {
        val extractedUrl = InstagramLinkResolver.extractFirstHttpUrl(rawUrl) ?: return null
        if (!InstagramLinkResolver.isSafeHttpUrl(extractedUrl)) return null

        val isInsta = InstagramLinkResolver.isInstagramUrl(extractedUrl)
        val sourceType = if (isInsta) DownloadSource.INSTAGRAM else DownloadSource.DIRECT_URL
        val resolvedTitle = title.trim().ifBlank { InstagramLinkResolver.decodeTitleFromUrl(extractedUrl) }
        val resolvedArtist = artist.trim().ifBlank { if (isInsta) "Instagram" else "Web Audio" }

        val task = DownloadTask(
            id = "dl_${UUID.randomUUID().toString().take(8)}",
            sourceUrl = extractedUrl,
            sourceType = sourceType,
            title = resolvedTitle,
            artist = resolvedArtist,
            status = DownloadStatus.QUEUED
        )

        mutateTasks(persist = true) { list -> listOf(task) + list }
        scheduleNext()
        return task
    }

    fun pauseTask(taskId: String) {
        activeJobs.remove(taskId)?.cancel()
        mutateTasks(persist = true) { list ->
            list.map {
                if (it.id == taskId && (it.isInFlightOrWaiting)) {
                    it.copy(
                        status = DownloadStatus.PAUSED,
                        speedBytesPerSec = 0L,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else it
            }
        }
        scheduleNext()
    }

    fun resumeTask(taskId: String) {
        mutateTasks(persist = true) { list ->
            list.map {
                if (it.id == taskId && (it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED || it.status == DownloadStatus.WAITING_NETWORK)) {
                    it.copy(
                        status = DownloadStatus.QUEUED,
                        errorMessage = null,
                        speedBytesPerSec = 0L,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else it
            }
        }
        scheduleNext()
    }

    fun retryTask(taskId: String) {
        mutateTasks(persist = true) { list ->
            list.map {
                if (it.id == taskId) {
                    it.copy(
                        status = DownloadStatus.QUEUED,
                        resolvedUrl = null,
                        errorMessage = null,
                        retryCount = 0,
                        speedBytesPerSec = 0L,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else it
            }
        }
        scheduleNext()
    }

    fun cancelAndRemoveTask(taskId: String) {
        activeJobs.remove(taskId)?.cancel()
        val removed = _tasks.value.firstOrNull { it.id == taskId }
        mutateTasks(persist = true) { list -> list.filterNot { it.id == taskId } }
        if (removed != null && removed.status != DownloadStatus.COMPLETED) {
            scope.launch {
                engine.deleteTaskFiles(removed.id, removed.localFilePath)
            }
        }
        scheduleNext()
    }

    fun pauseAll() {
        val idsToPause = _tasks.value.filter { it.isInFlightOrWaiting }.map { it.id }.toSet()
        idsToPause.forEach { activeJobs.remove(it)?.cancel() }
        mutateTasks(persist = true) { list ->
            list.map {
                if (it.id in idsToPause) {
                    it.copy(
                        status = DownloadStatus.PAUSED,
                        speedBytesPerSec = 0L,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else it
            }
        }
        updateForegroundService(force = true)
    }

    fun resumeAll() {
        mutateTasks(persist = true) { list ->
            list.map {
                if (it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.WAITING_NETWORK || it.status == DownloadStatus.FAILED) {
                    it.copy(
                        status = DownloadStatus.QUEUED,
                        errorMessage = null,
                        speedBytesPerSec = 0L,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else it
            }
        }
        scheduleNext()
    }

    fun clearCompleted() {
        mutateTasks(persist = true) { list ->
            list.filterNot { it.status == DownloadStatus.COMPLETED }
        }
        updateForegroundService(force = true)
    }

    fun updatePreferences(transform: (DownloadPreferences) -> DownloadPreferences) {
        val next = transform(_preferences.value).let {
            it.copy(
                maxParallelDownloads = it.maxParallelDownloads.coerceIn(1, 3),
                customExtractorApiUrl = it.customExtractorApiUrl.trim()
            )
        }
        _preferences.value = next
        store.savePreferences(next)

        if (next.wifiOnly && !isWifiConnected()) {
            pauseActiveForNetwork("Waiting for Wi-Fi connection")
        } else {
            scheduleNext()
        }
    }

    private fun reconcileQueueOnStartup() {
        val hasPending = _tasks.value.any { it.isInFlightOrWaiting }
        if (hasPending) {
            scheduleNext()
        }
    }

    @Synchronized
    private fun scheduleNext() {
        val maxParallel = _preferences.value.maxParallelDownloads.coerceIn(1, 3)

        // Check network eligibility before launching new tasks
        if (!canDownloadOnCurrentNetwork()) {
            val hasQueuedOrActive = _tasks.value.any { it.isActive }
            if (hasQueuedOrActive) {
                val reason = if (_preferences.value.wifiOnly && isNetworkConnected()) {
                    "Waiting for Wi-Fi connection"
                } else {
                    "Offline — progress saved, waiting to resume"
                }
                pauseActiveForNetwork(reason)
            } else {
                updateForegroundService(force = true)
            }
            return
        }

        // Clean finished job refs
        activeJobs.entries.removeIf { !it.value.isActive }

        val slotsAvailable = (maxParallel - activeJobs.size).coerceAtLeast(0)
        if (slotsAvailable > 0) {
            val candidates = _tasks.value
                .filter { it.status == DownloadStatus.QUEUED && !activeJobs.containsKey(it.id) }
                .sortedBy { it.createdAtMs }
                .take(slotsAvailable)

            candidates.forEach { task ->
                val job = scope.launch { runTask(task.id) }
                activeJobs[task.id] = job
            }
        }
        updateForegroundService(force = true)
    }

    private suspend fun runTask(taskId: String) {
        try {
            val snapshot = _tasks.value.firstOrNull { it.id == taskId } ?: return
            if (snapshot.status == DownloadStatus.PAUSED || snapshot.status == DownloadStatus.COMPLETED) return

            // Step 1: Resolve Instagram / direct URL if not yet resolved
            var mediaUrl = snapshot.resolvedUrl
            var extensionHint = "mp3"
            var resolvedTitle = snapshot.title
            var resolvedArtist = snapshot.artist

            if (mediaUrl.isNullOrBlank()) {
                mutateTasks(persist = true) { list ->
                    list.map {
                        if (it.id == taskId) {
                            it.copy(
                                status = DownloadStatus.RESOLVING,
                                errorMessage = null,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        } else it
                    }
                }
                updateForegroundService(force = false)

                when (val result = resolver.resolve(
                    rawUrl = snapshot.sourceUrl,
                    sourceType = snapshot.sourceType,
                    customExtractorApiUrl = _preferences.value.customExtractorApiUrl
                )) {
                    is ResolveResult.Success -> {
                        mediaUrl = result.media.mediaUrl
                        extensionHint = result.media.extensionHint
                        if (snapshot.title.startsWith("Instagram Audio") || snapshot.title.startsWith("Web Audio")) {
                            result.media.suggestedTitle?.let { resolvedTitle = it }
                        }
                        if (snapshot.artist == "Instagram" && !result.media.suggestedArtist.isNullOrBlank()) {
                            resolvedArtist = result.media.suggestedArtist
                        }
                        mutateTasks(persist = true) { list ->
                            list.map {
                                if (it.id == taskId) {
                                    it.copy(
                                        resolvedUrl = mediaUrl,
                                        title = resolvedTitle,
                                        artist = resolvedArtist,
                                        status = DownloadStatus.DOWNLOADING,
                                        updatedAtMs = System.currentTimeMillis()
                                    )
                                } else it
                            }
                        }
                    }
                    is ResolveResult.Failure -> {
                        if (result.retryable && !canDownloadOnCurrentNetwork()) {
                            markWaitingNetwork(taskId, "Waiting for internet connection...")
                        } else {
                            mutateTasks(persist = true) { list ->
                                list.map {
                                    if (it.id == taskId) {
                                        it.copy(
                                            status = DownloadStatus.FAILED,
                                            speedBytesPerSec = 0L,
                                            errorMessage = result.reason,
                                            updatedAtMs = System.currentTimeMillis()
                                        )
                                    } else it
                                }
                            }
                            onEventMessage(result.reason)
                        }
                        return
                    }
                }
            } else {
                mutateTasks(persist = true) { list ->
                    list.map {
                        if (it.id == taskId) {
                            it.copy(
                                status = DownloadStatus.DOWNLOADING,
                                errorMessage = null,
                                updatedAtMs = System.currentTimeMillis()
                            )
                        } else it
                    }
                }
            }

            // Step 2: Run parallel segmented resumable download
            val outcome = engine.downloadFile(
                taskId = taskId,
                mediaUrl = mediaUrl.orEmpty(),
                title = resolvedTitle,
                extensionHint = extensionHint,
                onProgress = { progress ->
                    val shouldPersist = System.currentTimeMillis() - lastDiskPersistMs > 2000L
                    if (shouldPersist) {
                        lastDiskPersistMs = System.currentTimeMillis()
                    }
                    mutateTasks(persist = shouldPersist) { list ->
                        list.map {
                            if (it.id == taskId && it.status == DownloadStatus.DOWNLOADING) {
                                it.copy(
                                    downloadedBytes = progress.downloadedBytes,
                                    totalBytes = if (progress.totalBytes > 0L) progress.totalBytes else it.totalBytes,
                                    speedBytesPerSec = progress.speedBytesPerSec,
                                    segmentCount = progress.segmentCount,
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            } else it
                        }
                    }
                    updateForegroundService(force = false)
                }
            )

            when (outcome) {
                is DownloadOutcome.Success -> {
                    val finishedSnapshot = _tasks.value.firstOrNull { it.id == taskId } ?: snapshot
                    val trackId = onDownloadCompleted(
                        finishedSnapshot.copy(
                            title = resolvedTitle,
                            artist = resolvedArtist,
                            localFilePath = outcome.file.absolutePath
                        ),
                        outcome.file,
                        outcome.durationMs
                    )
                    mutateTasks(persist = true) { list ->
                        list.map {
                            if (it.id == taskId) {
                                it.copy(
                                    title = resolvedTitle,
                                    artist = resolvedArtist,
                                    localFilePath = outcome.file.absolutePath,
                                    downloadedBytes = outcome.totalBytes,
                                    totalBytes = outcome.totalBytes,
                                    speedBytesPerSec = 0L,
                                    status = DownloadStatus.COMPLETED,
                                    errorMessage = null,
                                    addedTrackId = trackId,
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            } else it
                        }
                    }
                    onEventMessage("Downloaded \"$resolvedTitle\" and added to library")
                }

                is DownloadOutcome.NetworkInterrupted -> {
                    val nextRetry = (snapshot.retryCount + 1)
                    if (nextRetry <= MAX_AUTO_RETRIES && canDownloadOnCurrentNetwork()) {
                        mutateTasks(persist = true) { list ->
                            list.map {
                                if (it.id == taskId) {
                                    it.copy(
                                        downloadedBytes = outcome.downloadedBytes.coerceAtLeast(it.downloadedBytes),
                                        totalBytes = outcome.totalBytes.takeIf { b -> b > 0L } ?: it.totalBytes,
                                        status = DownloadStatus.QUEUED,
                                        speedBytesPerSec = 0L,
                                        retryCount = nextRetry,
                                        errorMessage = "Retrying automatically (${nextRetry}/$MAX_AUTO_RETRIES)...",
                                        updatedAtMs = System.currentTimeMillis()
                                    )
                                } else it
                            }
                        }
                        delay(1500L * nextRetry)
                    } else {
                        markWaitingNetwork(
                            taskId = taskId,
                            reason = outcome.reason,
                            downloadedBytes = outcome.downloadedBytes,
                            totalBytes = outcome.totalBytes
                        )
                    }
                }

                is DownloadOutcome.Failed -> {
                    mutateTasks(persist = true) { list ->
                        list.map {
                            if (it.id == taskId) {
                                it.copy(
                                    status = DownloadStatus.FAILED,
                                    speedBytesPerSec = 0L,
                                    errorMessage = outcome.reason,
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            } else it
                        }
                    }
                    onEventMessage("Download failed: ${outcome.reason}")
                }
            }
        } finally {
            activeJobs.remove(taskId)
            scheduleNext()
        }
    }

    private fun markWaitingNetwork(
        taskId: String,
        reason: String,
        downloadedBytes: Long = 0L,
        totalBytes: Long = 0L
    ) {
        mutateTasks(persist = true) { list ->
            list.map {
                if (it.id == taskId) {
                    it.copy(
                        downloadedBytes = downloadedBytes.coerceAtLeast(it.downloadedBytes),
                        totalBytes = totalBytes.takeIf { b -> b > 0L } ?: it.totalBytes,
                        status = DownloadStatus.WAITING_NETWORK,
                        speedBytesPerSec = 0L,
                        errorMessage = reason,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else it
            }
        }
    }

    private fun pauseActiveForNetwork(reason: String) {
        val ids = _tasks.value.filter {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.RESOLVING
        }.map { it.id }.toSet()
        ids.forEach { activeJobs.remove(it)?.cancel() }
        if (ids.isEmpty()) return

        mutateTasks(persist = true) { list ->
            list.map {
                if (it.id in ids) {
                    it.copy(
                        status = DownloadStatus.WAITING_NETWORK,
                        speedBytesPerSec = 0L,
                        errorMessage = reason,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else it
            }
        }
        updateForegroundService(force = true)
    }

    private fun resumeWaitingTasksInternal() {
        var changed = false
        mutateTasks(persist = true) { list ->
            list.map {
                if (it.status == DownloadStatus.WAITING_NETWORK) {
                    changed = true
                    it.copy(
                        status = DownloadStatus.QUEUED,
                        retryCount = 0,
                        errorMessage = null,
                        updatedAtMs = System.currentTimeMillis()
                    )
                } else it
            }
        }
        if (changed) scheduleNext()
    }

    private fun mutateTasks(persist: Boolean, transform: (List<DownloadTask>) -> List<DownloadTask>) {
        var updated: List<DownloadTask> = emptyList()
        _tasks.update { current ->
            updated = transform(current)
            updated
        }
        _summary.value = computeSummary(updated)
        if (persist) {
            store.saveTasks(updated)
        }
    }

    private fun computeSummary(list: List<DownloadTask>): DownloadSummary {
        var active = 0
        var queued = 0
        var waiting = 0
        var completed = 0
        var speed = 0L
        list.forEach { task ->
            when (task.status) {
                DownloadStatus.DOWNLOADING, DownloadStatus.RESOLVING -> {
                    active++
                    speed += task.speedBytesPerSec
                }
                DownloadStatus.QUEUED -> queued++
                DownloadStatus.WAITING_NETWORK -> waiting++
                DownloadStatus.COMPLETED -> completed++
                else -> Unit
            }
        }
        return DownloadSummary(
            activeCount = active,
            queuedCount = queued,
            waitingCount = waiting,
            completedCount = completed,
            combinedSpeedBytesPerSec = speed
        )
    }

    private fun updateForegroundService(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastServiceUpdateMs < SERVICE_UPDATE_INTERVAL_MS) return
        lastServiceUpdateMs = now

        val list = _tasks.value
        val activeTasks = list.filter {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.RESOLVING
        }
        val queuedCount = list.count { it.status == DownloadStatus.QUEUED }
        val waitingTasks = list.filter { it.status == DownloadStatus.WAITING_NETWORK }

        if (activeTasks.isEmpty() && queuedCount == 0 && waitingTasks.isEmpty()) {
            try {
                val stopIntent = Intent(appContext, MusicDownloadService::class.java).apply {
                    action = MusicDownloadService.ACTION_STOP_SERVICE
                }
                appContext.startService(stopIntent)
            } catch (_: Exception) {
            }
            return
        }

        val isWaitingOnly = activeTasks.isEmpty() && waitingTasks.isNotEmpty()
        val displayTask = activeTasks.firstOrNull() ?: waitingTasks.firstOrNull()
        val avgProgress = if (activeTasks.isNotEmpty()) {
            (activeTasks.map { it.progressFraction }.average() * 100).toInt().coerceIn(0, 100)
        } else {
            ((displayTask?.progressFraction ?: 0f) * 100).toInt().coerceIn(0, 100)
        }
        val totalSpeed = activeTasks.sumOf { it.speedBytesPerSec }

        val intent = Intent(appContext, MusicDownloadService::class.java).apply {
            action = MusicDownloadService.ACTION_UPDATE
            putExtra(MusicDownloadService.EXTRA_TITLE, displayTask?.title ?: "Audio Track")
            putExtra(MusicDownloadService.EXTRA_ACTIVE_COUNT, activeTasks.size)
            putExtra(MusicDownloadService.EXTRA_QUEUED_COUNT, queuedCount + waitingTasks.size)
            putExtra(MusicDownloadService.EXTRA_PROGRESS, avgProgress)
            putExtra(MusicDownloadService.EXTRA_SPEED_BYTES, totalSpeed)
            putExtra(MusicDownloadService.EXTRA_IS_WAITING, isWaitingOnly)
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

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered || connectivityManager == null) return
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun canDownloadOnCurrentNetwork(): Boolean {
        if (!isNetworkConnected()) return false
        if (_preferences.value.wifiOnly && !isWifiConnected()) return false
        return true
    }

    private fun isNetworkConnected(): Boolean {
        val cm = connectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun isWifiConnected(): Boolean {
        val cm = connectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    companion object {
        private const val MAX_AUTO_RETRIES = 3
        private const val SERVICE_UPDATE_INTERVAL_MS = 650L
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> "%.2f GB".format(bytes / gb)
        bytes >= mb -> "%.1f MB".format(bytes / mb)
        bytes >= kb -> "%.0f KB".format(bytes / kb)
        else -> "$bytes B"
    }
}

fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 KB/s"
    return "${formatBytes(bytesPerSec)}/s"
}

fun formatEta(remainingBytes: Long, speedBytesPerSec: Long): String {
    if (remainingBytes <= 0L || speedBytesPerSec <= 0L) return ""
    val seconds = (remainingBytes / speedBytesPerSec).coerceAtLeast(1L)
    return when {
        seconds < 60L -> "${seconds}s left"
        seconds < 3600L -> "${seconds / 60L}m ${seconds % 60L}s left"
        else -> "${seconds / 3600L}h ${(seconds % 3600L) / 60L}m left"
    }
}
