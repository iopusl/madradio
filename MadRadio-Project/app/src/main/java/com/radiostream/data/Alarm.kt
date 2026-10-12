package com.radiostream.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A wake-to-radio alarm. Plays [stationMediaId] at [hour]:[minute] on the days in
 * [daysMask] (bit 0=Sun … 6=Sat; 0 = fires once then disables), fading volume in over
 * [rampSeconds] (0 = instant). Tapping the fire screen snoozes for [snoozeMinutes].
 */
@Entity(tableName = "alarms")
data class Alarm(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val hour: Int,
    val minute: Int,
    val enabled: Boolean = true,
    val daysMask: Int = 0,
    val stationMediaId: String = "weqx",
    val stationName: String = "WEQX 102.7",
    val label: String = "",
    val rampSeconds: Int = 30,
    val snoozeMinutes: Int = 9
) {
    /** True if this alarm repeats on at least one weekday. */
    val repeats: Boolean get() = daysMask != 0

    fun isOnDay(calendarDay: Int): Boolean {
        // calendarDay: java.util.Calendar.SUNDAY(1)..SATURDAY(7) -> bit 0..6
        val bit = calendarDay - 1
        return daysMask and (1 shl bit) != 0
    }
}
