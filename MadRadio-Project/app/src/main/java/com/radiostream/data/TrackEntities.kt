package com.radiostream.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A song heard on the radio (recently-played history). */
@Entity(tableName = "play_history")
data class PlayedTrack(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val artist: String,
    val track: String,
    val stationId: String,
    val timestamp: Long,
)

/** A favorited song. Uniqueness is enforced in code (case-insensitive), like the Linux app. */
@Entity(tableName = "favorites")
data class FavoriteTrack(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val artist: String,
    val track: String,
)
