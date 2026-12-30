package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.model.DownloadPreferences
import com.example.model.DownloadSource
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import org.json.JSONArray
import org.json.JSONObject

class DownloadQueueStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun loadTasks(): List<DownloadTask> {
        val raw = prefs.getString(KEY_TASKS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val rawStatus = runCatching {
                        DownloadStatus.valueOf(obj.optString("status", DownloadStatus.QUEUED.name))
                    }.getOrDefault(DownloadStatus.QUEUED)

                    // On fresh process launch, any previously downloading/resolving task resumes cleanly
                    val normalizedStatus = when (rawStatus) {
                        DownloadStatus.DOWNLOADING,
                        DownloadStatus.RESOLVING -> DownloadStatus.QUEUED
                        else -> rawStatus
                    }

                    val source = runCatching {
                        DownloadSource.valueOf(obj.optString("sourceType", DownloadSource.DIRECT_URL.name))
                    }.getOrDefault(DownloadSource.DIRECT_URL)

                    add(
                        DownloadTask(
                            id = obj.getString("id"),
                            sourceUrl = obj.getString("sourceUrl"),
                            resolvedUrl = obj.optString("resolvedUrl").takeIf { it.isNotBlank() },
                            sourceType = source,
                            title = obj.optString("title", "Audio Track"),
                            artist = obj.optString("artist", "ASD Downloads"),
                            localFilePath = obj.optString("localFilePath").takeIf { it.isNotBlank() },
                            downloadedBytes = obj.optLong("downloadedBytes", 0L).coerceAtLeast(0L),
                            totalBytes = obj.optLong("totalBytes", 0L).coerceAtLeast(0L),
                            speedBytesPerSec = 0L,
                            segmentCount = obj.optInt("segmentCount", 1).coerceIn(1, 4),
                            status = normalizedStatus,
                            retryCount = obj.optInt("retryCount", 0),
                            errorMessage = obj.optString("errorMessage").takeIf { it.isNotBlank() },
                            addedTrackId = obj.optString("addedTrackId").takeIf { it.isNotBlank() },
                            createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                            updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun saveTasks(tasks: List<DownloadTask>) {
        val arr = JSONArray()
        tasks.forEach { task ->
            val obj = JSONObject().apply {
                put("id", task.id)
                put("sourceUrl", task.sourceUrl)
                put("resolvedUrl", task.resolvedUrl ?: "")
                put("sourceType", task.sourceType.name)
                put("title", task.title)
                put("artist", task.artist)
                put("localFilePath", task.localFilePath ?: "")
                put("downloadedBytes", task.downloadedBytes)
                put("totalBytes", task.totalBytes)
                put("segmentCount", task.segmentCount)
                put("status", task.status.name)
                put("retryCount", task.retryCount)
                put("errorMessage", task.errorMessage ?: "")
                put("addedTrackId", task.addedTrackId ?: "")
                put("createdAtMs", task.createdAtMs)
                put("updatedAtMs", task.updatedAtMs)
            }
            arr.put(obj)
        }
        prefs.edit().putString(KEY_TASKS, arr.toString()).apply()
    }

    @Synchronized
    fun loadPreferences(): DownloadPreferences {
        return DownloadPreferences(
            maxParallelDownloads = prefs.getInt(KEY_MAX_PARALLEL, 3).coerceIn(1, 3),
            wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, false),
            autoResumeOnReconnect = prefs.getBoolean(KEY_AUTO_RESUME, true),
            customExtractorApiUrl = prefs.getString(KEY_EXTRACTOR_URL, "").orEmpty()
        )
    }

    @Synchronized
    fun savePreferences(preferences: DownloadPreferences) {
        prefs.edit()
            .putInt(KEY_MAX_PARALLEL, preferences.maxParallelDownloads.coerceIn(1, 3))
            .putBoolean(KEY_WIFI_ONLY, preferences.wifiOnly)
            .putBoolean(KEY_AUTO_RESUME, preferences.autoResumeOnReconnect)
            .putString(KEY_EXTRACTOR_URL, preferences.customExtractorApiUrl.trim())
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "asd_music_downloads"
        private const val KEY_TASKS = "download_tasks_json"
        private const val KEY_MAX_PARALLEL = "max_parallel_downloads"
        private const val KEY_WIFI_ONLY = "wifi_only_downloads"
        private const val KEY_AUTO_RESUME = "auto_resume_on_reconnect"
        private const val KEY_EXTRACTOR_URL = "custom_extractor_api_url"
    }
}
