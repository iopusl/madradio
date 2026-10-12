package com.radiostream.data

/**
 * Curated "in the vein of WEQX" stations (AAA / alternative / indie) with verified
 * public stream URLs that serve ICY now-playing metadata. Seeded into the DB once on
 * first run (see MainActivity); deleting one afterward sticks.
 *
 * All are plain direct streams (no JWT redirect like WEQX), so resolveUrl = false.
 */
object StationPresets {

    /** Bump this suffix to re-seed a NEW batch without re-adding ones the user deleted. */
    const val SEED_FLAG = "presets_seeded_v1"

    private fun aaa(name: String, url: String, tagline: String) = RadioStation(
        name = name,
        streamUrl = url,
        tagline = tagline,
        resolveUrl = false,
        metadataSource = MetadataSource.ICY.name,
        artSource = ArtSource.LOOKUP.name
    )

    val all: List<RadioStation> = listOf(
        aaa("KEXP 90.3", "https://kexp-mp3-128.streamguys1.com/kexp128.mp3",
            "Seattle — Alternative & Indie"),
        aaa("The Current", "https://current.stream.publicradio.org/current.mp3",
            "Minnesota Public Radio — Indie"),
        aaa("WXPN 88.5", "https://wxpnhi.xpn.org/xpnhi",
            "Philadelphia — Adult Album Alternative"),
        aaa("WFUV 90.7", "https://onair.wfuv.org/onair-hi",
            "New York — Adult Alternative"),
        aaa("WTMD 89.7", "https://wtmd.streamguys1.com/wtmd",
            "Baltimore — Adult Alternative"),
        aaa("KCRW Eclectic24", "https://streams.kcrw.com/e24_mp3",
            "Los Angeles — Eclectic"),
        aaa("Radio Paradise", "https://stream.radioparadise.com/mp3-192",
            "Eclectic rock mix"),
        aaa("Radio Paradise — Rock", "https://stream.radioparadise.com/rock-192",
            "Rock mix")
    )
}
