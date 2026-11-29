"""Ears: offline speech-to-text for live voice conversations with the desktop assistant.

The browser records one spoken turn from the microphone and POSTs it to /local/stt; this module hands it to a
resident Whisper worker (stt_worker.py, in the Whisper venv) that keeps the model loaded, so a turn comes back in
well under a second on the GPU. Audio never leaves the computer and the clip is deleted right after.
"""
from __future__ import annotations

import json
import re
import subprocess
import tempfile
import threading
import time
from pathlib import Path

MAX_BYTES = 12_000_000  # ~10 minutes of Opus; one spoken turn is far smaller

# What Whisper "hears" in silence, breaths and fan noise (it was trained on subtitled video).
_PHANTOMS = {
    "", "you", "thank you", "thanks for watching", "thank you for watching", "please subscribe",
    "subtitles by the amaraorg community", "uh", "um", "hmm", "mm",
}


def clean_transcript(text: str) -> str:
    """The words worth sending to the assistant, or '' for silence and Whisper's stock phantoms."""
    t = re.sub(r"\s+", " ", (text or "")).strip()
    if re.fullmatch(r"[\W_]*", t):
        return ""
    key = re.sub(r"[^\w\s'!-]", "", t.lower()).strip().rstrip("!")
    if key in _PHANTOMS or re.fullmatch(r"(thank you[ .!]*)+", key):
        return ""
    return t


class Ears:
    """One long-lived Whisper worker, started on first use and restarted if it dies."""

    def __init__(self, python: Path, script: Path, model: str = "large-v3-turbo", load_timeout: float = 180, turn_timeout: float = 60):
        self.python, self.script, self.model = Path(python), Path(script), model
        self.load_timeout, self.turn_timeout = load_timeout, turn_timeout
        self.proc: subprocess.Popen | None = None
        self.device = ""
        self.state = "off"  # off | loading | ready | error
        self.error = ""
        self._lock = threading.Lock()

    @property
    def available(self) -> bool:
        return self.python.exists() and self.script.exists()

    def status(self) -> dict:
        return {"available": self.available, "state": self.state, "device": self.device, "model": self.model, "error": self.error}

    def _read(self, timeout: float) -> dict:
        """The worker's next JSON line (skipping its log notes), or raise on timeout/exit."""
        box: dict = {}

        def pull():
            assert self.proc and self.proc.stdout
            for line in self.proc.stdout:
                try:
                    obj = json.loads(line)
                except ValueError:
                    continue
                if "note" in obj and len(obj) == 1:
                    continue
                box["v"] = obj
                return

        t = threading.Thread(target=pull, daemon=True)
        t.start()
        t.join(timeout)
        if "v" not in box:
            self._kill()
            raise RuntimeError("the speech engine stopped responding" if t.is_alive() else "the speech engine exited")
        return box["v"]

    def _kill(self):
        if self.proc:
            try:
                self.proc.kill()
                self.proc.wait(timeout=5)
            except Exception:  # noqa: BLE001
                pass
            for f in (self.proc.stdin, self.proc.stdout):
                try:
                    f and f.close()
                except Exception:  # noqa: BLE001
                    pass
        self.proc = None
        self.state = "off"

    def _ensure(self):
        if self.proc and self.proc.poll() is None:
            return
        if not self.available:
            self.state, self.error = "error", "Offline speech recognition isn't installed (the Whisper venv is missing)."
            raise RuntimeError(self.error)
        self.state, self.error = "loading", ""
        self.proc = subprocess.Popen([str(self.python), str(self.script), self.model], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=subprocess.DEVNULL, text=True, bufsize=1, cwd=str(self.script.parent))
        try:
            hello = self._read(self.load_timeout)
        except RuntimeError as e:
            self.state, self.error = "error", f"Couldn't load Whisper: {e}"
            raise RuntimeError(self.error) from None
        if not hello.get("ready"):
            self._kill()
            self.state, self.error = "error", str(hello.get("error") or "Whisper didn't start")
            raise RuntimeError(self.error)
        self.device, self.state = hello.get("device", ""), "ready"

    def warm(self, wait: bool = False) -> dict:
        """Load the model now (wait=True blocks until it is ready) so the first spoken turn is quick."""
        def go():
            with self._lock:
                try:
                    self._ensure()
                except RuntimeError:
                    pass
        if wait:
            go()
        else:
            threading.Thread(target=go, daemon=True, name="ears-warm").start()
        return self.status()

    def transcribe(self, audio: bytes, suffix: str = ".webm", hints: str = "") -> dict:
        if not audio:
            return {"text": "", "ms": 0}
        if len(audio) > MAX_BYTES:
            raise ValueError("That recording is too long for one turn.")
        with self._lock:
            self._ensure()
            with tempfile.NamedTemporaryFile(prefix="blacklab-turn-", suffix=suffix, delete=False) as f:
                f.write(audio)
                path = f.name
            try:
                t = time.time()
                assert self.proc and self.proc.stdin
                self.proc.stdin.write(json.dumps({"audio": path, "hints": hints}) + "\n")
                self.proc.stdin.flush()
                out = self._read(self.turn_timeout)
            finally:
                Path(path).unlink(missing_ok=True)
        if out.get("error"):
            raise RuntimeError(out["error"])
        self.device = out.get("device", self.device)
        raw = out.get("text", "")
        return {"text": clean_transcript(raw), "raw": raw, "ms": int((time.time() - t) * 1000), "device": self.device}

    def stop(self):
        with self._lock:
            self._kill()


class VoiceFeed:
    """What every Talk screen shows: the live state of whichever device is in a voice conversation, and its recent
    turns. The desktop UI and the tablet post here; both poll it, so the tablet mirrors a desktop conversation and
    vice versa. In memory only (it is a display, not a record — the chat history and vault keep the record)."""

    STATES = {"off", "loading", "listening", "hearing", "thinking", "speaking", "error"}

    def __init__(self, keep: int = 12):
        self.keep = keep
        self.seq = 0
        self.state = {"state": "off", "device": "", "note": "", "at": 0.0}
        self.turns: list[dict] = []
        self._lock = threading.Lock()

    def post(self, ev: dict) -> dict:
        device = re.sub(r"[^\w .-]", "", str(ev.get("device") or "Desktop"))[:24] or "Desktop"
        with self._lock:
            st = str(ev.get("state") or "")
            if st in self.STATES:
                self.state = {"state": st, "device": device, "note": str(ev.get("note") or "")[:200], "at": time.time()}
                self.seq += 1
            you, ai = str(ev.get("you") or "")[:2000], str(ev.get("ai") or "")[:4000]
            if you or ai:
                self.turns.append({"you": you, "ai": ai, "source": str(ev.get("source") or "")[:80], "device": device, "at": time.time()})
                self.turns = self.turns[-self.keep:]
                self.seq += 1
            return {"seq": self.seq}

    def feed(self, since: int = -1) -> dict:
        with self._lock:
            st = dict(self.state)
            if st["state"] not in ("off", "error") and time.time() - st["at"] > 120:  # a closed tab never said goodbye
                st["state"] = "off"
            return {"seq": self.seq, "changed": since != self.seq, "state": st, "turns": list(self.turns) if since != self.seq else []}
