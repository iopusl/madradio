"""Run with: python3 -m unittest discover -s tests"""
import os
import sys
import tempfile
import unittest

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
sys.path[:0] = [os.path.join(ROOT, "plugin.audio.madradio/resources/lib"),
                os.path.join(ROOT, "../MadRadio-Linux")]

from madradio import stations as st  # noqa: E402
from mrkodi.display import Shown, next_shown  # noqa: E402
from mrkodi.store import HISTORY_CAP, Store  # noqa: E402

PRESET = {p.id: p for p in st.PRESETS}


class Display(unittest.TestCase):
    def test_song(self):
        self.assertEqual(next_shown("Wilco", "Jesus, Etc.", st.WEQX, None),
                         Shown("Wilco", "Jesus, Etc.", True))

    def test_dash_in_title_that_kodi_leaves_unsplit(self):
        self.assertEqual(next_shown("", "Beck - Loser - Live", st.WEQX, None),
                         Shown("Beck", "Loser - Live", True))

    def test_the_current_order(self):
        self.assertEqual(next_shown("", "Loser-Beck", PRESET["thecurrent"], None),
                         Shown("Beck", "Loser", True))

    def test_kexp_show_is_not_a_song(self):
        shown = next_shown("Cheryl Waters", "The Midday Show", PRESET["kexp"], None)
        self.assertFalse(shown.is_song)

    def test_filler_keeps_song_or_shows_station(self):
        song = Shown("A", "B", True)
        self.assertEqual(next_shown("", "", st.WEQX, song), song)
        self.assertEqual(next_shown("", "", st.WEQX, None), Shown("", "WEQX 102.7"))

    def test_our_own_output_is_stable(self):
        song = next_shown("Wilco", "Jesus, Etc.", st.WEQX, None)
        self.assertEqual(next_shown(song.artist, song.track, st.WEQX, song), song)


class Saved(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.store = Store(os.path.join(self.tmp.name, "new"))

    def test_stations(self):
        s = self.store
        self.assertEqual([x.id for x in s.stations()], ["weqx"] + list(PRESET))
        a, b = s.add_station("My FM", "http://a/1"), s.add_station("My FM", "http://a/2")
        self.assertNotEqual(a, b)
        s.remove_station(a)
        s.remove_station("kexp")
        s.remove_station("weqx")
        ids = [x.id for x in s.stations()]
        self.assertNotIn("kexp", ids)
        self.assertIn("weqx", ids)
        self.assertEqual(ids[-1], b)
        s.restore_presets()
        self.assertIsNotNone(s.find("kexp"))
        self.assertIsNotNone(s.find(b))

    def test_songs(self):
        s = self.store
        for i in range(HISTORY_CAP + 5):
            s.add_history("A", str(i), "WEQX")
        s.add_history("A", str(HISTORY_CAP + 4), "WEQX")
        self.assertEqual(len(s.history()), HISTORY_CAP)
        self.assertTrue(s.toggle_favorite("Björk", "Jóga"))
        self.assertTrue(s.is_favorite("björk", "jóga"))
        self.assertFalse(s.toggle_favorite("BJÖRK", "Jóga"))

    def test_damaged_file(self):
        self.store.add_history("A", "B", "WEQX")
        with open(os.path.join(self.tmp.name, "new", "history.json"), "w") as f:
            f.write("{broken")
        self.assertEqual(self.store.history(), [])


if __name__ == "__main__":
    unittest.main()
