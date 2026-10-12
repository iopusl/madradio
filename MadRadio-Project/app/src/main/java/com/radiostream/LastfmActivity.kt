package com.radiostream

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.radiostream.data.Prefs
import com.radiostream.databinding.ActivityLastfmBinding
import com.radiostream.service.LastfmFetcher
import kotlinx.coroutines.launch

/**
 * Last.fm INFO screen for the current song — popularity (listeners / plays), tags,
 * artist bio, and similar artists (via [LastfmFetcher]). Opened from now-playing.
 */
class LastfmActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLastfmBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLastfmBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.title = "Info"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val track = intent.getStringExtra(EXTRA_TRACK)?.trim().orEmpty()
        val artist = intent.getStringExtra(EXTRA_ARTIST)?.trim().orEmpty()
        binding.tvLfTitle.text = track.ifBlank { "Info" }
        binding.tvLfArtist.text = artist

        val apiKey = Prefs.lastfmApiKey(this)
        if (apiKey.isBlank()) {
            binding.tvLfEmpty.text = "Add your Last.fm API key in Settings to see track info."
            binding.btnLfSettings.visibility = View.VISIBLE
            binding.btnLfSettings.setOnClickListener {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            return
        }
        if (track.isBlank() || artist.isBlank()) {
            binding.tvLfEmpty.text = "No song is playing."
            return
        }

        binding.tvLfEmpty.text = "Looking up…"
        val username = Prefs.lastfmUsername(this)
        lifecycleScope.launch {
            val t = LastfmFetcher.trackInfo(artist, track, apiKey, username)
            val a = LastfmFetcher.artistInfo(artist, apiKey)
            populate(t, a)
        }
    }

    private fun populate(t: LastfmFetcher.TrackInfo?, a: LastfmFetcher.ArtistInfo?) {
        if (t == null && a == null) {
            binding.tvLfEmpty.text = "No Last.fm data for this song."
            return
        }
        binding.tvLfEmpty.visibility = View.GONE

        if (t != null) {
            var pop = "${t.listenersFmt} listeners · ${t.playcountFmt} plays"
            t.userPlaycount?.takeIf { it.isNotBlank() && it != "0" }?.let { pop += "  ·  you: $it" }
            binding.tvLfPopularity.text = pop
        }

        val tags = (t?.tags?.takeIf { it.isNotEmpty() } ?: a?.tags ?: emptyList())
        binding.tvLfTags.text = tags.joinToString("  ·  ")
        binding.tvLfTags.visibility = if (tags.isEmpty()) View.GONE else View.VISIBLE

        if (a != null && a.bio.isNotBlank()) {
            binding.tvLfAboutHead.text = "ABOUT ${a.name.uppercase()}"
            binding.tvLfAboutHead.visibility = View.VISIBLE
            binding.tvLfBio.text = a.bio
            binding.tvLfStats.text = "${a.listenersFmt} listeners · ${a.playcountFmt} plays"
        }

        if (a != null && a.similar.isNotEmpty()) {
            binding.tvLfSimilarHead.visibility = View.VISIBLE
            binding.tvLfSimilar.text = a.similar.joinToString("  ·  ")
        }
    }

    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    companion object {
        const val EXTRA_TRACK = "track"
        const val EXTRA_ARTIST = "artist"
    }
}
