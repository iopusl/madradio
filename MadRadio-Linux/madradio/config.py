"""
Persistent config in ~/.config/madradio/config.json: the station list (WEQX pinned +
presets seeded once + user-added), last station, and volume. Mirrors the Android
"seed presets once, deletions stick" behavior via a seed flag.
"""

import json
import os
import time

from . import stations as st

_HISTORY_CAP = 500

_CONFIG_DIR = os.path.join(
    os.environ.get("XDG_CONFIG_HOME", os.path.expanduser("~/.config")), "madradio"
)
_CONFIG_PATH = os.path.join(_CONFIG_DIR, "config.json")

DEFAULT_RECORDINGS_DIR = os.path.join(os.path.expanduser("~/Music"), "MadRadio")


class Config:
    def __init__(self):
        self._data = {
            "stations": [],          # user/preset stations (WEQX is implicit, always pinned)
            "last_station_id": st.WEQX_ID,
            "volume": 0.9,
            "recordings_dir": DEFAULT_RECORDINGS_DIR,
            "history": [],           # [{artist, track, station_id, ts}], newest last
            "favorites": [],         # [{artist, track}]
            "play_counts": {},       # station_id -> times played
            "sort_mode": "default",  # default | most_played | custom
            "custom_order": [],      # [station_id, ...] for custom mode
            "lastfm_api_key": "",
            "lastfm_api_secret": "",
            "lastfm_session_key": "",  # set after scrobble auth
            "lastfm_username": "",
            "scrobble_enabled": False,
            st.SEED_FLAG: False,
        }
        self._load()
        self._update_moved_streams()
        self._seed_presets_once()

    # --- public ---

    def stations(self):
        """WEQX pinned first, then stored stations."""
        stored = [st.Station.from_dict(d) for d in self._data["stations"]]
        return [st.WEQX] + stored

    def find(self, station_id):
        for s in self.stations():
            if s.id == station_id:
                return s
        return st.WEQX

    def add_station(self, name, url, tagline="", resolve_url=False):
        sid = self._unique_id(name)
        self._data["stations"].append(
            st.Station(id=sid, name=name, stream_url=url, tagline=tagline,
                       resolve_url=resolve_url).to_dict()
        )
        self.save()
        return sid

    def remove_station(self, station_id):
        if station_id == st.WEQX_ID:
            return  # the built-in default can't be removed
        self._data["stations"] = [
            d for d in self._data["stations"] if d["id"] != station_id
        ]
        if self._data["last_station_id"] == station_id:
            self._data["last_station_id"] = st.WEQX_ID
        self.save()

    @property
    def last_station_id(self):
        return self._data.get("last_station_id", st.WEQX_ID)

    @last_station_id.setter
    def last_station_id(self, value):
        self._data["last_station_id"] = value
        self.save()

    @property
    def volume(self):
        return float(self._data.get("volume", 0.9))

    @volume.setter
    def volume(self, value):
        self._data["volume"] = max(0.0, min(1.0, float(value)))
        self.save()

    @property
    def recordings_dir(self):
        return self._data.get("recordings_dir", DEFAULT_RECORDINGS_DIR)

    # --- Last.fm settings ---

    def _str_prop(name):  # noqa: N805  (descriptor factory)
        def getter(self):
            return self._data.get(name, "")

        def setter(self, value):
            self._data[name] = (value or "").strip()
            self.save()
        return property(getter, setter)

    lastfm_api_key = _str_prop("lastfm_api_key")
    lastfm_api_secret = _str_prop("lastfm_api_secret")
    lastfm_session_key = _str_prop("lastfm_session_key")
    lastfm_username = _str_prop("lastfm_username")

    @property
    def scrobble_enabled(self):
        return bool(self._data.get("scrobble_enabled", False))

    @scrobble_enabled.setter
    def scrobble_enabled(self, value):
        self._data["scrobble_enabled"] = bool(value)
        self.save()

    # --- history & favorites ---

    def add_history(self, artist, track, station_id):
        if not artist or not track:
            return
        hist = self._data.setdefault("history", [])
        if hist and hist[-1].get("artist") == artist and hist[-1].get("track") == track:
            return  # collapse consecutive duplicates
        hist.append({
            "artist": artist, "track": track, "station_id": station_id,
            "ts": int(time.time()),
        })
        if len(hist) > _HISTORY_CAP:
            del hist[: len(hist) - _HISTORY_CAP]
        self.save()

    def history(self):
        return list(self._data.get("history", []))

    def is_favorite(self, artist, track):
        a, t = artist.lower(), track.lower()
        return any(
            f.get("artist", "").lower() == a and f.get("track", "").lower() == t
            for f in self._data.get("favorites", [])
        )

    def toggle_favorite(self, artist, track):
        """Add/remove a favorite; returns the new favorited state."""
        if not artist or not track:
            return False
        favs = self._data.setdefault("favorites", [])
        a, t = artist.lower(), track.lower()
        for f in favs:
            if f.get("artist", "").lower() == a and f.get("track", "").lower() == t:
                favs.remove(f)
                self.save()
                return False
        favs.append({"artist": artist, "track": track})
        self.save()
        return True

    def favorites(self):
        return list(self._data.get("favorites", []))

    # --- station ordering ---

    def bump_play_count(self, station_id):
        if not station_id:
            return
        counts = self._data.setdefault("play_counts", {})
        counts[station_id] = counts.get(station_id, 0) + 1
        self.save()

    def play_count(self, station_id):
        return self._data.get("play_counts", {}).get(station_id, 0)

    @property
    def sort_mode(self):
        return self._data.get("sort_mode", "default")

    @sort_mode.setter
    def sort_mode(self, value):
        self._data["sort_mode"] = value
        self.save()

    @property
    def custom_order(self):
        return list(self._data.get("custom_order", []))

    @custom_order.setter
    def custom_order(self, value):
        self._data["custom_order"] = list(value)
        self.save()

    def ordered_stations(self):
        """Stations sorted per the current sort mode."""
        stations = self.stations()
        mode = self.sort_mode
        if mode == "most_played":
            return sorted(stations, key=lambda s: -self.play_count(s.id))
        if mode == "custom":
            order = self.custom_order
            idx = {sid: i for i, sid in enumerate(order)}
            return sorted(stations, key=lambda s: idx.get(s.id, len(order)))
        return stations

    def move_station_custom(self, station_id, delta):
        order = list(self._data.get("custom_order", []))
        if station_id not in order:
            return
        i = order.index(station_id)
        j = i + delta
        if 0 <= j < len(order):
            order[i], order[j] = order[j], order[i]
            self.custom_order = order

    def save(self):
        os.makedirs(_CONFIG_DIR, exist_ok=True)
        tmp = _CONFIG_PATH + ".tmp"
        with open(tmp, "w") as f:
            json.dump(self._data, f, indent=2)
        os.replace(tmp, _CONFIG_PATH)

    # --- internals ---

    def _load(self):
        try:
            with open(_CONFIG_PATH) as f:
                loaded = json.load(f)
            if isinstance(loaded, dict):
                self._data.update(loaded)
        except FileNotFoundError:
            pass
        except Exception:
            pass  # corrupt config -> fall back to defaults

    def _update_moved_streams(self):
        moved = False
        for d in self._data["stations"]:
            new_url = st.MOVED_STREAMS.get(d["stream_url"])
            if new_url:
                d["stream_url"] = new_url
                moved = True
        if moved:
            self.save()

    def _seed_presets_once(self):
        if self._data.get(st.SEED_FLAG):
            return
        existing_urls = {d["stream_url"] for d in self._data["stations"]}
        for preset in st.PRESETS:
            if preset.stream_url not in existing_urls:
                self._data["stations"].append(preset.to_dict())
        self._data[st.SEED_FLAG] = True
        self.save()

    def _unique_id(self, name):
        base = "u_" + "".join(c.lower() if c.isalnum() else "_" for c in name)[:24]
        existing = {d["id"] for d in self._data["stations"]} | {st.WEQX_ID}
        sid, n = base, 1
        while sid in existing:
            n += 1
            sid = f"{base}_{n}"
        return sid
