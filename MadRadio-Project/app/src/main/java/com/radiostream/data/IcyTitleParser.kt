package com.radiostream.data

import java.net.URI

/**
 * Turns a raw ICY `StreamTitle` into a song / show / break / filler. Stations don't
 * agree on a format, so per-station quirks are keyed by a substring of the stream URL
 * host (mirrors [StationSupport]). Observed formats (2026-10-11):
 *  - most stations:  "Artist - Track"
 *  - KUTX:           "Track - Artist", interleaved every ~30 s with "You are Listening to <show>"
 *  - The Current:    "Track-Artist" (no spaces), plus "The Current-" station IDs
 *  - WTMD / WXPN shows: "with <Host> - <Show>", "|<Show>| - <Episode>"
 *  - KEXP between songs: "<Host> - The Midday Show"
 */
object IcyTitleParser {
    enum class Kind { SONG, SHOW, BREAK, FILLER }
    data class Parsed(val kind: Kind, val artist: String = "", val track: String = "")

    private enum class Order { ARTIST_TITLE, TITLE_ARTIST }
    private data class Format(val order: Order, val bareDash: Boolean = false)

    private val byStreamHost = listOf(
        "kut.org" to Format(Order.TITLE_ARTIST),                          // KUTX
        "kutx" to Format(Order.TITLE_ARTIST),
        "publicradio" to Format(Order.TITLE_ARTIST, bareDash = true),     // The Current
    )
    // Only applied to KEXP, so a real song called "The Morning Show" elsewhere is safe.
    private val kexpShow = Regex("""the (early|morning|midday|afternoon|drive time|evening|night) show""")
    private val default = Format(Order.ARTIST_TITLE)

    // Repeats mid-song; must not replace the song on screen (or cancel its scrobble).
    private val fillerPhrases = listOf("you are listening to", "you're listening to")
    private val breakPhrases = listOf("will continue after", "after this break", "commercial break")
    private val promoDomain = Regex("""\b[a-z0-9-]+\.(org|com|net|fm|radio|live)\b""")

    fun parse(raw: String, streamUrl: String, stationName: String): Parsed {
        // Some stations pad with a trailing separator ("A - B - ", "The Current-").
        val t = raw.trim().trimEnd('-', ' ')
        val lower = t.lowercase()
        if (t.isEmpty() || lower == stationName.trim().lowercase()) return Parsed(Kind.FILLER)
        if (fillerPhrases.any { lower.startsWith(it) }) return Parsed(Kind.FILLER)
        if (breakPhrases.any { lower.contains(it) } || looksLikePromo(lower)) return Parsed(Kind.BREAK)

        val format = formatFor(streamUrl)
        val parts = when {
            t.contains(" - ") -> t.split(" - ", limit = 2)
            format.bareDash && t.contains("-") ->
                listOf(t.substringBeforeLast("-"), t.substringAfterLast("-"))
            else -> return Parsed(Kind.SONG, "", t)
        }.map { it.trim() }
        val (first, second) = parts[0] to parts[1]

        // Show names, not songs: "with Paul Hartman - Detour", "|Amazon Country| - ...".
        if (first.startsWith("with ", ignoreCase = true)) {
            return Parsed(Kind.SHOW, first.substring(5).trim(), second)
        }
        if (first.startsWith("|") && first.endsWith("|")) {
            return Parsed(Kind.SHOW, first.trim('|').trim(), second)
        }
        if (streamUrl.contains("kexp") && kexpShow.matches(second.lowercase())) {
            return Parsed(Kind.SHOW, first, second)
        }
        return if (format.order == Order.TITLE_ARTIST) Parsed(Kind.SONG, second, first)
        else Parsed(Kind.SONG, first, second)
    }

    private fun looksLikePromo(lower: String): Boolean =
        lower.contains("http://") || lower.contains("https://") || lower.contains("www.") ||
            promoDomain.containsMatchIn(lower)

    private fun formatFor(streamUrl: String): Format {
        val host = runCatching { URI(streamUrl).host }.getOrNull()?.lowercase() ?: return default
        return byStreamHost.firstOrNull { host.contains(it.first) }?.second ?: default
    }
}
