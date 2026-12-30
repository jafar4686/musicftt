package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class AudioEngine(private val context: Context) {

    private var mediaPlayer: MediaPlayer? = null
    private var currentSpeed: Float = 1.0f
    private var isPrepared: Boolean = false

    fun playSource(
        uriString: String,
        speed: Float,
        onPrepared: (durationMs: Long) -> Unit,
        onCompletion: () -> Unit,
        onError: (String) -> Unit
    ) {
        release()
        currentSpeed = speed.coerceIn(0.5f, 2.0f)
        isPrepared = false

        val player = MediaPlayer()
        mediaPlayer = player

        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )

            when {
                uriString.startsWith("content://") -> {
                    player.setDataSource(context, Uri.parse(uriString))
                }
                uriString.startsWith("http://") || uriString.startsWith("https://") -> {
                    player.setDataSource(uriString)
                }
                uriString.startsWith("file://") -> {
                    player.setDataSource(Uri.parse(uriString).path ?: uriString)
                }
                else -> {
                    player.setDataSource(uriString)
                }
            }

            player.setOnPreparedListener { mp ->
                isPrepared = true
                applySpeedSafely(mp, currentSpeed)
                mp.start()
                onPrepared(mp.duration.toLong().coerceAtLeast(0L))
            }

            player.setOnCompletionListener {
                isPrepared = false
                onCompletion()
            }

            player.setOnErrorListener { _, what, extra ->
                Log.w("AudioEngine", "MediaPlayer error what=$what extra=$extra for $uriString")
                isPrepared = false
                onError("Unable to play audio (code $what)")
                true
            }

            player.prepareAsync()
        } catch (e: Exception) {
            Log.e("AudioEngine", "Failed to prepare source: $uriString", e)
            release()
            onError(e.localizedMessage ?: "Audio source error")
        }
    }

    fun pause() {
        val player = mediaPlayer ?: return
        if (isPrepared && player.isPlaying) {
            player.pause()
        }
    }

    fun resume() {
        val player = mediaPlayer ?: return
        if (isPrepared && !player.isPlaying) {
            applySpeedSafely(player, currentSpeed)
            player.start()
        }
    }

    fun stop() {
        val player = mediaPlayer ?: return
        try {
            if (isPrepared) {
                if (player.isPlaying) {
                    player.pause()
                }
                player.seekTo(0)
            }
        } catch (_: Exception) {
        }
    }

    fun seekTo(positionMs: Long) {
        val player = mediaPlayer ?: return
        if (isPrepared) {
            val clamped = positionMs.coerceIn(0L, player.duration.toLong().coerceAtLeast(0L))
            player.seekTo(clamped.toInt())
        }
    }

    fun setSpeed(speed: Float) {
        currentSpeed = speed.coerceIn(0.5f, 2.0f)
        val player = mediaPlayer ?: return
        if (isPrepared) {
            applySpeedSafely(player, currentSpeed)
        }
    }

    fun getCurrentPositionMs(): Long {
        val player = mediaPlayer ?: return 0L
        return if (isPrepared) {
            try {
                player.currentPosition.toLong().coerceAtLeast(0L)
            } catch (_: Exception) {
                0L
            }
        } else {
            0L
        }
    }

    fun getDurationMs(): Long {
        val player = mediaPlayer ?: return 0L
        return if (isPrepared) {
            try {
                player.duration.toLong().coerceAtLeast(0L)
            } catch (_: Exception) {
                0L
            }
        } else {
            0L
        }
    }

    fun isPlaying(): Boolean {
        val player = mediaPlayer ?: return false
        return isPrepared && try {
            player.isPlaying
        } catch (_: Exception) {
            false
        }
    }

    fun release() {
        isPrepared = false
        try {
            mediaPlayer?.setOnPreparedListener(null)
            mediaPlayer?.setOnCompletionListener(null)
            mediaPlayer?.setOnErrorListener(null)
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
    }

    private fun applySpeedSafely(player: MediaPlayer, speed: Float) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val params = player.playbackParams ?: PlaybackParams()
                params.speed = speed
                player.playbackParams = params
            } catch (e: Exception) {
                Log.w("AudioEngine", "Playback speed adjustment unsupported: ${e.message}")
            }
        }
    }

    companion object {
        fun ensureSampleAudioFiles(context: Context): Map<String, Pair<String, Long>> {
            val dir = File(context.filesDir, "asd_samples")
            if (!dir.exists()) dir.mkdirs()

            val specs = listOf(
                SampleSpec("sample_1", doubleArrayOf(261.63, 329.63, 392.00, 493.88), 16),
                SampleSpec("sample_2", doubleArrayOf(293.66, 349.23, 440.00, 523.25), 18),
                SampleSpec("sample_3", doubleArrayOf(220.00, 261.63, 329.63, 392.00), 15),
                SampleSpec("sample_4", doubleArrayOf(246.94, 311.13, 369.99, 440.00), 17)
            )

            val result = mutableMapOf<String, Pair<String, Long>>()
            for (spec in specs) {
                val file = File(dir, "${spec.id}.wav")
                if (!file.exists() || file.length() < 1024L) {
                    writeWarmChordWav(file, spec.chordHz, spec.durationSec)
                }
                result[spec.id] = file.absolutePath to (spec.durationSec * 1000L)
            }
            return result
        }

        private data class SampleSpec(
            val id: String,
            val chordHz: DoubleArray,
            val durationSec: Int
        )

        private fun writeWarmChordWav(targetFile: File, notesHz: DoubleArray, durationSec: Int) {
            val sampleRate = 22050
            val totalSamples = sampleRate * durationSec
            val numChannels = 1
            val bitsPerSample = 16
            val dataByteCount = totalSamples * numChannels * (bitsPerSample / 8)

            val pcmBytes = ByteArray(dataByteCount)
            val buffer = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)

            val stepSamples = sampleRate * 2 // Arpeggio step every 2 seconds
            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate
                val noteIdx = (i / stepSamples) % notesHz.size
                val rootFreq = notesHz[noteIdx]
                val fifthFreq = rootFreq * 1.5

                // Smooth fade-in and fade-out at track boundaries + gentle note envelope
                val stepProgress = (i % stepSamples).toDouble() / stepSamples
                val noteEnv = sin(PI * stepProgress).coerceIn(0.15, 1.0)
                val fadeIn = (t / 0.4).coerceIn(0.0, 1.0)
                val fadeOut = ((durationSec - t) / 0.6).coerceIn(0.0, 1.0)
                val env = noteEnv * fadeIn * fadeOut

                val wave = 0.55 * sin(2.0 * PI * rootFreq * t) +
                    0.28 * sin(2.0 * PI * fifthFreq * t) +
                    0.12 * sin(2.0 * PI * (rootFreq * 2.0) * t)

                val sampleShort = (wave * env * 9500.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                buffer.putShort(sampleShort)
            }

            FileOutputStream(targetFile).use { out ->
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                header.put("RIFF".toByteArray(Charsets.US_ASCII))
                header.putInt(36 + dataByteCount)
                header.put("WAVE".toByteArray(Charsets.US_ASCII))
                header.put("fmt ".toByteArray(Charsets.US_ASCII))
                header.putInt(16)
                header.putShort(1.toShort())
                header.putShort(numChannels.toShort())
                header.putInt(sampleRate)
                header.putInt(sampleRate * numChannels * (bitsPerSample / 8))
                header.putShort((numChannels * (bitsPerSample / 8)).toShort())
                header.putShort(bitsPerSample.toShort())
                header.put("data".toByteArray(Charsets.US_ASCII))
                header.putInt(dataByteCount)
                out.write(header.array())
                out.write(pcmBytes)
            }
        }
    }
}
