"""
Deco theme for MadRadio — charcoal / ivory / gold, drawn from the app icon
(WNEW-FM '77). Applied globally via a GTK CSS provider; headings use the condensed
Roboto face for a streamline Art-Deco feel.
"""

import gi

gi.require_version("Gtk", "3.0")
from gi.repository import Gtk, Gdk, Pango  # noqa: E402

CSS = b"""
@define-color ink2 #0a0705;
@define-color ink  #1c1610;
@define-color ink3 #2a2118;
@define-color ivory #f1e6cd;
@define-color ivorydim #b3a784;
@define-color gold #f6b93b;

window, .background, dialog, messagedialog {
  background-color: @ink2;
  color: @ivory;
}

/* ---- Header ---- */
headerbar {
  background-image: linear-gradient(to bottom, #241d16, #0e0a06);
  border-bottom: 2px solid @gold;
  box-shadow: none;
  color: @ivory;
  padding: 4px 10px;
  min-height: 40px;
}
.wordmark {
  font-family: "Roboto Condensed", "DejaVu Sans Condensed", sans-serif;
  font-weight: bold;
  font-size: 19px;
  color: @ivory;
}
.tagline {
  font-family: "Roboto Condensed", sans-serif;
  font-size: 9px;
  color: @gold;
}
.headerstation {
  font-family: "Roboto Condensed", "DejaVu Sans Condensed", sans-serif;
  font-size: 13px;
  color: @gold;
}

/* ---- Buttons ---- */
button {
  background-image: none;
  background-color: rgba(241, 230, 205, 0.05);
  color: @ivory;
  border: 1px solid alpha(@gold, 0.5);
  border-radius: 2px;
  padding: 6px 12px;
  text-shadow: none;
  box-shadow: none;
}
button:hover { background-color: alpha(@gold, 0.18); border-color: @gold; }
button:active { background-color: alpha(@gold, 0.32); }
button:disabled { color: @ivorydim; border-color: alpha(@gold, 0.2); }
button.play {
  background-color: @gold;
  color: #1a120a;
  border: 1px solid @gold;
}
button.play:hover { background-color: #ffce5e; }
/* icon-only toolbar buttons (add/remove) a touch quieter */
button.flat-deco { border-color: alpha(@gold, 0.3); }
/* heart favorite toggle */
button.fav { color: @ivorydim; border-color: alpha(@gold, 0.3); font-size: 15px; padding: 6px 11px; }
button.fav:hover { color: @gold; }
button.fav.faved { color: @gold; border-color: alpha(@gold, 0.6); }
button.fav:disabled { color: alpha(@ivory, 0.25); }
/* support-the-station button + ad-break nudge */
button.support {
  background-color: alpha(@gold, 0.14);
  color: @gold;
  border: 1px solid @gold;
}
button.support:hover { background-color: alpha(@gold, 0.30); color: #1a120a; }
button.break-nudge {
  background-color: alpha(@gold, 0.12);
  color: @gold;
  border: 1px solid alpha(@gold, 0.5);
  font-family: "Roboto Condensed", sans-serif;
  font-size: 12px;
}
button.break-nudge:hover { background-color: alpha(@gold, 0.24); }

/* ---- Station list ---- */
list { background-color: @ink; }
list row { background-color: transparent; color: @ivory; padding: 0; }
list row:hover { background-color: rgba(255, 255, 255, 0.04); }
list row:selected, list row:selected:focus {
  background-color: alpha(@gold, 0.16);
  box-shadow: inset 4px 0 0 0 @gold;
  color: @ivory;
}
.station-name {
  font-family: "Roboto Condensed", sans-serif;
  font-weight: bold;
  font-size: 14px;
  color: @ivory;
}
.station-tag { font-size: 10px; color: @ivorydim; }

/* ---- Now playing card ---- */
.nowplaying {
  background-color: @ink;
  border: 1px solid alpha(@gold, 0.28);
  border-radius: 4px;
}
/* let the blurred backdrop show around the card */
.np-transparent, .np-transparent viewport { background-color: transparent; }
/* album art: rounded shadow (the pixbuf itself is rounded in code) */
.albumart {
  border-radius: 14px;
  box-shadow: 0 10px 28px rgba(0, 0, 0, 0.6);
  background-color: transparent;
}
.now-label {
  font-family: "Roboto Condensed", sans-serif;
  font-weight: bold;
  font-size: 11px;
  color: @gold;
}
.track-title {
  font-family: "Roboto Condensed", "DejaVu Sans Condensed", sans-serif;
  font-weight: bold;
  font-size: 26px;
  color: @ivory;
}
.artist { font-size: 16px; color: @ivorydim; }
.station {
  font-family: "Roboto Condensed", sans-serif;
  font-size: 11px;
  color: @gold;
}
.deco-rule { background-color: @gold; }
.deco-rule-thin { background-color: alpha(@ivory, 0.25); }

/* ---- Last.fm info panel ---- */
.infopanel {
  background-color: @ink2;
  border: 1px solid alpha(@gold, 0.22);
  border-radius: 4px;
}
.info-pop { color: @ivory; font-weight: bold; font-size: 14px; }
.info-head {
  font-family: "Roboto Condensed", sans-serif;
  font-weight: bold;
  color: @gold;
  font-size: 11px;
  margin-top: 6px;
}
.info-bio { color: @ivorydim; font-size: 13px; }
.info-sub { color: @ivorydim; font-size: 12px; }
.chip {
  background-color: @ink3;
  color: @ivory;
  border: 1px solid alpha(@gold, 0.35);
  border-radius: 11px;
  padding: 2px 11px;
  font-size: 11px;
}

/* ---- Inputs / lyrics / scrollbars ---- */
entry {
  background-color: @ink2;
  color: @ivory;
  border: 1px solid alpha(@gold, 0.4);
  border-radius: 2px;
}
entry:focus { border-color: @gold; }
textview, textview text {
  background-color: @ink;
  color: @ivory;
}
.lyrics-head {
  font-family: "Roboto Condensed", sans-serif;
  font-weight: bold;
  color: @ivory;
}
separator { background-color: alpha(@gold, 0.3); min-height: 1px; min-width: 1px; }
scrollbar { background-color: @ink2; border: none; }
scrollbar slider {
  background-color: alpha(@ivory, 0.25);
  border-radius: 6px;
  min-width: 7px;
  min-height: 7px;
}
scrollbar slider:hover { background-color: alpha(@gold, 0.6); }

paned separator { background-color: alpha(@gold, 0.25); }
"""


def apply():
    """Install the deco CSS globally and prefer the dark variant of widgets."""
    settings = Gtk.Settings.get_default()
    if settings is not None:
        settings.set_property("gtk-application-prefer-dark-theme", True)

    provider = Gtk.CssProvider()
    provider.load_from_data(CSS)
    Gtk.StyleContext.add_provider_for_screen(
        Gdk.Screen.get_default(),
        provider,
        Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION,
    )


def letterspace(label, spacing=2048):
    """Apply Art-Deco letter-spacing to a label (Pango units; ~1024 = 1pt).

    Persists across set_text(), so safe on dynamically-updated labels.
    """
    try:
        attrs = Pango.AttrList()
        attrs.insert(Pango.attr_letter_spacing_new(spacing))
        label.set_attributes(attrs)
    except Exception:
        pass  # older Pango without the attr constructor — skip gracefully
