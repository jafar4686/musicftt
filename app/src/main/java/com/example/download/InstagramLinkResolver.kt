package com.example.download

import com.example.model.DownloadSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

data class ResolvedMedia(
    val mediaUrl: String,
    val suggestedTitle: String? = null,
    val suggestedArtist: String? = null,
    val extensionHint: String = "mp3"
)

sealed class ResolveResult {
    data class Success(val media: ResolvedMedia) : ResolveResult()
    data class Failure(val reason: String, val retryable: Boolean = false) : ResolveResult()
}

class InstagramLinkResolver(private val client: OkHttpClient) {

    suspend fun resolve(
        rawUrl: String,
        sourceType: DownloadSource,
        customExtractorApiUrl: String
    ): ResolveResult = withContext(Dispatchers.IO) {
        val cleanUrl = extractFirstHttpUrl(rawUrl)
            ?: return@withContext ResolveResult.Failure("Invalid link. Please enter an http:// or https:// URL.")

        if (!isSafeHttpUrl(cleanUrl)) {
            return@withContext ResolveResult.Failure("Only http:// and https:// links are supported.")
        }

        if (sourceType == DownloadSource.DIRECT_URL && !isInstagramUrl(cleanUrl)) {
            return@withContext ResolveResult.Success(
                ResolvedMedia(
                    mediaUrl = cleanUrl,
                    extensionHint = guessExtension(cleanUrl, fallback = "mp3")
                )
            )
        }

        // 1. If user configured a custom Instagram extractor API endpoint, try it first
        val apiEndpoint = customExtractorApiUrl.trim()
        if (apiEndpoint.isNotEmpty()) {
            if (!isSafeHttpUrl(apiEndpoint)) {
                return@withContext ResolveResult.Failure(
                    "Invalid extractor API URL in Settings. Use https://..."
                )
            }
            val apiResult = tryCustomExtractorApi(apiEndpoint, cleanUrl)
            if (apiResult is ResolveResult.Success) {
                return@withContext apiResult
            }
            // Fall through to public page check only if endpoint didn't give a definitive auth error
            if (apiResult is ResolveResult.Failure && !apiResult.retryable) {
                return@withContext apiResult
            }
        }

        // 2. Attempt direct public Instagram OpenGraph / embed media extraction
        val publicResult = tryPublicInstagramPage(cleanUrl)
        if (publicResult is ResolveResult.Success) {
            return@withContext publicResult
        }

        val detail = if (apiEndpoint.isEmpty()) {
            "Instagram blocked direct extraction (private or login-walled post). Add an extractor API URL in Settings or paste a direct audio URL."
        } else {
            (publicResult as? ResolveResult.Failure)?.reason
                ?: "Could not extract audio from this Instagram link."
        }
        ResolveResult.Failure(detail, retryable = false)
    }

