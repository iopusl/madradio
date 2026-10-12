package com.radiostream.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface RadioStationDao {
    @Query("SELECT * FROM radio_stations ORDER BY addedDate DESC")
    fun getAllStations(): Flow<List<RadioStation>>

    /** One-shot snapshot (no Flow) — for Android Auto's browse callbacks. */
    @Query("SELECT * FROM radio_stations ORDER BY addedDate DESC")
    suspend fun getAllStationsOnce(): List<RadioStation>

    @Query("SELECT * FROM radio_stations WHERE isFavorite = 1 ORDER BY name ASC")
    fun getFavoriteStations(): Flow<List<RadioStation>>

    @Query("SELECT * FROM radio_stations WHERE id = :id")
    suspend fun getStationById(id: Long): RadioStation?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStation(station: RadioStation): Long

    @Update
    suspend fun updateStation(station: RadioStation)

    @Delete
    suspend fun deleteStation(station: RadioStation)

    @Query("DELETE FROM radio_stations WHERE id = :id")
    suspend fun deleteStationById(id: Long)
}
