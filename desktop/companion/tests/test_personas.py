"""Which voice speaks: the deep narrator for serious/long replies, the laid-back buddy for casual ones."""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import personas as p  # noqa: E402


class Choose(unittest.TestCase):
    def test_serious_goes_to_the_narrator(self):
        self.assertEqual(p.choose("What's on my schedule today?", "You have three work orders due and a meeting at nine."), "narrator")
        self.assertEqual(p.choose("Explain how a chiller works", "A chiller removes heat from a liquid. " * 12), "narrator")
        self.assertEqual(p.choose("anything due", "1. Inspect RTU-4\n2. Fire alarm test\n3. Budget review"), "narrator")

    def test_casual_goes_to_the_buddy(self):
        self.assertEqual(p.choose("Tell me a joke", "Why did the HVAC tech break up? Too many cold shoulders."), "buddy")
        self.assertEqual(p.choose("hey what's up", "Not much, just hanging out in your computer."), "buddy")
        self.assertEqual(p.choose("thanks man", "Anytime."), "buddy")

    def test_pinned_wins(self):
        self.assertEqual(p.choose("Tell me a joke", "Ha.", "narrator"), "narrator")
        self.assertEqual(p.choose("Brief me", "Long serious briefing. " * 30, "buddy"), "buddy")
        self.assertEqual(p.choose("Tell me a joke", "Ha.", "nonsense"), "buddy")  # unknown pin = auto

    def test_resolve(self):
        cfg = {"voice": {"personas": {"narrator": {"voice_id": "N1"}, "buddy": {"voice_id": "B1", "settings": {"speed": 1.05}}}}}
        who, vid, st = p.resolve(cfg, "hey", "yo", "buddy")
        self.assertEqual((who, vid, st["speed"]), ("buddy", "B1", 1.05))
        self.assertEqual(p.resolve({}, "brief me", "x" * 400)[:2], ("narrator", None))


if __name__ == "__main__":
    unittest.main()
