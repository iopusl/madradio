package com.radiostream.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Centralized SharedPreferences keys + accessors (the same "madradio_prefs" file used
 *  for last-station etc.). Keeps Last.fm credentials on-device. */
object Prefs {
    const val FILE = "madradio_prefs"

    const val LASTFM_API_KEY = "lastfm_api_key"
    const val LASTFM_API_SECRET = "lastfm_api_secret"
    const val LASTFM_USERNAME = "lastfm_username"
    const val LASTFM_SESSION_KEY = "lastfm_session_key"
    const val SCROBBLE_ENABLED = "scrobble_enabled"

    fun of(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun lastfmApiKey(context: Context) = of(context).getString(LASTFM_API_KEY, "").orEmpty()
    fun lastfmApiSecret(context: Context) = of(context).getString(LASTFM_API_SECRET, "").orEmpty()
    fun lastfmUsername(context: Context) = of(context).getString(LASTFM_USERNAME, "").orEmpty()
    fun lastfmSessionKey(context: Context) = of(context).getString(LASTFM_SESSION_KEY, "").orEmpty()
    fun scrobbleEnabled(context: Context) = of(context).getBoolean(SCROBBLE_ENABLED, false)

    // --- station ordering ---
    const val SORT_MODE = "station_sort_mode"        // default | most_played | custom
    const val PLAY_COUNTS = "station_play_counts"    // JSON { mediaId: count }
    const val CUSTOM_ORDER = "station_custom_order"  // JSON [ mediaId, ... ]

    fun sortMode(context: Context) = of(context).getString(SORT_MODE, "default") ?: "default"
    fun setSortMode(context: Context, mode: String) =
        of(context).edit().putString(SORT_MODE, mode).apply()

    fun playCounts(context: Context): Map<String, Int> {
        val s = of(context).getString(PLAY_COUNTS, "").orEmpty()
        if (s.isBlank()) return emptyMap()
        return try {
            val o = JSONObject(s)
            o.keys().asSequence().associateWith { o.optInt(it) }
        } catch (e: Exception) { emptyMap() }
    }

    fun bumpPlayCount(context: Context, mediaId: String) {
        if (mediaId.isBlank()) return
        val m = HashMap(playCounts(context))
        m[mediaId] = (m[mediaId] ?: 0) + 1
        of(context).edit().putString(PLAY_COUNTS, JSONObject(m as Map<*, *>).toString()).apply()
    }

    fun customOrder(context: Context): List<String> {
        val s = of(context).getString(CUSTOM_ORDER, "").orEmpty()
        if (s.isBlank()) return emptyList()
        return try {
            val a = JSONArray(s); (0 until a.length()).map { a.getString(it) }
        } catch (e: Exception) { emptyList() }
    }

    fun setCustomOrder(context: Context, order: List<String>) =
        of(context).edit().putString(CUSTOM_ORDER, JSONArray(order).toString()).apply()
}
