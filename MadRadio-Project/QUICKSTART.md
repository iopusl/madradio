# Quick Start Guide - MadRadio

## 🚀 Fast Setup (5 Minutes)

### Step 1: Install Android Studio
Download from: https://developer.android.com/studio
(Takes ~10 minutes to install)

### Step 2: Open the Project
1. Launch Android Studio
2. Click "Open"
3. Select the `RadioStreamApp` folder
4. Wait for Gradle sync (first time takes 2-5 minutes)

### Step 3: Connect Your Phone
1. On your Android phone:
   - Go to Settings → About Phone
   - Tap "Build Number" 7 times (enables Developer Mode)
   - Go to Settings → Developer Options
   - Enable "USB Debugging"
2. Connect phone via USB cable
3. Approve the debugging prompt on your phone

### Step 4: Run the App
1. In Android Studio, click the green "Run" button (▶️)
2. Select your device
3. Wait for build and install (first build takes 3-5 minutes)
4. App will launch automatically!

### Step 5: Add Your First Station
1. Tap "Add Radio Station"
2. Name: `WEQX`
3. URL: `http://stream-01.surfernetwork.com:8000/WEQX`
4. Tap "Add"
5. Tap the play button ▶️
6. Enjoy! 🎵

## 📱 For Android Auto Testing

### If You Have a Car with Android Auto:
1. Install the app on your phone
2. Connect phone to your car (USB or wireless)
3. Open Android Auto on car display
4. Find "MadRadio" in the media apps
5. Play your stations!

### If You Don't Have Android Auto:
You can test using the Android Auto emulator:
1. Install "Android Auto" app from Play Store
2. Open Android Auto app on your phone
3. Tap the hamburger menu (☰)
4. Tap "Settings" → "Version" 10 times (enables developer mode)
5. Go back to Settings → "Developer settings"
6. Enable "Unknown sources"
7. Your app will appear in Android Auto!

## 🎯 Finding Stream URLs

### Method 1: Browser Developer Tools
1. Go to the radio station's website
2. Click their "Listen Live" button
3. Press F12 (open Dev Tools)
4. Click "Network" tab
5. Look for requests to URLs containing `.mp3`, `.aac`, or stream servers
6. Copy that URL

### Method 2: Use Radio Directories
Visit these sites and look for "Direct Stream" or "M3U" links:
- https://www.radio-browser.info
- https://onlineradiobox.com
- https://www.radio.net

### Method 3: Common Patterns
Most stations use these formats:
```
http://[server]:8000/[station]
http://[server]/live.mp3
http://[server]:8000/stream
```

## 🔧 Common First-Time Issues

**"Gradle sync failed"**
- Make sure you have internet connection
- Click "File" → "Invalidate Caches" → Restart

**"SDK not found"**
- In Android Studio, go to Tools → SDK Manager
- Install Android SDK 36

**"App won't install on phone"**
- Make sure USB Debugging is enabled
- Try a different USB cable
- Unlock your phone screen

**"No metadata showing"**
- Some streams don't provide metadata
- Wait 10 seconds for first metadata update
- Try a different stream to test

## 💡 Pro Tips

1. **Test streams first**: Before adding, paste the URL in VLC or your browser to verify it works

2. **WEQX specifically**: The URL you found works perfectly:
   `http://stream-01.surfernetwork.com:8000/WEQX`

3. **For best Android Auto experience**: 
   - Add 5-10 stations
   - Give them short, clear names
   - Avoid special characters in names

4. **Recording**: 
   - Recordings save to: Phone Storage → Android → data → com.radiostream → files
   - Each recording is a separate MP3 file

## 📞 Need Help?

**App won't build?**
- Check README.md for detailed troubleshooting
- Verify Android Studio version is 2023.1.1 or newer
- Make sure Java 17 is installed

**Stream won't play?**
- Test the URL in VLC media player first
- Check if URL needs `https://` instead of `http://`
- Some streams require specific headers (not yet supported)

**No sound in car?**
- Check car volume
- Make sure car audio source is set to Android Auto
- Restart Android Auto connection

## 🎉 You're Done!

That's it! You now have a fully functional radio streaming app with:
- ✅ Custom stream URLs
- ✅ Android Auto support  
- ✅ Live metadata
- ✅ Recording capability
- ✅ Background playback

Enjoy your ad-free WEQX streaming! 📻
