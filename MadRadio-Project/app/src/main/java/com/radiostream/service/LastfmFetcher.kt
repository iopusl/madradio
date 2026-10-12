package com.radiostream.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Last.fm metadata (track.getInfo / artist.getInfo) for the INFO screen — play counts,
 * listeners, tags, artist bio, similar artists. Needs only the API key. Mirrors the
 * Linux app's lastfm.py. Returns null on failure; caches hits and misses.
 */
object LastfmFetcher {
    private const val BASE = "https://ws.audioscrobbler.com/2.0/"
    private const val USER_AGENT = "MadRadio/1.0"
    private const val TIMEOUT_MS = 8000

    data class TrackInfo(
        val listenersFmt: String,
        val playcountFmt: String,
        val userPlaycount: String?,
        val tags: List<String>,
    )

    data class ArtistInfo(
        val name: String,
        val listenersFmt: String,
        val playcountFmt: String,
        val similar: List<String>,
        val tags: List<String>,
        val bio: String,
    )

    @Volatile
    private var trackCache: Map<String, TrackInfo?> = emptyMap()

    @Volatile
    private var artistCache: Map<String, ArtistInfo?> = emptyMap()

    suspend fun trackInfo(
        artist: String, track: String, apiKey: String, username: String = "",
    ): TrackInfo? = withContext(Dispatchers.IO) {
        if (artist.isBlank() || track.isBlank() || apiKey.isBlank()) return@withContext null
        val key = "${artist.lowercase()}|${track.lowercase()}|${username.lowercase()}"
        if (trackCache.containsKey(key)) return@withContext trackCache[key]

        val result = try {
            val params = mutableMapOf(
                "method" to "track.getInfo", "api_key" to apiKey, "artist" to artist,
                "track" to track, "format" to "json", "autocorrect" to "1",
            )
            if (username.isNotBlank()) params["username"] = username
            val obj = getJson(params)?.optJSONObject("track") ?: return@withContext cachePut(key, null)
            TrackInfo(
                listenersFmt = fmt(obj.optString("listeners", "0")),
                playcountFmt = fmt(obj.optString("playcount", "0")),
                userPlaycount = if (username.isNotBlank())
                    obj.optString("userplaycount").takeIf { it.isNotBlank() } else null,
                tags = tagNames(obj.optJSONObject("toptags")),
            )
        } catch (e: Exception) {
            FileLogger.error("LastfmFetcher.trackInfo failed for '$artist' - '$track'", e)
            null
        }
        cachePut(key, result)
    }

    suspend fun artistInfo(artist: String, apiKey: String): ArtistInfo? = withContext(Dispatchers.IO) {
        if (artist.isBlank() || apiKey.isBlank()) return@withContext null
        val key = artist.lowercase()
        if (artistCache.containsKey(key)) return@withContext artistCache[key]

        val result = try {
            val obj = getJson(
                mapOf(
                    "method" to "artist.getInfo", "api_key" to apiKey, "artist" to artist,
                    "format" to "json", "autocorrect" to "1",
                )
            )?.optJSONObject("artist") ?: return@withContext cachePutArtist(key, null)
            val stats = obj.optJSONObject("stats")
            ArtistInfo(
                name = obj.optString("name", artist),
                listenersFmt = fmt(stats?.optString("listeners", "0") ?: "0"),
                playcountFmt = fmt(stats?.optString("playcount", "0") ?: "0"),
                similar = obj.optJSONObject("similar")?.optJSONArray("artist")?.let { arr ->
                    (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name") }
                        .filter { it.isNotBlank() }.take(5)
                } ?: emptyList(),
                tags = tagNames(obj.optJSONObject("tags")),
                bio = clean(obj.optJSONObject("bio")?.optString("summary", "") ?: ""),
            )
        } catch (e: Exception) {
            FileLogger.error("LastfmFetcher.artistInfo failed for '$artist'", e)
            null
        }
        cachePutArtist(key, result)
    }

    // --- internals ---

    private fun cachePut(key: String, v: TrackInfo?): TrackInfo? {
        trackCache = trackCache + (key to v); return v
    }

    private fun cachePutArtist(key: String, v: ArtistInfo?): ArtistInfo? {
        artistCache = artistCache + (key to v); return v
    }

    private fun getJson(params: Map<String, String>): JSONObject? {
        val query = params.entries.joinToString("&") {
            "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        val conn = (URL("$BASE?$query").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
        }
        return try {
            if (conn.responseCode != 200) return null
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            try { conn.disconnect() } catch (_: Exception) {}
        }
    }

    private fun tagNames(tagsObj: JSONObject?): List<String> {
        val arr = tagsObj?.optJSONArray("tag") ?: return emptyList()
        return (0 until arr.length())
            .mapNotNull { arr.optJSONObject(it)?.optString("name") }
            .filter { it.isNotBlank() }
            .take(6)
    }

    private fun clean(text: String): String =
        text.replace(Regex("<[^>]+>"), "").substringBefore("Read more on Last.fm").trim()

    private fun fmt(n: String): String {
        val v = n.toLongOrNull() ?: return n
        return when {
            v >= 1_000_000 -> String.format("%.1fM", v / 1_000_000.0)
            v >= 1_000 -> "${v / 1_000}K"
            else -> v.toString()
        }
    }
}