    private fun tryCustomExtractorApi(apiEndpoint: String, targetUrl: String): ResolveResult {
        // Attempt Cobalt-compatible POST JSON first
        val jsonPayload = JSONObject().apply {
            put("url", targetUrl)
            put("downloadMode", "audio")
            put("audioFormat", "mp3")
            put("isAudioOnly", true)
        }.toString()

        try {
            val postReq = Request.Builder()
                .url(apiEndpoint)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("User-Agent", USER_AGENT_MOBILE)
                .post(jsonPayload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            client.newCall(postReq).execute().use { resp ->
                val bodyText = resp.body?.string().orEmpty()
                if (resp.isSuccessful && bodyText.isNotBlank()) {
                    parseExtractorJson(bodyText)?.let { return ResolveResult.Success(it) }
                }
            }
        } catch (_: Exception) {
            // Fall through to GET ?url=... variant
        }

        // Attempt GET endpoint?url=<encoded>
        return try {
            val sep = if (apiEndpoint.contains("?")) "&" else "?"
            val encoded = URLEncoder.encode(targetUrl, "UTF-8")
            val getReq = Request.Builder()
                .url("${apiEndpoint}${sep}url=$encoded")
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT_MOBILE)
                .get()
                .build()

            client.newCall(getReq).execute().use { resp ->
                val bodyText = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return ResolveResult.Failure(
                        "Extractor API returned HTTP ${resp.code}.",
                        retryable = resp.code >= 500
                    )
                }
                val parsed = parseExtractorJson(bodyText)
                    ?: return ResolveResult.Failure(
                        "Extractor API response did not include a media URL.",
                        retryable = false
                    )
                ResolveResult.Success(parsed)
            }
        } catch (e: Exception) {
            ResolveResult.Failure(
                "Could not reach extractor API: ${e.message ?: "network error"}",
                retryable = true
            )
        }
    }

    private fun parseExtractorJson(rawJson: String): ResolvedMedia? {
        return try {
            val json = JSONObject(rawJson)
            val directCandidates = listOf(
                json.optString("audioUrl"),
                json.optString("audio_url"),
                json.optString("audio"),
                json.optString("url"),
                json.optString("downloadUrl"),
                json.optString("download_url"),
                json.optString("media_url"),
                json.optString("video_url"),
                json.optString("video")
            )
            var foundUrl = directCandidates.firstOrNull { isSafeHttpUrl(it) }

            if (foundUrl == null) {
                val dataObj = json.optJSONObject("data")
                if (dataObj != null) {
                    foundUrl = listOf(
                        dataObj.optString("audioUrl"),
                        dataObj.optString("audio_url"),
                        dataObj.optString("audio"),
                        dataObj.optString("url"),
                        dataObj.optString("play"),
                        dataObj.optString("video_url")
                    ).firstOrNull { isSafeHttpUrl(it) }
                }
            }

            if (foundUrl == null) {
                val picker = json.optJSONArray("picker")
                if (picker != null && picker.length() > 0) {
                    for (i in 0 until picker.length()) {
                        val item = picker.optJSONObject(i) ?: continue
                        val candidate = item.optString("url")
                        if (isSafeHttpUrl(candidate)) {
                            foundUrl = candidate
                            break
                        }
                    }
                }
            }

            val finalUrl = foundUrl ?: return null
            val title = listOf(
                json.optString("title"),
                json.optString("filename"),
                json.optJSONObject("data")?.optString("title").orEmpty()
            ).firstOrNull { it.isNotBlank() }?.substringBeforeLast('.')

            val artist = listOf(
                json.optString("artist"),
                json.optString("author"),
                json.optJSONObject("data")?.optString("author").orEmpty()
            ).firstOrNull { it.isNotBlank() }

            ResolvedMedia(
                mediaUrl = finalUrl,
                suggestedTitle = title,
                suggestedArtist = artist,
                extensionHint = guessExtension(finalUrl, fallback = "mp3")
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun tryPublicInstagramPage(originalUrl: String): ResolveResult {
        val embedUrl = buildEmbedUrl(originalUrl)
        val candidates = listOfNotNull(embedUrl, originalUrl).distinct()

        for (candidate in candidates) {
            try {
                val request = Request.Builder()
                    .url(candidate)
                    .header("User-Agent", USER_AGENT_MOBILE)
                    .header("Accept", "text/html,application/xhtml+xml")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    if (contentType.startsWith("audio/") || contentType.startsWith("video/")) {
                        return ResolveResult.Success(
                            ResolvedMedia(
                                mediaUrl = response.request.url.toString(),
                                extensionHint = if (contentType.contains("mp4")) "mp4" else "mp3"
                            )
                        )
                    }

                    if (!response.isSuccessful) {
                        return@use
                    }

                    val html = response.body?.string().orEmpty()
                    if (html.isBlank()) return@use

                    val mediaUrl = extractMediaUrlFromHtml(html)
                    if (mediaUrl != null && isSafeHttpUrl(mediaUrl)) {
                        val title = extractMetaContent(html, "og:title")
                            ?.replace("on Instagram", "")
                            ?.trim()
                            ?.takeIf { it.isNotBlank() }
                            ?.take(60)
                        return ResolveResult.Success(
                            ResolvedMedia(
                                mediaUrl = mediaUrl,
                                suggestedTitle = title,
                                suggestedArtist = "Instagram",
                                extensionHint = guessExtension(mediaUrl, fallback = "mp4")
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                return ResolveResult.Failure(
                    "Connection error while resolving link: ${e.message ?: "offline"}",
                    retryable = true
                )
            }
        }

        return ResolveResult.Failure(
            "Instagram requires authentication for this link. Configure an extractor API URL in Settings.",
            retryable = false
        )
    }

    private fun extractMediaUrlFromHtml(html: String): String? {
        // 1. OpenGraph audio/video tags
        val ogKeys = listOf("og:audio", "og:video:secure_url", "og:video")
        for (key in ogKeys) {
            val found = extractMetaContent(html, key)
            if (!found.isNullOrBlank()) {
                val decoded = unescapeHtmlAndJson(found)
                if (isSafeHttpUrl(decoded)) return decoded
            }
        }

        // 2. Embedded JSON fields commonly present in public reels/embeds
        val jsonPatterns = listOf(
            Regex("\"audio_url\"\\s*:\\s*\"([^\"]+)\""),
            Regex("\"video_url\"\\s*:\\s*\"([^\"]+)\""),
            Regex("\"playable_url\"\\s*:\\s*\"([^\"]+)\""),
            Regex("src=\"(https://[^\"\\s]*cdninstagram[^\"\\s]*\\.mp4[^\"]*)\"")
        )
        for (pattern in jsonPatterns) {
            val match = pattern.find(html)?.groupValues?.getOrNull(1) ?: continue
            val decoded = unescapeHtmlAndJson(match)
            if (isSafeHttpUrl(decoded)) return decoded
        }

        return null
    }

    private fun extractMetaContent(html: String, propertyName: String): String? {
        val escaped = Regex.escape(propertyName)
        val regexA = Regex(
            "<meta[^>]+property=[\"']$escaped[\"'][^>]+content=[\"']([^\"']+)[\"']",
            RegexOption.IGNORE_CASE
        )
        val regexB = Regex(
            "<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+property=[\"']$escaped[\"']",
            RegexOption.IGNORE_CASE
        )
        return regexA.find(html)?.groupValues?.getOrNull(1)
            ?: regexB.find(html)?.groupValues?.getOrNull(1)
    }

    private fun buildEmbedUrl(url: String): String? {
        val match = Regex("instagram\\.com/(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)").find(url)
            ?: return null
        val code = match.groupValues.getOrNull(1) ?: return null
        return "https://www.instagram.com/p/$code/embed/captioned/"
    }

    private fun unescapeHtmlAndJson(value: String): String {
        return value
            .replace("\\u0026", "&")
            .replace("\\u0025", "%")
            .replace("\\/", "/")
            .replace("&amp;", "&")
            .replace("\\u003d", "=")
            .trim()
    }

    private fun guessExtension(url: String, fallback: String): String {
        val path = runCatching { URI(url).path.orEmpty().lowercase() }.getOrDefault("")
        return when {
            path.endsWith(".mp3") -> "mp3"
            path.endsWith(".m4a") -> "m4a"
            path.endsWith(".aac") -> "aac"
            path.endsWith(".wav") -> "wav"
            path.endsWith(".ogg") -> "ogg"
            path.endsWith(".flac") -> "flac"
            path.endsWith(".mp4") -> "mp4"
            else -> fallback
        }
    }

    companion object {
        private const val USER_AGENT_MOBILE =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val URL_REGEX = Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE)

        fun extractFirstHttpUrl(text: String): String? {
            return URL_REGEX.find(text.trim())?.value?.trimEnd('.', ',', ')', ']')
        }

        fun isInstagramUrl(url: String): Boolean {
            val host = runCatching { URI(url.trim()).host?.lowercase().orEmpty() }.getOrDefault("")
            return host.contains("instagram.com") || host.contains("instagr.am")
        }

        fun isSafeHttpUrl(url: String): Boolean {
            return try {
                val uri = URI(url.trim())
                val scheme = uri.scheme?.lowercase()
                (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
            } catch (_: Exception) {
                false
            }
        }

        fun decodeTitleFromUrl(url: String): String {
            return try {
                val path = URI(url).path.orEmpty().trimEnd('/')
                val raw = path.substringAfterLast('/').substringBeforeLast('.')
                val decoded = URLDecoder.decode(raw, "UTF-8")
                    .replace('_', ' ')
                    .replace('-', ' ')
                    .trim()
                if (decoded.length in 2..60 && !isInstagramUrl(url)) decoded else {
                    if (isInstagramUrl(url)) "Instagram Audio" else "Web Audio Track"
                }
            } catch (_: Exception) {
                if (isInstagramUrl(url)) "Instagram Audio" else "Web Audio Track"
            }
        }
    }
}
