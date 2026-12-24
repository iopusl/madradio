# MadRadio — Roadmap / Backlog

Reliability is in a good place (see `KNOWN_ISSUES.md`); the focus now shifts to
features ("fleshing out"). Recorded so the next session has the plan.

## Pro-station stance (deliberate)
The stations MadRadio streams are mostly small / independent / listener-funded, and the
app uses their labor — so it's built to *help* them, not capture their value:
- **No ad-skipping, muting, or stripping.** Playback streams the raw Icecast/Shoutcast feed
  untouched; the recorder strips only the interleaved ICY *metadata bytes* (song titles) to
  make a clean file — commercials play and record exactly as broadcast. Do **not** add ad
  removal.
- **Support links** route listeners to each station's own page — Donate for the nonprofits
  (KEXP, The Current, WXPN, WFUV, WTMD, KCRW, Radio Paradise, KUTX), Visit for commercial
  WEQX. Keyed by stream-host substring in `data/StationSupport.kt` (Android) /
  `madradio/support.py` (Linux), mirroring the `StationLogos` pattern. Unknown/user-added
  stations get no button (we don't guess a CDN host's donate page).
- **Buy on Bandcamp** for the current song supports the indie artists the stations champion.
- **Ad-break nudge:** when ICY metadata has no "Artist - Track" (a likely commercial break),
  surface the station's Support prompt instead of dead air.
- Also: polite User-Agent, no ad insertion, no listener-data capture. If ever distributed,
  do it permission-first (ask stations; honor opt-outs).

## Already done (side effects of the reliability work)
- Now-playing metadata to Android Auto / lock screen / scrobblers — via the
  `MetadataPlayer` (ForwardingPlayer). Works.
- Album art — works, but on a flaky source (MusicBrainz).

## Agreed build order
1. **`Station`-strategy refactor — the keystone.** ✅ **DONE** (verified on-device
   2026-06-02: KUTX routed through the engine via `onAddMediaItems` and picked up ICY
   metadata it never had before). Each station carries its own stream URL + metadata
   source + art source (`data/Station.kt`, `RadioStation` extended, DB v2 migration).
   The engine plays a `currentStation` (defaults to WEQX); Android Auto browse lists
   WEQX + all DB stations; `MainActivity.playStation` routes by media id — **the KUTX
   bypass is retired**.
2. **iTunes Search API for album art** — ✅ **DONE** (2026-06-02). `AlbumArtFetcher`
   queries iTunes first (600×600 art, no auth), MusicBrainz as fallback. KNOWN_ISSUES §5.
3. **Recording** — ✅ **DONE** (2026-06-02). New `StreamRecorder` opens its own
   ICY-aware connection, strips metadata, and writes clean MP3 — one continuous
   `rec_<ts>.mp3` per session. (Song-by-song splitting existed until 2026-10-12 and was
   removed for the public release: it amounts to stream ripping.) Driven by
   start-service intents (`ACTION_START_RECORDING` / `ACTION_STOP_RECORDING`);
   button state via the `RECORDING_STATE` broadcast. Verified on-device: produced a
   valid 128 kbps MP3 with no leaked metadata. **Caveat to test:** recording opens a
   *second* connection to the stream while playback holds one — confirm surfernetwork
   allows simultaneous record+play without dropping either.
4. **Auto-resume last station** — ✅ **DONE** (2026-06-02). Last station id is persisted
   (SharedPreferences `madradio_prefs/last_station_media_id`) whenever a station loads
   via `onAddMediaItems`. On launch, `MainActivity.maybeAutoResume()` resumes it (only
   if nothing is already playing; defaults to WEQX). The service also restores it into
   `currentStation` on `onCreate`, so Android Auto / Bluetooth / media-button playback
   resumption picks the right station too. Verified on-device.

## All original "flesh out" goals complete
Items 1–4 done. Remaining is the **Later / nice-to-have** list below (lyrics, debug
screen). Also folded in: the now-playing header now shows the actual station name
(was hardcoded "WEQX (Live)").

## Wake-to-radio alarms (2026-06-03)
Full alarm clock — **multiple alarms**, each with its own time, repeat days, station,
**volume fade-in**, and **adjustable snooze**. Verified on-device end-to-end: **fires
from a fully-closed app** (cold start → plays), full-screen over the lock screen,
**tap = snooze**, **swipe = dismiss** (all confirmed via simulated touches).

**Fixed (06-03):** alarms appeared to "not fire when the app was closed" — actually
`playAlarm` crashed the process: `setAudioAttributes(USAGE_ALARM, handleAudioFocus=true)`
throws (ExoPlayer only auto-handles focus for USAGE_MEDIA/GAME). Now passes `false`.
Also: alarm dedup is in-memory only (a cross-process/persisted dedup wrongly silenced the
surviving process when the first was killed mid-start).
- `data/Alarm` + `AlarmDao`, DB **v3** migration (creates `alarms`; stations preserved).
- `alarm/AlarmScheduler` — exact `setAlarmClock`, next-occurrence calc, snooze, reschedule.
- `alarm/AlarmReceiver` (fires → re-arms repeats / disables one-shots → tells service) +
  `alarm/BootReceiver` (re-arm on reboot).
