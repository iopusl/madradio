# MadRadio

A radio player for independent and listener-supported stations — **Android** (with
Android Auto), **Linux** (GTK) and **Kodi** (including LibreELEC). Built around WEQX 102.7, with a preset set of
AAA / alternative stations: KEXP, The Current, WXPN, WFUV, WTMD, KCRW Eclectic24,
KUTX and Radio Paradise.

Homepage: <https://iopusl.github.io/madradio/>

## Features
- Live now-playing from the stream (per-station title formats handled), album art
  (iTunes, MusicBrainz fallback), lyrics (LRCLIB), Last.fm scrobbling
- Android Auto, lock screen and Bluetooth metadata; resumes the last station
- Wake-to-radio alarms (Android) with fade-in and snooze
- Recording — the stream to one continuous file
- Add any Icecast/Shoutcast stream URL

## Built to support the stations
These stations are mostly small, independent or listener-funded, so MadRadio plays
their streams untouched — no ad skipping, muting or stripping — and puts a
**Donate / Visit** button for each station and a **Buy on Bandcamp** link for the
current song one tap away. If you listen through MadRadio, please support the
stations you listen to.

MadRadio is an independent project and is not affiliated with or endorsed by any of
the stations listed.

## Layout
| Folder | What |
|---|---|
| [`MadRadio-Project/`](MadRadio-Project/) | Android app (Kotlin, Media3). See its [ARCHITECTURE.md](MadRadio-Project/ARCHITECTURE.md) and [KNOWN_ISSUES.md](MadRadio-Project/KNOWN_ISSUES.md). |
| [`MadRadio-Linux/`](MadRadio-Linux/) | Linux desktop app (Python, GTK 3, GStreamer), packaged as a `.deb`. See its [README](MadRadio-Linux/README.md). |
| [`MadRadio-Kodi/`](MadRadio-Kodi/) | Kodi 21 music add-on (Python), packaged as a `.zip`. See its [README](MadRadio-Kodi/README.md). |
| `index.html` | The GitHub Pages homepage. |

## Building
**Android** — needs JDK 17 and Android SDK 36:
```sh
cd MadRadio-Project
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest
```
`gradle.properties` pins `org.gradle.java.home` to a Debian/Ubuntu JDK 17 path; change
or remove it for your machine. Create `local.properties` with `sdk.dir=<your SDK path>`.

**Linux** (Debian / Ubuntu / Mint):
```sh
cd MadRadio-Linux
./build_deb.sh
sudo apt install ./build/madradio_*_all.deb
```

**Kodi** — `MadRadio-Kodi/build_zip.sh`, then *Install from zip file* in Kodi.

**Last.fm** — scrobbling uses your own Last.fm API key and secret, entered in the app's
settings (get one at <https://www.last.fm/api/account/create>).

## License
[MIT](LICENSE)
