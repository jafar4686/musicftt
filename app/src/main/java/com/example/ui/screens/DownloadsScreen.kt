package com.example.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.download.formatBytes
import com.example.download.formatEta
import com.example.download.formatSpeed
import com.example.model.DownloadFilter
import com.example.model.DownloadSource
import com.example.model.DownloadStatus
import com.example.model.DownloadSummary
import com.example.model.DownloadTask
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.EmeraldAccent
import com.example.ui.theme.PlusBlue
import com.example.ui.theme.RoseAccent

@Composable
fun DownloadsScreen(
    tasks: List<DownloadTask>,
    summary: DownloadSummary,
    onOpenAddLink: () -> Unit,
    onPauseTask: (String) -> Unit,
    onResumeTask: (String) -> Unit,
    onRetryTask: (String) -> Unit,
    onCancelTask: (String) -> Unit,
    onPlayDownloaded: (DownloadTask) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onClearCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    var activeFilter by remember { mutableStateOf(DownloadFilter.ALL) }

    val filteredTasks by remember(tasks, activeFilter) {
        derivedStateOf {
            when (activeFilter) {
                DownloadFilter.ALL -> tasks
                DownloadFilter.ACTIVE -> tasks.filter { it.isInFlightOrWaiting }
                DownloadFilter.PAUSED -> tasks.filter {
                    it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED
                }
                DownloadFilter.COMPLETED -> tasks.filter { it.status == DownloadStatus.COMPLETED }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 700.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header with Add Link Button
            item(key = "downloads_header", contentType = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Downloads",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "${tasks.size} total • ${summary.badgeCount} in queue",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = onOpenAddLink,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PlusBlue),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("downloads_add_link_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AddLink,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Link", fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Live Throughput Summary Card
            item(key = "downloads_summary", contentType = "summary") {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            Brush.linearGradient(
                                                listOf(PlusBlue.copy(alpha = 0.18f), CyanAccent.copy(alpha = 0.2f))
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Bolt,
                                        contentDescription = null,
                                        tint = CyanAccent
                                    )
                                }
                                Column {
                                    Text(
                                        text = if (summary.activeCount > 0) {
                                            "Turbo Multi-Segment Active"
                                        } else if (summary.waitingCount > 0) {
                                            "Paused — Waiting for Network"
                                        } else {
                                            "Background Resumable Queue"
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${summary.activeCount} active • ${summary.queuedCount} queued • ${summary.completedCount} done",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (summary.activeCount > 0) {
                                    CyanAccent.copy(alpha = 0.16f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                }
                            ) {
                                Text(
                                    text = formatSpeed(summary.combinedSpeedBytesPerSec),
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontFeatureSettings = "tnum"
                                    ),
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (summary.activeCount > 0) CyanAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        if (tasks.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onPauseAll,
                                    enabled = summary.badgeCount > 0,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("downloads_pause_all_button")
                                ) {
                                    Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Pause All")
                                }
                                OutlinedButton(
                                    onClick = onResumeAll,
                                    enabled = tasks.any {
                                        it.status == DownloadStatus.PAUSED ||
                                            it.status == DownloadStatus.WAITING_NETWORK ||
                                            it.status == DownloadStatus.FAILED
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("downloads_resume_all_button")
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Resume All")
                                }
                                OutlinedButton(
                                    onClick = onClearCompleted,
                                    enabled = summary.completedCount > 0,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("downloads_clear_completed_button")
                                ) {
                                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Clear Done")
                                }
                            }
                        }
                    }
                }
            }

            // Filter Chips Row
            item(key = "downloads_filters", contentType = "filters") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DownloadFilterChip(
                        label = "All (${tasks.size})",
                        selected = activeFilter == DownloadFilter.ALL,
                        onClick = { activeFilter = DownloadFilter.ALL },
                        testTag = "dl_filter_all"
                    )
                    DownloadFilterChip(
                        label = "Active (${summary.badgeCount})",
                        selected = activeFilter == DownloadFilter.ACTIVE,
                        onClick = { activeFilter = DownloadFilter.ACTIVE },
                        testTag = "dl_filter_active"
                    )
                    DownloadFilterChip(
                        label = "Paused / Failed",
                        selected = activeFilter == DownloadFilter.PAUSED,
                        onClick = { activeFilter = DownloadFilter.PAUSED },
                        testTag = "dl_filter_paused"
                    )
                    DownloadFilterChip(
                        label = "Done (${summary.completedCount})",
                        selected = activeFilter == DownloadFilter.COMPLETED,
                        onClick = { activeFilter = DownloadFilter.COMPLETED },
                        testTag = "dl_filter_done"
                    )
                }
            }

            if (filteredTasks.isEmpty()) {
                item(key = "downloads_empty", contentType = "empty") {
                    Card(
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 34.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(CircleShape)
                                    .background(PlusBlue.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = null,
                                    tint = PlusBlue,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            Text(
                                text = if (tasks.isEmpty()) "No Downloads Yet" else "No Matching Downloads",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (tasks.isEmpty()) {
                                    "Paste an Instagram Reel or direct audio URL, or share straight from Instagram to ASD MUSIC."
                                } else {
                                    "Try another filter chip above to view your queued or completed tracks."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (tasks.isEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Button(
                                    onClick = onOpenAddLink,
                                    colors = ButtonDefaults.buttonColors(containerColor = PlusBlue),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("downloads_empty_add_button")
                                ) {
                                    Icon(Icons.Rounded.AddLink, contentDescription = null)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Add Instagram or Audio Link", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            } else {
                items(
                    items = filteredTasks,
                    key = { it.id },
                    contentType = { "download_card" }
                ) { task ->
                    DownloadTaskCard(
                        task = task,
                        onPause = { onPauseTask(task.id) },
                        onResume = { onResumeTask(task.id) },
                        onRetry = { onRetryTask(task.id) },
                        onCancel = { onCancelTask(task.id) },
                        onPlay = { onPlayDownloaded(task) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = PlusBlue.copy(alpha = 0.16f),
            selectedLabelColor = PlusBlue
        ),
        modifier = Modifier
            .height(48.dp)
            .testTag(testTag)
    )
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onPlay: () -> Unit
) {
    val accentColor = when (task.status) {
        DownloadStatus.COMPLETED -> EmeraldAccent
        DownloadStatus.FAILED -> RoseAccent
        DownloadStatus.WAITING_NETWORK, DownloadStatus.PAUSED -> AmberAccent
        DownloadStatus.DOWNLOADING, DownloadStatus.RESOLVING -> PlusBlue
        DownloadStatus.QUEUED -> CyanAccent
    }

    val isInsta = task.sourceType == DownloadSource.INSTAGRAM
    val percent = (task.progressFraction * 100f).toInt().coerceIn(0, 100)
    val remaining = (task.totalBytes - task.downloadedBytes).coerceAtLeast(0L)
    val eta = if (task.status == DownloadStatus.DOWNLOADING) formatEta(remaining, task.speedBytesPerSec) else ""

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .testTag("download_card_${task.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accentColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    val icon = when (task.status) {
                        DownloadStatus.COMPLETED -> Icons.Rounded.CheckCircle
                        DownloadStatus.FAILED -> Icons.Rounded.ErrorOutline
                        DownloadStatus.WAITING_NETWORK -> Icons.Rounded.WifiOff
                        DownloadStatus.PAUSED -> Icons.Rounded.Pause
                        else -> Icons.Rounded.MusicNote
                    }
                    Icon(imageVector = icon, contentDescription = null, tint = accentColor)
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = (if (isInsta) RoseAccent else PlusBlue).copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = if (isInsta) "Instagram" else "Audio URL",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isInsta) RoseAccent else PlusBlue,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (task.segmentCount > 1 && task.status == DownloadStatus.DOWNLOADING) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = CyanAccent.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "${task.segmentCount}x Turbo",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = CyanAccent,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = task.artist,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Primary action button (48dp touch target)
                when (task.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.RESOLVING, DownloadStatus.QUEUED -> {
                        IconButton(
                            onClick = onPause,
                            modifier = Modifier.testTag("download_pause_${task.id}")
                        ) {
                            Icon(Icons.Rounded.Pause, contentDescription = "Pause download", tint = PlusBlue)
                        }
                    }
                    DownloadStatus.PAUSED, DownloadStatus.WAITING_NETWORK -> {
                        IconButton(
                            onClick = onResume,
                            modifier = Modifier.testTag("download_resume_${task.id}")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume download", tint = AmberAccent)
                        }
                    }
                    DownloadStatus.FAILED -> {
                        IconButton(
                            onClick = onRetry,
                            modifier = Modifier.testTag("download_retry_${task.id}")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Retry download", tint = RoseAccent)
                        }
                    }
                    DownloadStatus.COMPLETED -> {
                        IconButton(
                            onClick = onPlay,
                            modifier = Modifier.testTag("download_play_${task.id}")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Play song", tint = EmeraldAccent)
                        }
                    }
                }

                // Cancel / Remove button (48dp touch target)
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier.testTag("download_cancel_${task.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Remove download",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Progress Bar
            when {
                task.status == DownloadStatus.RESOLVING ||
                    (task.status == DownloadStatus.DOWNLOADING && task.totalBytes <= 0L) -> {
                    LinearProgressIndicator(
                        color = accentColor,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(50))
                    )
                }
                else -> {
                    LinearProgressIndicator(
                        progress = { task.progressFraction },
                        color = accentColor,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(50))
                    )
                }
            }

            // Status Metadata Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val statusLabel = when (task.status) {
                    DownloadStatus.QUEUED -> "Queued"
                    DownloadStatus.RESOLVING -> "Extracting Instagram / media link..."
                    DownloadStatus.DOWNLOADING -> {
                        val sizeText = if (task.totalBytes > 0L) {
                            "${formatBytes(task.downloadedBytes)} / ${formatBytes(task.totalBytes)}"
                        } else {
                            formatBytes(task.downloadedBytes)
                        }
                        buildString {
                            append("$percent% • $sizeText")
                            if (eta.isNotEmpty()) append(" • $eta")
                        }
                    }
                    DownloadStatus.WAITING_NETWORK -> "Waiting for network • ${formatBytes(task.downloadedBytes)} saved"
                    DownloadStatus.PAUSED -> "Paused • ${formatBytes(task.downloadedBytes)} saved"
                    DownloadStatus.COMPLETED -> "Added to library • ${formatBytes(task.totalBytes)}"
                    DownloadStatus.FAILED -> "Failed"
                }

                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (task.status == DownloadStatus.DOWNLOADING && task.speedBytesPerSec > 0L) {
                    Text(
                        text = formatSpeed(task.speedBytesPerSec),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = CyanAccent
                    )
                }
            }

            if (!task.errorMessage.isNullOrBlank() &&
                (task.status == DownloadStatus.FAILED || task.status == DownloadStatus.WAITING_NETWORK)
            ) {
                Text(
                    text = task.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (task.status == DownloadStatus.FAILED) RoseAccent else AmberAccent
                )
            }
        }
    }
}
