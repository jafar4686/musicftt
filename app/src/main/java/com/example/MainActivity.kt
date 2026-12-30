package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.service.MusicDownloadService
import com.example.ui.AppScreen
import com.example.ui.MusicViewModel
import com.example.ui.components.AddSongDialog
import com.example.ui.components.FullPlayerModal
import com.example.ui.components.MiniPlayerBar
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SongsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.PlusBlue
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val pendingSharedText = MutableStateFlow<String?>(null)
    private val pendingOpenDownloadsTab = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableHighRefreshRate()
        enableEdgeToEdge()
        consumeIntent(intent)

        setContent {
            val viewModel: MusicViewModel = viewModel()
            val isDarkMode by viewModel.isDarkMode.collectAsStateWithLifecycle()
            val sharedText by pendingSharedText.collectAsStateWithLifecycle()
            val openDownloads by pendingOpenDownloadsTab.collectAsStateWithLifecycle()

            LaunchedEffect(sharedText) {
                sharedText?.let { text ->
                    viewModel.handleIncomingSharedText(text)
                    pendingSharedText.value = null
                }
            }

            LaunchedEffect(openDownloads) {
                if (openDownloads) {
                    viewModel.navigateTo(AppScreen.DOWNLOADS)
                    pendingOpenDownloadsTab.value = false
                }
            }

            MyApplicationTheme(darkTheme = isDarkMode) {
                val context = LocalContext.current

                var isSplashActive by remember { mutableStateOf(sharedText == null && !openDownloads) }
                var hasPermissions by remember {
                    val audioPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
                    } else {
                        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                    }
                    mutableStateOf(audioPerm)
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions(),
                    onResult = { permissions ->
                        val readGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            permissions[Manifest.permission.READ_MEDIA_AUDIO] == true
                        } else {
                            permissions[Manifest.permission.READ_EXTERNAL_STORAGE] == true
                        }
                        if (readGranted) {
                            hasPermissions = true
                            viewModel.scanDeviceAudio()
                        }
                    }
                )

                fun requestRequiredPermissions() {
                    val permissionsToRequest = mutableListOf<String>()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            permissionsToRequest.add(Manifest.permission.READ_MEDIA_AUDIO)
                        }
                    } else {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                            permissionsToRequest.add(Manifest.permission.READ_EXTERNAL_STORAGE)
                        }
                    }

                    if (permissionsToRequest.isNotEmpty()) {
                        permissionLauncher.launch(permissionsToRequest.toTypedArray())
                    } else {
                        hasPermissions = true
                        viewModel.scanDeviceAudio()
                    }
                }

                if (isSplashActive) {
                    SplashScreen(
                        onFinished = {
                            isSplashActive = false
                            requestRequiredPermissions()
                        }
                    )
                } else {
                    MainScreenContent(
                        viewModel = viewModel,
                        isDarkMode = isDarkMode,
                        hasPermissions = hasPermissions,
                        onRequestPermissions = { requestRequiredPermissions() }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIntent(intent)
    }

    private fun consumeIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                pendingSharedText.value = shared
            }
        }
        if (intent.getBooleanExtra(MusicDownloadService.EXTRA_OPEN_DOWNLOADS_TAB, false)) {
            pendingOpenDownloadsTab.value = true
        }
    }

    /**
     * Request the highest supported refresh rate (up to 120 Hz) on capable displays.
     */
    private fun enableHighRefreshRate() {
        try {
            val displayManager = getSystemService(DisplayManager::class.java)
            val currentDisplay = displayManager?.getDisplay(Display.DEFAULT_DISPLAY) ?: return
            val modes = currentDisplay.supportedModes
            val bestMode = modes
                .filter {
                    it.physicalWidth == currentDisplay.mode.physicalWidth &&
                        it.physicalHeight == currentDisplay.mode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
                ?: modes.maxByOrNull { it.refreshRate }

            if (bestMode != null && bestMode.refreshRate >= 90f) {
                val params = window.attributes
                params.preferredDisplayModeId = bestMode.modeId
                window.attributes = params
            }
        } catch (_: Exception) {
        }
    }
}

