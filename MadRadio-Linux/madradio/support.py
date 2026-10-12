"""
Per-station "support the station" links — Donate for the listener-funded nonprofits,
Visit for commercial WEQX. Keyed by a substring of the stream URL host (mirrors the
Android StationLogos pattern). Returns None for unknown / user-added stations — we don't
guess a donate page for a CDN host.

This is the app being a good citizen: the stations do the work, so route listeners to
*their* support pages. All URLs verified.
"""

from urllib.parse import urlparse

DONATE = "donate"
VISIT = "visit"

# host substring -> (kind, url)
_SUPPORT = [
    ("surfernetwork", (VISIT, "https://www.weqx.com/")),       # WEQX (commercial)
    ("kexp", (DONATE, "https://www.kexp.org/donate/")),
    ("publicradio", (DONATE, "https://www.thecurrent.org/donate")),  # The Current
    ("xpn.org", (DONATE, "https://xpn.org/donate/")),          # WXPN
    ("wfuv", (DONATE, "https://wfuv.org/support")),
    ("wtmd", (DONATE, "https://www.wtmd.org/donate")),
    ("kcrw", (DONATE, "https://www.kcrw.com/donate")),
    ("radioparadise", (DONATE, "https://radioparadise.com/support")),
    ("kut.org", (DONATE, "https://www.kutx.org/donate")),      # KUTX
    ("kutx", (DONATE, "https://www.kutx.org/donate")),
]


def support_for(stream_url):
    """Return (kind, url) for a station's stream URL, or None if unknown."""
    try:
        host = (urlparse(stream_url).hostname or "").lower()
    except Exception:
        return None
    if not host:
        return None
    for needle, value in _SUPPORT:
        if needle in host:
            return value
    return None
