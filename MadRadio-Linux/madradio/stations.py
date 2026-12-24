"""
Station model + the built-in WEQX default and the curated "in the vein of WEQX"
presets. Ported verbatim from the Android app's Station.kt / StationPresets.kt so the
two stay in sync.
"""

from dataclasses import dataclass, asdict


@dataclass
class Station:
    id: str
    name: str
    stream_url: str
    tagline: str
    # WEQX serves a 302 -> tokenized JWT edge URL; resolve it ourselves first.
    resolve_url: bool = False
    # Where now-playing text comes from: "ICY" or "NONE".
    metadata_source: str = "ICY"
    # Where album art comes from: "LOOKUP" or "NONE".
    art_source: str = "LOOKUP"

    def to_dict(self):
        return asdict(self)

    @staticmethod
    def from_dict(d):
        return Station(
            id=d["id"],
            name=d["name"],
            stream_url=d["stream_url"],
            tagline=d.get("tagline", ""),
            resolve_url=d.get("resolve_url", False),
            metadata_source=d.get("metadata_source", "ICY"),
            art_source=d.get("art_source", "LOOKUP"),
        )


WEQX_ID = "weqx"

# The app's built-in default station. Always present, even with an empty config.
WEQX = Station(
    id=WEQX_ID,
    name="WEQX 102.7",
    stream_url="https://stream.surfernetwork.com/cc6a319f460vv",
    tagline="The Real Alternative",
    resolve_url=True,
    metadata_source="ICY",
    art_source="LOOKUP",
)


def _aaa(sid, name, url, tagline):
    return Station(
        id=sid,
        name=name,
        stream_url=url,
        tagline=tagline,
        resolve_url=False,
        metadata_source="ICY",
        art_source="LOOKUP",
    )


# Preset streams that moved: old URL -> live URL. Applied to saved stations on load.
MOVED_STREAMS = {
    "https://kexp-mp3-128.streamguys1.com/kexp128.mp3":
        "https://kexp.streamguys1.com/kexp160.aac",
}

# Bump when adding a new batch so user deletions of older presets stick.
SEED_FLAG = "presets_seeded_v1"

PRESETS = [
    _aaa("kexp", "KEXP 90.3", "https://kexp.streamguys1.com/kexp160.aac",
         "Seattle — Alternative & Indie"),
    _aaa("thecurrent", "The Current", "https://current.stream.publicradio.org/current.mp3",
         "Minnesota Public Radio — Indie"),
    _aaa("wxpn", "WXPN 88.5", "https://wxpnhi.xpn.org/xpnhi",
         "Philadelphia — Adult Album Alternative"),
    _aaa("wfuv", "WFUV 90.7", "https://onair.wfuv.org/onair-hi",
         "New York — Adult Alternative"),
    _aaa("wtmd", "WTMD 89.7", "https://wtmd.streamguys1.com/wtmd",
         "Baltimore — Adult Alternative"),
    _aaa("kcrw", "KCRW Eclectic24", "https://streams.kcrw.com/e24_mp3",
         "Los Angeles — Eclectic"),
    _aaa("radioparadise", "Radio Paradise", "https://stream.radioparadise.com/mp3-192",
         "Eclectic rock mix"),
    _aaa("radioparadise_rock", "Radio Paradise — Rock", "https://stream.radioparadise.com/rock-192",
         "Rock mix"),
]
