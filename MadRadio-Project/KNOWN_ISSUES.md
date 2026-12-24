# MadRadio — Known Issues & Diagnostic Playbook

Status as of 2026-12-24 (Media3 1.11.2, single notification). See `ARCHITECTURE.md` for how the pieces fit.

Severity: 🔴 breaks playback / car audio · 🟠 degraded · 🟡 minor / cleanup

---

## Open issues

### 🟠 1. Self-inflicted `stop()` at starts and song changes — FIXED 2026-12-24, car test pending
**Was:** playback stopped itself and reconnected about 2 s later, just after starting and at
241 of 625 logged WEQX song changes (39%). In the car this showed
up as bursts of stops (the "IDLE storm") and could wedge the audio when switching apps.

**Cause:** the log from 2026-12-10 to 12-24 attributes all 734 STOP commands to our **own
package**, none to Android Auto (`gearhead`) or Assistant. The service posted its own
notification while Media3 posted a second one. When ours took over the foreground slot,
Media3's was dismissed, and its dismiss action is a STOP command.

**Fix:** `onUpdateNotification()` is overridden so there is only one notification. On-device,
self-stops went to zero, for both starts and song changes.

**Still to confirm:** a drive with Android Auto, including switching to another media app.
`grep -c "Spurious self-STOP" madradio.log` should stay at 0 for new entries.

---

### 🟠 2. Audio-focus deadlock when switching apps in the car
**Was:** switching from MadRadio to Plexamp left neither app playing. The stops in §1 made
recovery keep calling `play()`, which re-grabs audio focus.

**Status:** recovery backs off for 6 s after a stop from **another** app
(`EXTERNAL_STOP_SUPPRESS_MS`), and §1 removes the storm that triggered it. Confirm on the
same drive.

---

### 🟢 3. Silent `STATE_IDLE` with no error — explained by §1
A STOP command produces exactly this state. Recovery stays in place for real stream drops.

---

### 🟢 4. Second station (KUTX) bypassed the engine — FIXED (verified 2026-06-02)
**Was:** `MainActivity.playStation()` set the raw stream URL directly on its
`MediaController`, skipping `StreamUrlResolver`, recovery, ICY metadata, and art.

**Fix:** The `Station`-strategy refactor. `playStation` now routes by **media id**
(`weqx` / `db_<rowid>`) so the service's `onAddMediaItems` resolves the stream and
applies the station's strategy — user stations get the same engine as WEQX. The
service plays a `currentStation`; per-station behavior is data (`resolveUrl`,
`metadataSource`, `artSource`) on the `RadioStation` row (DB v2).

**Verify:** play WEQX and a user station from both the phone and Android Auto; confirm
metadata/art appear and reliability matches WEQX.

---

### 🟢 5. Album-art lookups timed out — FIXED (2026-06-02)
**Was:** MusicBrainz / Cover Art Archive was slow and rate-limited
(`SocketTimeoutException`); many songs showed no art.

**Fix:** `AlbumArtFetcher` now queries the **iTunes Search API** first (fast, no auth,
returns 600×600 art), with MusicBrainz kept as fallback. Validated end-to-end —
resolves art for songs MusicBrainz timed out on. Per-track cache unchanged; the log
tags the source, e.g. `-> <url> [itunes]`.

---

### 🟡 8. WEQX now-playing stalls upstream (2026-10-07 →)
WEQX's own title system stops updating for hours; the stream ICY title and the website
feed (`weqx.com/wp-content/mu-plugins/inc/songhistory.php`) are fed by the same system
and freeze together, so switching sources doesn't help. Not an app bug. Only real fix
would be audio fingerprinting — declined for now.

### 🟡 9. KCRW Eclectic24 has no titles
Its stream sends an empty `StreamTitle`, and KCRW's tracklist API has no Eclectic24
channel (only `Music`/`Simulcast`). Nothing to parse.

## Fixed (kept for history / regression awareness)

### ✅ E. KEXP stopped playing (2026-12-24)
KEXP's `kexp128.mp3` address returns 502. The preset now uses
`https://kexp.streamguys1.com/kexp160.aac`, and saved stations are updated in place (DB v5
migration on Android, `MOVED_STREAMS` on Linux).

