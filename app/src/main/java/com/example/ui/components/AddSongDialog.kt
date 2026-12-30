package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.download.InstagramLinkResolver
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.PlusBlue
import com.example.ui.theme.RoseAccent

@Composable
fun AddSongDialog(
    initialUrl: String = "",
    onDismiss: () -> Unit,
    onQueueDownload: (urls: List<String>, title: String, artist: String) -> Unit
) {
    var rawLinks by remember(initialUrl) { mutableStateOf(initialUrl) }
    var title by remember { mutableStateOf("") }
    var artist by remember { mutableStateOf("") }

    val parsedUrls = remember(rawLinks) {
        rawLinks.lines()
            .mapNotNull { InstagramLinkResolver.extractFirstHttpUrl(it) }
            .distinct()
    }
    val hasInstagram = remember(parsedUrls) {
        parsedUrls.any { InstagramLinkResolver.isInstagramUrl(it) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(22.dp),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Add Instagram or Audio Link",
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Paste one or multiple links (one per line) for parallel resumable downloads.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (parsedUrls.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = (if (hasInstagram) RoseAccent else PlusBlue).copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = if (hasInstagram) "Instagram Detected" else "Direct Audio URL",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (hasInstagram) RoseAccent else PlusBlue,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        if (parsedUrls.size > 1) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = CyanAccent.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "${parsedUrls.size} links queued",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = CyanAccent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = rawLinks,
                    onValueChange = { rawLinks = it },
                    label = { Text("Instagram Reel / Audio URL(s)") },
                    placeholder = { Text("https://www.instagram.com/reel/...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_song_url_input")
                )

                if (parsedUrls.size <= 1) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Song Title (optional)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("add_song_title_input")
                    )
                    OutlinedTextField(
                        value = artist,
                        onValueChange = { artist = it },
                        label = { Text("Artist (optional)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("add_song_artist_input")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onQueueDownload(parsedUrls, title, artist) },
                enabled = parsedUrls.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = PlusBlue),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("add_song_confirm_button")
            ) {
                Text(
                    if (parsedUrls.size > 1) "Queue ${parsedUrls.size} Downloads" else "Download & Queue"
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.height(48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}
