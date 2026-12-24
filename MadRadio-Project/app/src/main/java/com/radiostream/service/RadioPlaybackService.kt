package com.radiostream.service

import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.support.v4.media.session.MediaSessionCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.metadata.icy.IcyHeaders
import androidx.media3.extractor.metadata.icy.IcyInfo
import com.radiostream.AlarmActivity
import com.radiostream.MainActivity
import com.radiostream.R
import com.radiostream.alarm.AlarmScheduler
import com.radiostream.data.RadioDatabase
import com.radiostream.data.Station
import com.radiostream.data.MetadataSource
import com.radiostream.data.ArtSource
import com.radiostream.data.Prefs
import com.radiostream.data.PlayedTrack
import com.radiostream.data.toStation
import com.radiostream.data.IcyTitleParser
import kotlinx.coroutines.*
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

class RadioPlaybackService : MediaLibraryService() {
    private var mediaSession: MediaLibrarySession? = null
    private lateinit var player: ExoPlayer
    // Wraps [player] for the MediaSession so we can publish now-playing metadata
    // (title/artist/art) without ever replacing the playback media item.
    private var metadataPlayer: MetadataPlayer? = null
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var currentTrack: String = "Loading..."
    private var currentArtist: String = "Connecting..."
    @Volatile private var hasRealSong: Boolean = false
    private var currentAlbumArt: String = ""
    private var currentArtBitmap: Bitmap? = null
    private var lastIcyTitle: String = ""

    // The station currently loaded into the player. Defaults to the built-in WEQX
    // so behavior is identical until another station is selected.
    @Volatile
    private var currentStation: Station = Station.WEQX

    private val stationDao by lazy { RadioDatabase.getDatabase(this).radioStationDao() }

    @Volatile
    private var resolvedStreamUrl: String = Station.WEQX.streamUrl

    @Volatile
    private var recoveringFromError: Boolean = false

    private var consecutiveRecoveryAttempts: Int = 0

    // When playWhenReady was last set to false (any reason). Used to debounce
    // recovery: if focus was lost or user paused recently, suppress recovery
    // entirely — we should respect the pause, not steal focus back.
    private var lastPauseAtElapsed: Long = 0L

    // When a controller last issued an explicit stop/pause/clear through the
    // session. Used to avoid fighting another app for audio focus.
    @Volatile
    private var lastExternalStopAtElapsed: Long = 0L

    // Whether the most recent COMMAND_STOP came from a DIFFERENT app's
    // controller (e.g. Plexamp/Android Auto taking over the car audio) rather
    // than our own process. Media3's internal notification controller fires
    // spurious COMMAND_STOPs from our own package while we still want to play
    // (playWhenReady stays true) — those we recover from. A foreign-app stop is
    // an intentional handoff and must be respected. Set in onPlayerCommandRequest.
    @Volatile
    private var lastStopFromForeignApp: Boolean = false

    // Watchdog for stuck-in-BUFFERING state
    private var bufferingWatchdogJob: Job? = null

    // Confirms a STATE_IDLE is real (persists) before doing a heavy reconnect,
    // so a transient empty-playlist blip can't trigger recovery thrash.
    private var idleConfirmJob: Job? = null

    // Resets the recovery attempt counter once playback has been stable for a
    // while (so a brief READY in a reconnect storm doesn't reset backoff).
    private var stablePlaybackJob: Job? = null

    // After recovery gives up, re-arms it once following a longer cooldown.
    private var giveUpRetryJob: Job? = null

    // Recording
    private val recorder by lazy { StreamRecorder(getExternalFilesDir(null) ?: filesDir) }

    // Alarm
    private var alarmRampJob: Job? = null
    private var activeAlarmId: Long = -1L
    private var activeAlarmSnoozeMin: Int = 9
    private var lastAlarmFireElapsed: Long = 0L

