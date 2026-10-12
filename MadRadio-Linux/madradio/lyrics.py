"""
Plain song lyrics from LRCLIB (free, no key). Ported from the Android LyricsFetcher.
Radio gives the song but not the playback position, so we only use the plain text
(stripping LRC timestamps if a result is synced-only). Returns None on a miss.
"""

import json
import re
import urllib.parse
import urllib.request

USER_AGENT = "MadRadio/1.0 ( https://github.com/iopusl/madradio )"
_TIMEOUT = 8
_TS_RE = re.compile(r"\[\d+:\d+\.\d+\]")

_cache = {}  # "artist|track" -> str | None


def fetch(artist, track):
    artist = (artist or "").strip()
    track = (track or "").strip()
    if not artist or not track:
        return None

    key = f"{artist.lower()}|{track.lower()}"
    if key in _cache:
        return _cache[key]

    try:
        result = _lookup(artist, track)
    except Exception:
        result = None
    _cache[key] = result
    return result


def _lookup(artist, track):
    qs = urllib.parse.urlencode({"track_name": track, "artist_name": artist})
    url = f"https://lrclib.net/api/search?{qs}"
    req = urllib.request.Request(url, method="GET")
    req.add_header("User-Agent", USER_AGENT)
    req.add_header("Accept", "application/json")

    with urllib.request.urlopen(req, timeout=_TIMEOUT) as resp:
        if resp.getcode() != 200:
            return None
        results = json.loads(resp.read().decode("utf-8", "replace"))

    if not isinstance(results, list) or not results:
        return None

    # Prefer a result that already has plain lyrics.
    for r in results:
        plain = (r.get("plainLyrics") or "").strip()
        if plain:
            return plain
    # Otherwise strip LRC timestamps from a synced result.
    for r in results:
        synced = (r.get("syncedLyrics") or "").strip()
        if synced:
            return _TS_RE.sub("", synced).strip()
    return None
