"""
System tray indicator (Ayatana AppIndicator) so MadRadio can run in the background.
The menu mirrors the main controls and the label shows the current track. Closing the
window hides it to the tray instead of quitting (see app.py delete-event handling).
"""

import gi

gi.require_version("Gtk", "3.0")
gi.require_version("AyatanaAppIndicator3", "0.1")
from gi.repository import Gtk, AyatanaAppIndicator3 as AppIndicator  # noqa: E402


class Tray:
    def __init__(self, window):
        self.window = window
        self.indicator = AppIndicator.Indicator.new(
            "madradio", "madradio", AppIndicator.IndicatorCategory.APPLICATION_STATUS
        )
        self.indicator.set_status(AppIndicator.IndicatorStatus.ACTIVE)
        self.indicator.set_title("MadRadio")

        self.menu = Gtk.Menu()
        self._build_menu()
        self.indicator.set_menu(self.menu)
        window.hub.subscribe(self._on_now_playing)

    def _build_menu(self):
        self.item_show = Gtk.MenuItem(label="Show MadRadio")
        self.item_show.connect("activate", lambda _w: self.window.present())

        item_playpause = Gtk.MenuItem(label="Play / Pause")
        item_playpause.connect("activate", lambda _w: self.window._on_play_clicked(None))
        item_prev = Gtk.MenuItem(label="Previous station")
        item_prev.connect("activate", lambda _w: self.window.select_station_delta(-1))
        item_next = Gtk.MenuItem(label="Next station")
        item_next.connect("activate", lambda _w: self.window.select_station_delta(1))
        item_fav = Gtk.MenuItem(label="Favorite this song")
        item_fav.connect("activate", lambda _w: self.window._on_fav_clicked(None))
        item_quit = Gtk.MenuItem(label="Quit")
        item_quit.connect("activate", lambda _w: self._quit())

        for it in (
            self.item_show,
            Gtk.SeparatorMenuItem(),
            item_playpause, item_prev, item_next, item_fav,
            Gtk.SeparatorMenuItem(),
            item_quit,
        ):
            self.menu.append(it)
        self.menu.show_all()

    def _quit(self):
        app = self.window.get_application()
        if app:
            app.quit()

    def _on_now_playing(self, state):
        if state.artist and state.track:
            label = f"{state.artist} — {state.track}"
        elif state.station:
            label = state.station.name
        else:
            label = "MadRadio"
        self.item_show.set_label(label[:60])
        try:
            self.indicator.set_label(label[:40], "")
        except Exception:
            pass
