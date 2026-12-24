# Test Radio Stations

Use these verified working streams to test your app:

## Your Station - WEQX
**Name:** 102.7 WEQX
**URL:** http://stream-01.surfernetwork.com:8000/WEQX
**Format:** Icecast/MP3
**Metadata:** Yes ✅
**Location:** Manchester, Vermont

## Other Tested Stations

### KEXP 90.3 FM (Seattle)
**URL:** https://kexp.streamguys1.com/kexp160.aac
**Format:** AAC 160kbps
**Metadata:** Yes ✅

### Radio Paradise
**URL:** http://stream.radioparadise.com/aac-320
**Format:** AAC 320kbps
**Metadata:** Yes ✅

### SomaFM - Groove Salad
**URL:** http://ice1.somafm.com/groovesalad-128-mp3
**Format:** MP3 128kbps
**Metadata:** Yes ✅

### WFMU (Jersey City)
**URL:** http://stream0.wfmu.org/freeform-128k
**Format:** MP3 128kbps
**Metadata:** Yes ✅

### NPR Live
**URL:** http://npr-ice.streamguys1.com/live.mp3
**Format:** MP3
**Metadata:** Limited

## Stream URL Formats Explained

**Standard Icecast:**
```
http://server.com:8000/mountpoint
```
Example: http://stream-01.surfernetwork.com:8000/WEQX

**Direct MP3:**
```
http://server.com/stream.mp3
```
Example: https://current.stream.publicradio.org/current.mp3

**AAC Streams:**
```
http://server.com/stream.aac
```
Example: http://stream.radioparadise.com/aac-320

**HLS Streams (M3U8):**
```
http://server.com/stream.m3u8
```
These are playlist files that point to segmented streams

## Testing Checklist

After adding a station, verify:
- [ ] Stream plays without buffering
- [ ] Metadata appears within 10-15 seconds
- [ ] Play/pause works correctly
- [ ] Stream continues when screen is off
- [ ] Notification shows correct info
- [ ] Android Auto shows the station
- [ ] Recording captures audio

## Troubleshooting Stream Issues

**Stream plays but no metadata:**
- Stream may not broadcast metadata
- Check if station's official app shows metadata
- Wait 15-30 seconds for first update

**Buffering/stuttering:**
- Check internet connection speed
- Try lower bitrate version (64kbps instead of 320kbps)
- Some streams work better on WiFi

**"Unable to connect":**
- URL may be incorrect
- Stream may be temporarily offline
- Try accessing in web browser first
- Some streams require HTTPS

**Works in browser but not in app:**
- May require authentication (not supported yet)
- May use non-standard streaming protocol
- May have geographic restrictions

## Finding More Streams

**Radio Directory Sites:**
1. https://www.radio-browser.info - Open database of stations
2. https://onlineradiobox.com - Worldwide stations
3. https://www.listenlive.co - US/Canada stations
4. https://www.internet-radio.com - International stations

**How to Extract URLs:**
1. Find station's "Listen Live" page
2. Right-click → Inspect Element (F12)
3. Go to Network tab
4. Click play on the station
5. Look for requests to audio files or streaming servers
6. Copy the URL

**Station Websites:**
Many independent stations publish their stream URLs:
- Look for "Technical Info" or "Players" page
- Check their mobile app support page
- Email the station directly - they're usually happy to share!

---

**Pro Tip:** WEQX's URL format is common for stations using Surfernetwork:
`http://stream-01.surfernetwork.com:8000/[CALLSIGN]`

You might find other Surfernetwork stations with similar URLs!
