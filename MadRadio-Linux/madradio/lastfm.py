"""
Last.fm metadata lookups (track.getInfo / artist.getInfo) for the INFO panel — play
counts, listeners, tags, artist bio, similar artists. Needs only the API key (no auth).
Mirrors art.py/lyrics.py: stdlib urllib, in-memory cache (positive + negative), graceful
failure (returns None).

Scrobbling lives in scrobbler.py and reuses the same key + secret.
"""

import json
import re
import urllib.parse
import urllib.request

BASE = "https://ws.audioscrobbler.com/2.0/"
USER_AGENT = "MadRadio/1.0"
_TIMEOUT = 8
_HTML = re.compile(r"<[^>]+>")

_track_cache = {}
_artist_cache = {}


def _get(params):
    url = BASE + "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(
        url, headers={"User-Agent": USER_AGENT, "Accept": "application/json"}
    )
    with urllib.request.urlopen(req, timeout=_TIMEOUT) as resp:
        if resp.getcode() != 200:
            return None
        return json.loads(resp.read().decode("utf-8", "replace"))


def _clean(text):
    if not text:
        return ""
    text = _HTML.sub("", text)
    text = text.split("Read more on Last.fm")[0]
    return text.strip()


def _fmt(n):
    try:
        n = int(n)
    except (TypeError, ValueError):
        return str(n or 0)
    if n >= 1_000_000:
        return f"{n / 1_000_000:.1f}M"
    if n >= 1_000:
        return f"{n / 1_000:.0f}K"
    return str(n)


def track_info(artist, track, api_key, username=""):
    if not (artist and track and api_key):
        return None
    key = f"{artist.lower()}|{track.lower()}|{username.lower()}"
    if key in _track_cache:
        return _track_cache[key]

    params = {
        "method": "track.getInfo", "api_key": api_key, "artist": artist,
        "track": track, "format": "json", "autocorrect": "1",
    }
    if username:
        params["username"] = username

    result = None
    try:
        d = _get(params)
        if d and "track" in d:
            t = d["track"]
            upc = t.get("userplaycount") if username else None
            result = {
                "name": t.get("name", ""),
                "listeners_fmt": _fmt(t.get("listeners", "0")),
                "playcount_fmt": _fmt(t.get("playcount", "0")),
                "userplaycount": upc,
                "tags": [x["name"] for x in t.get("toptags", {}).get("tag", []) if x.get("name")][:6],
                "wiki": _clean(t.get("wiki", {}).get("summary", "")),
            }
    except Exception:
        result = None
    _track_cache[key] = result
    return result


def artist_info(artist, api_key):
    if not (artist and api_key):
        return None
    key = artist.lower()
    if key in _artist_cache:
        return _artist_cache[key]

    params = {
        "method": "artist.getInfo", "api_key": api_key, "artist": artist,
        "format": "json", "autocorrect": "1",
    }
    result = None
    try:
        d = _get(params)
        if d and "artist" in d:
            a = d["artist"]
            s = a.get("stats", {})
            result = {
                "name": a.get("name", ""),
                "listeners_fmt": _fmt(s.get("listeners", "0")),
                "playcount_fmt": _fmt(s.get("playcount", "0")),
                "similar": [x["name"] for x in a.get("similar", {}).get("artist", []) if x.get("name")][:5],
                "tags": [x["name"] for x in a.get("tags", {}).get("tag", []) if x.get("name")][:6],
                "bio": _clean(a.get("bio", {}).get("summary", "")),
            }
    except Exception:
        result = None
    _artist_cache[key] = result
    return result
