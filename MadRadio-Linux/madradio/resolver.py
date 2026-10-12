"""
Resolve stream URLs through their redirect chain so we hand the player a final,
directly-playable URL. Ported from the Android StreamUrlResolver.

Why: surfernetwork (WEQX) serves a load-balancer endpoint that 302-redirects to a
session-tokenized URL on an edge server. The JWT is only checked at connect time, so
as long as we connect within ~60s of resolving, the open connection keeps flowing.
We resolve ourselves (HTTP/1.1, our own User-Agent) rather than rely on the player's
redirect handling, which mirrors the proven Android behavior.
"""

import time
import urllib.error
import urllib.parse
import urllib.request

USER_AGENT = "WinampMPEG/5.0"
_CACHE_TTL = 30.0
_TIMEOUT = 5

_cache = {}  # url -> (resolved, when)


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def invalidate(url):
    _cache.pop(url, None)


def resolve(url, max_redirects=5):
    """Follow redirects to the final URL. Returns the original URL on any failure."""
    hit = _cache.get(url)
    if hit and (time.time() - hit[1]) < _CACHE_TTL:
        return hit[0]

    resolved = _follow(url, max_redirects)
    _cache[url] = (resolved, time.time())
    return resolved


def _follow(start_url, max_redirects):
    current = start_url
    opener = urllib.request.build_opener(_NoRedirect)
    for _ in range(max_redirects):
        req = urllib.request.Request(current, method="GET")
        req.add_header("User-Agent", USER_AGENT)
        req.add_header("Icy-MetaData", "1")
        # "Peek" — most servers honor this and don't stream the whole thing.
        req.add_header("Range", "bytes=0-1")
        try:
            resp = opener.open(req, timeout=_TIMEOUT)
            resp.close()
            return current  # 2xx — hit the audio
        except urllib.error.HTTPError as e:
            if 300 <= e.code < 400:
                loc = e.headers.get("Location")
                if not loc:
                    return current
                current = urllib.parse.urljoin(current, loc)
            else:
                return start_url
        except Exception:
            return start_url
    return current
