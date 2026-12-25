"""The add-on's screens."""

import time
from urllib.parse import parse_qsl, urlencode

import xbmc
import xbmcgui
import xbmcplugin

from madradio import lyrics, support

from . import playback


def run(argv):
    handle = int(argv[1])
    params = dict(parse_qsl(argv[2].lstrip("?")))
    _ACTIONS.get(params.pop("action", ""), root)(handle, **params)


def _url(action, **params):
    return playback.BASE + "?" + urlencode({"action": action, **params})


def _run(action, **params):
    return f"RunPlugin({_url(action, **params)})"


def _add(handle, label, action, folder=False, label2="", image="", menu=(), **params):
    item = xbmcgui.ListItem(label, label2, offscreen=True)
    image = image or playback.icon()
    item.setArt({"thumb": image, "icon": image})
    if menu:
        item.addContextMenuItems(list(menu))
    xbmcplugin.addDirectoryItem(handle, _url(action, **params), item, folder)


def root(handle):
    store = playback.store()
    artist, track = playback.get_prop("artist"), playback.get_prop("track")
    if track and xbmc.Player().isPlaying():
        _add(handle, f"[B]Now: {artist} - {track}[/B]", "song", artist=artist, track=track)
    for s in store.stations():
        menu = []
        if support.support_for(s.stream_url):
            menu.append(("Support this station", _run("support", id=s.id)))
        if s.id != "weqx":
            menu.append(("Remove station", _run("remove", id=s.id)))
        label = f"{s.name}  [COLOR grey]{s.tagline}[/COLOR]" if s.tagline else s.name
        _add(handle, label, "play", menu=menu, id=s.id)
    _add(handle, "Favorite songs", "favorites", folder=True, image="DefaultMusicSongs.png")
    _add(handle, "Recently played", "history", folder=True,
         image="DefaultMusicRecentlyPlayed.png")
    _add(handle, "Add a station", "add", image="DefaultAddSource.png")
    if store.has_hidden():
        _add(handle, "Bring back removed stations", "restore", image="DefaultAddonsUpdates.png")
    _add(handle, "Settings", "settings", image="DefaultAddonProgram.png")
    xbmcplugin.endOfDirectory(handle, cacheToDisc=False)


def play(handle, id):
    station = playback.store().find(id)
    if not station:
        if handle >= 0:
            xbmcplugin.setResolvedUrl(handle, False, xbmcgui.ListItem())
        _notify("That station is no longer in the list")
    elif handle >= 0:       # opened as a file, e.g. from a remote-control app
        xbmcplugin.setResolvedUrl(handle, True, playback.stream_item(station))
    else:
        playback.play(station)


def history(handle):
    for h in reversed(playback.store().history()):
        when = time.strftime("%a %H:%M", time.localtime(h["ts"]))
        _song(handle, h, f"{when}  {h['station']}")


def favorites(handle):
    for f in reversed(playback.store().favorites()):
        _song(handle, f, "")


def _song(handle, song, note):
    label = f"{song['artist']} - {song['track']}"
    if note:
        label += f"  [COLOR grey]{note}[/COLOR]"
    _add(handle, label, "song", image="DefaultAudio.png",
         artist=song["artist"], track=song["track"])


def _song_list(fill):
    def show(handle):
        fill(handle)
        xbmcplugin.endOfDirectory(handle, cacheToDisc=False)
    return show


def song(handle, artist, track):
    store = playback.store()
    favorite = store.is_favorite(artist, track)
    choice = xbmcgui.Dialog().select(f"{artist} - {track}", [
        "Lyrics", "Remove from favorites" if favorite else "Add to favorites"])
    if choice == 0:
        progress = xbmcgui.DialogProgressBG()
        progress.create("MadRadio", "Looking for lyrics")
        try:
            text = lyrics.fetch(artist, track)
        finally:
            progress.close()
        if text:
            xbmcgui.Dialog().textviewer(f"{artist} - {track}", text)
        else:
            _notify("No lyrics found")
    elif choice == 1:
        _notify("Added to favorites" if store.toggle_favorite(artist, track)
                else "Removed from favorites")
        _refresh()


def add(handle):
    name = xbmcgui.Dialog().input("Station name").strip()
    if not name:
        return
    url = xbmcgui.Dialog().input("Stream address", "https://").strip()
    if not url.startswith(("http://", "https://")) or len(url) < 12:
        if url not in ("", "https://"):
            _notify("The address must start with http:// or https://")
        return
    playback.store().add_station(name, url)
    _refresh()


def remove(handle, id):
    store = playback.store()
    station = store.find(id)
    if station and xbmcgui.Dialog().yesno("MadRadio", f"Remove {station.name}?"):
        store.remove_station(id)
        _refresh()


def restore(handle):
    playback.store().restore_presets()
    _refresh()


def show_support(handle, id):
    station = playback.store().find(id)
    if station:
        _kind, url = support.support_for(station.stream_url)
        xbmcgui.Dialog().ok(f"Support {station.name}", f"On your phone or computer, go to:\n{url}")


def settings(handle):
    playback.addon().openSettings()


def _notify(message):
    xbmcgui.Dialog().notification("MadRadio", message, playback.icon())


def _refresh():
    xbmc.executebuiltin("Container.Refresh")


_ACTIONS = {
    "play": play, "song": song, "add": add, "remove": remove, "restore": restore,
    "support": show_support, "settings": settings,
    "history": _song_list(history), "favorites": _song_list(favorites),
}
