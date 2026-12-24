# MadRadio — Architecture

A multi-station Android radio app built around **WEQX 102.7 FM**, using Media3/ExoPlayer,
with Android Auto, live now-playing metadata, album art, alarms and recording.

This document describes how the app is actually wired **today**. Where the older
`summary.txt` disagrees (e.g. it describes 60-second website scraping), this doc
wins — the metadata path was rewritten to use in-stream ICY metadata.

---

## 1. Build & run

| | |
|---|---|
| Package | `com.radiostream` |
| Module source | `MadRadio-Project/` (the active project; `RadioStreamApp-Updated/` is an older copy) |
| Java | **17** required (`org.gradle.java.home` in `gradle.properties`) |
| Gradle | wrapper 8.13, Android Gradle Plugin 8.13.2, Kotlin 2.2.21 |
| Media3 | **1.11.2** (`media3-exoplayer`, `media3-session`, `media3-ui`) |
| SDK | compileSdk 36, targetSdk 34, minSdk 23 |
| Android SDK path | `~/android-sdk` (set in `local.properties` as `sdk.dir=`) |

```bash
# Build
cd MadRadio-Project
./gradlew assembleDebug            # APK -> app/build/outputs/apk/debug/app-debug.apk

# Deploy (phone on wireless adb)
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am force-stop com.radiostream   # IMPORTANT: the running service keeps the
                                          # OLD code until killed — always force-stop
                                          # after install or you'll test stale code.

# Pull the on-device log (see FileLogger below)
adb pull /sdcard/Android/data/com.radiostream/files/madradio.log
```

Wireless debugging note: the adb port rotates whenever the connection drops. Re-read
the current `IP:port` from the phone's **Developer options → Wireless debugging**
screen and `adb connect` to it. Pairing persists; you rarely need to re-pair.

---

## 2. Component map

| File | Role | Status |
|---|---|---|
| `service/RadioPlaybackService.kt` | **The whole engine.** `MediaLibraryService` + ExoPlayer + session + recovery + metadata + notification + recording. | Active, central |
| `service/StreamUrlResolver.kt` | Resolves the surfernetwork redirect chain to a directly-playable tokenized URL. | Active |
| `service/AlbumArtFetcher.kt` | Looks up cover art via the iTunes Search API, with MusicBrainz + Cover Art Archive as fallback. | Active |
| `service/FileLogger.kt` | Append-only logger to `…/files/madradio.log` (512 KB, one rotation `.1`). | Active — primary debugging tool |
| `MainActivity.kt` | UI: now-playing, play/pause, and buttons to the other screens. Holds its own `MediaController`. | Active |
| `data/` (`RadioStation`, `RadioStationDao`, `RadioDatabase`) | Room store for user stations. | Active |
| `adapter/RadioStationAdapter.kt` | RecyclerView adapter for the station list. | Active |
| `data/Station.kt`, `StationPresets.kt` | Per-station strategy (URL, metadata, art) and the seeded presets. | Active |
| `data/IcyTitleParser.kt` | Per-station title formats: song / show / break / filler. Unit-tested. | Active |
| `service/StreamRecorder.kt` | Records the stream to one file over its own connection. | Active |
| `alarm/` | Wake-to-radio scheduling, firing and re-arming after reboot. | Active |
| `DebugActivity.kt` | Live engine state and the end of the log (Settings → Debug info and log). | Active |

---

## 3. Runtime architecture

```
        ┌────────────────────────── RadioPlaybackService (MediaLibraryService) ──────────────────────────┐
        │                                                                                                 │
        │   ExoPlayer ──wrapped by──▶ MetadataPlayer (ForwardingPlayer) ──given to──▶ MediaLibrarySession │
        │      ▲                          │ overrides getMediaMetadata()                    │             │
        │      │ raw player               │ logs every controller command                  │             │
        │      │ (recovery talks here)    └────────────────────────────────────────────────┘             │
        │      │                                                                                          │
        │   Player.Listener: onPlaybackStateChanged / onMetadata(ICY) / onPlayerError / onPlayWhenReady   │
        └─────────────────────────────────────────────────────────────────────────────────────────────--┘
              ▲                                   ▲                                   ▲
              │ session token                     │ MediaBrowser                      │ session commands
        MainActivity                        Android Auto (gearhead)            Assistant / Bluetooth
        (MediaController)                   (MediaLibrarySession.Callback)
```

**Two players, on purpose.** The bare `ExoPlayer` does the playback. It is wrapped in
`MetadataPlayer` (a `ForwardingPlayer`), and the **wrapper** is what's handed to the
`MediaLibrarySession`. This split is load-bearing — see §6.

