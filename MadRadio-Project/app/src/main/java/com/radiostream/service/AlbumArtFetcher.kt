package com.radiostream.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Looks up album art for a track.
 *
 * Primary source: the **iTunes Search API** — fast, no auth, forgiving, and returns a
 * clean cover URL. Fallback: MusicBrainz + Cover Art Archive (slower, rate-limited).
 *
 * Returns "" on any failure — caller falls back to no art.
 *
 * Cache:
 *   Per-track keyed by "artist|track". Successful and failed lookups both cached so we
 *   don't keep retrying for songs neither source knows about.
 */
object AlbumArtFetcher {
    private const val USER_AGENT = "MadRadio/1.0 ( https://github.com/iopusl/madradio )"
    private const val CONNECT_TIMEOUT_MS = 8000
    private const val READ_TIMEOUT_MS = 8000

    @Volatile
    private var cache: Map<String, String> = emptyMap()

    /**
     * Returns a cover-art URL for the track, or "" if nothing found.
     * Caches both hits and misses to avoid repeat lookups.
     */
    suspend fun fetch(artist: String, track: String): String = withContext(Dispatchers.IO) {
        if (artist.isBlank() || track.isBlank()) return@withContext ""

        val key = "${artist.lowercase()}|${track.lowercase()}"
        cache[key]?.let { return@withContext it }

        // iTunes first; fall back to MusicBrainz only if it found nothing. Each source
        // is independently guarded so one failing doesn't skip the other.
        var result = runCatching { lookupItunes(artist, track) }
            .onFailure { FileLogger.error("AlbumArtFetcher: iTunes failed for '$artist' - '$track'", it) }
            .getOrDefault("")
        var source = "itunes"
        if (result.isBlank()) {
            result = runCatching { lookupMusicBrainz(artist, track) }
                .onFailure { FileLogger.error("AlbumArtFetcher: MusicBrainz failed for '$artist' - '$track'", it) }
                .getOrDefault("")
            source = "musicbrainz"
        }

        cache = cache + (key to result)
        FileLogger.log(
            "AlbumArtFetcher: '$artist' - '$track' -> " +
                if (result.isEmpty()) "(none)" else "$result [$source]"
        )
        result
    }

    /** iTunes Search API → highest-res front cover, or "" if nothing found. */
    private fun lookupItunes(artist: String, track: String): String {
        val term = URLEncoder.encode("$artist $track", "UTF-8")
        val searchUrl = "https://itunes.apple.com/search?term=$term&entity=song&limit=1"

        val connection = (URL(searchUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
        }

        try {
            if (connection.responseCode != 200) return ""
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val results = JSONObject(body).optJSONArray("results") ?: return ""
            if (results.length() == 0) return ""

            val art100 = results.getJSONObject(0).optString("artworkUrl100", "")
            if (art100.isBlank()) return ""

            // iTunes lets you request a larger size by swapping the dimensions in the
            // path (e.g. .../100x100bb.jpg -> .../600x600bb.jpg).
            return art100.replace("100x100bb", "600x600bb")
        } finally {
            try { connection.disconnect() } catch (_: Exception) {}
        }
    }

    /** MusicBrainz recording search -> Cover Art Archive front cover, or "". */
    private fun lookupMusicBrainz(artist: String, track: String): String {
        val encodedTrack = URLEncoder.encode(track, "UTF-8")
        val encodedArtist = URLEncoder.encode(artist, "UTF-8")
        val query = "recording:$encodedTrack%20AND%20artist:$encodedArtist"
        val searchUrl = "https://musicbrainz.org/ws/2/recording/?query=$query&fmt=json&limit=5"

        val connection = (URL(searchUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
        }

        try {
            if (connection.responseCode != 200) return ""
            val response = connection.inputStream.bufferedReader().use { it.readText() }

            // First find the "releases" array, then grab the first 36-char UUID inside it.
            val releasesIdx = response.indexOf("\"releases\"")
            if (releasesIdx < 0) return ""

            val match = Regex(""""id":"([a-f0-9-]{36})"""")
                .find(response, releasesIdx)
            val releaseId = match?.groupValues?.get(1) ?: return ""

            return "https://coverartarchive.org/release/$releaseId/front-500"
        } finally {
            try { connection.disconnect() } catch (_: Exception) {}
        }
    }
}
