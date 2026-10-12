"""
Desktop notifications on song change (libnotify). One reused notification object that
updates in place, so songs don't stack up bubbles. Fires only on a genuine track change
(the hub's `changed` flag) — never on pause/resume or the empty "connecting" state.

Because album art resolves a moment after the track does, we pop immediately (crest icon),
then refresh the same bubble with the cover when it arrives.
"""

import os

import gi

gi.require_version("Notify", "0.7")
from gi.repository import Notify  # noqa: E402


class Notifier:
    def __init__(self, hub):
        try:
            self._ok = Notify.init("MadRadio")
        except Exception:
            self._ok = False
        self._notif = None
        self._await_art_key = None  # (artist, track) we're still waiting on cover for
        hub.subscribe(self._on_now_playing)

    def _on_now_playing(self, state):
        if not self._ok:
            return
        key = (state.artist, state.track)

        if state.changed and state.artist and state.track:
            self._show(state, key)
            self._await_art_key = key
        elif (state.art_path and self._await_art_key == key
              and state.artist and state.track):
            # Cover landed for the song we just announced — refresh the bubble in place.
            self._show(state, key)
            self._await_art_key = None

    def _show(self, state, key):
        station = state.station.name if state.station else "Radio"
        summary = state.track
        body = f"{state.artist} — {station}"
        icon = state.art_path if (state.art_path and os.path.exists(state.art_path)) else "madradio"
        try:
            if self._notif is None:
                self._notif = Notify.Notification.new(summary, body, icon)
            else:
                self._notif.update(summary, body, icon)
            self._notif.show()
        except Exception:
            pass
