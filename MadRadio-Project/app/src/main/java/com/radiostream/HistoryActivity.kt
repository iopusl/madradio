package com.radiostream

import android.os.Bundle
import android.text.format.DateUtils
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.radiostream.data.RadioDatabase
import com.radiostream.databinding.ActivityHistoryBinding
import kotlinx.coroutines.launch

/**
 * Recently-played history (newest first). Favorited songs are marked with a heart.
 * Tap a row to toggle its favorite.
 */
class HistoryActivity : AppCompatActivity() {
    private lateinit var binding: ActivityHistoryBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.title = "History"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        load()
    }

    private fun load() {
        lifecycleScope.launch {
            val dao = RadioDatabase.getDatabase(this@HistoryActivity).trackDao()
            val items = dao.recentHistory(200)
            val favKeys = dao.allFavorites()
                .map { "${it.artist.lowercase()}|${it.track.lowercase()}" }.toHashSet()

            binding.llHistory.removeAllViews()
            if (items.isEmpty()) {
                binding.llHistory.addView(TextView(this@HistoryActivity).apply {
                    text = "No history yet."
                    setPadding(0, 24, 0, 0)
                })
                return@launch
            }
            for (item in items) {
                val faved = "${item.artist.lowercase()}|${item.track.lowercase()}" in favKeys
                binding.llHistory.addView(buildRow(item.artist, item.track, item.timestamp, faved))
            }
        }
    }

    private fun buildRow(artist: String, track: String, ts: Long, faved: Boolean): TextView {
        val when_ = DateUtils.getRelativeTimeSpanString(
            ts * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
        )
        return TextView(this).apply {
            text = "${if (faved) "♥ " else ""}$track\n$artist   ·   $when_"
            setPadding(8, 16, 8, 16)
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            isClickable = true
            setOnClickListener {
                lifecycleScope.launch {
                    RadioDatabase.getDatabase(this@HistoryActivity).trackDao()
                        .toggleFavorite(artist, track)
                    load()  // refresh hearts
                }
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }
}
