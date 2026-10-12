"""
MPRIS2 D-Bus integration — makes MadRadio a first-class media player to the desktop:
the OS sound applet / media overlay shows now-playing + cover and can control playback,
and keyboard media keys (XF86Audio*) are routed here by the settings daemon.

Radio has no seekable position, so CanSeek is False and Position/Seek are no-ops.
Next/Previous map to the previous/next station (wrapping).
"""

import os

import dbus
import dbus.exceptions
import dbus.service
from dbus.mainloop.glib import DBusGMainLoop

# Must be set as the default main loop BEFORE touching the bus, so D-Bus dispatches on
# GTK's existing GLib loop (no second loop, no extra thread).
DBusGMainLoop(set_as_default=True)

BUS_NAME = "org.mpris.MediaPlayer2.madradio"
OBJECT_PATH = "/org/mpris/MediaPlayer2"
ROOT_IFACE = "org.mpris.MediaPlayer2"
PLAYER_IFACE = "org.mpris.MediaPlayer2.Player"
PROP_IFACE = "org.freedesktop.DBus.Properties"

# Placeholder cover for the OS overlay when a song has no album art yet.
_CREST = "/usr/share/icons/hicolor/256x256/apps/madradio.png"


class MprisService(dbus.service.Object):
    def __init__(self, window):
        self.window = window
        self.hub = window.hub
        self._trackno = 0
        bus_name = dbus.service.BusName(BUS_NAME, bus=dbus.SessionBus())
        super().__init__(bus_name, OBJECT_PATH)
        self.hub.subscribe(self._on_now_playing)

    # ---- org.mpris.MediaPlayer2 (root) ----

    @dbus.service.method(ROOT_IFACE)
    def Raise(self):
        self.window.present()

    @dbus.service.method(ROOT_IFACE)
    def Quit(self):
        app = self.window.get_application()
        if app:
            app.quit()

    # ---- org.mpris.MediaPlayer2.Player methods ----

    @dbus.service.method(PLAYER_IFACE)
    def PlayPause(self):
        self.window._on_play_clicked(None)

    @dbus.service.method(PLAYER_IFACE)
    def Play(self):
        if not self.window.player.is_playing:
            self.window._on_play_clicked(None)

    @dbus.service.method(PLAYER_IFACE)
    def Pause(self):
        if self.window.player.is_playing:
            self.window.player.pause()

    @dbus.service.method(PLAYER_IFACE)
    def Stop(self):
        self.window.player.stop()

    @dbus.service.method(PLAYER_IFACE)
    def Next(self):
        self.window.select_station_delta(1)

    @dbus.service.method(PLAYER_IFACE)
    def Previous(self):
        self.window.select_station_delta(-1)

    @dbus.service.method(PLAYER_IFACE, in_signature="x")
    def Seek(self, _offset):
        pass  # radio is not seekable

    @dbus.service.method(PLAYER_IFACE, in_signature="ox")
    def SetPosition(self, _track_id, _position):
        pass

    @dbus.service.method(PLAYER_IFACE, in_signature="s")
    def OpenUri(self, _uri):
        pass

    # ---- org.freedesktop.DBus.Properties ----

    @dbus.service.method(PROP_IFACE, in_signature="ss", out_signature="v")
    def Get(self, interface, prop):
        props = self.GetAll(interface)
        if prop in props:
            return props[prop]
        # Return a proper error rather than None (which can't encode into a variant).
        raise dbus.exceptions.DBusException(
            "org.freedesktop.DBus.Error.InvalidArgs", f"No such property: {prop}"
        )

    @dbus.service.method(PROP_IFACE, in_signature="s", out_signature="a{sv}")
    def GetAll(self, interface):
        if interface == ROOT_IFACE:
            return dbus.Dictionary({
                "CanQuit": True,
                "CanRaise": True,
                "HasTrackList": False,
                "Identity": "MadRadio",
                "DesktopEntry": "madradio",
                "SupportedUriSchemes": dbus.Array([], signature="s"),
                "SupportedMimeTypes": dbus.Array([], signature="s"),
            }, signature="sv")
        if interface == PLAYER_IFACE:
            return dbus.Dictionary({
                "PlaybackStatus": self._status(),
                "Metadata": self._metadata(),
                "Volume": float(self.window.player.get_volume()),
                "Position": dbus.Int64(0),  # radio has no seekable position
                "Rate": 1.0,
                "MinimumRate": 1.0,
                "MaximumRate": 1.0,
                "CanGoNext": True,
                "CanGoPrevious": True,
                "CanPlay": True,
                "CanPause": True,
                "CanSeek": False,
                "CanControl": True,
            }, signature="sv")
        return dbus.Dictionary({}, signature="sv")

    @dbus.service.method(PROP_IFACE, in_signature="ssv")
    def Set(self, interface, prop, value):
        if interface == PLAYER_IFACE and prop == "Volume":
            self.window.set_volume_external(float(value))

    @dbus.service.signal(PROP_IFACE, signature="sa{sv}as")
    def PropertiesChanged(self, interface, changed, invalidated):
        pass

    # ---- helpers ----

    def _status(self):
        if self.window.player.is_playing:
            return "Playing"
        if getattr(self.window, "_stream_active", False):
            return "Paused"
        return "Stopped"

    def _metadata(self):
        st = self.hub.current
        station_name = st.station.name if st.station else "MadRadio"
        title = st.track or station_name
        artist = st.artist or station_name
        meta = {
            "mpris:trackid": dbus.ObjectPath(
                f"/org/mpris/MediaPlayer2/madradio/track/{self._trackno}"
            ),
            "xesam:title": title,
            "xesam:artist": dbus.Array([artist], signature="s"),
            "xesam:album": station_name,
        }
        art = st.art_path if (st.art_path and os.path.exists(st.art_path)) else (
            _CREST if os.path.exists(_CREST) else None
        )
        if art:
            meta["mpris:artUrl"] = "file://" + art
        return dbus.Dictionary(meta, signature="sv")

    def _on_now_playing(self, state):
        # Bump the synthetic track id on a real song change (lets clients treat it as new).
        if state.changed:
            self._trackno += 1
        self.PropertiesChanged(PLAYER_IFACE, {
            "Metadata": self._metadata(),
            "PlaybackStatus": self._status(),
        }, [])

    def notify_volume(self, volume):
        """Push a volume change to MPRIS clients (called from the UI slider)."""
        self.PropertiesChanged(PLAYER_IFACE, {"Volume": float(volume)}, [])
