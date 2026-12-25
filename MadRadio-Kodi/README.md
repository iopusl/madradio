# MadRadio (Kodi)

A Kodi music add-on for **WEQX 102.7** and the other MadRadio stations. It is plain
Python, so the same zip runs on any device with **Kodi 21** (LibreELEC on a Raspberry Pi 4
or 5, for example).

## Features
- The MadRadio stations, plus any stream address you add
- Current song, artist and album cover on Kodi's own now-playing screen, using the same
  per-station title rules as the Linux app
- Lyrics, favorite songs and a list of recently played songs
- Reconnects by itself after a dropped stream (not if you stopped or paused it)
- "Support this station" in each station's context menu

Not included: recording, Last.fm scrobbling and alarms.

## Build
```sh
./build_zip.sh      # build/plugin.audio.madradio-<version>.zip
python3 -m unittest discover -s tests
```
The version is in `plugin.audio.madradio/addon.xml`. Raise it for every release, or Kodi
won't see an update. The stations, title rules, stream resolver, cover and lyrics code are
copied from `../MadRadio-Linux` at build time: edit them there.

## Install
1. Copy the zip to the Kodi device (on LibreELEC, the `Downloads` network folder).
2. In Kodi: **Settings → Add-ons → Install from zip file → Home folder → downloads**, and
   pick the zip. Kodi asks you to allow **Unknown sources** the first time.
3. Open it from **Music → Music add-ons**, or **Add-ons → Music add-ons**.

## How it works
- `default.py` / `mrkodi/menu.py`: the lists and dialogs. Each choice is a short-lived process.
- `service.py` / `mrkodi/service.py`: runs in the background. Kodi writes each raw stream title
  into its now-playing tag; the service replaces it with the cleaned-up song and cover.
- They share state through properties on Kodi's home window (`madradio.station`, `.url`,
  `.artist`, `.track`).

Kodi connects to a stream several times before playing it, so stations with slow servers
(KEXP, The Current) can take about ten seconds to start.
