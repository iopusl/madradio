"""
Records a radio stream to disk: the whole session goes to a single timestamped file.
Ported from the Android StreamRecorder. (Song-by-song splitting was removed
deliberately — it amounts to stream ripping, which the stations can't condone.)

The recorder opens its OWN connection (separate from playback) and requests ICY
metadata (`Icy-MetaData: 1`) so it can strip the interleaved metadata out of the saved
audio, leaving a clean stream.
"""

import os
import threading
import time
import urllib.request

_BUFFER = 16384


class Recorder:
    def __init__(self, output_dir):
        self.output_dir = output_dir
        self.is_recording = False
        self.last_error = None
        self._thread = None
        self._stop = threading.Event()
        self._out = None
        self._current_file = None
        self.saved_files = []

    def start(self, url, user_agent):
        if self.is_recording:
            return
        os.makedirs(self.output_dir, exist_ok=True)
        self.is_recording = True
        self.last_error = None
        self.saved_files = []
        self._stop.clear()
        self._thread = threading.Thread(
            target=self._run, args=(url, user_agent), daemon=True
        )
        self._thread.start()

    def stop(self):
        self._stop.set()
        self.is_recording = False

    # --- internals ---

    def _run(self, url, user_agent):
        conn = None
        try:
            req = urllib.request.Request(url, method="GET")
            req.add_header("User-Agent", user_agent)
            req.add_header("Icy-MetaData", "1")
            req.add_header("Accept", "*/*")
            conn = urllib.request.urlopen(req, timeout=15)

            ext = _extension_for(conn.headers.get("Content-Type"))
            meta_int = int(conn.headers.get("icy-metaint") or 0)

            self._open_file(f"rec_{_timestamp()}", ext)
            if meta_int > 0:
                self._read_with_icy(conn, meta_int)
            else:
                while not self._stop.is_set():
                    chunk = conn.read(_BUFFER)
                    if not chunk:
                        break
                    if self._out:
                        self._out.write(chunk)
        except Exception as e:
            self.last_error = str(e)
        finally:
            self._close_current()
            try:
                if conn:
                    conn.close()
            except Exception:
                pass
            self.is_recording = False

    def _read_with_icy(self, conn, meta_int):
        until = meta_int
        while not self._stop.is_set():
            to_read = min(_BUFFER, until)
            chunk = conn.read(to_read)
            if not chunk:
                break
            if self._out:
                self._out.write(chunk)
            until -= len(chunk)
            if until <= 0:
                len_byte = conn.read(1)
                if not len_byte:
                    break
                meta_len = len_byte[0] * 16
                # Skip the metadata block so it never lands in the audio file.
                if meta_len > 0 and _read_exact(conn, meta_len) is None:
                    break
                until = meta_int

    def _open_file(self, base_name, ext):
        path = os.path.join(self.output_dir, f"{base_name}.{ext}")
        self._current_file = path
        self._out = open(path, "wb")
        self.saved_files.append(path)

    def _close_current(self):
        try:
            if self._out:
                self._out.flush()
                self._out.close()
        except Exception:
            pass
        # Drop a zero-byte file.
        if self._current_file and os.path.exists(self._current_file):
            if os.path.getsize(self._current_file) == 0:
                try:
                    os.remove(self._current_file)
                    self.saved_files.remove(self._current_file)
                except Exception:
                    pass
        self._out = None
        self._current_file = None


def _read_exact(conn, n):
    buf = bytearray()
    while len(buf) < n:
        chunk = conn.read(n - len(buf))
        if not chunk:
            return None
        buf.extend(chunk)
    return bytes(buf)


def _timestamp():
    return time.strftime("%Y-%m-%d_%H-%M-%S")


def _extension_for(content_type):
    if not content_type:
        return "mp3"
    ct = content_type.lower()
    if "aac" in ct:
        return "aac"
    if "ogg" in ct:
        return "ogg"
    return "mp3"
