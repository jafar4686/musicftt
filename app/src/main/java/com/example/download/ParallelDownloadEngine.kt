package com.example.download

import android.content.Context
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class DownloadProgressUpdate(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val segmentCount: Int
)

sealed class DownloadOutcome {
    data class Success(
        val file: File,
        val totalBytes: Long,
        val durationMs: Long
    ) : DownloadOutcome()

    data class NetworkInterrupted(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val reason: String
    ) : DownloadOutcome()

    data class Failed(
        val reason: String
    ) : DownloadOutcome()
}

class ParallelDownloadEngine(context: Context) {

    private val appContext = context.applicationContext
    private val downloadsDir: File by lazy {
        File(appContext.filesDir, "downloads").apply { mkdirs() }
    }
    private val tempDir: File by lazy {
        File(appContext.filesDir, "download_parts").apply { mkdirs() }
    }

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun downloadFile(
        taskId: String,
        mediaUrl: String,
        title: String,
        extensionHint: String,
        onProgress: (DownloadProgressUpdate) -> Unit
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        val safeId = sanitizeFileToken(taskId)
        val safeExt = sanitizeFileToken(extensionHint.lowercase()).ifBlank { "mp3" }
            .takeIf { it in ALLOWED_EXTENSIONS } ?: "mp3"
        val safeBaseName = sanitizeFileToken(title).take(40).ifBlank { "track" }
        val destinationFile = File(downloadsDir, "${safeBaseName}_$safeId.$safeExt")
        val partFolder = File(tempDir, safeId).apply { mkdirs() }

        // If already fully downloaded earlier, return immediately
        if (destinationFile.exists() && destinationFile.length() > 0L) {
            return@withContext DownloadOutcome.Success(
                file = destinationFile,
                totalBytes = destinationFile.length(),
                durationMs = readAudioDurationMs(destinationFile)
            )
        }

        val probe = try {
            probeRemoteFile(mediaUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isNetworkError(e)) {
                return@withContext DownloadOutcome.NetworkInterrupted(
                    downloadedBytes = getExistingPartialBytes(partFolder),
                    totalBytes = 0L,
                    reason = "Connection lost. Waiting to resume..."
                )
            }
            return@withContext DownloadOutcome.Failed(e.message ?: "Unable to connect to media server.")
        }

        val totalBytes = probe.totalBytes
        val supportsParallel = probe.acceptsRanges && totalBytes >= MIN_PARALLEL_BYTES

        try {
            val outcome = if (supportsParallel) {
                downloadSegmented(
                    mediaUrl = mediaUrl,
                    totalBytes = totalBytes,
                    partFolder = partFolder,
                    destinationFile = destinationFile,
                    onProgress = onProgress
                )
            } else {
                downloadSingleStream(
                    mediaUrl = mediaUrl,
                    totalBytes = totalBytes,
                    acceptsRanges = probe.acceptsRanges,
                    partFolder = partFolder,
                    destinationFile = destinationFile,
                    onProgress = onProgress
                )
            }

            if (outcome is DownloadOutcome.Success) {
                cleanupParts(partFolder)
            }
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isNetworkError(e)) {
                DownloadOutcome.NetworkInterrupted(
                    downloadedBytes = getExistingPartialBytes(partFolder),
                    totalBytes = totalBytes,
                    reason = "Connection dropped. Will resume automatically."
                )
            } else {
                DownloadOutcome.Failed(e.message ?: "Download failed.")
            }
        }
    }

    private suspend fun downloadSegmented(
        mediaUrl: String,
        totalBytes: Long,
        partFolder: File,
        destinationFile: File,
        onProgress: (DownloadProgressUpdate) -> Unit
    ): DownloadOutcome = coroutineScope {
        val segmentCount = if (totalBytes >= LARGE_PARALLEL_BYTES) MAX_SEGMENTS else 3
        val chunkSize = totalBytes / segmentCount

        val ranges = List(segmentCount) { index ->
            val start = index * chunkSize
            val end = if (index == segmentCount - 1) totalBytes - 1L else (start + chunkSize - 1L)
            index to (start to end)
        }

        // Compute existing bytes already on disk across chunks so resume picks up instantly
        val existingTotal = ranges.sumOf { (index, pair) ->
            val file = File(partFolder, "chunk_$index.part")
            val expected = pair.second - pair.first + 1L
            if (file.exists()) file.length().coerceAtMost(expected) else 0L
        }

        val totalDownloaded = AtomicLong(existingTotal)
        val lastEmitTimeMs = AtomicLong(0L)
        val lastSampleBytes = AtomicLong(existingTotal)
        val lastSampleTimeMs = AtomicLong(System.currentTimeMillis())

        val jobs = ranges.map { (index, range) ->
            async(Dispatchers.IO) {
                val start = range.first
                val end = range.second
                val expectedLen = end - start + 1L
                val chunkFile = File(partFolder, "chunk_$index.part")

                var existing = if (chunkFile.exists()) chunkFile.length() else 0L
                if (existing > expectedLen) {
                    chunkFile.delete()
                    existing = 0L
                }
                if (existing == expectedLen) {
                    return@async chunkFile
                }

                val resumeStart = start + existing
                val request = Request.Builder()
                    .url(mediaUrl)
                    .header("Range", "bytes=$resumeStart-$end")
                    .header("User-Agent", USER_AGENT)
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful && response.code != 206) {
                        throw IOException("Server returned HTTP ${response.code} for segment ${index + 1}")
                    }
                    val body = response.body ?: throw IOException("Empty response body")
                    val appendMode = response.code == 206 && existing > 0L

                    if (!appendMode && existing > 0L) {
                        totalDownloaded.addAndGet(-existing)
                        existing = 0L
                    }

                    body.byteStream().use { input ->
                        FileOutputStream(chunkFile, appendMode).use { output ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            while (true) {
                                ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                val current = totalDownloaded.addAndGet(read.toLong())
                                emitThrottledProgress(
                                    current = current,
                                    total = totalBytes,
                                    segmentCount = segmentCount,
                                    lastEmitTimeMs = lastEmitTimeMs,
                                    lastSampleTimeMs = lastSampleTimeMs,
                                    lastSampleBytes = lastSampleBytes,
                                    onProgress = onProgress
                                )
                            }
                            output.flush()
                        }
                    }
                }
                chunkFile
            }
        }

        val chunkFiles = jobs.awaitAll()
        mergeChunksAtomically(chunkFiles, destinationFile)

        onProgress(
            DownloadProgressUpdate(
                downloadedBytes = destinationFile.length(),
                totalBytes = destinationFile.length(),
                speedBytesPerSec = 0L,
                segmentCount = segmentCount
            )
        )

        DownloadOutcome.Success(
            file = destinationFile,
            totalBytes = destinationFile.length(),
            durationMs = readAudioDurationMs(destinationFile)
        )
    }

    private suspend fun downloadSingleStream(
        mediaUrl: String,
        totalBytes: Long,
        acceptsRanges: Boolean,
        partFolder: File,
        destinationFile: File,
        onProgress: (DownloadProgressUpdate) -> Unit
    ): DownloadOutcome = coroutineScope {
        val partFile = File(partFolder, "single.part")
        var existing = if (partFile.exists() && acceptsRanges) partFile.length() else 0L
        if (!acceptsRanges && partFile.exists()) {
            partFile.delete()
            existing = 0L
        }

        val reqBuilder = Request.Builder()
            .url(mediaUrl)
            .header("User-Agent", USER_AGENT)
            .get()
        if (existing > 0L) {
            reqBuilder.header("Range", "bytes=$existing-")
        }

        val lastEmitTimeMs = AtomicLong(0L)
        val lastSampleBytes = AtomicLong(existing)
        val lastSampleTimeMs = AtomicLong(System.currentTimeMillis())

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (response.code == 416 && existing > 0L && totalBytes > 0L && existing >= totalBytes) {
                // Already fully downloaded
                moveFileAtomically(partFile, destinationFile)
                return@coroutineScope DownloadOutcome.Success(
                    file = destinationFile,
                    totalBytes = destinationFile.length(),
                    durationMs = readAudioDurationMs(destinationFile)
                )
            }
            if (!response.isSuccessful && response.code != 206) {
                throw IOException("Download failed with HTTP ${response.code}")
            }

            val body = response.body ?: throw IOException("Empty media stream")
            val isResumed = response.code == 206 && existing > 0L
            var currentBytes = if (isResumed) existing else 0L
            val resolvedTotal = when {
                totalBytes > 0L -> totalBytes
                body.contentLength() > 0L -> body.contentLength() + currentBytes
                else -> 0L
            }

            body.byteStream().use { input ->
                FileOutputStream(partFile, isResumed).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        currentBytes += read.toLong()
                        emitThrottledProgress(
                            current = currentBytes,
                            total = resolvedTotal,
                            segmentCount = 1,
                            lastEmitTimeMs = lastEmitTimeMs,
                            lastSampleTimeMs = lastSampleTimeMs,
                            lastSampleBytes = lastSampleBytes,
                            onProgress = onProgress
                        )
                    }
                    output.flush()
                }
            }
        }

        moveFileAtomically(partFile, destinationFile)
        val finalSize = destinationFile.length()
        onProgress(
            DownloadProgressUpdate(
                downloadedBytes = finalSize,
                totalBytes = finalSize,
                speedBytesPerSec = 0L,
                segmentCount = 1
            )
        )

        DownloadOutcome.Success(
            file = destinationFile,
            totalBytes = finalSize,
            durationMs = readAudioDurationMs(destinationFile)
        )
    }

    private fun emitThrottledProgress(
        current: Long,
        total: Long,
        segmentCount: Int,
        lastEmitTimeMs: AtomicLong,
        lastSampleTimeMs: AtomicLong,
        lastSampleBytes: AtomicLong,
        onProgress: (DownloadProgressUpdate) -> Unit
    ) {
        val now = System.currentTimeMillis()
        val prevEmit = lastEmitTimeMs.get()
        if (now - prevEmit < PROGRESS_EMIT_INTERVAL_MS && (total <= 0L || current < total)) return
        if (!lastEmitTimeMs.compareAndSet(prevEmit, now)) return

        val sampleStart = lastSampleTimeMs.get()
        val elapsedMs = (now - sampleStart).coerceAtLeast(1L)
        val deltaBytes = (current - lastSampleBytes.get()).coerceAtLeast(0L)
        val speed = (deltaBytes * 1000L) / elapsedMs

        if (elapsedMs >= SPEED_WINDOW_MS) {
            lastSampleTimeMs.set(now)
            lastSampleBytes.set(current)
        }

        onProgress(
            DownloadProgressUpdate(
                downloadedBytes = current,
                totalBytes = total,
                speedBytesPerSec = speed,
                segmentCount = segmentCount
            )
        )
    }

    private fun probeRemoteFile(url: String): ProbeResult {
        try {
            val headReq = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .head()
                .build()
            httpClient.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val length = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                    val acceptRanges = resp.header("Accept-Ranges")
                        ?.contains("bytes", ignoreCase = true) == true
                    if (length > 0L) {
                        return ProbeResult(totalBytes = length, acceptsRanges = acceptRanges)
                    }
                }
            }
        } catch (_: Exception) {
            // Fall through to 1-byte Range GET probe
        }

        val rangeReq = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Range", "bytes=0-0")
            .get()
            .build()
        httpClient.newCall(rangeReq).execute().use { resp ->
            if (resp.code == 206) {
                val contentRange = resp.header("Content-Range").orEmpty()
                val total = contentRange.substringAfter('/', "").toLongOrNull() ?: 0L
                return ProbeResult(totalBytes = total, acceptsRanges = true)
            }
            if (resp.isSuccessful) {
                val length = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                val acceptRanges = resp.header("Accept-Ranges")
                    ?.contains("bytes", ignoreCase = true) == true
                return ProbeResult(totalBytes = length, acceptsRanges = acceptRanges)
            }
            throw IOException("Media server returned HTTP ${resp.code}")
        }
    }

    private fun mergeChunksAtomically(chunks: List<File>, destination: File) {
        val tempMerged = File(destination.parentFile, "${destination.name}.merging")
        FileOutputStream(tempMerged).use { out ->
            val buffer = ByteArray(BUFFER_SIZE)
            chunks.forEach { chunk ->
                FileInputStream(chunk).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                    }
                }
            }
            out.flush()
        }
        if (destination.exists()) destination.delete()
        if (!tempMerged.renameTo(destination)) {
            tempMerged.copyTo(destination, overwrite = true)
            tempMerged.delete()
        }
    }

    private fun moveFileAtomically(source: File, destination: File) {
        if (destination.exists()) destination.delete()
        if (!source.renameTo(destination)) {
            source.copyTo(destination, overwrite = true)
            source.delete()
        }
    }

    fun deleteTaskFiles(taskId: String, localFilePath: String? = null) {
        val safeId = sanitizeFileToken(taskId)
        val partFolder = File(tempDir, safeId)
        cleanupParts(partFolder)
        if (!localFilePath.isNullOrBlank()) {
            runCatching { File(localFilePath).takeIf { it.exists() }?.delete() }
        }
    }

    private fun cleanupParts(partFolder: File) {
        runCatching {
            if (partFolder.exists()) {
                partFolder.listFiles()?.forEach { it.delete() }
                partFolder.delete()
            }
        }
    }

    private fun getExistingPartialBytes(partFolder: File): Long {
        if (!partFolder.exists()) return 0L
        return partFolder.listFiles()?.sumOf { it.length() } ?: 0L
    }

    private fun readAudioDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L) ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun isNetworkError(e: Throwable): Boolean {
        return e is UnknownHostException ||
            e is SocketTimeoutException ||
            e is java.net.ConnectException ||
            e is java.io.EOFException ||
            e.message?.contains("Unable to resolve host", ignoreCase = true) == true ||
            e.message?.contains("Connection reset", ignoreCase = true) == true ||
            e.message?.contains("Software caused connection abort", ignoreCase = true) == true
    }

    private fun sanitizeFileToken(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
    }

    private data class ProbeResult(
        val totalBytes: Long,
        val acceptsRanges: Boolean
    )

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        private const val BUFFER_SIZE = 64 * 1024
        private const val MIN_PARALLEL_BYTES = 256 * 1024L
        private const val LARGE_PARALLEL_BYTES = 2 * 1024 * 1024L
        private const val MAX_SEGMENTS = 4
        private const val PROGRESS_EMIT_INTERVAL_MS = 200L
        private const val SPEED_WINDOW_MS = 600L
        private val ALLOWED_EXTENSIONS = setOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "mp4")
    }
}
