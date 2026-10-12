package com.radiostream.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Fetches **plain** song lyrics from LRCLIB (free, no key). Radio gives us the song but
 * not the playback position, so time-synced lyrics can't be aligned — we only use the
 * plain text (stripping LRC timestamps if a result is synced-only).
 *
 * Returns null if nothing is found. Caches per "artist|track" (hits and misses).
 */
object LyricsFetcher {
    private const val USER_AGENT = "MadRadio/1.0 ( https://github.com/iopusl/madradio )"
    private const val CONNECT_TIMEOUT_MS = 8000
    private const val READ_TIMEOUT_MS = 8000

    @Volatile
    private var cache: Map<String, String?> = emptyMap()

    suspend fun fetch(artist: String, track: String): String? = withContext(Dispatchers.IO) {
        if (artist.isBlank() || track.isBlank()) return@withContext null
        val key = "${artist.lowercase()}|${track.lowercase()}"
        if (cache.containsKey(key)) return@withContext cache[key]

        val result = try {
            lookup(artist, track)
        } catch (e: Exception) {
            FileLogger.error("LyricsFetcher: failed for '$artist' - '$track'", e)
            null
        }
        cache = cache + (key to result)
        FileLogger.log("LyricsFetcher: '$artist' - '$track' -> ${if (result == null) "(none)" else "${result.length} chars"}")
        result
    }

    private fun lookup(artist: String, track: String): String? {
        val url = "https://lrclib.net/api/search?track_name=" +
            URLEncoder.encode(track, "UTF-8") + "&artist_name=" + URLEncoder.encode(artist, "UTF-8")

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
        }
        try {
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val results = JSONArray(body)
            if (results.length() == 0) return null

            // Prefer a result that already has plain lyrics.
            for (i in 0 until results.length()) {
                val plain = results.getJSONObject(i).optString("plainLyrics", "")
                if (plain.isNotBlank()) return plain.trim()
            }
            // Otherwise strip LRC timestamps from a synced result.
            for (i in 0 until results.length()) {
                val synced = results.getJSONObject(i).optString("syncedLyrics", "")
                if (synced.isNotBlank()) {
                    return synced.replace(Regex("""\[\d+:\d+\.\d+\]"""), "").trim()
                }
            }
            return null
        } finally {
            try { conn.disconnect() } catch (_: Exception) {}
        }
    }
}
