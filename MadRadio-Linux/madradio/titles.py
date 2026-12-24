"""
ICY StreamTitle -> song / show / break / filler. Stations don't agree on a format, so
per-station quirks are keyed by a substring of the stream URL host (mirrors
support.py). Port of the Android app's IcyTitleParser. Observed formats (2026-10-11):
  - most stations:     "Artist - Track"
  - KUTX:              "Track - Artist", interleaved every ~30 s with "You are Listening to <show>"
  - The Current:       "Track-Artist" (no spaces), plus "The Current-" station IDs
  - WTMD / WXPN shows: "with <Host> - <Show>", "|<Show>| - <Episode>"
  - KEXP between songs: "<Host> - The Midday Show"
"""

import re
from typing import NamedTuple
from urllib.parse import urlparse

SONG, SHOW, BREAK, FILLER = "song", "show", "break", "filler"

TITLE_ARTIST = "title_artist"
ARTIST_TITLE = "artist_title"

# (host substring, order, bare "-" separator allowed)
_BY_STREAM_HOST = [
    ("kut.org", TITLE_ARTIST, False),        # KUTX
    ("kutx", TITLE_ARTIST, False),
    ("publicradio", TITLE_ARTIST, True),     # The Current
]

# Repeats mid-song; must not replace the song on screen (or reset its scrobble).
_FILLER_PHRASES = ("you are listening to", "you're listening to")
_BREAK_PHRASES = ("will continue after", "after this break", "commercial break")
_PROMO_DOMAIN = re.compile(r"\b[a-z0-9-]+\.(org|com|net|fm|radio|live)\b")

# Only applied to KEXP, so a real song called "The Morning Show" elsewhere is safe.
_KEXP_SHOW = re.compile(r"the (early|morning|midday|afternoon|drive time|evening|night) show")


class Parsed(NamedTuple):
    kind: str
    artist: str = ""
    track: str = ""


def _looks_like_promo(lower):
    return (
        "http://" in lower or "https://" in lower or "www." in lower
        or bool(_PROMO_DOMAIN.search(lower))
    )


def _format_for(stream_url):
    host = (urlparse(stream_url or "").hostname or "").lower()
    for sub, order, bare_dash in _BY_STREAM_HOST:
        if sub in host:
            return order, bare_dash
    return ARTIST_TITLE, False


def parse(raw, stream_url, station_name):
    # Some stations pad with a trailing separator ("A - B - ", "The Current-").
    t = (raw or "").strip().rstrip("- ")
    lower = t.lower()
    if not t or lower == (station_name or "").strip().lower():
        return Parsed(FILLER)
    if lower.startswith(_FILLER_PHRASES):
        return Parsed(FILLER)
    if any(p in lower for p in _BREAK_PHRASES) or _looks_like_promo(lower):
        return Parsed(BREAK)

    order, bare_dash = _format_for(stream_url)
    if " - " in t:
        first, second = t.split(" - ", 1)
    elif bare_dash and "-" in t:
        first, _, second = t.rpartition("-")
    else:
        return Parsed(SONG, "", t)
    first, second = first.strip(), second.strip()

    # Show names, not songs: "with Paul Hartman - Detour", "|Amazon Country| - ...".
    if first.lower().startswith("with "):
        return Parsed(SHOW, first[5:].strip(), second)
    if first.startswith("|") and first.endswith("|"):
        return Parsed(SHOW, first.strip("|").strip(), second)
    if "kexp" in (stream_url or "") and _KEXP_SHOW.fullmatch(second.lower()):
        return Parsed(SHOW, first, second)
    if order == TITLE_ARTIST:
        return Parsed(SONG, second, first)
    return Parsed(SONG, first, second)
