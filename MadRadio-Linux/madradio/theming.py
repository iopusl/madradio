"""
Dynamic accent color drawn from the current album art (the Spotify/Apple Music touch):
extract a vibrant swatch from the cover and re-tint the gold accents to match. Falls
back to the base gold when art is missing or too dull.

A single secondary CssProvider sits one priority above style.apply()'s base provider and
just gets its data reloaded per song; emptying it restores the base gold.
"""

import colorsys
import threading
from io import BytesIO

import gi

gi.require_version("Gtk", "3.0")
from gi.repository import Gtk, Gdk, GLib  # noqa: E402

from PIL import Image, ImageEnhance, ImageFilter  # noqa: E402

_CHARCOAL = (10, 7, 5)  # #0a0705, the app background
_MIN_CONTRAST = 3.5


def _run_async(work, done):
    def run():
        try:
            result = work()
        except Exception:
            result = None
        GLib.idle_add(done, result)
    threading.Thread(target=run, daemon=True).start()


def _luminance(r, g, b):
    def f(c):
        c /= 255.0
        return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4
    return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b)


def _contrast(rgb):
    l1, l2 = _luminance(*rgb), _luminance(*_CHARCOAL)
    hi, lo = max(l1, l2), min(l1, l2)
    return (hi + 0.05) / (lo + 0.05)


def _ensure_contrast(rgb):
    """Lighten the swatch until it reads clearly against the charcoal background."""
    r, g, b = rgb
    h, s, v = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)
    tries = 0
    while _contrast((r, g, b)) < _MIN_CONTRAST and tries < 12:
        v = min(1.0, v + 0.08)
        r, g, b = (int(c * 255) for c in colorsys.hsv_to_rgb(h, s, v))
        r, g, b = int(r), int(g), int(b)
        tries += 1
    return (r, g, b)


def dominant_accent(path):
    """Return a vibrant '#RRGGBB' accent from the image at `path`, or None if too dull."""
    try:
        img = Image.open(path).convert("RGB")
    except Exception:
        return None
    img.thumbnail((64, 64))
    try:
        q = img.quantize(colors=8, method=Image.FASTOCTREE)
    except Exception:
        q = img.quantize(colors=8)
    palette = q.getpalette() or []
    colors = q.getcolors() or []

    best, best_score = None, 0.0
    for count, idx in colors:
        base = idx * 3
        if base + 2 >= len(palette):
            continue
        r, g, b = palette[base], palette[base + 1], palette[base + 2]
        h, s, v = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)
        if s < 0.35 or v < 0.25 or v > 0.97:
            continue  # grey / too dark / blown out
        score = s * (count ** 0.5)
        if score > best_score:
            best, best_score = (r, g, b), score

    if best is None:
        return None
    r, g, b = _ensure_contrast(best)
    return "#%02x%02x%02x" % (r, g, b)


def make_backdrop(path, size=600):
    """Blurred + darkened version of the cover for the now-playing backdrop (PNG bytes)."""
    try:
        img = Image.open(path).convert("RGB")
    except Exception:
        return None
    img.thumbnail((size, size))
    img = img.filter(ImageFilter.GaussianBlur(28))
    img = ImageEnhance.Brightness(img).enhance(0.42)
    buf = BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


class Theming:
    def __init__(self, hub):
        self._provider = Gtk.CssProvider()
        Gtk.StyleContext.add_provider_for_screen(
            Gdk.Screen.get_default(),
            self._provider,
            Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION + 1,
        )
        self._current = None
        hub.subscribe(self._on_now_playing)

    def _on_now_playing(self, state):
        if state.changed:
            self.apply(None)          # new song — back to gold until cover resolves
            return
        if state.art_path:
            path = state.art_path
            _run_async(lambda: dominant_accent(path), self.apply)

    def apply(self, hex_color):
        if hex_color == self._current:
            return
        self._current = hex_color
        if not hex_color:
            self._provider.load_from_data(b"")   # restore base gold
            return
        self._provider.load_from_data(self._css(hex_color).encode())
        return False  # so it can be used as a GLib.idle_add callback too

    @staticmethod
    def _css(c):
        return f"""
        .now-label {{ color: {c}; }}
        .station {{ color: {c}; }}
        .tagline {{ color: {c}; }}
        .deco-rule {{ background-color: {c}; }}
        button.play {{ background-color: {c}; color: #120c06; border-color: {c}; }}
        button.play:hover {{ background-color: {c}; }}
        list row:selected, list row:selected:focus {{
            box-shadow: inset 4px 0 0 0 {c};
            background-color: alpha({c}, 0.16);
        }}
        .nowplaying {{ border-color: alpha({c}, 0.5); }}
        headerbar {{ border-bottom-color: {c}; }}
        """
