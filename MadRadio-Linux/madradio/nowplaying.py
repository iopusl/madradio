"""
Now-playing event hub — a tiny synchronous pub/sub so every consumer (UI, MPRIS,
notifications, history, dynamic theming, Last.fm) subscribes to ONE place instead of
bolting calls onto the player callback.

All publishing happens on the GTK main thread (producers already deliver there, or
marshal back via GLib.idle_add). Subscribers must stay cheap and non-blocking.
"""

from dataclasses import dataclass, replace
from typing import Optional

from .stations import Station


@dataclass(frozen=True)
class NowPlaying:
    station: Optional[Station]
    artist: str
    track: str
    is_playing: bool
    art_path: Optional[str]
    raw_title: str
    # True only when this publish represents a genuinely NEW track — consumers like
    # notifications / history / scrobbling key off this so they don't fire on every
    # ICY tag, art resolution, or play/pause toggle.
    changed: bool = False
    # False for show/host names (not a song): displayed, but not scrobbled or logged.
    is_song: bool = True


class NowPlayingHub:
    def __init__(self):
        self._subs = []
        self._state = NowPlaying(
            station=None, artist="", track="", is_playing=False,
            art_path=None, raw_title="", changed=False,
        )

    @property
    def current(self) -> NowPlaying:
        return self._state

    def subscribe(self, fn):
        """Register fn(state: NowPlaying). Returns fn for convenience."""
        self._subs.append(fn)
        return fn

    def _emit(self):
        for fn in list(self._subs):
            try:
                fn(self._state)
            except Exception:
                pass  # a misbehaving subscriber must not break the others

    def publish_track(self, station, artist, track, raw="", is_song=True):
        prev = self._state
        changed = (artist, track) != (prev.artist, prev.track)
        # On a real track change, drop the old art until the new cover resolves.
        art = None if changed else prev.art_path
        self._state = NowPlaying(
            station=station, artist=artist, track=track,
            is_playing=prev.is_playing, art_path=art, raw_title=raw, changed=changed,
            is_song=is_song,
        )
        self._emit()

    def publish_state(self, is_playing):
        if is_playing == self._state.is_playing:
            return
        self._state = replace(self._state, is_playing=is_playing, changed=False)
        self._emit()

    def publish_art(self, art_path):
        self._state = replace(self._state, art_path=art_path, changed=False)
        self._emit()
