"""
Saved data, one JSON file per kind. The menu and the service are separate processes in
Kodi, so they never share a file that both write in the background: the service owns
history, the menu owns stations, and favorites only change on a button press.
"""

import json
import os
import time

from madradio import stations as st

HISTORY_CAP = 500


class Store:
    def __init__(self, folder):
        self._folder = folder

    # --- stations ---

    def stations(self):
        """WEQX, the presets not removed by the user, then the user's own."""
        data = self._read("stations.json", {})
        hidden = set(data.get("hidden", []))
        presets = [p for p in st.PRESETS if p.id not in hidden]
        return [st.WEQX] + presets + [st.Station.from_dict(d) for d in data.get("added", [])]

    def find(self, station_id):
        return next((s for s in self.stations() if s.id == station_id), None)

    def add_station(self, name, url):
        data = self._read("stations.json", {})
        added = data.setdefault("added", [])
        base = "u_" + "".join(c.lower() if c.isalnum() else "_" for c in name)[:24]
        taken, sid, n = {d["id"] for d in added}, base, 1
        while sid in taken:
            n += 1
            sid = f"{base}_{n}"
        added.append(st.Station(id=sid, name=name, stream_url=url, tagline="").to_dict())
        self._write("stations.json", data)
        return sid

    def remove_station(self, station_id):
        if station_id == st.WEQX_ID:
            return
        data = self._read("stations.json", {})
        if any(p.id == station_id for p in st.PRESETS):
            hidden = data.setdefault("hidden", [])
            if station_id not in hidden:
                hidden.append(station_id)
        data["added"] = [d for d in data.get("added", []) if d["id"] != station_id]
        self._write("stations.json", data)

    def has_hidden(self):
        return bool(self._read("stations.json", {}).get("hidden"))

    def restore_presets(self):
        data = self._read("stations.json", {})
        data["hidden"] = []
        self._write("stations.json", data)

    # --- songs ---

    def history(self):
        """Newest last."""
        return self._read("history.json", [])

    def add_history(self, artist, track, station):
        hist = self.history()
        if hist and (hist[-1]["artist"], hist[-1]["track"]) == (artist, track):
            return
        hist.append({"artist": artist, "track": track, "station": station,
                     "ts": int(time.time())})
        self._write("history.json", hist[-HISTORY_CAP:])

    def favorites(self):
        return self._read("favorites.json", [])

    def is_favorite(self, artist, track):
        key = (artist.lower(), track.lower())
        return any((f["artist"].lower(), f["track"].lower()) == key for f in self.favorites())

    def toggle_favorite(self, artist, track):
        """Returns True if the song is now a favorite."""
        key = (artist.lower(), track.lower())
        favs = self.favorites()
        kept = [f for f in favs if (f["artist"].lower(), f["track"].lower()) != key]
        added = len(kept) == len(favs)
        if added:
            kept.append({"artist": artist, "track": track})
        self._write("favorites.json", kept)
        return added

    # --- files ---

    def _read(self, name, default):
        try:
            with open(os.path.join(self._folder, name), encoding="utf-8") as f:
                data = json.load(f)
        except (OSError, ValueError):
            return default
        return data if isinstance(data, type(default)) else default

    def _write(self, name, data):
        os.makedirs(self._folder, exist_ok=True)
        path = os.path.join(self._folder, name)
        with open(path + ".tmp", "w", encoding="utf-8") as f:
            json.dump(data, f, indent=1)
        os.replace(path + ".tmp", path)
