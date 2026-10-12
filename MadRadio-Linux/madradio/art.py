"""
Album-art lookup. Ported from the Android AlbumArtFetcher.

Primary: the iTunes Search API (fast, no auth, 600x600 cover). Fallback: MusicBrainz +
Cover Art Archive. Returns "" on any failure. Caches hits and misses per "artist|track".
`download` fetches the chosen URL's bytes for display.
"""

import hashlib
import json
import os
import re
import urllib.parse
import urllib.request

USER_AGENT = "MadRadio/1.0 ( https://github.com/iopusl/madradio )"
_TIMEOUT = 8
_MB_ID_RE = re.compile(r'"id":"([a-f0-9-]{36})"')

_cache = {}  # "artist|track" -> url str

_CACHE_DIR = os.path.join(
    os.environ.get("XDG_CACHE_HOME", os.path.expanduser("~/.cache")), "madradio", "art"
)


def cache_path(artist, track):
    """Local file path where this track's cover is (or would be) cached."""
    key = hashlib.sha1(f"{artist.lower()}|{track.lower()}".encode("utf-8")).hexdigest()
    return os.path.join(_CACHE_DIR, f"{key}.jpg")


_CACHE_CAP = 300  # max cached covers; oldest are evicted past this


def write_cache(artist, track, data):
    """Persist cover bytes to disk; return the path (or None on failure)."""
    if not data:
        return None
    path = cache_path(artist, track)
    try:
        os.makedirs(_CACHE_DIR, exist_ok=True)
        tmp = path + ".tmp"
        with open(tmp, "wb") as f:
            f.write(data)
        os.replace(tmp, path)
        _prune_cache()
        return path
    except Exception:
        return None


def _prune_cache():
    """Evict the oldest covers (by mtime) once the cache exceeds the cap."""
    try:
        files = [
            os.path.join(_CACHE_DIR, f) for f in os.listdir(_CACHE_DIR)
            if f.endswith(".jpg")
        ]
        if len(files) <= _CACHE_CAP:
            return
        files.sort(key=os.path.getmtime)
        for f in files[: len(files) - _CACHE_CAP]:
            try:
                os.remove(f)
            except Exception:
                pass
    except Exception:
        pass


def fetch_url(artist, track):
    artist = (artist or "").strip()
    track = (track or "").strip()
    if not artist or not track:
        return ""

    key = f"{artist.lower()}|{track.lower()}"
    if key in _cache:
        return _cache[key]

    url = ""
    try:
        url = _lookup_itunes(artist, track)
    except Exception:
        url = ""
    if not url:
        try:
            url = _lookup_musicbrainz(artist, track)
        except Exception:
            url = ""

    _cache[key] = url
    return url


def download(url):
    """Return raw image bytes for `url`, or None on failure."""
    if not url:
        return None
    try:
        req = urllib.request.Request(url, method="GET")
        req.add_header("User-Agent", USER_AGENT)
        with urllib.request.urlopen(req, timeout=_TIMEOUT) as resp:
            if resp.getcode() != 200:
                return None
            return resp.read()
    except Exception:
        return None


def _lookup_itunes(artist, track):
    term = urllib.parse.quote(f"{artist} {track}")
    url = f"https://itunes.apple.com/search?term={term}&entity=song&limit=1"
    req = urllib.request.Request(url, method="GET")
    req.add_header("User-Agent", USER_AGENT)
    req.add_header("Accept", "application/json")
    with urllib.request.urlopen(req, timeout=_TIMEOUT) as resp:
        if resp.getcode() != 200:
            return ""
        data = json.loads(resp.read().decode("utf-8", "replace"))
    results = data.get("results") or []
    if not results:
        return ""
    art100 = results[0].get("artworkUrl100", "")
    if not art100:
        return ""
    # iTunes lets you request a larger size by swapping the dimensions in the path.
    return art100.replace("100x100bb", "600x600bb")


def _lookup_musicbrainz(artist, track):
    query = (
        "recording:" + urllib.parse.quote(track)
        + "%20AND%20artist:" + urllib.parse.quote(artist)
    )
    url = f"https://musicbrainz.org/ws/2/recording/?query={query}&fmt=json&limit=5"
    req = urllib.request.Request(url, method="GET")
    req.add_header("User-Agent", USER_AGENT)
    req.add_header("Accept", "application/json")
    with urllib.request.urlopen(req, timeout=_TIMEOUT) as resp:
        if resp.getcode() != 200:
            return ""
        body = resp.read().decode("utf-8", "replace")

    idx = body.find('"releases"')
    if idx < 0:
        return ""
    m = _MB_ID_RE.search(body, idx)
    if not m:
        return ""
    return f"https://coverartarchive.org/release/{m.group(1)}/front-500"