### ✅ D. Per-station title formats (2026-10-11)
`data/IcyTitleParser` (unit-tested with real captured titles) replaces the hard-coded
"Artist - Track" split: KUTX is `Track - Artist`, The Current is `Track-Artist`;
KUTX's every-30 s "You are Listening to …" and "The Current-" IDs are ignored as filler
(previously they blanked the art and cancelled every KUTX scrobble); WTMD/WXPN show
names are shown but not scrobbled. The Linux port is `titles.py`. 2026-12-24: KEXP's
"<Host> - The Midday Show" is treated as a show too.

### ✅ A. Pauses on every song change — *the original report*
**Cause:** `applyMetadataToPlayer()` called `player.replaceMediaItem()` on each ICY
title. On Media3 1.3.1 that re-prepares the stream (remove+insert → silent IDLE →
reconnect). **Fix:** route metadata through `MetadataPlayer.getMediaMetadata()`
(ForwardingPlayer); never touch the media item for metadata. Verified: 15/17 weekend
song changes caused zero interruption.
*Regression watch:* any reintroduction of `setMediaItem`/`replaceMediaItem` for
display purposes will bring the pause back.

### ✅ B. Recovery thrash (reconnect → instant re-drop loop)
**Cause:** the attempt counter reset on every transient `READY` (and every ICY title),
so backoff never escalated and reconnect storms ran unbounded; plus a 1 s backoff
before the *first* reconnect added dead air, and a skipped attempt during cooldown
could leave a ~50 s silent gap. **Fix:** immediate first reconnect, cheap re-prepare
before heavy re-resolve, capped backoff, counter resets only after 12 s stable, a
looped idle-confirm so skipped attempts retry, and a give-up + 30 s re-arm.

### ✅ C. Older "metadata stops playback" via `setMediaItem(item, false)`
The previous design (`RadioStreamApp-Updated`) polled and called
`player.setMediaItem(updatedItem, false)` every 10 s — same re-prepare problem, worse.
Superseded by the ForwardingPlayer approach.

---

## Diagnostic playbook

The on-device log is the source of truth. Pull and slice it:

```bash
# Pull current + rotated backup, oldest first
adb pull /sdcard/Android/data/com.radiostream/files/madradio.log   /tmp/cur.log
adb pull /sdcard/Android/data/com.radiostream/files/madradio.log.1 /tmp/bak.log
cat /tmp/bak.log /tmp/cur.log > /tmp/all.log      # chronological

# Find session boundaries + focus events
grep -nE "onCreate — focus|onDestroy|AUDIO_FOCUS_LOSS|CONTROLLER CMD" /tmp/all.log
```

**Is a song change causing a pause?** (regression check for Fixed §A)
A clean build shows a `Parsed Icy` line followed by **no** `onPlaybackStateChanged`.
If you see `Parsed Icy` then `IDLE`/`BUFFERING` within ~1 s, metadata is touching the
player again.

**What resets the player in the car?** (issue #1)
Around each `onPlaybackStateChanged: IDLE`, look at the preceding lines for:
- `CONTROLLER CMD: stop` / `pause` / `setMediaItems(...)` → an external controller did it.
- nothing but a prior `READY` → still a mystery; widen the window.

**Is recovery healthy?** (issue #2, Fixed §B)
- `Recovery attempt N … reconnecting immediately` then `READY` that sticks = good.
- Repeated `IDLE persists; recovering` with escalating attempts = a real outage; check
  it converges and that `Not recovering: controller stop/pause …` appears when another
  app is active (proves we're not fighting for focus).

**Key log strings to grep:**
| String | Meaning |
|---|---|
| `Parsed Icy:` | a real song change happened |
| `CONTROLLER CMD:` | a controller (Auto/Assistant/UI) issued a transport command |
| `CMD REQUEST: STOP from <pkg>` | **which** controller issued a command (attributes the mystery stops) |
| `IDLE persists; recovering` | confirmed stream death → reconnect |
| `Not recovering: controller stop/pause` | focus-fight guard fired (good) |
| `Playback stable; resetting recovery counter` | 12 s of clean playback |
| `StreamUrlResolver: resolved … -> …` | a fresh token was minted |
| `onPlayWhenReadyChanged: false reason=AUDIO_FOCUS_LOSS` | another app took focus |

**Confirm the stream itself is healthy** (rules out server/network):
```bash
curl -sL --max-time 80 -A "WinampMPEG/5.0" -H "Icy-MetaData: 1" \
  "https://stream.surfernetwork.com/cc6a319f460vv" -o /dev/null -w "%{http_code}\n"
# Should stream continuously for the full 80 s (it survives past the 60 s token expiry).
```
