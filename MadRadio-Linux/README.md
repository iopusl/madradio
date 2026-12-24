# MadRadio (Linux)

A desktop GTK port of the Android **MadRadio** app — streams **WEQX 102.7** and a
curated set of AAA/alternative stations, with ICY now-playing metadata, album art,
lyrics, and stream recording.

Built with **Python 3 + GTK 3 + GStreamer** and packaged as a `.deb` for Debian/Ubuntu/
Linux Mint.

## Features
- **Streaming** via GStreamer `playbin` (handles Icecast/Shoutcast, follows the WEQX
  surfernetwork token redirect).
- **Now-playing** from ICY `StreamTitle` (parsed into Artist / Track).
- **Album art** via the iTunes Search API (MusicBrainz / Cover Art Archive fallback).
- **Lyrics** via LRCLIB (plain text).
- **Recording** to `~/Music/MadRadio` — one continuous file per session.
- **Stations** — WEQX pinned, eight presets seeded on first run, plus add/remove your
  own. Config lives in `~/.config/madradio/config.json`.

## Build the .deb
```sh
./build_deb.sh
```
Produces `build/madradio_<version>_all.deb`.

## Install
```sh
sudo apt install ./build/madradio_<version>_all.deb
```
`apt` pulls the GStreamer/GTK dependencies automatically. Then launch **MadRadio** from
the menu, or run `madradio` from a terminal.

## Run from source (no packaging)
```sh
python3 -m madradio
```
Requires: `python3-gi gir1.2-gtk-3.0 gir1.2-gstreamer-1.0 gir1.2-gst-plugins-base-1.0
gir1.2-gdkpixbuf-2.0 gstreamer1.0-plugins-{base,good,bad} gstreamer1.0-libav
gstreamer1.0-pulseaudio`.

## Relationship to the Android app
The station list, URL resolver, iTunes art logic, LRCLIB lyrics, and the ICY-aware
recorder are direct ports of the Android sources, so the two stay behavior-compatible.
Alarms are intentionally omitted from the desktop build.