- Service: `ACTION_PLAY_ALARM` plays the station on the **USAGE_ALARM** stream (bypasses
  media-mute/DND) with a volume ramp + full-screen-intent notification; `DISMISS` keeps
  playing as normal radio; `SNOOZE` re-arms. Duplicate-start dedup via prefs `commit()`
  (the service can be recreated between deliveries); snooze state persisted likewise.
- `AlarmActivity` — full-screen over lock screen: **swipe = dismiss, tap = snooze**.
- `AlarmsActivity` — list + add/edit dialog (time, day toggles, station, ramp, snooze,
  label); reached via the **Alarms** button on now-playing. Permissions: exact-alarm,
  boot, full-screen-intent, POST_NOTIFICATIONS.

**Field test needed:** open Alarms (grant the notification prompt), add an alarm ~2 min
out, lock the phone → confirm it fires full-screen + plays with fade-in; tap to snooze,
swipe to dismiss.

## Lyrics (2026-06-03)
✅ **DONE.** `service/LyricsFetcher` queries **LRCLIB** (free, no key) by current
artist+track and returns **plain** lyrics (strips LRC timestamps if a result is
synced-only) — time-synced lyrics aren't possible since radio gives no playback
position. `LyricsActivity` shows them (scrollable), opened via the **Lyrics** button on
now-playing (passes the current track/artist). Per-song cache; "no lyrics found" on a
miss (e.g. a station that reports artist/title reversed). LRCLIB API verified via curl;
on-device UI pending a field test (locked screen blocked automated checks).

## Public release (2026-10-12)
Open-sourced as **github.com/iopusl/madradio** (MIT), with the Android app, Linux app
and homepage in one repo. Before going public:
- **Per-station title parsing** (`IcyTitleParser` / `titles.py`): KUTX, The Current
  and show names; see KNOWN_ISSUES §D.
- **Song-by-song recording removed** (stream ripping); recording is continuous-only.
- **Ad blocking considered and dropped**; the pro-station stance above stands.
- **Personal details scrubbed**; the README states the app isn't affiliated with any
  station.

Signed **v1.1.0** GitHub release (APK + `.deb`): 2026-12-24. Next: a Reddit post. Process in
[RELEASING.md](RELEASING.md).

## Later / nice-to-have
- Raise `targetSdk` from 34. 35+ forces edge-to-edge layouts, so every screen needs checking.

## Update (2026-12-24)
- **KEXP** moved to its working stream, including in existing installs.
- **Self-stop bug fixed**; see KNOWN_ISSUES §1. Needs one Android Auto drive to confirm.
- **Libraries updated**: Media3 1.11.2, Kotlin 2.2.21, AGP 8.13.2, Gradle 8.13, Room 2.8.4,
  compileSdk 36.
- **Debug screen** added: Settings → Debug info and log.

## Preset stations (2026-06-02)
Seeded a curated AAA/alternative set "in the vein of WEQX" (`data/StationPresets.kt`),
inserted once on first run via a prefs flag (`presets_seeded_v1`) so deletes stick:
KEXP, The Current, WXPN, WFUV, WTMD, KCRW Eclectic24, Radio Paradise (Main + Rock).
All verified to stream with ICY metadata; all direct URLs (`resolveUrl=false`). To add
a future batch, append to `StationPresets.all` and bump `SEED_FLAG` to `_v2`.

Note: a stale duplicate "WEQX" row (expired surfernetwork token, won't play) predates
the built-in WEQX and should be deleted from the list — the pinned built-in WEQX is the
good one.

## UX (2026-06-02)
- **Separate Stations page** (`StationsActivity`): the now-playing screen kept its big
  album art and gained a **Stations** button; the full station list (play/add/delete)
  moved to its own screen. Plays via the new `ACTION_PLAY_STATION` service intent (no
  controller needed there). Old inline list/Add removed from `activity_main.xml`.
- **Fixed "press play twice":** a bare `play()` is a no-op when the player is
  `STATE_IDLE` (e.g. after Android Auto's `stop()`), so the main Play button now
  re-loads the station (`startStation`) when idle — one press starts it.
- **Full-width album art:** now-playing art is a screen-width 1:1 square
  (ConstraintLayout `dimensionRatio`), inside a ScrollView so nothing clips.
- **Station logos** in the list (`StationLogos` → DuckDuckGo favicon service, with
  per-station verified URLs and a radio-icon fallback); shown in `item_radio_station`.

## Notes
- Diagnostic logging left in passively: `CONTROLLER CMD:` and `CMD REQUEST: … from
  <pkg>`. Harmless; confirms attribution if an Android-Auto stop issue ever recurs.
  (06-02: a full day with "Hey Google" use and **no user-visible issues** — many of
  the logged stops are normal Assistant "stop media to listen" behavior.)
