package com.radiostream.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Resolves stream URLs through their redirect chain so that we hand
 * ExoPlayer a final, directly-playable URL.
 *
 * Why this exists (real reason, this time):
 *   surfernetwork.com serves a load-balancer endpoint that 302-redirects to
 *   a session-tokenized URL on a specific edge server. The token (JWT) has
 *   a 60-second expiry. ExoPlayer's DefaultHttpDataSource refuses to follow
 *   the redirect for two reasons:
 *     1. The entry point is HTTP/2; the final stream is HTTP/1.1
 *     2. Even with cross-protocol redirects enabled, the negotiation is flaky
 *
 *   By resolving the redirect ourselves with HttpURLConnection (HTTP/1.1),
 *   we get the final tokenized URL and hand it directly to ExoPlayer. As
 *   long as ExoPlayer connects within 60 seconds of resolution, the open
 *   TCP connection keeps the stream flowing forever — the JWT is only
 *   checked at initial connect.
 *
 * Caching:
 *   We cache the resolved URL for 30 seconds. That's well within the 60s
 *   JWT window. If a play attempt fails (the player tells us via
 *   onPlayerError), call invalidate() to force a fresh resolve.
 */
object StreamUrlResolver {
    private const val CACHE_TTL_MS = 30 * 1000L
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val READ_TIMEOUT_MS = 5000
    private const val MAX_REDIRECTS = 5
    private const val USER_AGENT = "WinampMPEG/5.0"

    private data class CacheEntry(val resolvedUrl: String, val resolvedAt: Long)

    @Volatile
    private var cache: Map<String, CacheEntry> = emptyMap()

    /**
     * Resolve [url] to its final destination after following redirects.
     * Returns the original URL on failure — the caller can still try.
     */
    suspend fun resolve(url: String): String = withContext(Dispatchers.IO) {
        val cached = cache[url]
        if (cached != null && (System.currentTimeMillis() - cached.resolvedAt) < CACHE_TTL_MS) {
            FileLogger.log("StreamUrlResolver: cache hit for $url")
            return@withContext cached.resolvedUrl
        }

        val resolved = try {
            followRedirects(url)
        } catch (e: Exception) {
            FileLogger.error("StreamUrlResolver: failed to resolve $url, using original", e)
            url
        }

        cache = cache + (url to CacheEntry(resolved, System.currentTimeMillis()))
        FileLogger.log("StreamUrlResolver: resolved $url -> $resolved")
        resolved
    }

    /**
     * Force the next resolve() call to re-fetch instead of using the cache.
     * Call after a 404 to mint a fresh JWT.
     */
    fun invalidate(url: String) {
        cache = cache - url
        FileLogger.log("StreamUrlResolver: invalidated cache for $url")
    }

    private fun followRedirects(startUrl: String): String {
        var currentUrl = startUrl
        var redirects = 0

        while (redirects < MAX_REDIRECTS) {
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Icy-MetaData", "1")
                // Range: 0-1 makes this a "peek" — we only want headers, not
                // an entire ongoing stream. Most servers honor this and close
                // the connection after the first byte.
                setRequestProperty("Range", "bytes=0-1")
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            try {
                val responseCode = connection.responseCode

                when (responseCode) {
                    in 200..299, 206 -> {
                        // 200 OK or 206 Partial Content — we hit the audio.
                        return currentUrl
                    }
                    in 300..399 -> {
                        val location = connection.getHeaderField("Location")
                            ?: return currentUrl
                        currentUrl = if (location.startsWith("http://") || location.startsWith("https://")) {
                            location
                        } else {
                            URL(URL(currentUrl), location).toString()
                        }
                        redirects++
                    }
                    else -> {
                        FileLogger.warn("StreamUrlResolver: HTTP $responseCode at $currentUrl")
                        return startUrl
                    }
                }
            } finally {
                try {
                    connection.disconnect()
                } catch (_: Exception) { /* ignore */ }
            }
        }

        FileLogger.warn("StreamUrlResolver: exceeded $MAX_REDIRECTS redirects starting from $startUrl")
        return currentUrl
    }
}
