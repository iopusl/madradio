package com.radiostream.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A radio station and its per-station "strategy": how to reach the stream and
 * where its now-playing metadata / album art come from. The service reads these
 * so every station runs through the same engine (no per-station special-casing).
 *
 * Strategy fields are stored as plain strings/ints so Room needs no TypeConverter;
 * use [toStation] to get the typed [Station] domain model.
 */
@Entity(tableName = "radio_stations")
data class RadioStation(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val streamUrl: String,
    val isFavorite: Boolean = false,
    val addedDate: Long = System.currentTimeMillis(),

    // --- strategy (added in DB v2) ---
    /** Subtitle shown when no track is known, e.g. "The Real Alternative". */
    val tagline: String = "",
    /** Follow the stream URL's redirect chain to a tokenized URL before playing
     *  (needed for surfernetwork/WEQX; unnecessary for plain Icecast). */
    val resolveUrl: Boolean = false,
    /** Where now-playing text comes from: "ICY" (in-stream) or "NONE". */
    val metadataSource: String = MetadataSource.ICY.name,
    /** Where album art comes from: "LOOKUP" (MusicBrainz/iTunes) or "NONE". */
    val artSource: String = ArtSource.LOOKUP.name
)
