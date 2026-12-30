package com.example

import android.content.Context
import android.net.Uri
import com.example.data.MusicRepository
import com.example.download.DownloadOrchestrator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AppContainer private constructor(context: Context) {

    private val appContext = context.applicationContext

    val musicRepository: MusicRepository = MusicRepository(appContext)

    private val _backgroundMessage = MutableStateFlow<String?>(null)
    val backgroundMessage: StateFlow<String?> = _backgroundMessage.asStateFlow()

    val downloadOrchestrator: DownloadOrchestrator = DownloadOrchestrator(
        context = appContext,
        onDownloadCompleted = { task, file, durationMs ->
            val track = musicRepository.addDownloadedTrack(
                id = "dl_track_${task.id}",
                title = task.title,
                artist = task.artist,
                album = if (task.sourceType.name == "INSTAGRAM") "Instagram Downloads" else "Downloads",
                uriString = Uri.fromFile(file).toString(),
                durationMs = durationMs
            )
            track.id
        },
        onEventMessage = { msg ->
            _backgroundMessage.value = msg
        }
    )

    fun clearBackgroundMessage() {
        _backgroundMessage.value = null
    }

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun get(context: Context): AppContainer {
            return instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
        }
    }
}
