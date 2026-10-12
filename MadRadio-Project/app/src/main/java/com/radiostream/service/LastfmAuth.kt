package com.radiostream.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Last.fm desktop auth + scrobbling calls. Signed methods follow Last.fm's api_sig
 * scheme (MD5 of the sorted params concatenated, then the shared secret). Mirrors the
 * Linux app's scrobbler.py.
 */
object LastfmAuth {
    private const val ROOT = "https://ws.audioscrobbler.com/2.0/"
    private const val UA = "MadRadio/1.0"

    // ---- auth ----

    suspend fun getToken(apiKey: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            getJson(mapOf("method" to "auth.getToken", "api_key" to apiKey, "format" to "json"))
                ?.optString("token")?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun authUrl(apiKey: String, token: String) =
        "https://www.last.fm/api/auth/?api_key=$apiKey&token=$token"

    /** Exchange an authorized token for (sessionKey, username); blanks on failure. */
    suspend fun getSession(apiKey: String, secret: String, token: String): Pair<String, String> =
        withContext(Dispatchers.IO) {
            val p = mapOf("method" to "auth.getSession", "api_key" to apiKey, "token" to token)
            val signed = p + ("api_sig" to sig(p, secret)) + ("format" to "json")
            val sess = runCatching { getJson(signed)?.optJSONObject("session") }.getOrNull()
            (sess?.optString("key").orEmpty()) to (sess?.optString("name").orEmpty())
        }

    // ---- scrobbling ----

    fun updateNowPlaying(apiKey: String, secret: String, sk: String, artist: String, track: String) {
        val p = mapOf(
            "method" to "track.updateNowPlaying", "api_key" to apiKey, "sk" to sk,
            "artist" to artist, "track" to track,
        )
        runCatching { post(p + ("api_sig" to sig(p, secret)) + ("format" to "json")) }
    }

    fun scrobble(apiKey: String, secret: String, sk: String, artist: String, track: String, ts: Long) {
        val p = mapOf(
            "method" to "track.scrobble", "api_key" to apiKey, "sk" to sk,
            "artist" to artist, "track" to track, "timestamp" to ts.toString(),
        )
        runCatching { post(p + ("api_sig" to sig(p, secret)) + ("format" to "json")) }
    }

    // ---- internals ----

    private fun sig(params: Map<String, String>, secret: String): String {
        val raw = params.toSortedMap().entries.joinToString("") { "${it.key}${it.value}" } + secret
        return MessageDigest.getInstance("MD5")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun encode(params: Map<String, String>) =
        params.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }

    private fun getJson(params: Map<String, String>): JSONObject? {
        val conn = (URL("$ROOT?${encode(params)}").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("User-Agent", UA)
            connectTimeout = 10000
            readTimeout = 10000
        }
        return try {
            if (conn.responseCode != 200) null
            else JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun post(params: Map<String, String>) {
        val conn = (URL(ROOT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connectTimeout = 10000
            readTimeout = 10000
        }
        try {
            conn.outputStream.use { it.write(encode(params).toByteArray(Charsets.UTF_8)) }
            conn.responseCode  // force the request
        } finally {
            runCatching { conn.disconnect() }
        }
    }
}
