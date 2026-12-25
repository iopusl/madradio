"""Starting a station, shared by the menu and the service."""

import urllib.request

import xbmc
import xbmcaddon
import xbmcgui
import xbmcvfs

from madradio import resolver

from .store import Store

ADDON_ID = "plugin.audio.madradio"
BASE = f"plugin://{ADDON_ID}/"

_home = xbmcgui.Window(10000)


def addon():
    return xbmcaddon.Addon(ADDON_ID)


def store():
    return Store(xbmcvfs.translatePath(addon().getAddonInfo("profile")))


def icon():
    return addon().getAddonInfo("icon")


def log(message, level=xbmc.LOGINFO):
    xbmc.log(f"[MadRadio] {message}", level)


# Window properties are how the menu and the service (separate processes) talk.
def get_prop(name):
    return _home.getProperty(f"madradio.{name}")


def set_prop(name, value):
    _home.setProperty(f"madradio.{name}", value)


def stream_item(station):
    """A playable item for the station. Resolves WEQX's short-lived address first."""
    url = station.stream_url
    if station.resolve_url:
        url = resolver.resolve(url)
    path = f"{url}|User-Agent={resolver.USER_AGENT}"
    item = xbmcgui.ListItem(station.name, path=path, offscreen=True)
    tag = item.getMusicInfoTag()
    tag.setTitle(station.name)
    tag.setAlbum(station.name)
    item.setArt({"thumb": icon(), "icon": icon()})
    set_prop("station", station.id)
    set_prop("url", path)
    return item


def play(station):
    item = stream_item(station)
    log(f"playing {station.id}")
    xbmc.Player().play(item.getPath(), item)


def reachable(station):
    """True if the station is answering, so a retry won't put up Kodi's error box."""
    resolver.invalidate(station.stream_url)
    url = resolver.resolve(station.stream_url) if station.resolve_url else station.stream_url
    try:
        request = urllib.request.Request(url, headers={"User-Agent": resolver.USER_AGENT})
        with urllib.request.urlopen(request, timeout=4) as response:
            return bool(response.read(1))
    except Exception:
        return False
