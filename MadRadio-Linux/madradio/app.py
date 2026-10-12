"""
MadRadio GTK desktop UI. Left: station list (WEQX pinned + presets + your own).
Right: now-playing with full album art, track/artist, play/pause, lyrics, and a
record button (continuous, one file).
"""

import os
import threading
import urllib.parse
import webbrowser

import gi

gi.require_version("Gtk", "3.0")
gi.require_version("GdkPixbuf", "2.0")
from gi.repository import Gtk, Gdk, GdkPixbuf, GLib, Pango  # noqa: E402

from . import art, lastfm, lyrics, resolver, style, titles
from .support import support_for, DONATE
from .config import Config
from .nowplaying import NowPlayingHub
from .player import Player
from .recorder import Recorder

# Now-playing visuals scale with the window: emblem shrinks first, then album art.
ART_MAX = 360
ART_MIN = 170
ART_SIZE = ART_MAX
EMBLEM_MAX = 70
EMBLEM_MIN = 0
# Space reserved for the fixed content (labels, controls, support row, paddings).
NP_RESERVE = 300
CREST_FALLBACK = "/usr/share/icons/hicolor/128x128/apps/madradio.png"


def _add_class(widget, *names):
    ctx = widget.get_style_context()
    for n in names:
        ctx.add_class(n)
    return widget


def _async(work, done):
    """Run blocking `work()` off the UI thread; deliver result to `done` on the UI thread."""
    def run():
        try:
            result = work()
        except Exception:
            result = None
        GLib.idle_add(done, result)
    threading.Thread(target=run, daemon=True).start()


