"""
Turns the tag Kodi made from a stream title into what should be on screen. No Kodi
imports, so it can be tested on its own.
"""

from typing import NamedTuple

from madradio import titles


class Shown(NamedTuple):
    artist: str
    track: str
    is_song: bool = False


def raw_title(artist, title):
    """Undo Kodi's own split of "A - B", so our per-station rules see the original."""
    return f"{artist} - {title}" if artist else title


def next_shown(artist, title, station, current):
    """What to show for a new tag. `current` is what is showing now (or None)."""
    parsed = titles.parse(raw_title(artist, title), station.stream_url, station.name)
    if parsed.kind == titles.FILLER:
        return current or Shown("", station.name)
    if parsed.kind == titles.BREAK:
        return Shown("", "On a break")
    is_song = parsed.kind == titles.SONG and bool(parsed.artist and parsed.track)
    return Shown(parsed.artist, parsed.track, is_song)
