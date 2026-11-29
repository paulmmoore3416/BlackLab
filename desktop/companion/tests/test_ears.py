"""Ears: transcript filtering and the resident-worker protocol (with a fake worker, no Whisper needed)."""
import sys
import textwrap
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import ears  # noqa: E402


class CleanTranscript(unittest.TestCase):
    def test_keeps_real_speech(self):
        self.assertEqual(ears.clean_transcript("  What's on my   calendar? "), "What's on my calendar?")
        self.assertEqual(ears.clean_transcript("Okay."), "Okay.")
        self.assertEqual(ears.clean_transcript("Thank you, that's all for now."), "Thank you, that's all for now.")

    def test_drops_silence_phantoms(self):
        for t in ["", "   ", "...", "you", "Thank you.", "Thank you. Thank you.", "Thanks for watching!", "Um.",
                  "Subtitles by the Amara.org community"]:
            self.assertEqual(ears.clean_transcript(t), "", t)


FAKE = textwrap.dedent('''
    import json, sys
    print(json.dumps({"note": "warming up"}), flush=True)
    print(json.dumps({"ready": True, "device": "cpu"}), flush=True)
    for line in sys.stdin:
        req = json.loads(line)
        data = open(req["audio"], "rb").read().decode()
        if data == "boom":
            print(json.dumps({"error": "bad audio"}), flush=True)
        elif data == "hang":
            import time; time.sleep(30)
        else:
            print(json.dumps({"text": data + "|" + req["hints"], "device": "cpu"}), flush=True)
''')


class Worker(unittest.TestCase):
    def setUp(self):
        import tempfile
        self.dir = Path(tempfile.mkdtemp())
        (self.dir / "fake_worker.py").write_text(FAKE)
        self.e = ears.Ears(Path(sys.executable), self.dir / "fake_worker.py", load_timeout=10, turn_timeout=2)

    def tearDown(self):
        self.e.stop()

    def test_round_trip_and_cleanup(self):
        import tempfile
        before = set(Path(tempfile.gettempdir()).glob("blacklab-turn-*"))
        r = self.e.transcribe(b"hello there", hints="Trane")
        self.assertEqual(r["text"], "hello there|Trane")
        self.assertEqual(self.e.status()["state"], "ready")
        self.assertEqual(set(Path(tempfile.gettempdir()).glob("blacklab-turn-*")) - before, set())  # clip deleted
        # the same worker serves the next turn
        pid = self.e.proc.pid
        self.e.transcribe(b"again")
        self.assertEqual(self.e.proc.pid, pid)

    def test_error_and_empty(self):
        self.assertEqual(self.e.transcribe(b"")["text"], "")
        with self.assertRaises(RuntimeError):
            self.e.transcribe(b"boom")
        with self.assertRaises(ValueError):
            self.e.transcribe(b"x" * (ears.MAX_BYTES + 1))

    def test_hung_worker_is_restarted(self):
        with self.assertRaises(RuntimeError):
            self.e.transcribe(b"hang")
        self.assertEqual(self.e.transcribe(b"back")["text"], "back|")

    def test_missing_engine(self):
        e = ears.Ears(self.dir / "nope" / "python", self.dir / "fake_worker.py")
        self.assertFalse(e.status()["available"])
        with self.assertRaises(RuntimeError):
            e.transcribe(b"hi")


class Feed(unittest.TestCase):
    def test_state_turns_and_polling(self):
        f = ears.VoiceFeed(keep=2)
        self.assertEqual(f.feed()["state"]["state"], "off")
        f.post({"state": "listening", "device": "Tablet <x>"})
        s = f.feed()
        self.assertEqual((s["state"]["state"], s["state"]["device"]), ("listening", "Tablet x"))
        self.assertFalse(f.feed(s["seq"])["changed"])
        for i in range(3):
            f.post({"you": f"q{i}", "ai": f"a{i}", "device": "Desktop"})
        self.assertEqual([t["you"] for t in f.feed()["turns"]], ["q1", "q2"])
        f.post({"state": "bogus"})
        self.assertEqual(f.feed()["state"]["state"], "listening")

    def test_stale_session_reads_off(self):
        f = ears.VoiceFeed()
        f.post({"state": "speaking"})
        f.state["at"] -= 500
        self.assertEqual(f.feed()["state"]["state"], "off")


if __name__ == "__main__":
    unittest.main()
