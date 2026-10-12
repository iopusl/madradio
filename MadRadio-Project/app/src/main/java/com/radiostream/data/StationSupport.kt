package com.radiostream.data

import java.net.URI

/**
 * Per-station "support the station" links — Donate for the listener-funded nonprofits,
 * Visit for commercial WEQX. Keyed by a substring of the stream URL host (mirrors
 * [StationLogos]). Returns null for unknown / user-added stations (we don't guess a
 * donate page for a CDN host). All URLs verified.
 */
object StationSupport {
    enum class Kind { DONATE, VISIT }
    data class Support(val kind: Kind, val url: String)

    private val byStreamHost = listOf(
        "surfernetwork" to Support(Kind.VISIT, "https://www.weqx.com/"),     // WEQX (commercial)
        "kexp" to Support(Kind.DONATE, "https://www.kexp.org/donate/"),
        "publicradio" to Support(Kind.DONATE, "https://www.thecurrent.org/donate"),  // The Current
        "xpn.org" to Support(Kind.DONATE, "https://xpn.org/donate/"),        // WXPN
        "wfuv" to Support(Kind.DONATE, "https://wfuv.org/support"),
        "wtmd" to Support(Kind.DONATE, "https://www.wtmd.org/donate"),
        "kcrw" to Support(Kind.DONATE, "https://www.kcrw.com/donate"),
        "radioparadise" to Support(Kind.DONATE, "https://radioparadise.com/support"),
        "kut.org" to Support(Kind.DONATE, "https://www.kutx.org/donate"),    // KUTX
        "kutx" to Support(Kind.DONATE, "https://www.kutx.org/donate"),
    )

    /** A Support link for the station's stream URL, or null if unknown. */
    fun supportFor(streamUrl: String): Support? {
        val host = runCatching { URI(streamUrl).host }.getOrNull()?.lowercase() ?: return null
        return byStreamHost.firstOrNull { host.contains(it.first) }?.second
    }
}
