package com.radiostream

import coil.load
import coil.transform.RoundedCornersTransformation
import android.Manifest
import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import androidx.palette.graphics.Palette
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.radiostream.data.RadioDatabase
import com.radiostream.data.Station
import com.radiostream.data.StationPresets
import com.radiostream.data.StationSupport
import com.radiostream.databinding.ActivityMainBinding
import com.radiostream.service.RadioPlaybackService
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var database: RadioDatabase

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val controller: MediaController?
        get() = if (controllerFuture?.isDone == true) controllerFuture?.get() else null

    // Latest now-playing, used for the Lyrics lookup.
    private var currentTrack = ""
    private var currentArtist = ""
    private var currentStreamUrl = ""
    private var currentSupportUrl: String? = null

    private val metadataReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val track = intent?.getStringExtra("track") ?: return
            val artist = intent?.getStringExtra("artist") ?: return
            val albumArtUrl = intent?.getStringExtra("albumArtUrl") ?: ""
            val station = intent.getStringExtra("station") ?: "Radio"
            val streamUrl = intent.getStringExtra("streamUrl") ?: ""
            val hasSong = intent.getBooleanExtra("hasSong", true)
            currentTrack = track
            currentArtist = artist
            currentStreamUrl = streamUrl

            runOnUiThread {
                binding.tvTrackName.text = track
                binding.tvArtistName.text = artist
                binding.tvStationName.text = "$station (Live)"
                updateFavoriteButton()
                updateSupportUi(streamUrl, station)
                updateBandcampButton()
                updateBreakNudge(hasSong, station)

                if (albumArtUrl.isNotEmpty()) {
                    binding.ivAlbumArt.load(albumArtUrl) {
                        crossfade(true)
                        allowHardware(false)  // Palette needs a software bitmap
                        transformations(RoundedCornersTransformation(28f))
                        placeholder(android.R.drawable.ic_menu_gallery)
                        error(android.R.drawable.ic_menu_gallery)
                        listener(
                            onSuccess = { _, result ->
                                applyArtAccent((result.drawable as? BitmapDrawable)?.bitmap)
                            },
                            onError = { _, _ -> resetAccent() },
                        )
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        binding.ivBackdrop.load(albumArtUrl) { crossfade(true) }
                    }
                } else {
                    resetAccent()
                    binding.ivBackdrop.setImageDrawable(null)
                }
            }
        }
    }

    private var isRecording = false

    private val recordingReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            isRecording = intent?.getBooleanExtra("isRecording", false) ?: false
            runOnUiThread { updateRecordButton() }
        }
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (!isGranted) {
            Toast.makeText(this, "Storage permission needed for recording", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()  // the in-layout masthead is the header now

        database = RadioDatabase.getDatabase(this)
        seedPresetStationsOnce()

        setupButtons()
        initializeController()
        checkPermissions()

        // Blur the now-playing backdrop (API 31+); older devices keep the solid card.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            binding.ivBackdrop.setRenderEffect(
                RenderEffect.createBlurEffect(60f, 60f, Shader.TileMode.CLAMP)
            )
        }

        val filter = IntentFilter("com.radiostream.METADATA_UPDATE")
        LocalBroadcastManager.getInstance(this).registerReceiver(metadataReceiver, filter)
        LocalBroadcastManager.getInstance(this).registerReceiver(
            recordingReceiver, IntentFilter(RadioPlaybackService.ACTION_RECORDING_STATE)
        )
    }

    /**
     * Seed the curated AAA/alternative preset stations the first time only. Idempotent
     * by URL, and gated by a prefs flag so deleting a preset later sticks.
     */
    private fun seedPresetStationsOnce() {
        val prefs = getSharedPreferences("madradio_prefs", MODE_PRIVATE)
        if (prefs.getBoolean(StationPresets.SEED_FLAG, false)) return
        lifecycleScope.launch {
            val dao = database.radioStationDao()
            val existingUrls = dao.getAllStationsOnce().map { it.streamUrl }.toSet()
            StationPresets.all
                .filter { it.streamUrl !in existingUrls }
                .forEach { dao.insertStation(it) }
            prefs.edit().putBoolean(StationPresets.SEED_FLAG, true).apply()
        }
    }

    private fun setupButtons() {
        binding.btnStations.setOnClickListener {
            startActivity(Intent(this, StationsActivity::class.java))
        }

        binding.btnAlarms.setOnClickListener {
            startActivity(Intent(this, AlarmsActivity::class.java))
        }

        binding.btnLyrics.setOnClickListener {
            // Prefer the parsed track/artist; fall back to what's on screen.
            val track = currentTrack.ifBlank { binding.tvTrackName.text?.toString().orEmpty() }
            val artist = currentArtist.ifBlank { binding.tvArtistName.text?.toString().orEmpty() }
            startActivity(Intent(this, LyricsActivity::class.java).apply {
                putExtra(LyricsActivity.EXTRA_TRACK, track)
                putExtra(LyricsActivity.EXTRA_ARTIST, artist)
            })
        }

        binding.btnInfo.setOnClickListener {
            val track = currentTrack.ifBlank { binding.tvTrackName.text?.toString().orEmpty() }
            val artist = currentArtist.ifBlank { binding.tvArtistName.text?.toString().orEmpty() }
            startActivity(Intent(this, LastfmActivity::class.java).apply {
                putExtra(LastfmActivity.EXTRA_TRACK, track)
                putExtra(LastfmActivity.EXTRA_ARTIST, artist)
            })
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.btnHistory.setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }

        binding.btnSleep.setOnClickListener { showSleepTimerDialog() }

        binding.btnSupport.setOnClickListener { currentSupportUrl?.let { openUrl(it) } }
        binding.tvBreakNudge.setOnClickListener { currentSupportUrl?.let { openUrl(it) } }

        binding.btnBandcamp.setOnClickListener {
            if (currentArtist.isNotBlank() && currentTrack.isNotBlank()) {
                val q = Uri.encode("$currentArtist $currentTrack")
                openUrl("https://bandcamp.com/search?q=$q")
            } else {
                Toast.makeText(this, "No song playing yet", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnFavorite.setOnClickListener {
            val artist = currentArtist
            val track = currentTrack
            if (artist.isBlank() || track.isBlank()) return@setOnClickListener
            lifecycleScope.launch {
                database.trackDao().toggleFavorite(artist, track)
                updateFavoriteButton()
            }
        }

        binding.btnPlayPause.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            when {
                c.isPlaying -> c.pause()
                // Nothing prepared (fresh start, or after Android Auto/Assistant sent
                // stop() -> STATE_IDLE): a bare play() is a no-op, which is why it used
                // to take two presses. Re-load the station so one press starts it.
                c.playbackState == Player.STATE_IDLE || c.currentMediaItem == null ->
                    startStation(lastStationId())
                else -> c.play()
            }
        }

        binding.btnRecord.setOnClickListener {
            toggleRecording()
        }
    }

    private fun initializeController() {
        val sessionToken = SessionToken(
            this,
            ComponentName(this, RadioPlaybackService::class.java)
        )

        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture?.addListener({
            controller?.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    updatePlayButton(isPlaying)
                }

                override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                    updateNowPlaying(mediaMetadata)
                }
            })
            maybeAutoResume()
            refreshNowPlaying()
        }, MoreExecutors.directExecutor())
    }

    override fun onResume() {
        super.onResume()
        refreshNowPlaying()
    }

    /**
     * Pull current now-playing from the controller and ask the service to re-broadcast
     * the full state (art / support / break). Fixes a blank now-playing screen when
     * returning to the app after the Activity was destroyed in the background.
     */
    private fun refreshNowPlaying() {
        val c = controller ?: return
        if (c.currentMediaItem == null) return
        updateNowPlaying(c.mediaMetadata)
        val intent = Intent(this, RadioPlaybackService::class.java)
            .setAction(RadioPlaybackService.ACTION_REQUEST_METADATA)
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (e: Exception) {
            // service not running / not allowed right now — controller refresh already ran
        }
    }

    /**
     * Auto-resume the last-played station on launch — but only if nothing is already
     * playing (don't restart an in-progress session, and don't fight the user if
     * they paused). Defaults to WEQX if no station was remembered yet.
     */
    private fun maybeAutoResume() {
        val c = controller ?: return
        if (c.isPlaying || c.currentMediaItem != null ||
            c.playbackState == Player.STATE_BUFFERING
        ) return
        startStation(lastStationId())
    }

    private fun lastStationId(): String =
        getSharedPreferences("madradio_prefs", MODE_PRIVATE)
            .getString("last_station_media_id", null) ?: Station.WEQX_ID

    /** Load a station by media id and start it (set + prepare + play in one go). */
    private fun startStation(mediaId: String) {
        val c = controller ?: return
        c.setMediaItem(MediaItem.Builder().setMediaId(mediaId).build())
        c.prepare()
        c.play()
    }

    private fun toggleRecording() {
        if (isRecording) {
            sendRecordingIntent(RadioPlaybackService.ACTION_STOP_RECORDING)
            Toast.makeText(this, "Recording stopped", Toast.LENGTH_SHORT).show()
            return
        }
        sendRecordingIntent(RadioPlaybackService.ACTION_START_RECORDING)
        Toast.makeText(this, "Recording…", Toast.LENGTH_SHORT).show()
    }

    private fun showSleepTimerDialog() {
        val labels = arrayOf("Off", "15 minutes", "30 minutes", "45 minutes", "1 hour", "90 minutes")
        val mins = intArrayOf(0, 15, 30, 45, 60, 90)
        AlertDialog.Builder(this)
            .setTitle("Sleep timer")
            .setItems(labels) { _, which ->
                val m = mins[which]
                val intent = Intent(this, RadioPlaybackService::class.java).apply {
                    action = RadioPlaybackService.ACTION_SLEEP
                    putExtra(RadioPlaybackService.EXTRA_SLEEP_MINUTES, m)
                }
                ContextCompat.startForegroundService(this, intent)
                Toast.makeText(
                    this,
                    if (m == 0) "Sleep timer off" else "Sleeping in $m minutes",
                    Toast.LENGTH_SHORT,
                ).show()
            }
            .show()
    }

    private fun sendRecordingIntent(action: String) {
        val intent = Intent(this, RadioPlaybackService::class.java).apply {
            this.action = action
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun updateRecordButton() {
        binding.btnRecord.text = if (isRecording) "STOP REC" else "RECORD"
    }

    private fun updatePlayButton(isPlaying: Boolean) {
        binding.btnPlayPause.text = if (isPlaying) "Pause" else "Play"
    }

    private fun updateNowPlaying(metadata: MediaMetadata) {
        val title = metadata.title?.toString() ?: ""
        val artist = metadata.artist?.toString() ?: ""

        // If we have "Artist - Track" format in title, split it
        if (title.contains(" - ") && artist.isEmpty()) {
            val parts = title.split(" - ", limit = 2)
            currentArtist = parts[0].trim()
            currentTrack = parts[1].trim()
        } else {
            currentArtist = artist
            currentTrack = title
        }
        binding.tvArtistName.text = currentArtist.ifBlank { "Unknown Artist" }
        binding.tvTrackName.text = currentTrack.ifBlank { "No track playing" }

        // Show station name from current media item
        val stationName = controller?.currentMediaItem?.mediaMetadata?.displayTitle?.toString()
            ?: controller?.currentMediaItem?.mediaMetadata?.title?.toString()
            ?: "Unknown Station"
        binding.tvStationName.text = stationName
        updateFavoriteButton()
    }

    /** Tint the now-playing accents to the album cover's dominant vibrant color. */
    private fun applyArtAccent(bitmap: Bitmap?) {
        if (bitmap == null) { resetAccent(); return }
        Palette.from(bitmap).generate { palette ->
            val accent = palette?.let {
                it.getVibrantColor(0).takeIf { c -> c != 0 }
                    ?: it.getLightVibrantColor(0).takeIf { c -> c != 0 }
                    ?: it.getMutedColor(0).takeIf { c -> c != 0 }
                    ?: it.getDominantColor(0)
            } ?: 0
            if (accent == 0) { resetAccent(); return@generate }
            binding.tvNowPlayingLabel.setTextColor(accent)
            binding.tvStationName.setTextColor(accent)
            // Tint the button TEXT, keeping the gold-stroke deco shape intact.
            binding.btnPlayPause.setTextColor(accent)
            binding.btnRecord.setTextColor(accent)
        }
    }

    private fun resetAccent() {
        val gold = 0xFFF6B93B.toInt()
        val ivory = 0xFFF1E6CD.toInt()
        binding.tvNowPlayingLabel.setTextColor(gold)
        binding.tvStationName.setTextColor(gold)
        binding.btnPlayPause.setTextColor(ivory)
        binding.btnRecord.setTextColor(ivory)
    }

    private fun updateFavoriteButton() {
        val artist = currentArtist
        val track = currentTrack
        if (artist.isBlank() || track.isBlank()) {
            binding.btnFavorite.isEnabled = false
            binding.btnFavorite.text = "♡ Favorite Song"
            return
        }
        binding.btnFavorite.isEnabled = true
        lifecycleScope.launch {
            val faved = database.trackDao().favoriteCount(artist, track) > 0
            binding.btnFavorite.text = if (faved) "♥ Favorited" else "♡ Favorite Song"
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn't open link", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stationDisplayName(fallback: String): String =
        fallback.removeSuffix(" (Live)").ifBlank { "this station" }

    /** Show a "Donate to / Support {station}" button for known stations only. */
    private fun updateSupportUi(streamUrl: String, stationName: String) {
        val support = StationSupport.supportFor(streamUrl)
        if (support == null) {
            currentSupportUrl = null
            binding.btnSupport.visibility = View.GONE
            return
        }
        currentSupportUrl = support.url
        val verb = if (support.kind == StationSupport.Kind.DONATE) "Donate to" else "Support"
        binding.btnSupport.text = "$verb ${stationDisplayName(stationName)}"
        binding.btnSupport.visibility = View.VISIBLE
    }

    private fun updateBandcampButton() {
        binding.btnBandcamp.isEnabled = currentArtist.isNotBlank() && currentTrack.isNotBlank()
    }

    /** During a commercial break (no song), nudge listeners toward the station. */
    private fun updateBreakNudge(hasSong: Boolean, stationName: String) {
        val onBreak = !hasSong && currentSupportUrl != null
        if (onBreak) {
            binding.tvBreakNudge.text =
                "● On a break — support ${stationDisplayName(stationName)} ♥"
            binding.tvBreakNudge.visibility = View.VISIBLE
        } else {
            binding.tvBreakNudge.visibility = View.GONE
        }
    }

    private fun checkPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.READ_MEDIA_AUDIO
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissionLauncher.launch(Manifest.permission.READ_MEDIA_AUDIO)
            }
        } else {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(metadataReceiver)
        LocalBroadcastManager.getInstance(this).unregisterReceiver(recordingReceiver)
        controllerFuture?.let { MediaController.releaseFuture(it) }
    }
}
