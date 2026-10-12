# MadRadio - Android Radio Streaming App

A fully-featured Android radio streaming app with Android Auto support, recording capabilities, and live metadata display.

## Documentation

- **[ARCHITECTURE.md](ARCHITECTURE.md)** — how the app actually works today (components, metadata pipeline, stream URL resolution, recovery state machine, Android Auto). Start here; it supersedes the older `summary.txt`.
- **[KNOWN_ISSUES.md](KNOWN_ISSUES.md)** — open/fixed issues and the on-device log diagnostic playbook.

## Features

✅ **Custom Stream URLs** - Add any radio stream by pasting its URL
✅ **Stream Recording** - Record live streams to your device
✅ **Live Metadata** - Shows artist and song info from Icecast/Shoutcast streams
✅ **Android Auto Compatible** - Full integration with Android Auto for safe driving
✅ **Persistent Playback** - Continues playing in background with notification controls
✅ **Station Management** - Save, organize, and delete your favorite stations

## Requirements

- Android Studio Hedgehog (2023.1.1) or later
- Android SDK 34
- Minimum Android version: 6.0 (API 23)
- Target Android version: 14 (API 34)

## Build Instructions

### 1. Install Android Studio

Download from: https://developer.android.com/studio

### 2. Open Project

1. Launch Android Studio
2. Click "Open an Existing Project"
3. Navigate to the `RadioStreamApp` folder
4. Click "OK"

### 3. Sync Gradle

Android Studio will automatically start syncing Gradle files. If not:
- Click "File" → "Sync Project with Gradle Files"

### 4. Add Launcher Icon (Optional but Recommended)

Since we don't have a custom launcher icon yet, you can:

**Option A - Use Android Studio's Asset Studio:**
1. Right-click on `app/src/main/res`
2. Select "New" → "Image Asset"
3. Choose "Launcher Icons (Adaptive and Legacy)"
4. Select an icon or create your own
5. Click "Next" and "Finish"

**Option B - Use Default Icon:**
The app will use the default Android icon if you skip this step.

### 5. Build the APK

**Debug Build (for testing):**
1. Click "Build" → "Build Bundle(s) / APK(s)" → "Build APK(s)"
2. Wait for the build to complete
3. Click "locate" in the notification to find your APK
4. APK location: `app/build/outputs/apk/debug/app-debug.apk`

**Release Build (for distribution):**
1. Click "Build" → "Generate Signed Bundle / APK"
2. Select "APK" and click "Next"
3. Create a new keystore or use existing one
4. Fill in the keystore details
5. Click "Next" and "Finish"

### 6. Install on Device

**Via USB:**
1. Enable Developer Options on your Android device
2. Enable USB Debugging
3. Connect your device via USB
4. Click "Run" → "Run 'app'" in Android Studio
5. Select your device

**Via APK File:**
1. Transfer the APK to your device
2. Open the APK file on your device
3. Allow installation from unknown sources if prompted
4. Install the app

## Usage

### Adding a Radio Station

1. Open the app
2. Tap "Add Radio Station"
3. Enter the station name (e.g., "102.7 WEQX")
4. Paste the stream URL (e.g., `http://stream-01.surfernetwork.com:8000/WEQX`)
5. Tap "Add"

### Playing a Station

1. Tap the play button next to any station in your list
2. The stream will start playing
3. Metadata (artist/song) will appear in the "Now Playing" section
4. Use the Play/Pause button to control playback

### Recording a Stream

1. Start playing a station
2. Tap the "Record" button
3. Recording will save to your device's app folder
4. Tap "Stop Recording" when done
5. Find recordings in: Internal Storage → Android → data → com.radiostream → files

### Using with Android Auto

1. Connect your phone to Android Auto (wired or wireless)
2. Open the Radio Stream app on your car's display
3. Browse and play your saved stations
4. Metadata will display on the car screen

## Supported Stream Formats

- **Icecast** (HTTP)
- **Shoutcast** (v1 and v2)
- **HLS** (.m3u8 streams)
- **Direct MP3/AAC streams**

## Common Stream URL Formats