- **Recovery code talks to the raw `player`** directly.
- **Everything external** (Android Auto, the app's own UI controller, Assistant)
  talks through `MetadataPlayer`. That makes the wrapper the single chokepoint for
  "what did a controller just command", which we exploit for instrumentation.

---

## 4. Metadata pipeline (now-playing title / artist / art)

Metadata comes from **in-stream ICY metadata**, not web scraping.

```
ExoPlayer decodes stream
   └─▶ onMetadata(IcyInfo)                       [RadioPlaybackService Player.Listener]
         └─▶ handleIcyTitle("ARTIST - TRACK")
               ├─ parse into currentArtist / currentTrack
               ├─ applyMetadataToPlayer()
               │     └─ metadataPlayer.setDisplayMetadata(...)   ← updates session/Auto/lockscreen
               │        (does NOT touch the ExoPlayer media item — critical, see §6)
               ├─ broadcastMetadataUpdate(...)   ← LocalBroadcast to MainActivity UI
               ├─ updateNotification()
               └─ async: AlbumArtFetcher.fetch() → download bitmap → re-apply art
```

`MainActivity` updates its on-screen UI from the `LocalBroadcast`, and separately
reflects session state via its own `MediaController` listener (`onMediaMetadataChanged`).

---

## 5. Stream URL resolution (the surfernetwork JWT)

The configured URL `https://stream.surfernetwork.com/cc6a319f460vv` is **not** the
audio. It `302`-redirects to a per-session tokenized edge URL:

```
https://stream-0X.surfernetwork.com/cc6a319f460vv?zt=<JWT>
   JWT payload: { stream, host, rttl:5, jti, iat, exp }    exp - iat = 60 seconds
```

`StreamUrlResolver` follows the redirect with `HttpURLConnection` (HTTP/1.1) because
ExoPlayer's data source negotiates the cross-protocol redirect unreliably. It caches
the resolved URL for 30 s and exposes `invalidate()` to force a fresh token.

**Verified fact (important):** once a connection is established, the stream keeps
flowing **past** the 60-second token expiry — an 80 s raw `curl` ran continuously
with no drop. So the token TTL does **not** kill live playback, and re-resolving the
URL on every blip is unnecessary. Recovery only re-resolves as an escalation step.

---

## 6. The decision that fixed "pauses on song change"

**Never mutate the playback media item to publish metadata.**

On this Media3 build, `player.replaceMediaItem()` / `setMediaItem()` re-prepares the
stream even for a metadata-only change (empirically it falls back to remove+insert;
the playlist is momentarily empty → silent `STATE_IDLE` → reconnect → audible gap).
This produced a pause on **every** song change.

The fix is `MetadataPlayer.getMediaMetadata()`: the session reads curated
title/artist/art from the wrapper while the underlying media source is never touched.
Confirmed on-device — 15/17 song changes over a weekend caused zero state change.

> Rule of thumb for this codebase: if you find yourself calling `setMediaItem` /
> `replaceMediaItem` to show information, stop. Route it through `MetadataPlayer`.

---

## 7. Recovery state machine

The service treats certain player states as "the stream died" and reconnects. All
tuning constants live in the `companion object` of `RadioPlaybackService`.

**Triggers** (`onPlaybackStateChanged`):
- `STATE_IDLE` while `playWhenReady` — but only after an **idle-confirm** loop
  (`IDLE_CONFIRM_MS = 800 ms`) proves it's not a transient blip.
- `STATE_ENDED` — reconnect.
- Stuck in `STATE_BUFFERING` for `STUCK_BUFFERING_TIMEOUT_MS = 15 s`.
- IO `onPlayerError`.

**`triggerRecovery()` behavior:**
- Suppressed if `!playWhenReady` (we're intentionally paused).
- Suppressed for `EXTERNAL_STOP_SUPPRESS_MS = 6 s` after any controller
  `stop`/`pause`/`clearMediaItems` — **so we never fight another app for audio focus**
  (this is the guard against the Plexamp deadlock).
- Suppressed for `RECOVERY_SUPPRESSION_AFTER_PAUSE_MS = 3 s` after a pause.
- Attempt 1: **reconnect immediately** (no backoff), via the **cheap path** —
  `player.prepare()` on the existing item (reuses the current URL).
- Attempts ≥ `URL_RERESOLVE_AFTER_ATTEMPT (3)`: **heavy path** — invalidate +
  re-resolve a fresh token, then `setMediaItem` + prepare.
- Backoff escalates and is capped at `RECOVERY_MAX_BACKOFF_MS = 8 s`.
- After `MAX_RECOVERY_ATTEMPTS = 5`, give up and **re-arm once** after
  `GIVE_UP_RETRY_MS = 30 s` (for tunnels / dead zones).

**Anti-thrash:** the attempt counter resets to 0 **only after playback has held
`READY` for `STABLE_PLAYBACK_RESET_MS = 12 s`** — not on every transient `READY`.
This is what stops reconnect→READY→re-drop storms from looping forever. (Note: the
counter is deliberately *not* reset on each ICY title, since titles arrive on every
reconnect.)

**Audio focus:** ExoPlayer is built with `handleAudioFocus = true` and
`handleAudioBecomingNoisy = true`. We intentionally pause for calls / nav / other
media apps; the suppression rules above keep recovery from stealing focus back.

---

## 8. Android Auto integration

`MediaLibrarySession.Callback` in `RadioPlaybackService`:
- `onGetLibraryRoot` / `onGetChildren` — exposes WEQX plus every saved station.
- `onAddMediaItems` — looks the station up by media id and builds its `MediaItem` when a
  controller adds/plays it.
- `onPlaybackResumption` — restores the last-played station for "resume" requests.
- `onConnect` — grants default session + player commands.

This area is where the open reliability issues cluster (see KNOWN_ISSUES §1–3).

---

**One notification.** `onUpdateNotification()` is overridden so only the service's own
notification exists. Don't call `super` there: a second, Media3-owned notification brings
back the self-STOP bug (KNOWN_ISSUES §1).

---

## 9. Observability

`FileLogger` writes timestamped lines to
`/sdcard/Android/data/com.radiostream/files/madradio.log` (rotates at 512 KB to
`madradio.log.1`). It is the single most valuable debugging asset — every state
change, focus change (with reason), recovery attempt, and (as of the latest build)
**every controller command** through `MetadataPlayer` is logged. Car-only bugs are
only diagnosable because of this file.
