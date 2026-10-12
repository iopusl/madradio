package com.radiostream.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface TrackDao {
    // --- history ---

    @Insert
    suspend fun insertHistory(entry: PlayedTrack)

    @Query("SELECT * FROM play_history ORDER BY timestamp DESC LIMIT 1")
    suspend fun lastHistory(): PlayedTrack?

    @Query("SELECT * FROM play_history ORDER BY timestamp DESC LIMIT :limit")
    suspend fun recentHistory(limit: Int = 300): List<PlayedTrack>

    @Query("DELETE FROM play_history WHERE id NOT IN " +
        "(SELECT id FROM play_history ORDER BY timestamp DESC LIMIT :keep)")
    suspend fun trimHistory(keep: Int = 500)

    // --- favorites ---

    @Query("SELECT COUNT(*) FROM favorites WHERE artist = :artist COLLATE NOCASE " +
        "AND track = :track COLLATE NOCASE")
    suspend fun favoriteCount(artist: String, track: String): Int

    @Insert
    suspend fun insertFavorite(fav: FavoriteTrack)

    @Query("DELETE FROM favorites WHERE artist = :artist COLLATE NOCASE " +
        "AND track = :track COLLATE NOCASE")
    suspend fun deleteFavorite(artist: String, track: String)

    @Query("SELECT * FROM favorites ORDER BY id DESC")
    suspend fun allFavorites(): List<FavoriteTrack>

    /** Toggle and return the new favorited state. */
    suspend fun toggleFavorite(artist: String, track: String): Boolean {
        return if (favoriteCount(artist, track) > 0) {
            deleteFavorite(artist, track); false
        } else {
            insertFavorite(FavoriteTrack(artist = artist, track = track)); true
        }
    }
}
