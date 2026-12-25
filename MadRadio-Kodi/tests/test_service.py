"""The service's logic against a stand-in for Kodi."""
import os
import sys
import types
import unittest
from unittest import mock

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
sys.path[:0] = [os.path.join(ROOT, "plugin.audio.madradio/resources/lib"),
                os.path.join(ROOT, "../MadRadio-Linux")]


class Tag:
    def __init__(self):
        self.artist = self.title = ""
    getArtist = lambda self: self.artist
    getTitle = lambda self: self.title
    setAlbum = lambda self, v: None

    def setArtist(self, v): self.artist = v
    def setTitle(self, v): self.title = v


class Item:
    def __init__(self, tag):
        self.tag, self.art = tag, {}
    getMusicInfoTag = lambda self: self.tag
    def setArt(self, art): self.art = art


class Player:
    playing = True
    path = "url"
    def __init__(self):
        self.tag, self.updates = Tag(), []
    isPlaying = lambda self: self.playing
    getPlayingFile = lambda self: self.path
    getTime = lambda self: 5
    getMusicInfoTag = lambda self: self.tag
    getPlayingItem = lambda self: Item(self.tag)
    def updateInfoTag(self, item): self.updates.append((self.tag.artist, self.tag.title, item.art["thumb"]))


xbmc = types.SimpleNamespace(Player=Player, Monitor=object, log=lambda *a: None,
                             LOGINFO=1, LOGWARNING=2, LOGDEBUG=0)
gui = types.SimpleNamespace(Window=lambda _id: mock.Mock(), ListItem=mock.Mock)
sys.modules.update(xbmc=xbmc, xbmcgui=gui, xbmcaddon=mock.Mock(), xbmcvfs=mock.Mock())

from madradio import stations as st  # noqa: E402
from mrkodi import playback, service  # noqa: E402


class Service(unittest.TestCase):
    def setUp(self):
        self.props = {"station": "thecurrent", "url": "url"}
        self.store = mock.Mock()
        self.store.find = lambda sid: next(s for s in [st.WEQX] + st.PRESETS if s.id == sid)
        for name, value in dict(get_prop=lambda n: self.props.get(n, ""),
                                set_prop=self.props.__setitem__, store=lambda: self.store,
                                icon=lambda: "icon", play=mock.Mock(),
                                reachable=lambda s: True).items():
            p = mock.patch.object(playback, name, value)
            p.start()
            self.addCleanup(p.stop)
        p = mock.patch.object(service.art, "fetch_url", lambda a, t: "")
        p.start()
        self.addCleanup(p.stop)
        self.player = service.RadioPlayer()

    def heard(self, artist, title):
        self.player.tag.artist, self.player.tag.title = artist, title
        self.player.tick()

    def test_cover_does_not_swap_artist_and_title(self):
        self.heard("", "Loser-Beck")
        with mock.patch.object(service.art, "fetch_url", lambda a, t: "cover"):
            self.player._find_art(self.player.shown)
        for _ in range(3):
            self.player.tick()
        self.assertEqual(self.player.updates, [("Beck", "Loser", "icon"), ("Beck", "Loser", "cover")])
        self.store.add_history.assert_called_once_with("Beck", "Loser", "The Current")

    def test_drop_retries_first_after_two_seconds_even_after_earlier_trouble(self):
        self.heard("", "Loser-Beck")
        self.player.attempt = 5
        self.player.onPlayBackStopped()
        self.assertIsNone(self.player.retry_at)
        self.heard("", "Loser-Beck")
        self.player.onPlayBackEnded()
        self.assertEqual(self.player.attempt, 1)

    def test_no_restart_when_paused_or_switched(self):
        self.heard("", "Loser-Beck")
        self.player.onPlayBackPaused()
        self.player.onPlayBackEnded()
        self.assertIsNone(self.player.retry_at)
        self.player.onPlayBackStarted()
        self.heard("", "Loser-Beck")
        self.props["station"] = "weqx"
        self.player.onPlayBackEnded()
        self.assertIsNone(self.player.retry_at)

    def test_retry_that_fails_early_tries_again_then_gives_up(self):
        self.heard("", "Loser-Beck")
        self.player.onPlayBackEnded()
        self.player.playing = False
        for _ in range(30):
            self.player.retry_at = self.player.retry_at and 0.001
            self.player.tick()
            self.player.onPlayBackStarted()
            self.player.onPlayBackEnded()
        self.assertIsNone(self.player.retry_at)
        self.assertLess(playback.play.call_count, 15)

    def test_leaves_other_music_alone(self):
        self.player.path = "/music/song.mp3"
        self.heard("Someone", "Else")
        self.assertEqual(self.player.updates, [])


if __name__ == "__main__":
    unittest.main()