```
http://server.com:8000/stream
http://server.com/station.mp3
http://server.com:8000/station
https://server.com/live/stream.m3u8
```

## Troubleshooting

### No Metadata Showing

- Some streams don't broadcast metadata
- Ensure the stream URL is correct
- Try accessing the stream in a web browser first
- Check if metadata works in the station's official app

### Stream Won't Play

- Verify the stream URL is active
- Check your internet connection
- Some streams may require HTTPS
- Try the stream in VLC media player to verify it works

### Android Auto Not Working

- Ensure Android Auto app is installed and updated
- Check that the app has all required permissions
- Reconnect your phone to the car
- Restart both the app and Android Auto

### Recording Not Working

- Grant storage permissions when prompted
- Ensure you have enough free storage space
- Some streams may not support recording
- Check Android settings → Apps → Radio Stream → Permissions

## Permissions Explained

- **INTERNET** - Required to stream radio
- **FOREGROUND_SERVICE** - Keeps playback running in background
- **WAKE_LOCK** - Prevents phone from sleeping during playback
- **WRITE_EXTERNAL_STORAGE** - Saves recordings to device
- **READ_MEDIA_AUDIO** - Access audio files for playback

## File Structure

```
RadioStreamApp/
├── app/
│   ├── src/
│   │   └── main/
│   │       ├── java/com/radiostream/
│   │       │   ├── MainActivity.kt           # Main UI
│   │       │   ├── adapter/
│   │       │   │   └── RadioStationAdapter.kt # Station list
│   │       │   ├── data/
│   │       │   │   ├── RadioStation.kt        # Data model
│   │       │   │   ├── RadioStationDao.kt     # Database queries
│   │       │   │   └── RadioDatabase.kt       # Database setup
│   │       │   └── service/
│   │       │       ├── RadioPlaybackService.kt # Media playback
│   │       │       └── MetadataParser.kt       # Stream metadata
│   │       ├── res/
│   │       │   ├── layout/                    # UI layouts
│   │       │   ├── values/                    # Strings & styles
│   │       │   ├── drawable/                  # Icons
│   │       │   └── xml/                       # Android Auto config
│   │       └── AndroidManifest.xml
│   └── build.gradle
└── build.gradle
```

## Technology Stack

- **Kotlin** - Primary programming language
- **Media3 (ExoPlayer)** - Audio streaming engine
- **Room Database** - Local station storage
- **Coroutines** - Asynchronous operations
- **OkHttp** - Metadata fetching
- **Android Auto MediaSessionService** - Car integration

## Customization

### Change App Name

Edit `app/src/main/res/values/strings.xml`:
```xml
<string name="app_name">Your App Name</string>
```

### Change Package Name

1. In Android Studio, right-click the package folder
2. Select "Refactor" → "Rename"
3. Update the package name
4. Update `namespace` in `app/build.gradle`
5. Update `package` in `AndroidManifest.xml`

### Add More Features

The code is modular and well-commented. You can easily extend:
- Add favorites/playlist support
- Implement sleep timer
- Add equalizer
- Stream quality selection
- Import/export station lists

## Known Limitations

- Recording quality depends on stream quality
- Some DRM-protected streams won't work
- Metadata updates every 10 seconds (configurable)
- Android Auto requires physical connection or wireless Android Auto support

## Example Stations to Try

Add these to test the app:

**102.7 WEQX (Vermont)**
- URL: `http://stream-01.surfernetwork.com:8000/WEQX`

**KEXP Seattle**
- URL: `http://live-mp3-128.kexp.org/kexp128.mp3`

**Radio Paradise**
- URL: `http://stream.radioparadise.com/aac-320`

**SomaFM Groove Salad**
- URL: `http://ice1.somafm.com/groovesalad-128-mp3`

## Support

For issues or questions:
1. Check the Troubleshooting section above
2. Verify stream URL works in VLC or browser
3. Check Android system logs (Logcat) for errors

## License

This is a demonstration project. Feel free to modify and use as needed.

## Credits

Built using:
- AndroidX Media3 (ExoPlayer)
- Material Design Components
- Kotlin Coroutines
- Room Persistence Library

---

**Enjoy your radio streaming! 📻🎵**
