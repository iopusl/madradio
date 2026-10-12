"""
Last.fm scrobbling. Reuses the same API key + secret as the metadata panel, plus a
per-user session key obtained via the desktop auth flow (auth.getToken → browser →
auth.getSession). Subscribes to the now-playing hub: sends `track.updateNowPlaying` on
each new song and scrobbles it after ~30s of play (Last.fm's threshold), cancelling if
the song changes first.

Signed calls follow Last.fm's api_sig scheme (MD5 of sorted params + secret).
"""

import hashlib
import json
import threading
import time
import urllib.parse
import urllib.request

import gi

gi.require_version("Gtk", "3.0")
from gi.repository import GLib  # noqa: E402

ROOT = "https://ws.audioscrobbler.com/2.0/"
USER_AGENT = "MadRadio/1.0"
SCROBBLE_AFTER_S = 30


def _sig(params, secret):
    raw = "".join(f"{k}{params[k]}" for k in sorted(params)) + secret
    return hashlib.md5(raw.encode("utf-8")).hexdigest()


def _get(params):
    url = ROOT + "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=10) as r:
        return json.loads(r.read().decode("utf-8", "replace"))


def _post(params):
    data = urllib.parse.urlencode(params).encode("utf-8")
    req = urllib.request.Request(ROOT, data=data, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=10) as r:
        return json.loads(r.read().decode("utf-8", "replace"))


def _bg(fn):
    threading.Thread(target=fn, daemon=True).start()


# ---- auth flow ----

def get_token(api_key):
    try:
        return _get({"method": "auth.getToken", "api_key": api_key, "format": "json"}).get("token")
    except Exception:
        return None


def auth_url(api_key, token):
    return f"https://www.last.fm/api/auth/?api_key={api_key}&token={token}"


def get_session(api_key, secret, token):
    """Exchange an authorized token for a (session_key, username). Returns (None, None) on failure."""
    params = {"method": "auth.getSession", "api_key": api_key, "token": token}
    params["api_sig"] = _sig(params, secret)
    params["format"] = "json"
    try:
        sess = _get(params).get("session", {})
        return sess.get("key"), sess.get("name")
    except Exception:
        return None, None


# ---- scrobbling calls ----

def update_now_playing(api_key, secret, sk, artist, track):
    params = {"method": "track.updateNowPlaying", "api_key": api_key, "sk": sk,
              "artist": artist, "track": track}
    params["api_sig"] = _sig(params, secret)
    params["format"] = "json"
    try:
        _post(params)
    except Exception:
        pass


def scrobble(api_key, secret, sk, artist, track, timestamp):
    params = {"method": "track.scrobble", "api_key": api_key, "sk": sk,
              "artist": artist, "track": track, "timestamp": str(timestamp)}
    params["api_sig"] = _sig(params, secret)
    params["format"] = "json"
    try:
        _post(params)
        return True
    except Exception:
        return False


class Scrobbler:
    def __init__(self, config, hub):
        self.config = config
        self._source = None
        hub.subscribe(self._on_now_playing)

    def _ready(self):
        c = self.config
        return bool(c.scrobble_enabled and c.lastfm_session_key
                    and c.lastfm_api_key and c.lastfm_api_secret)

    def _on_now_playing(self, state):
        if not state.changed:
            return
        if self._source:
            GLib.source_remove(self._source)
            self._source = None
        if not (self._ready() and state.is_song and state.artist and state.track):
            return

        ak = self.config.lastfm_api_key
        sec = self.config.lastfm_api_secret
        sk = self.config.lastfm_session_key
        artist, track = state.artist, state.track
        started = int(time.time())

        _bg(lambda: update_now_playing(ak, sec, sk, artist, track))

        def do_scrobble():
            _bg(lambda: scrobble(ak, sec, sk, artist, track, started))
            self._source = None
            return False

        self._source = GLib.timeout_add_seconds(SCROBBLE_AFTER_S, do_scrobble)