class MadRadioWindow(Gtk.ApplicationWindow):
    def __init__(self, app):
        super().__init__(application=app, title="MadRadio")
        self.set_default_size(820, 600)
        self.set_icon_name("madradio")  # uses the installed hicolor theme icon
        # Force WM_CLASS so the taskbar shows "MadRadio" (not "__main__.py", the script
        # name when launched via `python -m madradio`). Deprecated in GTK3 but functional.
        try:
            self.set_wmclass("MadRadio", "MadRadio")
        except Exception:
            pass

        self.config = Config()
        self.recorder = Recorder(self.config.recordings_dir)
        self.hub = NowPlayingHub()
        self.player = Player(
            on_state=self._on_play_state,
            on_title=self._on_stream_title,
            on_error=self._on_player_error,
        )

        self.current_station = self.config.find(self.config.last_station_id)
        self.current_artist = ""
        self.current_track = ""
        self._stream_active = False
        self._art_token = 0  # guards against a late art fetch overwriting a newer one
        self._info_token = 0  # same idea for the Last.fm info panel
        self._art_src = None  # full-res cover pixbuf, re-scaled on window resize
        self._art_size = ART_MAX
        self._emblem_src = None
        self._emblem_size = EMBLEM_MAX
        self._last_np_alloc = None
        self._sleep_source = None
        self._support_url = None
        self._suppress_vol = False
        self.vol_button = None
        self.mpris = None

        self._build_header()
        self._build_body()

        # The window is itself a hub subscriber: one place updates all now-playing UI.
        self.hub.subscribe(self._on_now_playing)
        self.hub.subscribe(self._update_backdrop)

        # MPRIS (sound applet, media keys). Optional — app still works without D-Bus.
        try:
            from .mpris import MprisService
            self.mpris = MprisService(self)
        except Exception:
            self.mpris = None

        # Desktop notifications on song change. Optional.
        try:
            from .notifications import Notifier
            self.notifier = Notifier(self.hub)
        except Exception:
            self.notifier = None

        # Dynamic accent color from album art. Optional.
        try:
            from .theming import Theming
            self.theming = Theming(self.hub)
        except Exception:
            self.theming = None

        # Last.fm scrobbling (gated behind Settings). Optional.
        try:
            from .scrobbler import Scrobbler
            self.scrobbler = Scrobbler(self.config, self.hub)
        except Exception:
            self.scrobbler = None

        # System tray + run-in-background. Optional.
        self._tray = None
        try:
            from .tray import Tray
            self._tray = Tray(self)
        except Exception:
            self._tray = None

        self.player.set_volume(self.config.volume)
        self._refresh_station_list()
        self._update_now_playing()
        self._update_support_button()

        self.connect("destroy", self._on_destroy)
        self.connect("key-press-event", self._on_key_press)
        self.connect("configure-event", self._on_configure)
        self.connect("delete-event", self._on_delete_event)

    def _on_delete_event(self, *_a):
        # With a tray present, closing the window just hides it (keep playing in the
        # background). Quit from the tray menu. Re-running `madradio` re-shows it too.
        if self._tray is not None:
            self.hide()
            return True
        return False

    # ----- UI construction -----

    def _build_header(self):
        hb = Gtk.HeaderBar(show_close_button=True)
        hb.set_custom_title(self._build_wordmark())
        self.set_titlebar(hb)

        vol = Gtk.VolumeButton()
        vol.set_value(self.config.volume)
        vol.connect("value-changed", self._on_volume)
        hb.pack_end(vol)
        self.vol_button = vol

        self.btn_record = Gtk.Button(label="Record")
        self.btn_record.connect("clicked", lambda _w: self._toggle_record())
        hb.pack_end(self.btn_record)

        btn_history = Gtk.Button(label="History")
        btn_history.connect("clicked", self._on_history_clicked)
        hb.pack_start(btn_history)

        self.btn_sleep = Gtk.MenuButton(label="Sleep")
        self.btn_sleep.set_popup(self._build_sleep_menu())
        hb.pack_start(self.btn_sleep)

        btn_settings = Gtk.Button.new_from_icon_name(
            "emblem-system-symbolic", Gtk.IconSize.BUTTON
        )
        btn_settings.set_tooltip_text("Settings")
        _add_class(btn_settings, "flat-deco")
        btn_settings.connect("clicked", self._on_settings_clicked)
        hb.pack_end(btn_settings)

    def _build_wordmark(self):
        """Deco header: crest + 'MadRadio' + the live station name/number beneath it."""
        box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=10)
        crest = self._crest_image(30)
        if crest:
            box.pack_start(crest, False, False, 0)
        text = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        text.set_valign(Gtk.Align.CENTER)
        wm = Gtk.Label(label="MadRadio", xalign=0)
        _add_class(wm, "wordmark")
        # The station name + frequency, in the same condensed font, under the title.
        self.lbl_station = Gtk.Label(label=self.current_station.name, xalign=0)
        _add_class(self.lbl_station, "headerstation")
        text.pack_start(wm, False, False, 0)
        text.pack_start(self.lbl_station, False, False, 0)
        box.pack_start(text, False, False, 0)
        box.show_all()
        return box

    def _wing_emblem_image(self, height):
        """The WNEW-tribute winged emblem (M cropped), scaled to `height` px tall."""
        path = os.path.join(os.path.dirname(__file__), "wing-emblem.png")
        try:
            pb = GdkPixbuf.Pixbuf.new_from_file(path)
            w, h = pb.get_width(), pb.get_height()
            scaled = pb.scale_simple(
                max(1, int(w * height / h)), height, GdkPixbuf.InterpType.BILINEAR
            )
            return Gtk.Image.new_from_pixbuf(scaled)
        except Exception:
            return None

    def _crest_image(self, px):
        """The app crest as a Gtk.Image, from the themed icon or the installed PNG."""
        theme = Gtk.IconTheme.get_default()
        if theme and theme.has_icon("madradio"):
            img = Gtk.Image.new_from_icon_name("madradio", Gtk.IconSize.DND)
            img.set_pixel_size(px)
            return img
        try:
            pb = GdkPixbuf.Pixbuf.new_from_file_at_size(CREST_FALLBACK, px, px)
            return Gtk.Image.new_from_pixbuf(pb)
        except Exception:
            return None

    def _build_body(self):
        paned = Gtk.Paned(orientation=Gtk.Orientation.HORIZONTAL)
        paned.set_position(280)
        self.add(paned)

        # Left: sort + search + station list + add/remove toolbar.
        left = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)

        sort_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        sort_row.set_border_width(4)
        sort_lbl = Gtk.Label(label="Sort")
        _add_class(sort_lbl, "station-tag")
        self.sort_combo = Gtk.ComboBoxText()
        for label in ("Default", "Most played", "Custom"):
            self.sort_combo.append_text(label)
        self.sort_combo.set_active(
            {"default": 0, "most_played": 1, "custom": 2}.get(self.config.sort_mode, 0)
        )
        self.sort_combo.set_hexpand(True)
        self.sort_combo.connect("changed", self._on_sort_changed)
        sort_row.pack_start(sort_lbl, False, False, 0)
        sort_row.pack_start(self.sort_combo, True, True, 0)
        left.pack_start(sort_row, False, False, 0)

        self.station_search = Gtk.SearchEntry()
        self.station_search.set_placeholder_text("Search stations")
        self.station_search.connect(
            "search-changed", lambda _e: self.station_list.invalidate_filter()
        )
        left.pack_start(self.station_search, False, False, 0)

        scroller = Gtk.ScrolledWindow()
        scroller.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        scroller.set_vexpand(True)
        self.station_list = Gtk.ListBox()
        self.station_list.set_selection_mode(Gtk.SelectionMode.SINGLE)
        self.station_list.connect("row-activated", self._on_row_activated)
        self.station_list.set_filter_func(self._station_filter)
        scroller.add(self.station_list)
        left.pack_start(scroller, True, True, 0)

        toolbar = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL)
        toolbar.set_border_width(6)
        btn_add = Gtk.Button.new_from_icon_name("list-add-symbolic", Gtk.IconSize.BUTTON)
        btn_add.set_tooltip_text("Add a station")
        _add_class(btn_add, "flat-deco")
        btn_add.connect("clicked", self._on_add_station)
        btn_remove = Gtk.Button.new_from_icon_name("list-remove-symbolic", Gtk.IconSize.BUTTON)
        btn_remove.set_tooltip_text("Remove the selected station")
        _add_class(btn_remove, "flat-deco")
        btn_remove.connect("clicked", self._on_remove_station)
        toolbar.pack_start(btn_add, False, False, 0)
        toolbar.pack_start(btn_remove, False, False, 0)
        left.pack_start(toolbar, False, False, 0)
        paned.pack1(left, resize=False, shrink=False)

        # Right: now-playing deco card, centered.
        right = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
        right.set_border_width(20)
        right.set_valign(Gtk.Align.CENTER)
        right.set_halign(Gtk.Align.CENTER)

        # WNEW-tribute winged emblem, above the album art (scales with the window).
        self._emblem_src = self._load_emblem_pixbuf()
        self._emblem_image = Gtk.Image()
        self._emblem_image.set_halign(Gtk.Align.CENTER)
        self._emblem_image.set_no_show_all(True)  # we control its visibility on resize
        right.pack_start(self._emblem_image, False, False, 0)
        self._apply_emblem_size(EMBLEM_MAX)

        card = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        _add_class(card, "nowplaying")
        card.set_border_width(22)
        right.pack_start(card, False, False, 0)

        self.art_image = Gtk.Image()
        _add_class(self.art_image, "albumart")
        self._set_art_icon()
        card.pack_start(self.art_image, False, False, 0)

        lbl_now = Gtk.Label(label="NOW PLAYING", xalign=0.5)
        _add_class(lbl_now, "now-label")
        style.letterspace(lbl_now, 3072)
        card.pack_start(lbl_now, False, False, 4)

        self.lbl_track = Gtk.Label(label="No track playing")
        _add_class(self.lbl_track, "track-title")
        self.lbl_track.set_justify(Gtk.Justification.CENTER)
        self.lbl_track.set_line_wrap(True)
        self.lbl_track.set_max_width_chars(34)
        card.pack_start(self.lbl_track, False, False, 0)

        self.lbl_artist = Gtk.Label(label="")
        _add_class(self.lbl_artist, "artist")
        self.lbl_artist.set_line_wrap(True)
        self.lbl_artist.set_max_width_chars(40)
        card.pack_start(self.lbl_artist, False, False, 0)
        # (station name now lives in the header masthead, under "MadRadio")

        # deco double-rule
        rule = Gtk.Box()
        _add_class(rule, "deco-rule")
        rule.set_size_request(150, 2)
        rule.set_halign(Gtk.Align.CENTER)
        card.pack_start(rule, False, False, 6)

        controls = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        controls.set_halign(Gtk.Align.CENTER)
        self.btn_play = Gtk.Button.new_from_icon_name("media-playback-start", Gtk.IconSize.DND)
        _add_class(self.btn_play, "play")
        self.btn_play.set_tooltip_text("Play / Pause")
        self.btn_play.connect("clicked", self._on_play_clicked)
        self.btn_fav = Gtk.Button(label="♥")
        _add_class(self.btn_fav, "fav")
        self.btn_fav.set_tooltip_text("Favorite this song")
        self.btn_fav.set_sensitive(False)
        self.btn_fav.connect("clicked", self._on_fav_clicked)
        btn_lyrics = Gtk.Button(label="LYRICS")
        btn_lyrics.connect("clicked", self._on_lyrics_clicked)
        self.btn_info = Gtk.ToggleButton(label="INFO")
        self.btn_info.connect("toggled", self._on_info_toggled)
        controls.pack_start(self.btn_play, False, False, 0)
        controls.pack_start(self.btn_fav, False, False, 0)
        controls.pack_start(btn_lyrics, False, False, 0)
        controls.pack_start(self.btn_info, False, False, 0)
        card.pack_start(controls, False, False, 6)

        # Ad-break nudge — appears during commercial breaks, pointing at the station.
        self.btn_break = Gtk.Button()
        _add_class(self.btn_break, "break-nudge")
        self.btn_break.set_no_show_all(True)
        self.btn_break.connect("clicked", self._on_support_clicked)
        card.pack_start(self.btn_break, False, False, 0)

        # Support the station + buy the song.
        support_row = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        support_row.set_halign(Gtk.Align.CENTER)
        self.btn_support = Gtk.Button(label="SUPPORT")
        _add_class(self.btn_support, "support")
        self.btn_support.set_no_show_all(True)
        self.btn_support.connect("clicked", self._on_support_clicked)
        self.btn_bandcamp = Gtk.Button(label="BANDCAMP")
        self.btn_bandcamp.set_tooltip_text("Buy this song on Bandcamp")
        self.btn_bandcamp.set_sensitive(False)
        self.btn_bandcamp.connect("clicked", self._on_bandcamp_clicked)
        support_row.pack_start(self.btn_support, False, False, 0)
        support_row.pack_start(self.btn_bandcamp, False, False, 0)
        card.pack_start(support_row, False, False, 2)

        # Last.fm INFO panel (revealer below the now-playing card).
        self.info_revealer = Gtk.Revealer()
        self.info_revealer.set_transition_type(Gtk.RevealerTransitionType.SLIDE_DOWN)
        self.info_box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=8)
        _add_class(self.info_box, "infopanel")
        self.info_box.set_border_width(16)
        self.info_revealer.add(self.info_box)
        right.pack_start(self.info_revealer, False, False, 0)

        # Wrap the now-playing column in a scroller so the INFO panel can't overflow.
        self.right_scroller = Gtk.ScrolledWindow()
        self.right_scroller.set_policy(Gtk.PolicyType.NEVER, Gtk.PolicyType.AUTOMATIC)
        # Don't let the now-playing content drive the window's natural size, or resizing
        # the art (which changes the content height) feeds back into the window size.
        self.right_scroller.set_propagate_natural_height(False)
        self.right_scroller.set_propagate_natural_width(False)
        self.right_scroller.set_min_content_height(120)
        self.right_scroller.add(right)
        _add_class(self.right_scroller, "np-transparent")
        _add_class(right, "np-transparent")

        # Blurred album-art backdrop behind the now-playing column.
        self.backdrop = Gtk.DrawingArea()
        self.backdrop.connect("draw", self._draw_backdrop)
        self._backdrop_pixbuf = None
        overlay = Gtk.Overlay()
        overlay.add(self.backdrop)
        overlay.add_overlay(self.right_scroller)
        paned.pack2(overlay, resize=True, shrink=False)

    # ----- station list -----

    def _refresh_station_list(self):
        for child in self.station_list.get_children():
            self.station_list.remove(child)
        for station in self.config.ordered_stations():
            self.station_list.add(self._station_row(station))
        self.station_list.show_all()
        # Keep the current station highlighted.
        self._select_current_row()

    def _station_row(self, station):
        row = Gtk.ListBoxRow()
        row.station = station
        outer = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL)
        outer.set_border_width(8)

        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        box.set_hexpand(True)
        name = Gtk.Label(label=station.name, xalign=0)
        _add_class(name, "station-name")
        box.pack_start(name, False, False, 0)
        if station.tagline:
            tag = Gtk.Label(label=station.tagline, xalign=0)
            _add_class(tag, "station-tag")
            tag.set_ellipsize(Pango.EllipsizeMode.END)
            box.pack_start(tag, False, False, 0)
        outer.pack_start(box, True, True, 0)

        # Per-row "Support" link for known stations — opens the donate/visit page
        # without triggering row activation (play).
        info = support_for(station.stream_url)
        if info:
            kind, url = info
            heart = Gtk.Button(label="♥")
            _add_class(heart, "support")
            heart.set_tooltip_text(
                ("Donate to " if kind == DONATE else "Support ") + station.name
            )
            heart.set_valign(Gtk.Align.CENTER)
            heart.connect("clicked", lambda _b, u=url: webbrowser.open(u))
            outer.pack_start(heart, False, False, 0)

        # Up/down reorder arrows, only in custom sort mode.
        if self.config.sort_mode == "custom":
            up = Gtk.Button.new_from_icon_name("go-up-symbolic", Gtk.IconSize.BUTTON)
            _add_class(up, "flat-deco")
            up.set_valign(Gtk.Align.CENTER)
            up.connect("clicked", lambda _b, sid=station.id: self._move_station(sid, -1))
            down = Gtk.Button.new_from_icon_name("go-down-symbolic", Gtk.IconSize.BUTTON)
            _add_class(down, "flat-deco")
            down.set_valign(Gtk.Align.CENTER)
            down.connect("clicked", lambda _b, sid=station.id: self._move_station(sid, 1))
            outer.pack_start(up, False, False, 0)
            outer.pack_start(down, False, False, 0)

        row.add(outer)
        return row

    def _on_sort_changed(self, combo):
        mode = ["default", "most_played", "custom"][combo.get_active()]
        if mode == "custom" and not self.config.custom_order:
            # Seed the custom order from whatever order is shown now.
            self.config.custom_order = [s.id for s in self.config.ordered_stations()]
        self.config.sort_mode = mode
        self._refresh_station_list()

    def _move_station(self, station_id, delta):
        self.config.move_station_custom(station_id, delta)
        self._refresh_station_list()

    def _select_current_row(self):
        for row in self.station_list.get_children():
            if getattr(row, "station", None) and row.station.id == self.current_station.id:
                self.station_list.select_row(row)
                return

    def _on_row_activated(self, _listbox, row):
        self.play_station(row.station)

    def _station_filter(self, row, *_args):
        text = self.station_search.get_text().strip().lower()
        if not text:
            return True
        station = getattr(row, "station", None)
        if station is None:
            return True
        return text in station.name.lower() or text in (station.tagline or "").lower()

    def _on_add_station(self, _btn):
        dialog = Gtk.Dialog(title="Add Station", transient_for=self, modal=True)
        dialog.add_buttons("Cancel", Gtk.ResponseType.CANCEL, "Add", Gtk.ResponseType.OK)
        grid = Gtk.Grid(column_spacing=8, row_spacing=8, border_width=12)
        name_entry = Gtk.Entry()
        url_entry = Gtk.Entry()
        url_entry.set_width_chars(40)
        tag_entry = Gtk.Entry()
        grid.attach(Gtk.Label(label="Name", xalign=1), 0, 0, 1, 1)
        grid.attach(name_entry, 1, 0, 1, 1)
        grid.attach(Gtk.Label(label="Stream URL", xalign=1), 0, 1, 1, 1)
        grid.attach(url_entry, 1, 1, 1, 1)
        grid.attach(Gtk.Label(label="Tagline", xalign=1), 0, 2, 1, 1)
        grid.attach(tag_entry, 1, 2, 1, 1)
        dialog.get_content_area().add(grid)
        dialog.show_all()

        if dialog.run() == Gtk.ResponseType.OK:
            name = name_entry.get_text().strip()
            url = url_entry.get_text().strip()
            if name and url:
                self.config.add_station(name, url, tag_entry.get_text().strip())
                self._refresh_station_list()
        dialog.destroy()

    def _on_remove_station(self, _btn):
        row = self.station_list.get_selected_row()
        if not row or not getattr(row, "station", None):
            return
        station = row.station
        from .stations import WEQX_ID
        if station.id == WEQX_ID:
            self._toast("WEQX is the built-in station and can't be removed.")
            return
        self.config.remove_station(station.id)
        self._refresh_station_list()

    # ----- playback -----

    def play_station(self, station):
        self.current_station = station
        self.config.last_station_id = station.id
        self.config.bump_play_count(station.id)  # "amount used" for sort-by-most-played
        # Clear the old track via the hub (resets art to the crest, updates all consumers).
        self.hub.publish_track(station, "", "", "")
        self.lbl_station.set_text(f"{station.name} · connecting…")
        self._select_current_row()

        ua = resolver.USER_AGENT

        def resolve_work():
            if station.resolve_url:
                return resolver.resolve(station.stream_url)
            return station.stream_url

        def start(url):
            if url:
                self.player.play_url(url, ua)
                self._stream_active = True
            return False

        _async(resolve_work, start)

    def _on_play_clicked(self, _btn):
        if self.player.is_playing:
            self.player.pause()
        elif self._stream_active:
            self.player.resume()
        else:
            self.play_station(self.current_station)

    def select_station_delta(self, delta):
        """Play the previous/next station, wrapping (used by MPRIS Next/Previous)."""
        stations = self.config.stations()
        if not stations:
            return
        ids = [s.id for s in stations]
        try:
            i = ids.index(self.current_station.id)
        except ValueError:
            i = 0
        self.play_station(stations[(i + delta) % len(stations)])

    def set_volume_external(self, value):
        """Volume change requested from MPRIS — sync player, slider and config."""
        value = max(0.0, min(1.0, value))
        self.player.set_volume(value)
        self.config.volume = value
        self._suppress_vol = True
        try:
            if self.vol_button:
                self.vol_button.set_value(value)
        finally:
            self._suppress_vol = False

    def _on_key_press(self, _w, event):
        # Space toggles play/pause, except while typing in an entry (e.g. search).
        if event.keyval == Gdk.KEY_space:
            focus = self.get_focus()
            if isinstance(focus, (Gtk.Editable, Gtk.Entry)):
                return False
            self._on_play_clicked(None)
            return True
        return False

    def _on_play_state(self, is_playing):
        icon = "media-playback-pause" if is_playing else "media-playback-start"
        self.btn_play.set_image(Gtk.Image.new_from_icon_name(icon, Gtk.IconSize.DND))
        self.hub.publish_state(is_playing)

    def _on_stream_title(self, stream_title):
        st = self.current_station
        parsed = titles.parse(stream_title, st.stream_url, st.name)
        # Filler ("You are Listening to …", station IDs) repeats mid-song: keep the song.
        if parsed.kind == titles.FILLER:
            return
        # Promos ("https://kutx.org/ …") and break messages are a break, not a song.
        if parsed.kind == titles.BREAK:
            artist, track = "", "On a break"
        else:
            artist, track = parsed.artist, parsed.track
        # All now-playing fan-out goes through the hub; the window subscribes too.
        # Shows (WTMD/WXPN host/show names) are displayed but not scrobbled or logged.
        self.hub.publish_track(st, artist, track, stream_title,
                               is_song=parsed.kind == titles.SONG)

    def _on_now_playing(self, state):
        """Central now-playing subscriber: update labels, art, history, favorite state."""
        self.current_artist = state.artist
        self.current_track = state.track
        if state.station is not None:
            self.current_station = state.station
        self._update_now_playing()
        if state.changed and state.is_song and state.artist and state.track:
            self.config.add_history(
                state.artist, state.track,
                state.station.id if state.station else "",
            )
            self._fetch_art(state.artist, state.track)
        elif not (state.artist and state.track):
            self._set_art_icon()
        self._update_favorite_button()
        self._update_support_button()
        self._update_bandcamp_button()
        self._update_break_nudge(state)
        if state.changed:
            self._refresh_info_panel()

    def _on_player_error(self, message):
        self._stream_active = False
        self.lbl_station.set_text(f"{self.current_station.name} · {message}")

    def _update_now_playing(self):
        self.lbl_track.set_text(self.current_track or "No track playing")
        self.lbl_artist.set_text(self.current_artist or "")
        self.lbl_station.set_text(f"{self.current_station.name} · LIVE")

    def _fetch_art(self, artist, track):
        if not artist or not track:
            self._set_art_icon()
            return
        self._art_token += 1
        token = self._art_token

        def work():
            url = art.fetch_url(artist, track)
            return art.download(url) if url else None

        def done(data):
            if token != self._art_token:
                return False  # a newer song superseded this fetch
            if data:
                self._set_art_bytes(data)
            else:
                self._set_art_icon()
            return False

        _async(work, done)

    def _set_art_bytes(self, data):
        try:
            loader = GdkPixbuf.PixbufLoader()
            loader.write(data)
            loader.close()
            self._art_src = loader.get_pixbuf()  # keep full-res for re-scaling on resize
            self._apply_art_size(self._art_size, fade=True)
            # Cache to disk and announce the path so MPRIS / notifications / theming
            # (which need a file, not bytes) can use this cover.
            path = art.write_cache(self.current_artist, self.current_track, data)
            self.hub.publish_art(path)
        except Exception:
            self._set_art_icon()

    def _apply_art_size(self, px, fade=False):
        """Scale the current cover source to px×px (rounded) into the art image."""
        if not self._art_src:
            return
        px = max(1, int(px))
        scaled = self._art_src.scale_simple(px, px, GdkPixbuf.InterpType.BILINEAR)
        self.art_image.set_from_pixbuf(self._round_pixbuf(scaled, 14))
        if fade:
            self._fade_in_art()

    def _load_emblem_pixbuf(self):
        path = os.path.join(os.path.dirname(__file__), "wing-emblem.png")
        try:
            return GdkPixbuf.Pixbuf.new_from_file(path)
        except Exception:
            return None

    def _apply_emblem_size(self, px):
        if not getattr(self, "_emblem_image", None):
            return
        px = int(px)
        if not self._emblem_src or px < 14:
            self._emblem_image.hide()
            return
        w, h = self._emblem_src.get_width(), self._emblem_src.get_height()
        scaled = self._emblem_src.scale_simple(
            max(1, int(w * px / h)), px, GdkPixbuf.InterpType.BILINEAR
        )
        self._emblem_image.set_from_pixbuf(scaled)
        self._emblem_image.show()

    def _on_configure(self, _w, event):
        # Fires on every window resize, with the new size in the event.
        key = (event.width, event.height)
        if key == self._last_np_alloc:
            return False
        self._last_np_alloc = key
        pane_w = max(220, event.width - 290)  # minus the station list / paned handle
        self._apply_np_sizes(pane_w, event.height)
        return False

    def _apply_np_sizes(self, w, h):
        """Emblem shrinks first (to hidden), then album art, to keep everything in view."""
        v = max(0, h - NP_RESERVE)
        if v >= EMBLEM_MAX + ART_MAX:
            emblem, artp = EMBLEM_MAX, ART_MAX
        elif v >= ART_MAX + EMBLEM_MIN:
            emblem, artp = max(EMBLEM_MIN, v - ART_MAX), ART_MAX
        elif v >= ART_MIN + EMBLEM_MIN:
            emblem, artp = EMBLEM_MIN, max(ART_MIN, v - EMBLEM_MIN)
        else:
            emblem, artp = EMBLEM_MIN, ART_MIN
        artp = int(min(artp, max(ART_MIN, w - 70)))  # also fit the pane width
        emblem = int(emblem)
        if artp != self._art_size:
            self._art_size = artp
            self._apply_art_size(artp)
        if emblem != self._emblem_size:
            self._emblem_size = emblem
            self._apply_emblem_size(emblem)
        return False

    def _round_pixbuf(self, pixbuf, radius=14):
        import cairo
        w, h, r = pixbuf.get_width(), pixbuf.get_height(), radius
        surface = cairo.ImageSurface(cairo.FORMAT_ARGB32, w, h)
        cr = cairo.Context(surface)
        cr.new_sub_path()
        cr.arc(w - r, r, r, -1.5708, 0)
        cr.arc(w - r, h - r, r, 0, 1.5708)
        cr.arc(r, h - r, r, 1.5708, 3.1416)
        cr.arc(r, r, r, 3.1416, 4.7124)
        cr.close_path()
        Gdk.cairo_set_source_pixbuf(cr, pixbuf, 0, 0)
        cr.clip()
        cr.paint()
        return Gdk.pixbuf_get_from_surface(surface, 0, 0, w, h)

    def _fade_in_art(self):
        self.art_image.set_opacity(0.0)
        progress = {"v": 0.0}

        def tick():
            progress["v"] += 0.12
            self.art_image.set_opacity(min(1.0, progress["v"]))
            return progress["v"] < 1.0

        GLib.timeout_add(20, tick)

    def _draw_backdrop(self, widget, cr):
        pb = self._backdrop_pixbuf
        if pb is None:
            return False
        aw, ah = widget.get_allocated_width(), widget.get_allocated_height()
        pw, ph = pb.get_width(), pb.get_height()
        if pw == 0 or ph == 0:
            return False
        scale = max(aw / pw, ah / ph)  # cover
        cr.save()
        cr.translate((aw - pw * scale) / 2, (ah - ph * scale) / 2)
        cr.scale(scale, scale)
        Gdk.cairo_set_source_pixbuf(cr, pb, 0, 0)
        cr.paint()
        cr.restore()
        return False

    def _update_backdrop(self, state):
        if not getattr(self, "backdrop", None):
            return
        if state.changed and not state.art_path:
            self._backdrop_pixbuf = None
            self.backdrop.queue_draw()
            return
        if not state.art_path:
            return
        path = state.art_path
        token = self._art_token  # reuse art token so a newer song wins

        def work():
            from .theming import make_backdrop
            return make_backdrop(path)

        def done(png):
            if token != self._art_token or not png:
                return False
            try:
                loader = GdkPixbuf.PixbufLoader()
                loader.write(png)
                loader.close()
                self._backdrop_pixbuf = loader.get_pixbuf()
                self.backdrop.queue_draw()
            except Exception:
                pass
            return False

        _async(work, done)

    def _set_art_icon(self):
        # Use the deco crest as the placeholder cover before/without album art.
        self._art_src = self._load_crest_pixbuf()
        if self._art_src:
            self._apply_art_size(self._art_size)
        else:
            self.art_image.set_from_icon_name("audio-x-generic", Gtk.IconSize.DIALOG)
            self.art_image.set_pixel_size(self._art_size)

    def _load_crest_pixbuf(self):
        theme = Gtk.IconTheme.get_default()
        if theme and theme.has_icon("madradio"):
            try:
                return theme.load_icon("madradio", 512, 0)
            except Exception:
                pass
        try:
            return GdkPixbuf.Pixbuf.new_from_file_at_size(CREST_FALLBACK, 512, 512)
        except Exception:
            return None

    # ----- favorites & history -----

    def _on_fav_clicked(self, _btn):
        if not (self.current_artist and self.current_track):
            return
        self.config.toggle_favorite(self.current_artist, self.current_track)
        self._update_favorite_button()

    def _update_favorite_button(self):
        if not getattr(self, "btn_fav", None):
            return
        has = bool(self.current_artist and self.current_track)
        self.btn_fav.set_sensitive(has)
        faved = has and self.config.is_favorite(self.current_artist, self.current_track)
        ctx = self.btn_fav.get_style_context()
        if faved:
            ctx.add_class("faved")
        else:
            ctx.remove_class("faved")

    def _on_history_clicked(self, _btn):
        dialog = Gtk.Dialog(title="History", transient_for=self, modal=True)
        dialog.add_button("Close", Gtk.ResponseType.CLOSE)
        dialog.set_default_size(440, 540)
        box = dialog.get_content_area()
        box.set_border_width(8)

        items = self.config.history()
        if not items:
            box.pack_start(Gtk.Label(label="No history yet."), True, True, 12)
        else:
            scroller = Gtk.ScrolledWindow()
            scroller.set_vexpand(True)
            listbox = Gtk.ListBox()
            for item in reversed(items):
                listbox.add(self._history_row(item))
            scroller.add(listbox)
            box.pack_start(scroller, True, True, 0)

        dialog.show_all()
        dialog.run()
        dialog.destroy()

    def _history_row(self, item):
        artist = item.get("artist", "")
        track = item.get("track", "")
        row = Gtk.ListBoxRow()
        outer = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL)
        outer.set_border_width(6)
        info = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        info.set_hexpand(True)
        title = Gtk.Label(label=track, xalign=0)
        _add_class(title, "station-name")
        title.set_ellipsize(Pango.EllipsizeMode.END)
        sub = Gtk.Label(label=artist, xalign=0)
        _add_class(sub, "station-tag")
        sub.set_ellipsize(Pango.EllipsizeMode.END)
        info.pack_start(title, False, False, 0)
        info.pack_start(sub, False, False, 0)
        outer.pack_start(info, True, True, 0)

        fav = Gtk.Button(label="♥")
        _add_class(fav, "fav")
        if self.config.is_favorite(artist, track):
            fav.get_style_context().add_class("faved")

        def on_toggle(btn):
            now = self.config.toggle_favorite(artist, track)
            ctx = btn.get_style_context()
            ctx.add_class("faved") if now else ctx.remove_class("faved")
            self._update_favorite_button()  # keep the main control in sync

        fav.connect("clicked", on_toggle)
        outer.pack_start(fav, False, False, 0)
        row.add(outer)
        return row

    # ----- support the station / buy the song -----

    def _on_support_clicked(self, _btn):
        if self._support_url:
            webbrowser.open(self._support_url)

    def _on_bandcamp_clicked(self, _btn):
        if self.current_artist and self.current_track:
            q = urllib.parse.quote(f"{self.current_artist} {self.current_track}")
            webbrowser.open(f"https://bandcamp.com/search?q={q}")

    def _update_support_button(self):
        info = support_for(self.current_station.stream_url) if self.current_station else None
        if info:
            kind, url = info
            self._support_url = url
            verb = "DONATE TO " if kind == DONATE else "SUPPORT "
            self.btn_support.set_label(verb + self.current_station.name.upper())
            self.btn_support.show()
        else:
            self._support_url = None
            self.btn_support.hide()

    def _update_bandcamp_button(self):
        self.btn_bandcamp.set_sensitive(bool(self.current_artist and self.current_track))

    def _update_break_nudge(self, state):
        # Heuristic: playing, on a known station, but no "Artist - Track" => likely a break.
        on_break = (
            self.player.is_playing and state.station is not None
            and not state.artist and self._support_url is not None
        )
        if on_break:
            self.btn_break.set_label(f"● ON A BREAK — SUPPORT {state.station.name.upper()}")
            self.btn_break.show()
        else:
            self.btn_break.hide()

    # ----- settings -----

    def _on_settings_clicked(self, _btn):
        dialog = Gtk.Dialog(title="Settings", transient_for=self, modal=True)
        dialog.add_buttons("Cancel", Gtk.ResponseType.CANCEL, "Save", Gtk.ResponseType.OK)
        grid = Gtk.Grid(column_spacing=8, row_spacing=10, border_width=14)

        head = Gtk.Label(xalign=0)
        head.set_markup("<b>Last.fm</b>  —  for the INFO panel and scrobbling")
        grid.attach(head, 0, 0, 2, 1)

        key_e = Gtk.Entry(text=self.config.lastfm_api_key, hexpand=True)
        sec_e = Gtk.Entry(text=self.config.lastfm_api_secret, visibility=False)
        user_e = Gtk.Entry(text=self.config.lastfm_username)
        user_e.set_placeholder_text("optional — enables your play counts")
        scrob = Gtk.CheckButton(label="Scrobble what I listen to")
        scrob.set_active(self.config.scrobble_enabled)

        def field(r, label, widget):
            grid.attach(Gtk.Label(label=label, xalign=1), 0, r, 1, 1)
            grid.attach(widget, 1, r, 1, 1)

        field(1, "API key", key_e)
        field(2, "Shared secret", sec_e)
        field(3, "Username", user_e)
        grid.attach(scrob, 1, 4, 1, 1)

        connect_btn = Gtk.Button(label="Connect account (for scrobbling)")
        connect_btn.connect(
            "clicked",
            lambda _b: self._lastfm_connect(
                key_e.get_text().strip(), sec_e.get_text().strip()
            ),
        )
        grid.attach(connect_btn, 1, 5, 1, 1)
        self._settings_status = Gtk.Label(xalign=0)
        self._update_settings_status()
        grid.attach(self._settings_status, 1, 6, 1, 1)

        dialog.get_content_area().add(grid)
        dialog.show_all()
        if dialog.run() == Gtk.ResponseType.OK:
            self.config.lastfm_api_key = key_e.get_text().strip()
            self.config.lastfm_api_secret = sec_e.get_text().strip()
            self.config.lastfm_username = user_e.get_text().strip()
            self.config.scrobble_enabled = scrob.get_active()
            self._refresh_info_panel()
        dialog.destroy()

    def _update_settings_status(self):
        if not getattr(self, "_settings_status", None):
            return
        connected = bool(self.config.lastfm_session_key)
        self._settings_status.set_markup(
            "<small>%s</small>" % ("Account connected ✓" if connected else "Not connected")
        )

    # ----- Last.fm info panel -----

    def _on_info_toggled(self, btn):
        self.info_revealer.set_reveal_child(btn.get_active())
        if btn.get_active():
            self._refresh_info_panel()
            # After the reveal animation, scroll down so the panel is visible.
            GLib.timeout_add(300, self._scroll_info_into_view)

    def _scroll_info_into_view(self):
        adj = self.right_scroller.get_vadjustment()
        adj.set_value(adj.get_upper() - adj.get_page_size())
        return False

    def _refresh_info_panel(self):
        if not getattr(self, "info_revealer", None) or not self.info_revealer.get_reveal_child():
            return
        self._info_token += 1
        token = self._info_token
        self._clear_box(self.info_box)

        if not self.config.lastfm_api_key:
            self._info_message("Add your Last.fm API key in Settings to see track info.",
                               with_settings=True)
            return
        if not (self.current_artist and self.current_track):
            self._info_message("No song playing.")
            return

        self._info_message("Looking up…")
        api_key = self.config.lastfm_api_key
        username = self.config.lastfm_username
        artist, track = self.current_artist, self.current_track

        def work():
            return (
                lastfm.track_info(artist, track, api_key, username),
                lastfm.artist_info(artist, api_key),
            )

        def done(result):
            if token != self._info_token:
                return False
            tinfo, ainfo = result if result else (None, None)
            self._populate_info(tinfo, ainfo)
            return False

        _async(work, done)

    def _populate_info(self, tinfo, ainfo):
        self._clear_box(self.info_box)
        if not tinfo and not ainfo:
            self._info_message("No Last.fm data for this song.")
            return

        if tinfo:
            pop = f"{tinfo['listeners_fmt']} listeners · {tinfo['playcount_fmt']} plays"
            if tinfo.get("userplaycount") not in (None, "", "0"):
                pop += f"  ·  you: {tinfo['userplaycount']}"
            self.info_box.pack_start(self._info_label(pop, "info-pop"), False, False, 0)

        tags = (tinfo or {}).get("tags") or (ainfo or {}).get("tags") or []
        if tags:
            self.info_box.pack_start(self._chip_row(tags), False, False, 0)

        if ainfo and ainfo.get("bio"):
            self.info_box.pack_start(
                self._info_label(f"ABOUT {ainfo['name'].upper()}", "info-head"), False, False, 0)
            bio = self._info_label(ainfo["bio"], "info-bio")
            bio.set_line_wrap(True)
            bio.set_max_width_chars(46)
            self.info_box.pack_start(bio, False, False, 0)
            self.info_box.pack_start(self._info_label(
                f"{ainfo['listeners_fmt']} listeners · {ainfo['playcount_fmt']} plays",
                "info-sub"), False, False, 0)

        if ainfo and ainfo.get("similar"):
            self.info_box.pack_start(
                self._info_label("SIMILAR ARTISTS", "info-head"), False, False, 0)
            self.info_box.pack_start(self._chip_row(ainfo["similar"]), False, False, 0)

        self.info_box.show_all()

    def _clear_box(self, box):
        for child in box.get_children():
            box.remove(child)

    def _info_message(self, text, with_settings=False):
        lbl = self._info_label(text, "info-sub")
        lbl.set_line_wrap(True)
        self.info_box.pack_start(lbl, False, False, 0)
        if with_settings:
            btn = Gtk.Button(label="Open Settings")
            btn.set_halign(Gtk.Align.START)
            btn.connect("clicked", self._on_settings_clicked)
            self.info_box.pack_start(btn, False, False, 0)
        self.info_box.show_all()

    def _info_label(self, text, css):
        lbl = Gtk.Label(label=text, xalign=0)
        _add_class(lbl, css)
        return lbl

    def _chip_row(self, items):
        flow = Gtk.FlowBox()
        flow.set_selection_mode(Gtk.SelectionMode.NONE)
        flow.set_max_children_per_line(20)
        flow.set_column_spacing(6)
        flow.set_row_spacing(6)
        for it in items:
            flow.add(self._info_label(it, "chip"))
        return flow

    def _lastfm_connect(self, api_key, api_secret):
        """Last.fm desktop auth: get a token, open the browser to authorize, then
        exchange it for a session key once the user confirms."""
        if not (api_key and api_secret):
            self._toast("Enter your API key and secret first.")
            return
        from . import scrobbler

        def got_token(token):
            if not token:
                self._toast("Couldn't start Last.fm sign-in (check your API key).")
                return False
            import webbrowser
            webbrowser.open(scrobbler.auth_url(api_key, token))
            dlg = Gtk.MessageDialog(
                transient_for=self, modal=True, message_type=Gtk.MessageType.INFO,
                buttons=Gtk.ButtonsType.OK_CANCEL,
                text="Authorize MadRadio in the browser that just opened, then click OK.",
            )
            proceed = dlg.run() == Gtk.ResponseType.OK
            dlg.destroy()
            if proceed:
                self._finish_lastfm_connect(api_key, api_secret, token)
            return False

        _async(lambda: scrobbler.get_token(api_key), got_token)

    def _finish_lastfm_connect(self, api_key, api_secret, token):
        from . import scrobbler

        def done(res):
            sk, name = res if res else (None, None)
            if sk:
                self.config.lastfm_session_key = sk
                if name and not self.config.lastfm_username:
                    self.config.lastfm_username = name
                self.config.scrobble_enabled = True
                self._toast(f"Connected to Last.fm as {name} ✓  (scrobbling on)")
                self._update_settings_status()
            else:
                self._toast("Last.fm authorization didn't complete — try again.")
            return False

        _async(lambda: scrobbler.get_session(api_key, api_secret, token), done)

    # ----- lyrics -----

    def _on_lyrics_clicked(self, _btn):
        artist, track = self.current_artist, self.current_track
        dialog = Gtk.Dialog(title="Lyrics", transient_for=self, modal=True)
        dialog.add_button("Close", Gtk.ResponseType.CLOSE)
        dialog.set_default_size(440, 520)

        box = dialog.get_content_area()
        box.set_border_width(12)
        header = Gtk.Label()
        _add_class(header, "lyrics-head")
        header.set_markup(
            f"<b>{GLib.markup_escape_text(track or 'Lyrics')}</b>\n"
            f"<span foreground='#f6b93b'>{GLib.markup_escape_text(artist)}</span>"
        )
        header.set_justify(Gtk.Justification.CENTER)
        box.pack_start(header, False, False, 6)

        scroller = Gtk.ScrolledWindow()
        scroller.set_vexpand(True)
        view = Gtk.TextView(editable=False, cursor_visible=False, wrap_mode=Gtk.WrapMode.WORD)
        view.set_left_margin(8)
        view.set_right_margin(8)
        buf = view.get_buffer()
        scroller.add(view)
        box.pack_start(scroller, True, True, 0)
        dialog.show_all()

        if not artist or not track:
            buf.set_text("No song is playing.")
        else:
            buf.set_text("Looking up lyrics…")

            def done(text):
                buf.set_text(
                    text or "No lyrics found for this song.\n\n"
                    "(Stations sometimes report the artist and title in an order "
                    "LRCLIB can't match.)"
                )
                return False

            _async(lambda: lyrics.fetch(artist, track), done)

        dialog.run()
        dialog.destroy()

    # ----- recording -----

    def _toggle_record(self):
        if self.recorder.is_recording:
            count = len(self.recorder.saved_files)
            self.recorder.stop()
            self.btn_record.set_label("Record")
            self._toast(f"Recording stopped — {count} file(s) in {self.config.recordings_dir}")
            return

        def start(url):
            if not url:
                self._toast("Couldn't resolve the stream to record.")
                return False
            self.recorder.start(url, resolver.USER_AGENT)
            self.btn_record.set_label("Stop Rec")
            self._toast(f"Recording → {self.config.recordings_dir}")
            return False

        station = self.current_station

        def resolve_work():
            if station.resolve_url:
                return resolver.resolve(station.stream_url)
            return station.stream_url

        _async(resolve_work, start)

    # ----- sleep timer -----

    def _build_sleep_menu(self):
        menu = Gtk.Menu()
        for label, mins in [("Off", 0), ("15 minutes", 15), ("30 minutes", 30),
                            ("45 minutes", 45), ("1 hour", 60), ("90 minutes", 90)]:
            item = Gtk.MenuItem(label=label)
            item.connect("activate", lambda _w, m=mins: self._set_sleep_timer(m))
            menu.append(item)
        menu.show_all()
        return menu

    def _set_sleep_timer(self, minutes):
        if self._sleep_source:
            GLib.source_remove(self._sleep_source)
            self._sleep_source = None
        if minutes <= 0:
            self.btn_sleep.set_label("Sleep")
            self._toast("Sleep timer off")
            return
        self._sleep_source = GLib.timeout_add_seconds(minutes * 60, self._sleep_fire)
        self.btn_sleep.set_label(f"Sleep {minutes}m")
        self._toast(f"Sleeping in {minutes} minutes")

    def _sleep_fire(self):
        self._sleep_source = None
        self.btn_sleep.set_label("Sleep")
        self._fade_out_and_stop()
        return False

    def _fade_out_and_stop(self):
        start = self.player.get_volume()
        steps = [start * (1 - i / 8.0) for i in range(1, 9)]

        def step():
            if not steps:
                self.player.stop()
                self.player.set_volume(start)  # restore for next play
                self._suppress_vol = True
                try:
                    if self.vol_button:
                        self.vol_button.set_value(start)
                finally:
                    self._suppress_vol = False
                return False
            self.player.set_volume(max(0.0, steps.pop(0)))
            return True

        GLib.timeout_add(400, step)

    # ----- misc -----

    def _on_volume(self, _btn, value):
        if self._suppress_vol:
            return
        self.player.set_volume(value)
        self.config.volume = value
        if self.mpris:
            self.mpris.notify_volume(value)

    def _toast(self, message):
        bar = Gtk.MessageDialog(
            transient_for=self, modal=True, message_type=Gtk.MessageType.INFO,
            buttons=Gtk.ButtonsType.OK, text=message,
        )
        bar.run()
        bar.destroy()

    def _on_destroy(self, _w):
        try:
            if self.recorder.is_recording:
                self.recorder.stop()
            self.player.stop()
        except Exception:
            pass


class MadRadioApp(Gtk.Application):
    def __init__(self):
        super().__init__(application_id="com.radiostream.MadRadio")
        self.window = None

    def do_activate(self):
        style.apply()
        if not self.window:
            self.window = MadRadioWindow(self)
        self.window.show_all()
        self.window.present()


def main():
    import sys
    # Set the program name so the WM_CLASS / taskbar shows "MadRadio" instead of
    # "__main__.py" (the default when launched via `python -m madradio`).
    GLib.set_prgname("MadRadio")
    GLib.set_application_name("MadRadio")
    app = MadRadioApp()
    return app.run(sys.argv)
