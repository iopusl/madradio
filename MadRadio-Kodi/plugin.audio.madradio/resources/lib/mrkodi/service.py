"""
Runs while Kodi does. While a MadRadio station plays it replaces Kodi's raw stream title
with the cleaned-up song and its cover, logs songs, and reconnects after a drop.
"""

import threading
import time

import xbmc

from madradio import art

from . import playback
from .display import next_shown

# Seconds to wait before each try; about ten minutes in all.
RETRY_DELAYS = [2, 5, 10, 20, 30] + [60] * 9
START_TIMEOUT = 20


class RadioPlayer(xbmc.Player):
    def __init__(self):
        super().__init__()
        self.station = None     # the station now playing, or None
        self.paused = False
        self.attempt = 0
        self.retry_at = None
        self.retry_station = None
        self._reset_song()

    def _reset_song(self):
        self.applied = None     # (artist, title) we last wrote to Kodi's tag
        self.shown = None
        self.art_url = ""
        self.art_ready = False

    # --- Kodi callbacks ---

    def onPlayBackStarted(self):
        self.retry_at = None
        self.paused = False

    def onPlayBackPaused(self):
        self.paused = True

    def onPlayBackResumed(self):
        self.paused = False

    def onPlayBackStopped(self):
        self._finished()
        self.retry_station = None
        self.retry_at = None
        self.attempt = 0

    def onPlayBackEnded(self):
        self._dropped()

    def onPlayBackError(self):
        self._dropped()

    def _finished(self):
        station, self.station = self.station, None
        self._reset_song()
        playback.set_prop("artist", "")
        playback.set_prop("track", "")
        return station

    def _dropped(self):
        # A station never ends by itself, so an end is a lost connection. Not if it was
        # paused (don't start playing to an empty room) or another station was chosen.
        was_paused = self.paused
        # (retry_station: a reconnect that failed before we saw it playing)
        station = self._finished() or self.retry_station
        if (station and not was_paused and playback.get_prop("station") == station.id
                and playback.addon().getSettingBool("reconnect")):
            playback.log(f"{station.id} dropped, will reconnect", xbmc.LOGWARNING)
            self.retry_station = station
            self._schedule_retry()

    # --- once a second ---

    def tick(self):
        if self.isPlaying():
            self._update()
        elif self.retry_at and time.monotonic() >= self.retry_at:
            self._retry()

    def _update(self):
        path = self.getPlayingFile()
        if path != playback.get_prop("url") and not path.startswith(playback.BASE):
            if self.station:
                self._finished()
            self.retry_station = None
            self.attempt = 0
            return
        station_id = playback.get_prop("station")
        if not self.station or self.station.id != station_id:
            self._finished()
            self.station = playback.store().find(station_id)
            if not self.station:
                return
        self.retry_station = None
        # Only forget earlier failures once the stream has held for a while.
        if self.attempt and self.getTime() > 30:
            self.attempt = 0

        tag = self.getMusicInfoTag()
        seen = (tag.getArtist(), tag.getTitle())
        if seen == self.applied:
            # Our own text: never parse it again (The Current sends "Track-Artist", so a
            # second pass would swap the two).
            if self.art_ready:
                self._apply()
            return
        new = next_shown(*seen, self.station, self.shown)
        if new != self.shown:
            self.shown = new
            self.art_url = ""
            playback.set_prop("artist", new.artist if new.is_song else "")
            playback.set_prop("track", new.track if new.is_song else "")
            if new.is_song:
                playback.store().add_history(new.artist, new.track, self.station.name)
                if playback.addon().getSettingBool("album_art"):
                    threading.Thread(target=self._find_art, args=(new,), daemon=True).start()
        self._apply()

    def _apply(self):
        self.art_ready = False
        item = self.getPlayingItem()
        tag = item.getMusicInfoTag()
        tag.setArtist(self.shown.artist)
        tag.setTitle(self.shown.track)
        tag.setAlbum(self.station.name)
        cover = self.art_url or playback.icon()
        item.setArt({"thumb": cover, "icon": cover})
        self.updateInfoTag(item)
        self.applied = (self.shown.artist, self.shown.track)

    def _find_art(self, song):
        url = art.fetch_url(song.artist, song.track)
        if url and song == self.shown:
            self.art_url = url
            self.art_ready = True   # the next tick writes it to Kodi

    # --- reconnecting ---

    def _schedule_retry(self):
        if self.attempt >= len(RETRY_DELAYS):
            playback.log(f"giving up on {self.retry_station.id}", xbmc.LOGWARNING)
            self.retry_station = None
            self.retry_at = None
            return
        self.retry_at = time.monotonic() + RETRY_DELAYS[self.attempt]
        self.attempt += 1

    def _retry(self):
        station = self.retry_station
        self.retry_at = None
        if not station:
            return
        up = playback.reachable(station)
        # The check takes a moment; the user may have started something meanwhile.
        if self.isPlaying() or self.retry_station is not station:
            return
        if up:
            playback.play(station)
            # Cleared by onPlayBackStarted; otherwise this counts as another failure.
            self.retry_at = time.monotonic() + START_TIMEOUT
            self.attempt = min(self.attempt + 1, len(RETRY_DELAYS))
        else:
            self._schedule_retry()


def run():
    monitor = xbmc.Monitor()
    player = RadioPlayer()
    playback.log("service started")
    while not monitor.waitForAbort(1):
        try:
            player.tick()
        except Exception as e:      # e.g. playback stopped between two calls
            playback.log(f"tick: {e!r}", xbmc.LOGDEBUG)
