package com.radiostream.data

/** Where a station's now-playing text comes from. */
enum class MetadataSource { ICY, NONE }

/** Where a station's album art comes from. */
enum class ArtSource { LOOKUP, NONE }

/**
 * Typed, engine-facing view of a station. The service plays a [Station] and reads
 * its strategy to decide URL resolution, metadata, and art — so adding a station is
 * data, not code.
 *
 * [id] is a stable string used as the Media3 / Android Auto media id. The built-in
 * WEQX station uses "weqx"; database stations use "db_<rowid>".
 */
data class Station(
    val id: String,
    val name: String,
    val streamUrl: String,
    val tagline: String,
    val resolveUrl: Boolean,
    val metadataSource: MetadataSource,
    val artSource: ArtSource
) {
    companion object {
        const val WEQX_ID = "weqx"

        /** The app's built-in default station. Always present, even with an empty DB. */
        val WEQX = Station(
            id = WEQX_ID,
            name = "WEQX 102.7",
            streamUrl = "https://stream.surfernetwork.com/cc6a319f460vv",
            tagline = "The Real Alternative",
            resolveUrl = true,
            metadataSource = MetadataSource.ICY,
            artSource = ArtSource.LOOKUP
        )

        const val DB_ID_PREFIX = "db_"
    }
}

/** Map a stored [RadioStation] row to the engine-facing [Station]. */
fun RadioStation.toStation(): Station = Station(
    id = "${Station.DB_ID_PREFIX}$id",
    name = name,
    streamUrl = streamUrl,
    tagline = tagline,
    resolveUrl = resolveUrl,
    metadataSource = runCatching { MetadataSource.valueOf(metadataSource) }
        .getOrDefault(MetadataSource.ICY),
    artSource = runCatching { ArtSource.valueOf(artSource) }
        .getOrDefault(ArtSource.LOOKUP)
)
