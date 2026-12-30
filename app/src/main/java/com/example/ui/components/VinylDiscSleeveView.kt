package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.example.model.Track
import com.example.ui.theme.PlusBlue

@Composable
fun VinylDiscSleeveView(
    track: Track,
    isPlaying: Boolean,
    playbackSpeed: Float,
    modifier: Modifier = Modifier
) {
    var rotationDegrees by remember(track.id) { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying, playbackSpeed, track.id) {
        if (!isPlaying) return@LaunchedEffect
        var lastFrameNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastFrameNanos != 0L) {
                    val deltaSec = (frameNanos - lastFrameNanos) / 1_000_000_000f
                    rotationDegrees = (rotationDegrees + 34f * playbackSpeed * deltaSec) % 360f
                }
                lastFrameNanos = frameNanos
            }
        }
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        // Stationary shadow layer to avoid expensive GPU shadow redraws on every 120Hz frame
        Box(
            modifier = Modifier
                .fillMaxSize()
                .shadow(16.dp, CircleShape, ambientColor = PlusBlue.copy(alpha = 0.35f), clip = false)
                .clip(CircleShape)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    rotationZ = rotationDegrees
                }
                .clip(CircleShape),
            contentAlignment = Alignment.Center
        ) {
            // Outer Vinyl Ring with subtle grooves
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(color = Color(0xFF0E1320))
                val maxR = size.minDimension / 2f
                listOf(0.92f, 0.85f, 0.78f, 0.71f).forEach { factor ->
                    drawCircle(
                        color = Color.White.copy(alpha = 0.08f),
                        radius = maxR * factor,
                        style = Stroke(width = 1.5f)
                    )
                }
            }

            // Center Genuine Album Art Label
            SongCoverArtView(
                track = track,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxSize(0.62f)
                    .border(3.dp, MaterialTheme.colorScheme.surface, CircleShape)
            )

            // Center Spindle Dot
            Canvas(modifier = Modifier.size(16.dp)) {
                drawCircle(color = Color(0xFF0E1320))
                drawCircle(color = Color.White.copy(alpha = 0.75f), radius = size.minDimension / 4f)
            }
        }
    }
}
