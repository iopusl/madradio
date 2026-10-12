package com.radiostream.data

import java.net.URI

/**
 * Best-effort station logo URLs for the list. Stream hosts (streamguys, surfernetwork,
 * publicradio…) aren't the station's brand, so known stream hosts map to a verified
 * logo URL for that station's real site. Unknown/user stations fall back to a favicon
 * of their stream host; if that fails the ImageView keeps the default radio icon.
 *
 * Logo URLs were verified to return real images (mostly DuckDuckGo's favicon service,
 * which has better coverage/size than Google's; a couple use the site's direct favicon).
 */
object StationLogos {

    // Substring found in the stream URL host -> verified logo image URL.
    private val logoByStreamHost = listOf(
        "kexp" to "https://icons.duckduckgo.com/ip3/kexp.org.ico",
        "publicradio" to "https://icons.duckduckgo.com/ip3/thecurrent.org.ico",
        "xpn.org" to "https://icons.duckduckgo.com/ip3/xpn.org.ico",
        "wfuv" to "https://icons.duckduckgo.com/ip3/wfuv.org.ico",
        "wtmd" to "https://www.wtmd.org/favicon.ico",
        "kcrw" to "https://icons.duckduckgo.com/ip3/kcrw.com.ico",
        "radioparadise" to "https://icons.duckduckgo.com/ip3/radioparadise.com.ico",
        "surfernetwork" to "https://weqx.com/favicon.ico",   // WEQX
        "kut.org" to "https://icons.duckduckgo.com/ip3/kutx.org.ico"  // KUTX
    )

    /** A logo image URL for the station's stream URL, or null if it can't be derived. */
    fun logoUrlFor(streamUrl: String): String? {
        val host = runCatching { URI(streamUrl).host }.getOrNull()?.lowercase() ?: return null
        logoByStreamHost.firstOrNull { host.contains(it.first) }?.let { return it.second }
        // Fallback for user-added stations: favicon of the stream host.
        return "https://icons.duckduckgo.com/ip3/${host.removePrefix("www.")}.ico"
    }
}
