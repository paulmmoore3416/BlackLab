"""openwebui_sync: Open WebUI chats join Chat History once; BlackLab's memory reaches Open WebUI without touching the user's own."""
import copy
import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import openwebui_sync as ow  # noqa: E402

CHAT = {"id": "c1", "title": "Chillers", "chat": {"history": {"currentId": "a2", "messages": {
    "u1": {"id": "u1", "role": "user", "content": "When is the chiller PM due?", "parentId": None, "timestamp": 1798700000},
    "a1": {"id": "a1", "role": "assistant", "content": "Friday.", "parentId": "u1", "model": "ff4-chat:latest", "timestamp": 1798700005},
    "a1b": {"id": "a1b", "role": "assistant", "content": "(regenerated, not shown)", "parentId": "u1"},
    "u2": {"id": "u2", "role": "user", "content": "Who is the vendor?", "parentId": "a1", "timestamp": 1798700100},
    "a2": {"id": "a2", "role": "assistant", "content": "<details type=\"reasoning\">hmm</details>Trane.", "parentId": "u2", "model": "ff4-chat:latest"},
}}}}


class FakeOpenWebUI:
    def __init__(self, chats=(CHAT,), memories=()):
        self.chats = {c["id"]: dict(copy.deepcopy(c), updated_at=1) for c in chats}
        self.memories = [dict(m) for m in memories]
        self.calls = []

    def __call__(self, url, body=None, headers=None, timeout=0, method=None):
        assert headers["Authorization"] == "Bearer KEY"
        path = url.split(":3000", 1)[1]
        self.calls.append((method, path))
        if path == "/api/v1/chats/?page=1":
            return [{"id": c["id"], "title": c["title"], "updated_at": c["updated_at"]} for c in self.chats.values()]
        if path.startswith("/api/v1/chats/?page="):
            return []
        if path.startswith("/api/v1/chats/"):
            return self.chats[path.rsplit("/", 1)[1]]
        if path == "/api/v1/memories/":
            return self.memories
        if path == "/api/v1/memories/add":
            m = {"id": f"m{len(self.memories) + 1}", "content": body["content"]}
            self.memories.append(m)
            return m
        if method == "DELETE":
            self.memories = [m for m in self.memories if m["id"] != path.rsplit("/", 1)[1]]
            return True
        raise AssertionError(path)


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.archived = []
        self.facts = ["- The chiller vendor is Trane", "Gate code changes monthly"]

    def tearDown(self):
        self.tmp.cleanup()

    def sync(self, server):
        return ow.Sync("http://ff4:3000", "KEY", server, Path(self.tmp.name) / "s.json",
                       lambda *a: self.archived.append(a), lambda: list(self.facts), lambda t: "patient" in (t or "").lower(), name="Open WebUI (ff4)")


class Chats(Base):
    def test_only_the_branch_on_screen(self):
        t = ow.turns(CHAT["chat"])
        self.assertEqual([(x["you"], x["reply"]) for x in t], [("When is the chiller PM due?", "Friday."), ("Who is the vendor?", "Trane.")])

    def test_flat_messages(self):
        flat = {"messages": [{"id": "1", "role": "user", "content": "hi"}, {"id": "2", "role": "assistant", "content": [{"type": "text", "text": "hello"}]}]}
        self.assertEqual([(x["you"], x["reply"]) for x in ow.turns(flat)], [("hi", "hello")])

    def test_archived_once(self):
        srv = FakeOpenWebUI()
        self.assertEqual(self.sync(srv).pull_chats(), 2)
        self.assertEqual(self.archived[0][2], "Open WebUI (ff4) · Chillers")
        self.assertEqual(self.archived[0][3], "ff4-chat:latest")
        self.assertEqual(self.sync(srv).pull_chats(), 0)  # unchanged chat: not even fetched again
        self.assertEqual(sum(1 for c in srv.calls if c[1] == "/api/v1/chats/c1"), 1)

    def test_new_turn_in_an_old_chat(self):
        srv = FakeOpenWebUI()
        self.sync(srv).pull_chats()
        msgs = srv.chats["c1"]["chat"]["history"]["messages"]
        msgs["u3"] = {"id": "u3", "role": "user", "content": "And the phone?", "parentId": "a2"}
        msgs["a3"] = {"id": "a3", "role": "assistant", "content": "555-0100.", "parentId": "u3"}
        srv.chats["c1"]["chat"]["history"]["currentId"] = "a3"
        srv.chats["c1"]["updated_at"] = 2
        self.assertEqual(self.sync(srv).pull_chats(), 1)

    def test_clinical_never_crosses(self):
        chat = {"id": "c2", "title": "x", "chat": {"messages": [{"id": "1", "role": "user", "content": "patient in room 4"}, {"id": "2", "role": "assistant", "content": "ok"}]}}
        self.assertEqual(self.sync(FakeOpenWebUI(chats=(chat,))).pull_chats(), 0)
        self.assertEqual(self.archived, [])


class Memory(Base):
    def test_adds_missing_facts(self):
        srv = FakeOpenWebUI(memories=[{"id": "x", "content": "the chiller vendor is trane"}])
        self.assertEqual(self.sync(srv).push_memory(), (1, 0))
        self.assertIn("Gate code changes monthly", [m["content"] for m in srv.memories])

    def test_forgetting_in_blacklab_removes_only_what_blacklab_added(self):
        srv = FakeOpenWebUI(memories=[{"id": "mine", "content": "I like jazz"}])
        self.sync(srv).push_memory()
        self.facts = []
        self.assertEqual(self.sync(srv).push_memory(), (0, 2))
        self.assertEqual([m["content"] for m in srv.memories], ["I like jazz"])

    def test_clinical_facts_stay(self):
        self.facts = ["Patient in 4 is on watch"]
        srv = FakeOpenWebUI()
        self.assertEqual(self.sync(srv).push_memory(), (0, 0))


if __name__ == "__main__":
    unittest.main()
