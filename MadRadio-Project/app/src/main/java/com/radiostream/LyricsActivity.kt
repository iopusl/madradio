package com.radiostream

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.radiostream.databinding.ActivityLyricsBinding
import com.radiostream.service.LyricsFetcher
import kotlinx.coroutines.launch

/**
 * Shows plain lyrics for the current song (via [LyricsFetcher] / LRCLIB). The track and
 * artist are passed in as extras from the now-playing screen.
 */
class LyricsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLyricsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLyricsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.title = "Lyrics"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val track = intent.getStringExtra(EXTRA_TRACK)?.trim().orEmpty()
        val artist = intent.getStringExtra(EXTRA_ARTIST)?.trim().orEmpty()
        binding.tvLyricsTitle.text = track.ifBlank { "Lyrics" }
        binding.tvLyricsArtist.text = artist

        if (track.isBlank() || artist.isBlank()) {
            binding.tvLyrics.text = "No song is playing."
            return
        }

        lifecycleScope.launch {
            val lyrics = LyricsFetcher.fetch(artist, track)
            binding.tvLyrics.text = lyrics
                ?: "No lyrics found for this song.\n\n(Stations sometimes report the " +
                "artist and title in an order LRCLIB can't match.)"
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish(); return true
    }

    companion object {
        const val EXTRA_TRACK = "track"
        const val EXTRA_ARTIST = "artist"
    }
}
