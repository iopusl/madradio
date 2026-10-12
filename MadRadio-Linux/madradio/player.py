"""
GStreamer playbin wrapper. Streams Icecast/Shoutcast and surfaces ICY now-playing as
the GST_TAG_TITLE tag (souphttpsrc iradio-mode + icydemux do this automatically).

Callbacks fire on the GLib/GTK main thread (the bus signal watch is installed on the
main context), so they're safe to touch the UI directly.
"""

import gi

gi.require_version("Gst", "1.0")
from gi.repository import Gst  # noqa: E402

Gst.init(None)


class Player:
    def __init__(self, on_state, on_title, on_error):
        self.on_state = on_state    # (is_playing: bool)
        self.on_title = on_title    # (stream_title: str)  e.g. "Artist - Track"
        self.on_error = on_error    # (message: str)
        self._user_agent = "WinampMPEG/5.0"
        self._is_playing = False

        self.playbin = Gst.ElementFactory.make("playbin", "madradio-player")
        self.playbin.set_property("volume", 1.0)
        self.playbin.connect("source-setup", self._on_source_setup)

        bus = self.playbin.get_bus()
        bus.add_signal_watch()
        bus.connect("message", self._on_message)

    def play_url(self, url, user_agent=None):
        self._user_agent = user_agent or "WinampMPEG/5.0"
        self.playbin.set_state(Gst.State.NULL)
        self.playbin.set_property("uri", url)
        self.playbin.set_state(Gst.State.PLAYING)

    def pause(self):
        self.playbin.set_state(Gst.State.PAUSED)
        self._set_playing(False)

    def resume(self):
        self.playbin.set_state(Gst.State.PLAYING)

    def stop(self):
        self.playbin.set_state(Gst.State.NULL)
        self._set_playing(False)

    @property
    def is_playing(self):
        return self._is_playing

    def set_volume(self, v):
        self.playbin.set_property("volume", max(0.0, min(1.0, float(v))))

    def get_volume(self):
        return self.playbin.get_property("volume")

    # --- internals ---

    def _on_source_setup(self, _playbin, source):
        # Identify as a media-player UA (surfernetwork/WEQX expects this) and make sure
        # ICY metadata is requested.
        for prop, val in (("user-agent", self._user_agent), ("iradio-mode", True)):
            try:
                source.set_property(prop, val)
            except Exception:
                pass

    def _set_playing(self, playing):
        if playing != self._is_playing:
            self._is_playing = playing
            self.on_state(playing)

    def _on_message(self, _bus, msg):
        t = msg.type
        if t == Gst.MessageType.TAG:
            taglist = msg.parse_tag()
            ok, title = taglist.get_string(Gst.TAG_TITLE)
            if ok and title:
                self.on_title(title)
        elif t == Gst.MessageType.STATE_CHANGED:
            if msg.src == self.playbin:
                _old, new, _pending = msg.parse_state_changed()
                self._set_playing(new == Gst.State.PLAYING)
        elif t == Gst.MessageType.ERROR:
            err, _dbg = msg.parse_error()
            self._set_playing(False)
            self.on_error(str(err))
        elif t == Gst.MessageType.EOS:
            self._set_playing(False)
            self.on_error("Stream ended")
