# MadRadio — Known Issues & Diagnostic Playbook

Status as of the latest build (the one with `CONTROLLER CMD` instrumentation +
external-stop recovery suppression). See `ARCHITECTURE.md` for how the pieces fit.

Severity: 🔴 breaks playback / car audio · 🟠 degraded · 🟡 minor / cleanup

---

## Open issues

### 🔴 1. Android Auto sends `stop()` — the IDLE-storm root cause (CONFIRMED)
**Symptom:** In a car with Android Auto, playback gets stopped — often in bursts of
rapid `stop`s 0–6 s after each play attempt, so playback can't establish. Does **not**
happen without Android Auto (fine in the 2018 Transit van; storms in the 2024 Escape).

**Confirmed cause (06-02 log):** A **controller sends `CONTROLLER CMD: stop`** ~6 s
after `READY`, and again on every recovery attempt — 52 stops in one day. The silent
`STATE_IDLE` (no `onPlayerError`) was always an external `stop()`, never a stream
failure.

**Timing nuance:** stop-after-READY ranges 0 s … 1106 s. Long ones (minutes) are
normal end-of-drive/pause. The **bug is the 0–6 s bursts** where Auto immediately
re-stops every play (e.g. 07:59–08:00 on 06-02).

**Still open:** *which* controller sends it — Android Auto (`gearhead`) or Google
Assistant / the Google app (`googlequicksearchbox`), both of which connect. The latest
build adds `onPlayerCommandRequest` logging (`CMD REQUEST: STOP from <package>`) to
attribute it on the next drive.

**Status:** Root cause confirmed (external `stop`); culprit controller pending one more
Auto drive. The focus-fight is already neutralized (recovery suppressed after a stop —
see #2), so it should no longer wedge car audio.

**Next step / candidate fixes once attributed:**
- If `googlequicksearchbox` → likely Assistant media governance; check Assistant /
  "Hey Google while driving" settings, and whether the session advertises commands it
  shouldn't.
- If `gearhead` → session-validity issue; compare `onAddMediaItems` /
  `onPlaybackResumption` / browse-tree mediaIds against the UAMP reference (Auto can
  reject playback whose item doesn't match what it browsed).
- `onPlayerCommandRequest` can also *deny* a spurious `STOP` (return non-success), but
  only after we're sure it's spurious — blanket-denying breaks the user's own stop.

---

### 🔴 2. Audio-focus deadlock when switching apps in the car
**Symptom:** While MadRadio was active over Android Auto, pressing play in another
media app (Plexamp) lost MadRadio's audio but Plexamp didn't come through either —
the vehicle audio wedged and needed a power-button reset; neither app would recover.

**Root cause:** Tied to #1. During the IDLE-storm, recovery kept calling `play()`,
which re-grabs audio focus. Switching to Plexamp put two apps in a focus tug-of-war.

**Mitigation (in latest build):** `triggerRecovery()` now backs off for
`EXTERNAL_STOP_SUPPRESS_MS = 6 s` after any controller `stop`/`pause`/`clearMediaItems`,
so we stop fighting for focus. Worst case becomes "press play once to resume" (which
matches the milder afternoon-drive behavior), not a wedged car.

**Status:** Mitigated, pending confirmation on the next drive. Full fix depends on #1.

---

### 🟠 3. Silent `STATE_IDLE` with no error (root cause of #1/#2)
**Symptom:** The player reaches `IDLE` without any `onPlayerError`. The stream itself
is healthy (proven — 80 s continuous `curl`, survives past token expiry), so this is
**client-side**, not the network.

**Status:** This is the same underlying mystery as #1. The command instrumentation is
the tool to resolve it. Until then, the recovery machinery compensates.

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

### 🟡 6. Single-station hard-coding
The service assumes WEQX throughout. Multi-station ("flesh out the app") is blocked on
the `Station`-strategy refactor noted above.

### 🟡 7. Dead code
`service/WeqxScraper.kt` and `service/MetadataParser.kt` have **zero references**
(legacy from the old web-scraping / polling design). Safe to delete; kept only so the
git history / `summary.txt` references resolve. Deleting them reduces confusion about
how metadata actually works (it's in-stream ICY now).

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

### ✅ D. Per-station title formats (2026-10-11)
`data/IcyTitleParser` (unit-tested with real captured titles) replaces the hard-coded
"Artist - Track" split: KUTX is `Track - Artist`, The Current is `Track-Artist`;
KUTX's every-30 s "You are Listening to …" and "The Current-" IDs are ignored as filler
(previously they blanked the art and cancelled every KUTX scrobble); WTMD/WXPN show
names are shown but not scrobbled. Linux `app.py` still has the old split.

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