    private val mediaAudioAttributes = androidx.media3.common.AudioAttributes.Builder()
        .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC)
        .setUsage(androidx.media3.common.C.USAGE_MEDIA)
        .build()

    private val alarmAudioAttributes = androidx.media3.common.AudioAttributes.Builder()
        .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC)
        .setUsage(androidx.media3.common.C.USAGE_ALARM)
        .build()

    companion object {
        /** Live engine state for [com.radiostream.DebugActivity]; null when the service is
         *  not running. Call on the main thread (it reads the player). */
        var healthProvider: (() -> List<Pair<String, String>>)? = null
            private set

        private const val NOTIFICATION_ID = 1
        private const val CHANNEL_ID = "RadioPlaybackChannel"
        private const val STREAM_USER_AGENT = "WinampMPEG/5.0"

        // Recording control via startService intents (from MainActivity).
        const val ACTION_START_RECORDING = "com.radiostream.action.START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.radiostream.action.STOP_RECORDING"
        const val ACTION_RECORDING_STATE = "com.radiostream.RECORDING_STATE"

        // Play a station by media id (from the Stations page, no controller needed).
        const val ACTION_PLAY_STATION = "com.radiostream.action.PLAY_STATION"
        const val EXTRA_STATION_MEDIA_ID = "station_media_id"

        const val ACTION_SLEEP = "com.radiostream.action.SLEEP"
        const val EXTRA_SLEEP_MINUTES = "sleep_minutes"  // 0 = cancel

        // Play/pause button in our notification.
        const val ACTION_TOGGLE_PLAYBACK = "com.radiostream.action.TOGGLE_PLAYBACK"

        // Ask the service to re-broadcast current now-playing (e.g. when the UI resumes).
        const val ACTION_REQUEST_METADATA = "com.radiostream.action.REQUEST_METADATA"

        // Alarm control.
        const val ACTION_PLAY_ALARM = "com.radiostream.action.PLAY_ALARM"
        const val ACTION_DISMISS_ALARM = "com.radiostream.action.DISMISS_ALARM"
        const val ACTION_SNOOZE_ALARM = "com.radiostream.action.SNOOZE_ALARM"
        const val EXTRA_ALARM_ID = "alarm_id"
        const val EXTRA_RAMP_SECONDS = "ramp_seconds"
        const val EXTRA_SNOOZE_MINUTES = "snooze_minutes"
        const val EXTRA_ALARM_LABEL = "alarm_label"
        const val EXTRA_STATION_NAME = "station_name"

        private const val ALARM_CHANNEL_ID = "MadRadioAlarmChannel"
        private const val ALARM_NOTIFICATION_ID = 2

        // Remembers the last station played, for auto-resume.
        private const val PREFS_NAME = "madradio_prefs"
        private const val KEY_LAST_STATION = "last_station_media_id"

        private const val MIN_BUFFER_MS = 15000
        private const val MAX_BUFFER_MS = 60000
        private const val BUFFER_FOR_PLAYBACK_MS = 5000
        private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 10000

        private const val STUCK_BUFFERING_TIMEOUT_MS = 15000L

        // How long a silent IDLE must persist before we treat it as a real
        // stream death worth reconnecting. Transient IDLE blips (e.g. from an
        // in-place media-item swap) clear well within this window.
        private const val IDLE_CONFIRM_MS = 800L

        // If we paused in the last N ms (for any reason), don't trigger
        // recovery on a subsequent IDLE. This keeps us from stealing focus
        // back from another app that's about to play.
        private const val RECOVERY_SUPPRESSION_AFTER_PAUSE_MS = 3000L

        // If ANOTHER app's controller explicitly stopped us within this window,
        // do NOT auto-recover. Recovery calls play(), which re-grabs audio focus;
        // fighting another app for the car's audio is what wedged playback
        // (neither app could play). Respect the handoff — the user can press play
        // to resume. (Spurious stops from our OWN notification controller, which
        // fire while we still want to play, are exempt and recovered immediately.)
        private const val EXTERNAL_STOP_SUPPRESS_MS = 6000L

        // --- Recovery tuning ---
        // Give up after this many back-to-back attempts without stable playback.
        private const val MAX_RECOVERY_ATTEMPTS = 5
        // Hold the "recovering" flag this long after each attempt so re-drops
        // during the reconnect don't pile up new attempts (anti-thrash).
        private const val RECOVERY_COOLDOWN_MS = 2000L
        // Cap on the exponential backoff between repeated attempts.
        private const val RECOVERY_MAX_BACKOFF_MS = 8000L
        // Only mint a fresh stream URL (network round-trip) from this attempt on.
        // Earlier attempts just re-prepare the existing item — the stream is
        // healthy, so a blip almost always needs a reconnect, not a new token.
        private const val URL_RERESOLVE_AFTER_ATTEMPT = 3
        // Playback must stay READY this long before we consider it "stable" and
        // reset the attempt counter. Prevents a transient READY in a reconnect
        // storm from resetting backoff and letting the thrash run forever.
        private const val STABLE_PLAYBACK_RESET_MS = 12000L
        // After giving up, wait this long, then allow recovery to try again (in
        // case it was a long outage that has since cleared).
        private const val GIVE_UP_RETRY_MS = 30000L
    }

    private fun buildDisplayMetadata(
        track: String? = null,
        artist: String? = null,
        artUrl: String? = null,
        station: Station = currentStation
    ): MediaMetadata {
        val displayTitle = track?.takeIf { it.isNotBlank() } ?: station.name
        val displayArtist = artist?.takeIf { it.isNotBlank() }
            ?: station.tagline.ifBlank { station.name }

        val builder = MediaMetadata.Builder()
            .setTitle(displayTitle)
            .setDisplayTitle(displayTitle)
            .setArtist(displayArtist)
            .setSubtitle(displayArtist)
            .setStation(station.name)
            // Station as its own field so Android Auto can show it separately from
            // the track/artist (Auto surfaces the album line on the now-playing/queue).
            .setAlbumTitle(station.name)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)

        if (!artUrl.isNullOrBlank()) {
            builder.setArtworkUri(Uri.parse(artUrl))
        }

        return builder.build()
    }

    private fun buildMediaItem(
        track: String? = null,
        artist: String? = null,
        artUrl: String? = null,
        station: Station = currentStation,
        uri: String = resolvedStreamUrl
    ): MediaItem {
        val liveConfig = MediaItem.LiveConfiguration.Builder().build()

        return MediaItem.Builder()
            .setMediaId(station.id)
            .setUri(uri)
            .setMediaMetadata(buildDisplayMetadata(track, artist, artUrl, station))
            .setLiveConfiguration(liveConfig)
            .build()
    }

    /** Resolve a media id back to a [Station]: the built-in WEQX, or a DB row. */
    private suspend fun stationForMediaId(mediaId: String?): Station {
        if (mediaId == null || mediaId == Station.WEQX_ID) return Station.WEQX
        if (mediaId.startsWith(Station.DB_ID_PREFIX)) {
            val rowId = mediaId.removePrefix(Station.DB_ID_PREFIX).toLongOrNull()
            if (rowId != null) {
                runCatching { stationDao.getStationById(rowId)?.toStation() }
                    .getOrNull()?.let { return it }
            }
        }
        return Station.WEQX
    }

    /** Resolve a station's playable URL (following redirects only if it needs it). */
    private suspend fun resolveStreamUrl(station: Station): String =
        if (station.resolveUrl) StreamUrlResolver.resolve(station.streamUrl)
        else station.streamUrl

    private fun saveLastStationId(mediaId: String) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putString(KEY_LAST_STATION, mediaId).apply()
        Prefs.bumpPlayCount(this, mediaId)  // "amount used" for sort-by-most-played
    }

    private fun loadLastStationId(): String? =
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_LAST_STATION, null)

    override fun onCreate() {
        super.onCreate()

        FileLogger.init(this)
        FileLogger.log("Service onCreate — focus-on-with-recovery build")

        createNotificationChannel()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(STREAM_USER_AGENT)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)
            .setAllowCrossProtocolRedirects(true)
            .setKeepPostFor302Redirects(false)
            .setDefaultRequestProperties(
                mapOf(
                    "Icy-MetaData" to "1",
                    "Accept" to "*/*"
                )
            )

        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(httpFactory)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                MIN_BUFFER_MS,
                MAX_BUFFER_MS,
                BUFFER_FOR_PLAYBACK_MS,
                BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            // Audio focus management ON. This is correct behavior: we pause
            // for incoming calls / Plexamp / nav voice / Waze alerts. The
            // recovery code below uses lastPauseAtElapsed to make sure it
            // doesn't fight focus losses by re-grabbing focus.
            .setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(androidx.media3.common.C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                FileLogger.log("onIsPlayingChanged: $isPlaying")
                updateNotification()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val reasonName = when (reason) {
                    Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "USER_REQUEST"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "AUDIO_FOCUS_LOSS"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "BECOMING_NOISY"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "REMOTE"
                    Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "END_OF_MEDIA_ITEM"
                    else -> "UNKNOWN($reason)"
                }
                FileLogger.log("onPlayWhenReadyChanged: $playWhenReady reason=$reasonName")

                // Track when we last paused so recovery can stay quiet for
                // a brief window afterward.
                if (!playWhenReady) {
                    lastPauseAtElapsed = SystemClock.elapsedRealtime()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val name = when (playbackState) {
                    Player.STATE_IDLE -> "IDLE"
                    Player.STATE_BUFFERING -> "BUFFERING"
                    Player.STATE_READY -> "READY"
                    Player.STATE_ENDED -> "ENDED"
                    else -> "UNKNOWN($playbackState)"
                }
                FileLogger.log("onPlaybackStateChanged: $name")

                bufferingWatchdogJob?.cancel()
                bufferingWatchdogJob = null

                // Any state change other than a persisting IDLE clears a pending
                // idle-confirm — if we reached BUFFERING/READY, the IDLE was a blip.
                if (playbackState != Player.STATE_IDLE) {
                    idleConfirmJob?.cancel()
                    idleConfirmJob = null
                }

                // Leaving READY means playback wasn't stable — cancel the pending
                // "stable, reset the counter" timer so backoff keeps escalating.
                if (playbackState != Player.STATE_READY) {
                    stablePlaybackJob?.cancel()
                    stablePlaybackJob = null
                }

                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        if (player.playWhenReady) {
                            bufferingWatchdogJob = serviceScope.launch {
                                delay(STUCK_BUFFERING_TIMEOUT_MS)
                                if (player.playbackState == Player.STATE_BUFFERING && player.playWhenReady) {
                                    FileLogger.warn("Stuck in BUFFERING for ${STUCK_BUFFERING_TIMEOUT_MS}ms")
                                    triggerRecovery(reason = "STUCK_BUFFERING")
                                }
                            }
                        }
                    }
                    Player.STATE_IDLE -> {
                        // Silent IDLE while we still want to play = stream
                        // probably died. But suppress recovery if we just
                        // paused — that's likely focus loss waiting for the
                        // pause to settle.
                        if (player.playWhenReady) {
                            val sincePause = SystemClock.elapsedRealtime() - lastPauseAtElapsed
                            if (sincePause < RECOVERY_SUPPRESSION_AFTER_PAUSE_MS) {
                                FileLogger.log("IDLE but recently paused (${sincePause}ms ago); suppressing recovery")
                            } else {
                                // Don't reconnect on the IDLE edge — confirm it persists
                                // first. A genuine stream death stays IDLE; a transient
                                // blip clears within IDLE_CONFIRM_MS and is cancelled above.
                                //
                                // Loop (rather than one-shot) so that if an attempt is
                                // skipped because a previous recovery is still in its
                                // cooldown, we re-check and retry instead of sitting
                                // silent until some external event — which previously
                                // left ~50s gaps of dead air.
                                idleConfirmJob?.cancel()
                                idleConfirmJob = serviceScope.launch {
                                    while (isActive) {
                                        delay(IDLE_CONFIRM_MS)
                                        if (player.playbackState != Player.STATE_IDLE || !player.playWhenReady) {
                                            FileLogger.log("IDLE cleared; no recovery needed")
                                            return@launch
                                        }
                                        if (recoveringFromError) continue          // attempt in flight; wait
                                        if (consecutiveRecoveryAttempts >= MAX_RECOVERY_ATTEMPTS) {
                                            FileLogger.log("IDLE persists but recovery exhausted; give-up retry owns it")
                                            return@launch
                                        }
                                        FileLogger.warn("IDLE persists; recovering")
                                        // Stop polling once a decision is terminal (an
                                        // intentional stop we're respecting) — otherwise
                                        // we'd re-log this every 800ms forever.
                                        if (triggerRecovery(reason = "SILENT_IDLE") ==
                                            RecoveryDecision.SUPPRESS_TERMINAL
                                        ) {
                                            return@launch
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Player.STATE_ENDED -> {
                        FileLogger.warn("Stream ended unexpectedly; reconnecting")
                        triggerRecovery(reason = "STATE_ENDED")
                    }
                    Player.STATE_READY -> {
                        // Only reset the attempt counter once playback has held
                        // READY for a while — not on every transient READY (which
                        // is what let reconnect storms run indefinitely).
                        stablePlaybackJob?.cancel()
                        stablePlaybackJob = serviceScope.launch {
                            delay(STABLE_PLAYBACK_RESET_MS)
                            if (player.playbackState == Player.STATE_READY) {
                                if (consecutiveRecoveryAttempts > 0) {
                                    FileLogger.log("Playback stable; resetting recovery counter")
                                }
                                consecutiveRecoveryAttempts = 0
                            }
                        }
                    }
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val uri = mediaItem?.localConfiguration?.uri?.toString() ?: "<null>"
                FileLogger.log("onMediaItemTransition: uri=$uri reason=$reason")
            }

            override fun onMetadata(metadata: Metadata) {
                for (i in 0 until metadata.length()) {
                    val entry = metadata.get(i)
                    when (entry) {
                        is IcyInfo -> {
                            val rawTitle = entry.title ?: continue
                            FileLogger.log("Icy info: '$rawTitle'")
                            handleIcyTitle(rawTitle)
                        }
                        is IcyHeaders -> {
                            FileLogger.log("Icy headers: name='${entry.name ?: ""}' bitrate=${entry.bitrate}")
                        }
                        else -> { /* ignore */ }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                FileLogger.error(
                    "onPlayerError: code=${error.errorCode} name=${error.errorCodeName}",
                    error
                )

                if (error.errorCode in listOf(
                        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                        PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                    )
                ) {
                    triggerRecovery(reason = error.errorCodeName)
                }
            }
        })

        metadataPlayer = MetadataPlayer(player).apply {
            onControllerCommand = { cmd ->
                FileLogger.log("CONTROLLER CMD: $cmd (state=${player.playbackState} playWhenReady=${player.playWhenReady})")
                if (cmd == "stop" || cmd == "pause" || cmd == "clearMediaItems") {
                    lastExternalStopAtElapsed = SystemClock.elapsedRealtime()
                }
            }
        }

        mediaSession = MediaLibrarySession.Builder(this, metadataPlayer!!, object : MediaLibrarySession.Callback {

            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): ConnectionResult {
                FileLogger.log("onConnect from controller: ${controller.packageName}")
                val sessionCommands = ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                val playerCommands = ConnectionResult.DEFAULT_PLAYER_COMMANDS
                return ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(sessionCommands)
                    .setAvailablePlayerCommands(playerCommands)
                    .build()
            }

            // Fires for every player command a controller issues, WITH the
            // controller's package — this is how we attribute the mystery STOP
            // commands to Android Auto (gearhead) vs Google Assistant
            // (googlequicksearchbox). We allow everything; this is diagnostic.
            override fun onPlayerCommandRequest(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                playerCommand: Int
            ): Int {
                val name = when (playerCommand) {
                    Player.COMMAND_STOP -> "STOP"
                    Player.COMMAND_PLAY_PAUSE -> "PLAY_PAUSE"
                    Player.COMMAND_PREPARE -> "PREPARE"
                    Player.COMMAND_SET_MEDIA_ITEM -> "SET_MEDIA_ITEM"
                    Player.COMMAND_CHANGE_MEDIA_ITEMS -> "CHANGE_MEDIA_ITEMS"
                    else -> null
                }
                // Only log the transport-affecting commands (seek/volume fire a lot).
                if (name != null) {
                    FileLogger.log("CMD REQUEST: $name from ${controller.packageName}")
                }
                // Attribute STOPs by origin: a stop from another app is an
                // intentional audio handoff (respect it); a stop from our own
                // process while still wanting to play is a spurious Media3
                // notification-controller stop (recover from it). See triggerRecovery.
                if (playerCommand == Player.COMMAND_STOP) {
                    lastStopFromForeignApp = controller.packageName != packageName
                    if (!lastStopFromForeignApp && player.playWhenReady) {
                        FileLogger.warn(
                            "Spurious self-STOP while playing (playWhenReady=true) " +
                                "from ${controller.packageName}; will recover"
                        )
                    }
                }
                return SessionResult.RESULT_SUCCESS
            }

            override fun onGetLibraryRoot(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                params: LibraryParams?
            ): ListenableFuture<LibraryResult<MediaItem>> {
                return Futures.immediateFuture(
                    LibraryResult.ofItem(
                        MediaItem.Builder()
                            .setMediaId("root")
                            .setMediaMetadata(
                                MediaMetadata.Builder()
                                    .setIsBrowsable(true)
                                    .setIsPlayable(false)
                                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS)
                                    .build()
                            )
                            .build(),
                        params
                    )
                )
            }

            override fun onGetChildren(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                parentId: String,
                page: Int,
                pageSize: Int,
                params: LibraryParams?
            ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
                if (parentId != "root") {
                    return Futures.immediateFuture(
                        LibraryResult.ofItemList(ImmutableList.of(), params)
                    )
                }
                val future = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
                serviceScope.launch {
                    // Built-in WEQX first, then user stations from the DB.
                    val stations = buildList {
                        add(Station.WEQX)
                        runCatching { stationDao.getAllStationsOnce() }
                            .getOrDefault(emptyList())
                            .forEach { add(it.toStation()) }
                    }
                    val items = stations.map { buildMediaItem(station = it, uri = it.streamUrl) }
                    future.set(LibraryResult.ofItemList(ImmutableList.copyOf(items), params))
                }
                return future
            }

            override fun onAddMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>
            ): ListenableFuture<List<MediaItem>> {
                val future = SettableFuture.create<List<MediaItem>>()
                serviceScope.launch {
                    try {
                        val resolved = mediaItems.map { item ->
                            val station = stationForMediaId(item.mediaId)
                            currentStation = station
                            saveLastStationId(station.id)
                            val url = resolveStreamUrl(station)
                            resolvedStreamUrl = url
                            FileLogger.log("onAddMediaItems: station=${station.name} (${station.id})")
                            buildMediaItem(station = station, uri = url)
                        }
                        ensureForeground()
                        future.set(resolved)
                    } catch (e: Exception) {
                        FileLogger.error("onAddMediaItems failed", e)
                        ensureForeground()
                        future.set(mediaItems.map { buildMediaItem() })
                    }
                }
                return future
            }

            override fun onPlaybackResumption(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                isForPlayback: Boolean
            ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
                serviceScope.launch {
                    try {
                        val station = currentStation
                        resolvedStreamUrl = resolveStreamUrl(station)

                        // false = the system only wants metadata for its resume card.
                        if (isForPlayback) ensureForeground()
                        val items = ImmutableList.of(buildMediaItem(station = station, uri = resolvedStreamUrl))
                        val result = MediaSession.MediaItemsWithStartPosition(
                            items, 0, androidx.media3.common.C.TIME_UNSET
                        )
                        future.set(result)
                    } catch (e: Exception) {
                        if (isForPlayback) ensureForeground()
                        val items = ImmutableList.of(buildMediaItem())
                        val result = MediaSession.MediaItemsWithStartPosition(
                            items, 0, androidx.media3.common.C.TIME_UNSET
                        )
                        future.set(result)
                    }
                }
                return future
            }
        }).build()

        // Restore the last-played station so playback resumption (Android Auto /
        // Bluetooth / media button) picks up where we left off instead of WEQX.
        serviceScope.launch {
            val lastId = loadLastStationId()
            if (lastId != null && lastId != Station.WEQX_ID) {
                currentStation = stationForMediaId(lastId)
                resolvedStreamUrl = currentStation.streamUrl
                FileLogger.log("Restored last station: ${currentStation.name} (${currentStation.id})")
            }
        }

        healthProvider = ::healthSnapshot
        FileLogger.log("Service onCreate complete")
    }

    /** Outcome of a recovery request, so the IDLE-confirm loop knows whether to keep polling. */
    private enum class RecoveryDecision {
        STARTED,            // a recovery attempt was launched
        SKIP_RETRY,         // not now (in flight / backing off) — caller may re-check later
        SUPPRESS_TERMINAL,  // intentionally not recovering — caller should stop polling
    }

    private fun triggerRecovery(reason: String): RecoveryDecision {
        if (recoveringFromError) {
            FileLogger.log("Recovery already in progress, skipping ($reason)")
            return RecoveryDecision.SKIP_RETRY
        }

        // Don't recover if we just paused (focus loss, user, etc).
        // The pause is intentional; respect it. (A pause/focus-loss sets
        // playWhenReady=false; a user dismiss only happens while already paused.)
        if (!player.playWhenReady) {
            FileLogger.log("Not recovering: playWhenReady=false ($reason)")
            return RecoveryDecision.SUPPRESS_TERMINAL
        }

        // Don't fight another app: if ANOTHER app's controller explicitly stopped
        // us recently, that's an intentional handoff (e.g. user switched to Plexamp
        // in the car). Re-grabbing focus here is what broke the vehicle audio.
        // A stop from our OWN process with playWhenReady still true is a spurious
        // Media3 notification-controller stop — fall through and recover from it.
        val sinceExternalStop = SystemClock.elapsedRealtime() - lastExternalStopAtElapsed
        if (lastStopFromForeignApp && sinceExternalStop < EXTERNAL_STOP_SUPPRESS_MS) {
            FileLogger.log("Not recovering: foreign-app stop ${sinceExternalStop}ms ago ($reason)")
            return RecoveryDecision.SUPPRESS_TERMINAL
        }

        if (consecutiveRecoveryAttempts >= MAX_RECOVERY_ATTEMPTS) {
            FileLogger.warn("Recovery: $consecutiveRecoveryAttempts attempts exceeded; pausing recovery for ${GIVE_UP_RETRY_MS}ms")
            // Re-arm once after a longer cooldown in case it was a long outage
            // (tunnel, dead zone) that has since cleared.
            giveUpRetryJob?.cancel()
            giveUpRetryJob = serviceScope.launch {
                delay(GIVE_UP_RETRY_MS)
                consecutiveRecoveryAttempts = 0
                if (player.playWhenReady && player.playbackState != Player.STATE_READY) {
                    FileLogger.log("Give-up cooldown elapsed; retrying recovery")
                    triggerRecovery(reason = "GIVE_UP_RETRY")
                }
            }
            return RecoveryDecision.SUPPRESS_TERMINAL
        }

        recoveringFromError = true
        consecutiveRecoveryAttempts++
        val attempt = consecutiveRecoveryAttempts

        serviceScope.launch {
            try {
                // No delay on the first attempt — reconnect immediately to keep
                // the audible gap as short as possible. Back off only on repeated
                // failures, capped so it never sits silent too long.
                if (attempt > 1) {
                    val backoff = minOf((1L shl (attempt - 2)) * 1000L, RECOVERY_MAX_BACKOFF_MS)
                    FileLogger.log("Recovery attempt $attempt ($reason) — waiting ${backoff}ms")
                    delay(backoff)
                    if (!player.playWhenReady) {
                        FileLogger.log("Recovery aborted: playWhenReady went false during backoff")
                        return@launch
                    }
                } else {
                    FileLogger.log("Recovery attempt $attempt ($reason) — reconnecting immediately")
                }

                if (attempt >= URL_RERESOLVE_AFTER_ATTEMPT || player.mediaItemCount == 0) {
                    // Escalated path: the existing token/edge may be bad, so mint
                    // a fresh URL. Costs a network round-trip; only used after the
                    // cheap re-prepares have failed (or if we somehow have no item).
                    val station = currentStation
                    if (station.resolveUrl) StreamUrlResolver.invalidate(station.streamUrl)
                    val freshUrl = resolveStreamUrl(station)
                    resolvedStreamUrl = freshUrl
                    FileLogger.log("Recovery attempt $attempt: re-resolved to $freshUrl")
                    player.setMediaItem(
                        buildMediaItem(currentTrack, currentArtist, currentAlbumArt,
                            station = station, uri = freshUrl)
                    )
                    player.prepare()
                    player.play()
                } else {
                    // Cheap path: just re-prepare the existing media item. Reuses
                    // the current URL (no resolver round-trip) — the stream is
                    // healthy, so a blip usually just needs a fresh connection.
                    FileLogger.log("Recovery attempt $attempt: re-preparing existing item")
                    player.prepare()
                    player.play()
                }
                FileLogger.log("Recovery attempt $attempt: prepare+play sent")
            } catch (e: Exception) {
                FileLogger.error("Recovery attempt $attempt failed", e)
            } finally {
                // Hold the flag through a cooldown so a re-drop during the
                // reconnect doesn't immediately spawn another attempt (anti-thrash).
                delay(RECOVERY_COOLDOWN_MS)
                recoveringFromError = false
            }
        }
        return RecoveryDecision.STARTED
    }

    private fun handleIcyTitle(rawTitle: String) {
        val trimmed = rawTitle.trim()
        if (trimmed.isEmpty() || trimmed == lastIcyTitle) return

        // Note: we deliberately do NOT reset consecutiveRecoveryAttempts here.
        // ICY titles arrive on every reconnect, so resetting here would defeat
        // the thrash protection. The counter resets only on sustained READY
        // (see STABLE_PLAYBACK_RESET_MS).

        val station = currentStation
        val parsed = IcyTitleParser.parse(trimmed, station.streamUrl, station.name)
        // Filler ("You are Listening to …", station IDs) repeats mid-song: keep the song
        // on screen and leave lastIcyTitle alone so the song's re-send is a no-op.
        if (parsed.kind == IcyTitleParser.Kind.FILLER) {
            FileLogger.log("Icy filler ignored: '$trimmed'")
            return
        }
        lastIcyTitle = trimmed
        val artist = parsed.artist
        val track = parsed.track
        FileLogger.log("Parsed Icy: kind=${parsed.kind} artist='$artist' track='$track'")
        // Promos ("https://kutx.org/ …") and break messages: show a break, not a song.
        // Shows (WTMD/WXPN host/show names) are displayed but not scrobbled or art-looked-up.
        val promo = parsed.kind == IcyTitleParser.Kind.BREAK
        val isSong = parsed.kind == IcyTitleParser.Kind.SONG
        hasRealSong = isSong && artist.isNotBlank() && track.isNotBlank()
        if (promo) {
            currentTrack = "On a break"
            currentArtist = station.tagline.ifBlank { station.name }
        } else {
            currentTrack = track.ifBlank { station.name }
            currentArtist = artist.ifBlank { station.tagline.ifBlank { station.name } }
        }
        currentAlbumArt = ""
        currentArtBitmap = null

        applyMetadataToPlayer()
        broadcastMetadataUpdate(currentTrack, currentArtist, currentAlbumArt)
        updateNotification()
        val songArtist = if (isSong) artist else ""
        val songTrack = if (isSong) track else ""
        scrobbleTrack(songArtist, songTrack)  // blank during break/show => skipped
        recordHistory(songArtist, songTrack, station.id)

        // Album art only if this station opts in and we have a real artist+track.
        if (isSong && station.artSource == ArtSource.LOOKUP &&
            artist.isNotBlank() && track.isNotBlank()) {
            serviceScope.launch {
                val artUrl = AlbumArtFetcher.fetch(currentArtist, currentTrack)
                if (artUrl.isNotBlank()) {
                    currentAlbumArt = artUrl
                    currentArtBitmap = downloadBitmap(artUrl)
                    applyMetadataToPlayer()
                    broadcastMetadataUpdate(currentTrack, currentArtist, currentAlbumArt)
                    updateNotification()
                }
            }
        }
    }

    private fun applyMetadataToPlayer() {
        // Push the now-playing metadata to the MediaSession WITHOUT touching the
        // playback media item. We never call replaceMediaItem/setMediaItem for a
        // metadata change because, on this Media3 build, that re-prepares the
        // stream (the playlist is momentarily emptied -> silent STATE_IDLE ->
        // reconnect -> the audible pause on every song change). Verified on-device:
        // skipping the player-item update made the song-change pause vanish.
        //
        // Instead metadataPlayer overrides getMediaMetadata(), so Android Auto,
        // the lock screen and scrobblers see the curated title/artist/art while
        // the ExoPlayer's media source is left completely untouched.
        metadataPlayer?.setDisplayMetadata(
            buildDisplayMetadata(currentTrack, currentArtist, currentAlbumArt)
        )
    }

    private suspend fun downloadBitmap(url: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = true
            }
            try {
                if (connection.responseCode != 200) return@withContext null
                connection.inputStream.use { BitmapFactory.decodeStream(it) }
            } finally {
                try { connection.disconnect() } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            FileLogger.error("downloadBitmap failed for $url", e)
            null
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaSession
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForeground()
        when (intent?.action) {
            ACTION_START_RECORDING -> startRecording()
            ACTION_STOP_RECORDING -> stopRecording()
            ACTION_PLAY_STATION -> {
                val mediaId = intent.getStringExtra(EXTRA_STATION_MEDIA_ID) ?: Station.WEQX_ID
                playStationById(mediaId)
            }
            ACTION_PLAY_ALARM -> {
                playAlarm(
                    mediaId = intent.getStringExtra(EXTRA_STATION_MEDIA_ID) ?: Station.WEQX_ID,
                    stationName = intent.getStringExtra(EXTRA_STATION_NAME) ?: "Radio",
                    rampSeconds = intent.getIntExtra(EXTRA_RAMP_SECONDS, 30),
                    alarmId = intent.getLongExtra(EXTRA_ALARM_ID, -1L),
                    snoozeMinutes = intent.getIntExtra(EXTRA_SNOOZE_MINUTES, 9),
                    label = intent.getStringExtra(EXTRA_ALARM_LABEL) ?: ""
                )
            }
            ACTION_DISMISS_ALARM -> dismissAlarm()
            ACTION_SNOOZE_ALARM -> snoozeAlarm()
            ACTION_TOGGLE_PLAYBACK -> togglePlayback()
            ACTION_SLEEP -> setSleepTimer(intent.getIntExtra(EXTRA_SLEEP_MINUTES, 0))
            ACTION_REQUEST_METADATA -> {
                broadcastMetadataUpdate(currentTrack, currentArtist, currentAlbumArt)
                broadcastRecordingState(recorder.isRecording)
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.isPlaying && !player.playWhenReady) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        FileLogger.log("Service onDestroy")
        healthProvider = null
        stopRecording()
        bufferingWatchdogJob?.cancel()
        idleConfirmJob?.cancel()
        stablePlaybackJob?.cancel()
        giveUpRetryJob?.cancel()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        metadataPlayer = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Radio Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows currently playing radio station"
                setShowBadge(false)
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    /**
     * Replaces Media3's own notification with ours. Letting both exist made Media3's get
     * dismissed whenever ours took over the foreground slot, and its dismiss action is a
     * STOP command: the "spurious self-STOP" that interrupted playback at starts and song changes.
     */
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        if (startInForegroundRequired) {
            ensureForeground()
        } else {
            // Stay in the foreground while recovery is reconnecting (IDLE but still wanting
            // to play): Android may refuse to let a background service back in.
            if (!player.playWhenReady) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
            }
            updateNotification()
        }
    }

    private fun togglePlayback() {
        when {
            player.playWhenReady -> player.pause()
            // play() is a no-op when IDLE, so load the station again.
            player.playbackState == Player.STATE_IDLE -> playStationById(currentStation.id)
            else -> player.play()
        }
    }

    private fun healthSnapshot(): List<Pair<String, String>> = listOf(
        "Station" to "${currentStation.name} (${currentStation.id})",
        "State" to when (player.playbackState) {
            Player.STATE_IDLE -> "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"
            else -> "ENDED"
        },
        "Playing" to "${player.isPlaying} (wants to play: ${player.playWhenReady})",
        "Buffered" to "${player.totalBufferedDuration / 1000}s",
        "Recovery" to "attempt $consecutiveRecoveryAttempts of $MAX_RECOVERY_ATTEMPTS" +
            if (recoveringFromError) ", reconnecting" else "",
        "Last title" to lastIcyTitle.ifBlank { "none" },
        "Last error" to (player.playerError?.errorCodeName ?: "none"),
        "Recording" to recorder.isRecording.toString(),
    )

    private fun ensureForeground() {
        try {
            startForeground(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            FileLogger.error("ensureForeground failed", e)
        }
    }

    private fun updateNotification() {
        try {
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager?.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            FileLogger.error("updateNotification failed", e)
        }
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = currentTrack.ifEmpty { "Radio Stream" }
        val artist = currentArtist

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(artist)
            .setSubText(currentStation.name)
            .setSmallIcon(R.drawable.ic_radio)
            .setContentIntent(contentIntent)
            .setOngoing(player.isPlaying)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)

        currentArtBitmap?.let { builder.setLargeIcon(it) }

        // Android 13+ draws its own controls from the session; older versions use this.
        val playing = player.playWhenReady
        builder.addAction(
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            if (playing) "Pause" else "Play",
            PendingIntent.getService(
                this, 1,
                Intent(this, RadioPlaybackService::class.java).setAction(ACTION_TOGGLE_PLAYBACK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )

        mediaSession?.platformToken?.let { token ->
            builder.setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(MediaSessionCompat.Token.fromToken(token))
                    .setShowActionsInCompactView(0)
            )
        }

        return builder.build()
    }

    private fun broadcastMetadataUpdate(track: String, artist: String, albumArtUrl: String) {
        val intent = Intent("com.radiostream.METADATA_UPDATE")
        intent.putExtra("track", track)
        intent.putExtra("artist", artist)
        intent.putExtra("albumArtUrl", albumArtUrl)
        intent.putExtra("station", currentStation.name)
        intent.putExtra("streamUrl", currentStation.streamUrl)  // for support links
        intent.putExtra("hasSong", hasRealSong)  // false during commercial breaks
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
    }

    // --- Last.fm scrobbling ---

    private var scrobbleJob: Job? = null

    /**
     * On a real song change, tell Last.fm "now playing", then scrobble after ~30s if
     * still on the same track. Cancels the pending scrobble when the song changes.
     * No-op unless scrobbling is enabled and an account is connected.
     */
    private fun scrobbleTrack(artist: String, track: String) {
        scrobbleJob?.cancel()
        if (artist.isBlank() || track.isBlank()) return
        if (!Prefs.scrobbleEnabled(this)) return
        val key = Prefs.lastfmApiKey(this)
        val secret = Prefs.lastfmApiSecret(this)
        val sk = Prefs.lastfmSessionKey(this)
        if (key.isBlank() || secret.isBlank() || sk.isBlank()) return
        val started = System.currentTimeMillis() / 1000

        scrobbleJob = serviceScope.launch(Dispatchers.IO) {
            LastfmAuth.updateNowPlaying(key, secret, sk, artist, track)
            delay(30_000)
            LastfmAuth.scrobble(key, secret, sk, artist, track, started)
        }
    }

    // --- Sleep timer ---

    private var sleepJob: Job? = null

    private fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        if (minutes <= 0) {
            FileLogger.log("Sleep timer cancelled")
            return
        }
        FileLogger.log("Sleep timer set for $minutes min")
        sleepJob = serviceScope.launch {
            delay(minutes * 60_000L)
            fadeOutAndPause()
        }
    }

    /** Ramp the volume down over a few seconds, then pause; restore volume for next play. */
    private suspend fun fadeOutAndPause() {
        val start = player.volume
        val steps = 8
        for (i in 1..steps) {
            player.volume = (start * (steps - i) / steps).coerceAtLeast(0f)
            delay(300)
        }
        player.pause()
        player.volume = start
    }

    /** Record a real song into play history (collapsing consecutive duplicates). */
    private fun recordHistory(artist: String, track: String, stationId: String) {
        if (artist.isBlank() || track.isBlank()) return
        serviceScope.launch(Dispatchers.IO) {
            val dao = RadioDatabase.getDatabase(this@RadioPlaybackService).trackDao()
            val last = dao.lastHistory()
            if (last?.artist == artist && last.track == track) return@launch
            dao.insertHistory(
                PlayedTrack(
                    artist = artist, track = track, stationId = stationId,
                    timestamp = System.currentTimeMillis() / 1000,
                )
            )
            dao.trimHistory(500)
        }
    }

    // --- Alarm ---

    private fun playAlarm(
        mediaId: String,
        stationName: String,
        rampSeconds: Int,
        alarmId: Long,
        snoozeMinutes: Int,
        label: String
    ) {
        // Dedup ONLY within this process (a redelivered start command). We must NOT
        // suppress a fresh process: when an alarm fires from a closed app, the first
        // process may be killed before its async play coroutine runs, and a second,
        // surviving process is the one that must actually play — a cross-process
        // (persisted) dedup would silence it. An in-memory guard lets a new process
        // through while still ignoring same-process doubles.
        val nowElapsed = SystemClock.elapsedRealtime()
        if (alarmId == activeAlarmId && nowElapsed - lastAlarmFireElapsed < 8000L) {
            FileLogger.log("ALARM duplicate fire ignored (same-process, id=$alarmId)")
            return
        }
        lastAlarmFireElapsed = nowElapsed
        activeAlarmId = alarmId
        activeAlarmSnoozeMin = snoozeMinutes
        // Persist the active alarm so snooze works even if the service is recreated
        // between firing and the user tapping snooze.
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putLong("active_alarm_id", alarmId)
            .putInt("active_alarm_snooze", snoozeMinutes)
            .apply()
        alarmRampJob?.cancel()
        FileLogger.log("ALARM firing: station=$stationName ramp=${rampSeconds}s snooze=${snoozeMinutes}m")

        // Play on the ALARM stream so it sounds even if media is muted / DND is on,
        // and fade the volume in if requested. handleAudioFocus MUST be false here:
        // ExoPlayer only allows automatic focus handling for USAGE_MEDIA/USAGE_GAME,
        // and an alarm shouldn't yield focus anyway.
        player.setAudioAttributes(alarmAudioAttributes, false)
        player.volume = if (rampSeconds > 0) 0.1f else 1.0f

        serviceScope.launch {
            val station = stationForMediaId(mediaId)
            currentStation = station
            saveLastStationId(station.id)
            val url = resolveStreamUrl(station)
            resolvedStreamUrl = url
            lastIcyTitle = ""
            currentTrack = stationName
            currentArtist = label.ifBlank { "Alarm" }
            player.setMediaItem(buildMediaItem(station = station, uri = url))
            player.prepare()
            player.play()
        }

        showAlarmNotification(stationName, label)

        if (rampSeconds > 0) {
            alarmRampJob = serviceScope.launch {
                val steps = 20
                val stepDelay = (rampSeconds * 1000L) / steps
                for (i in 1..steps) {
                    delay(stepDelay)
                    player.volume = (0.1f + 0.9f * i / steps).coerceAtMost(1f)
                }
            }
        }
    }

    /** Swipe-to-dismiss: stop the alarm but keep the station playing as normal radio. */
    private fun dismissAlarm() {
        alarmRampJob?.cancel()
        player.volume = 1.0f
        player.setAudioAttributes(mediaAudioAttributes, true)
        cancelAlarmNotification()
        FileLogger.log("ALARM dismissed; continuing as normal playback")
        activeAlarmId = -1L
    }

    /** Tap-to-snooze: pause and re-arm the alarm for snoozeMinutes from now. */
    private fun snoozeAlarm() {
        alarmRampJob?.cancel()
        player.pause()
        player.volume = 1.0f
        player.setAudioAttributes(mediaAudioAttributes, true)
        cancelAlarmNotification()
        // Fall back to persisted values if the service was recreated since firing.
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val id = if (activeAlarmId >= 0) activeAlarmId else prefs.getLong("active_alarm_id", -1L)
        val snooze = if (activeAlarmId >= 0) activeAlarmSnoozeMin else prefs.getInt("active_alarm_snooze", 9)
        if (id >= 0) {
            AlarmScheduler.scheduleSnooze(this, id, snooze)
            FileLogger.log("ALARM snoozed ${snooze}m (id=$id)")
        }
        prefs.edit().remove("active_alarm_id").apply()
        activeAlarmId = -1L
    }

    private fun showAlarmNotification(stationName: String, label: String) {
        createAlarmChannel()
        val fsIntent = Intent(this, AlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_STATION_NAME, stationName)
            putExtra(EXTRA_ALARM_LABEL, label)
        }
        val fsPi = PendingIntent.getActivity(
            this, 0, fsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, ALARM_CHANNEL_ID)
            .setContentTitle(label.ifBlank { "Alarm" })
            .setContentText(stationName)
            .setSmallIcon(R.drawable.ic_radio)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(fsPi, true)
            .build()
        getSystemService(NotificationManager::class.java)?.notify(ALARM_NOTIFICATION_ID, notif)
    }

    private fun cancelAlarmNotification() {
        getSystemService(NotificationManager::class.java)?.cancel(ALARM_NOTIFICATION_ID)
    }

    private fun createAlarmChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                ALARM_CHANNEL_ID, "Alarms", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Wake-to-radio alarms"
                setSound(null, null)   // the radio is the alarm sound
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun startRecording() {
        if (recorder.isRecording) {
            FileLogger.log("Recording already in progress; ignoring start")
            return
        }
        val station = currentStation
        serviceScope.launch {
            // Record a freshly-resolved URL so the (possibly tokenized) connection
            // is valid, independent of how long ago playback resolved it.
            val url = runCatching { resolveStreamUrl(station) }.getOrDefault(station.streamUrl)
            recorder.start(url, STREAM_USER_AGENT, serviceScope)
            FileLogger.log("Recording started: station=${station.name}")
            broadcastRecordingState(true)
        }
    }

    fun stopRecording() {
        if (!recorder.isRecording) return
        recorder.stop()
        FileLogger.log("Recording stopped (${recorder.savedFileCount()} file(s))")
        broadcastRecordingState(false)
    }

    /** Load and play a station by media id directly on the player (no controller). */
    private fun playStationById(mediaId: String) {
        serviceScope.launch {
            val station = stationForMediaId(mediaId)
            currentStation = station
            saveLastStationId(station.id)
            val url = resolveStreamUrl(station)
            resolvedStreamUrl = url
            lastIcyTitle = ""
            currentTrack = "Loading..."
            currentArtist = ""
            FileLogger.log("ACTION_PLAY_STATION: ${station.name} (${station.id})")
            player.setMediaItem(buildMediaItem(station = station, uri = url))
            player.prepare()
            player.play()
        }
    }

    private fun broadcastRecordingState(isRecording: Boolean) {
        val intent = Intent(ACTION_RECORDING_STATE)
        intent.putExtra("isRecording", isRecording)
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
    }

    fun isCurrentlyRecording(): Boolean = recorder.isRecording

    /**
     * A [ForwardingPlayer] that lets us publish now-playing metadata to the
     * MediaSession (Android Auto, lock screen, Bluetooth, scrobblers) WITHOUT
     * replacing the playback media item.
     *
     * This is the fix for "pauses on song change": pushing metadata via
     * Player.replaceMediaItem()/setMediaItem() re-prepares the stream on this
     * Media3 build, producing a silent STATE_IDLE and reconnect every time the
     * song changed. By overriding getMediaMetadata() here, the controllers read
     * our curated metadata while the underlying ExoPlayer media source is never
     * touched — playback is continuous.
     *
     * All calls happen on the player's application thread (the same thread the
     * ICY metadata callback runs on), so the listener set needs no locking.
     */
    private class MetadataPlayer(player: Player) : ForwardingPlayer(player) {
        private val listeners = mutableListOf<Player.Listener>()
        private var displayMetadata: MediaMetadata? = null

        // Callback invoked when a controller (Android Auto, Assistant, the app's
        // own UI, etc.) issues a transport command THROUGH the session. Our own
        // recovery talks to the raw ExoPlayer directly, so anything seen here is
        // external — this is how we catch what resets the player in the car.
        var onControllerCommand: ((String) -> Unit)? = null

        override fun addListener(listener: Player.Listener) {
            super.addListener(listener)
            listeners.add(listener)
        }

        override fun removeListener(listener: Player.Listener) {
            super.removeListener(listener)
            listeners.remove(listener)
        }

        // --- Command instrumentation (forwards unchanged; just logs) ---
        override fun stop() {
            onControllerCommand?.invoke("stop")
            super.stop()
        }

        override fun pause() {
            onControllerCommand?.invoke("pause")
            super.pause()
        }

        override fun play() {
            onControllerCommand?.invoke("play")
            super.play()
        }

        override fun prepare() {
            onControllerCommand?.invoke("prepare")
            super.prepare()
        }

        override fun clearMediaItems() {
            onControllerCommand?.invoke("clearMediaItems")
            super.clearMediaItems()
        }

        override fun setMediaItems(mediaItems: MutableList<MediaItem>, resetPosition: Boolean) {
            onControllerCommand?.invoke("setMediaItems(${mediaItems.size}, reset=$resetPosition)")
            super.setMediaItems(mediaItems, resetPosition)
        }

        override fun setMediaItems(
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ) {
            onControllerCommand?.invoke("setMediaItems(${mediaItems.size}, startIndex=$startIndex)")
            super.setMediaItems(mediaItems, startIndex, startPositionMs)
        }

        override fun getMediaMetadata(): MediaMetadata {
            return displayMetadata ?: super.getMediaMetadata()
        }

        fun setDisplayMetadata(metadata: MediaMetadata) {
            if (metadata == displayMetadata) return
            displayMetadata = metadata
            val events = Player.Events(
                FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build()
            )
            // Snapshot the list: a listener could mutate it during dispatch.
            for (listener in listeners.toList()) {
                listener.onMediaMetadataChanged(metadata)
                listener.onEvents(this, events)
            }
        }
    }
}