@Composable
fun MainScreenContent(
    viewModel: MusicViewModel,
    isDarkMode: Boolean,
    hasPermissions: Boolean,
    onRequestPermissions: () -> Unit
) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val soundSettings by viewModel.soundSettings.collectAsStateWithLifecycle()
    val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val favoriteTrackIds by viewModel.favoriteTrackIds.collectAsStateWithLifecycle()
    val totalPlayCount by viewModel.totalPlayCount.collectAsStateWithLifecycle()
    val downloadTasks by viewModel.downloadTasks.collectAsStateWithLifecycle()
    val downloadSummary by viewModel.downloadSummary.collectAsStateWithLifecycle()
    val downloadPreferences by viewModel.downloadPreferences.collectAsStateWithLifecycle()
    val showAddSongDialog by viewModel.showAddSongDialog.collectAsStateWithLifecycle()
    val sharedUrlDraft by viewModel.sharedUrlDraft.collectAsStateWithLifecycle()
    val snackMessage by viewModel.snackMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(snackMessage) {
        snackMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackMessage()
        }
    }

    BackHandler(enabled = playbackState.isFullPlayerVisible) {
        viewModel.setFullPlayerVisible(false)
    }
    BackHandler(enabled = !playbackState.isFullPlayerVisible && currentScreen != AppScreen.SONGS) {
        viewModel.navigateTo(AppScreen.SONGS)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (!playbackState.isFullPlayerVisible) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (playbackState.currentTrack != null) {
                        MiniPlayerBar(
                            playbackState = playbackState,
                            positionFlow = viewModel.positionState,
                            playbackSpeed = soundSettings.playbackSpeed,
                            onSetPlaybackSpeed = { viewModel.setPlaybackSpeed(it) },
                            onTogglePlayPause = { viewModel.togglePlayPause() },
                            onStop = { viewModel.stopPlayback() },
                            onNext = { viewModel.next() },
                            onClick = { viewModel.setFullPlayerVisible(true) }
                        )
                    }

                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 6.dp
                    ) {
                        NavigationBarItem(
                            selected = currentScreen == AppScreen.SONGS,
                            onClick = { viewModel.navigateTo(AppScreen.SONGS) },
                            icon = {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = "Sound"
                                )
                            },
                            label = { Text(text = "Sound", fontWeight = FontWeight.Bold) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = PlusBlue,
                                selectedTextColor = PlusBlue,
                                indicatorColor = PlusBlue.copy(alpha = 0.14f),
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.testTag("nav_sound_button")
                        )

                        NavigationBarItem(
                            selected = currentScreen == AppScreen.DOWNLOADS,
                            onClick = { viewModel.navigateTo(AppScreen.DOWNLOADS) },
                            icon = {
                                BadgedBox(
                                    badge = {
                                        if (downloadSummary.badgeCount > 0) {
                                            Badge(containerColor = PlusBlue) {
                                                Text(
                                                    text = downloadSummary.badgeCount.coerceAtMost(99).toString(),
                                                    color = MaterialTheme.colorScheme.onPrimary
                                                )
                                            }
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = "Downloads"
                                    )
                                }
                            },
                            label = { Text(text = "Downloads", fontWeight = FontWeight.Bold) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = PlusBlue,
                                selectedTextColor = PlusBlue,
                                indicatorColor = PlusBlue.copy(alpha = 0.14f),
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.testTag("nav_downloads_button")
                        )

                        NavigationBarItem(
                            selected = currentScreen == AppScreen.SETTINGS,
                            onClick = { viewModel.navigateTo(AppScreen.SETTINGS) },
                            icon = {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = "Settings"
                                )
                            },
                            label = { Text(text = "Settings", fontWeight = FontWeight.Bold) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = PlusBlue,
                                selectedTextColor = PlusBlue,
                                indicatorColor = PlusBlue.copy(alpha = 0.14f),
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.testTag("nav_settings_button")
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentScreen) {
                AppScreen.SONGS -> {
                    SongsScreen(
                        tracks = tracks,
                        currentTrack = playbackState.currentTrack,
                        isPlaying = playbackState.isPlaying,
                        isStopped = playbackState.isStopped,
                        hasPermissions = hasPermissions,
                        favoriteTrackIds = favoriteTrackIds,
                        totalPlayCount = totalPlayCount,
                        playbackSpeed = soundSettings.playbackSpeed,
                        onSetPlaybackSpeed = { viewModel.setPlaybackSpeed(it) },
                        onRequestPermissions = onRequestPermissions,
                        onPlayTrack = { tr, list -> viewModel.playTrack(tr, list) },
                        onTogglePlayPause = { viewModel.togglePlayPause() },
                        onStop = { viewModel.stopPlayback() },
                        onToggleFavorite = { viewModel.toggleFavorite(it) },
                        onOpenAddSong = { viewModel.openAddSongDialog() },
                        onPickAudioUri = { viewModel.addPickedAudio(it) }
                    )
                }

                AppScreen.DOWNLOADS -> {
                    DownloadsScreen(
                        tasks = downloadTasks,
                        summary = downloadSummary,
                        onOpenAddLink = { viewModel.openAddSongDialog() },
                        onPauseTask = { viewModel.pauseDownload(it) },
                        onResumeTask = { viewModel.resumeDownload(it) },
                        onRetryTask = { viewModel.retryDownload(it) },
                        onCancelTask = { viewModel.cancelDownload(it) },
                        onPlayDownloaded = { viewModel.playDownloadedTask(it) },
                        onPauseAll = { viewModel.pauseAllDownloads() },
                        onResumeAll = { viewModel.resumeAllDownloads() },
                        onClearCompleted = { viewModel.clearCompletedDownloads() }
                    )
                }

                AppScreen.SETTINGS -> {
                    SettingsScreen(
                        isDarkMode = isDarkMode,
                        autoPlayNext = soundSettings.autoPlayNext,
                        downloadPreferences = downloadPreferences,
                        totalPlayCount = totalPlayCount,
                        tracks = tracks,
                        onToggleDarkMode = { viewModel.setDarkMode(it) },
                        onToggleAutoPlayNext = { viewModel.setAutoPlayNext(it) },
                        onSetWifiOnly = { viewModel.setWifiOnlyDownloads(it) },
                        onSetAutoResume = { viewModel.setAutoResumeDownloads(it) },
                        onSetMaxParallel = { viewModel.setMaxParallelDownloads(it) },
                        onSaveExtractorApiUrl = { viewModel.saveExtractorApiUrl(it) },
                        onResetPlayCounts = { viewModel.resetPlayCounts() }
                    )
                }
            }

            AnimatedVisibility(
                visible = playbackState.isFullPlayerVisible && playbackState.currentTrack != null,
                enter = slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = tween(170, easing = FastOutSlowInEasing)
                ) + fadeIn(animationSpec = tween(170)),
                exit = slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = tween(150, easing = FastOutLinearInEasing)
                ) + fadeOut(animationSpec = tween(150))
            ) {
                val curTrack = playbackState.currentTrack
                if (curTrack != null) {
                    val isFav = favoriteTrackIds.contains(curTrack.id)
                    FullPlayerModal(
                        playbackState = playbackState,
                        positionFlow = viewModel.positionState,
                        playbackSpeed = soundSettings.playbackSpeed,
                        totalPlayCount = totalPlayCount,
                        onSetPlaybackSpeed = { viewModel.setPlaybackSpeed(it) },
                        isFavorite = isFav,
                        onTogglePlayPause = { viewModel.togglePlayPause() },
                        onStop = { viewModel.stopPlayback() },
                        onNext = { viewModel.next() },
                        onPrevious = { viewModel.previous() },
                        onSeek = { viewModel.seekTo(it) },
                        onToggleShuffle = { viewModel.toggleShuffle() },
                        onToggleRepeat = { viewModel.toggleRepeat() },
                        onToggleFavorite = { viewModel.toggleFavorite(curTrack.id) },
                        onClose = { viewModel.setFullPlayerVisible(false) }
                    )
                }
            }
        }
    }

    if (showAddSongDialog) {
        AddSongDialog(
            initialUrl = sharedUrlDraft,
            onDismiss = { viewModel.closeAddSongDialog() },
            onQueueDownload = { urls, title, artist ->
                viewModel.queueDownloads(urls, title, artist)
            }
        )
    }
}
