"""One memory across BlackLab and Open WebUI (the home AI server's web chat, e.g. ff4:3000).

* Chats → BlackLab: what you talk about in Open WebUI joins BlackLab's chat history (recall_chats, the nightly
  memory update and "what did I ask about…" on any device), labeled "Open WebUI (ff4)".
* Memory → Open WebUI: BlackLab's long-term memory facts (Chat History/memory.md) are added to your Open WebUI
  Memories, so its models know what BlackLab knows. Only facts BlackLab added are ever removed (when you forget
  them in BlackLab); memories you made in Open WebUI are never touched.

Needs an Open WebUI API key (Settings › Account › API keys) in secrets.json "openwebui", and config.json
"openwebui": {"url": "http://192.168.1.50:3000", "name": "ff4"}. Clinical text never crosses (the same rule
as the phone's turns). Tested with fakes in tests/test_openwebui_sync.py; the API shapes are read defensively.
"""
from __future__ import annotations

import datetime as dt
import json
import re
from pathlib import Path
from typing import Callable


def norm(text: str) -> str:
    return re.sub(r"\s+", " ", (text or "").strip().lstrip("-• ").strip()).lower()


def _content(m: dict) -> str:
    c = m.get("content", "")
    if isinstance(c, list):  # multimodal: [{"type": "text", "text": ...}, ...]
        c = " ".join(p.get("text", "") for p in c if isinstance(p, dict))
    return re.sub(r"<details[^>]*>.*?</details>", "", str(c), flags=re.S).strip()  # tool-call / reasoning blocks


def active_branch(chat: dict) -> list[dict]:
    """The messages on screen, oldest first: from history.currentId back through parentId (regenerations and edits
    leave other branches), else the flat messages list."""
    hist = chat.get("history") or {}
    msgs = hist.get("messages") or {}
    cur = hist.get("currentId")
    if isinstance(msgs, dict) and cur in msgs:
        out, seen = [], set()
        while cur and cur in msgs and cur not in seen:
            seen.add(cur)
            out.append(msgs[cur])
            cur = msgs[cur].get("parentId")
        return list(reversed(out))
    flat = chat.get("messages") or []
    return [m for m in flat if isinstance(m, dict)]


def turns(chat: dict) -> list[dict]:
    """[{id, you, reply, model, at}] for each user message answered by the assistant."""
    out = []
    branch = active_branch(chat)
    for i, m in enumerate(branch[:-1]):
        a = branch[i + 1]
        if m.get("role") == "user" and a.get("role") == "assistant" and _content(a):
            out.append({"id": str(a.get("id") or f"{m.get('id')}>"), "you": _content(m), "reply": _content(a),
                        "model": str(a.get("model") or (a.get("models") or [""])[0] or ""), "at": a.get("timestamp") or m.get("timestamp") or 0})
    return out


class Sync:
    def __init__(self, base: str, key: str, http: Callable, state_path: Path, archive: Callable, facts: Callable[[], list[str]],
                 blocked: Callable[[str], bool], name: str = "Open WebUI"):
        self.base, self.key, self.http, self.state_path = base.rstrip("/"), key, http, state_path
        self.archive, self.facts, self.blocked, self.name = archive, facts, blocked, name
        self.state = self._load()

    def _load(self) -> dict:
        try:
            s = json.loads(self.state_path.read_text())
        except (OSError, ValueError):
            s = {}
        s.setdefault("chats", {})     # chat id → updated_at already read
        s.setdefault("turns", [])     # assistant message ids already archived (most recent 5000)
        s.setdefault("pushed", {})    # normalized fact → Open WebUI memory id (only ones BlackLab added)
        return s

    def _save(self):
        self.state["turns"] = self.state["turns"][-5000:]
        self.state_path.parent.mkdir(parents=True, exist_ok=True)
        self.state_path.write_text(json.dumps(self.state))

    def _get(self, path: str):
        return self.http(self.base + path, None, {"Authorization": "Bearer " + self.key}, 20, "GET")

    def _send(self, path: str, body=None, method="POST"):
        return self.http(self.base + path, body, {"Authorization": "Bearer " + self.key}, 20, method)

    # ------------------------------------------------------------ chats → BlackLab
    def pull_chats(self, pages: int = 3) -> int:
        new = 0
        seen = set(self.state["turns"])
        for page in range(1, pages + 1):
            listing = self._get(f"/api/v1/chats/?page={page}") or []
            if isinstance(listing, dict):
                listing = listing.get("items") or listing.get("chats") or []
            if not listing:
                break
            for c in listing:
                cid, upd = str(c.get("id", "")), c.get("updated_at") or 0
                if not cid or self.state["chats"].get(cid) == upd:
                    continue
                full = self._get(f"/api/v1/chats/{cid}") or {}
                for t in turns(full.get("chat") or full):
                    if t["id"] in seen:
                        continue
                    seen.add(t["id"])
                    self.state["turns"].append(t["id"])
                    if self.blocked(t["you"]) or self.blocked(t["reply"]):
                        continue
                    ts = float(t["at"] or upd or 0)
                    ts = ts / 1000 if ts > 1e11 else ts  # some versions use milliseconds
                    when = dt.datetime.fromtimestamp(ts).astimezone() if ts else dt.datetime.now().astimezone()
                    self.archive(t["you"], t["reply"], f"{self.name} · {c.get('title') or full.get('title') or 'chat'}", t["model"] or self.name, when)
                    new += 1
                self.state["chats"][cid] = upd
        self._save()
        return new

    # ------------------------------------------------------------ BlackLab memory → Open WebUI
    def push_memory(self) -> tuple[int, int]:
        """(added, removed). Adds BlackLab's facts Open WebUI lacks; removes only facts BlackLab itself added and has since forgotten."""
        theirs = self._get("/api/v1/memories/") or []
        have = {norm(m.get("content", "")): str(m.get("id", "")) for m in theirs if isinstance(m, dict)}
        ours = {norm(f): f.strip().lstrip("-• ").strip() for f in self.facts() if f.strip() and not self.blocked(f)}
        added = removed = 0
        for k, fact in ours.items():
            if k in have:
                continue
            r = self._send("/api/v1/memories/add", {"content": fact}) or {}
            self.state["pushed"][k] = str(r.get("id", ""))
            added += 1
        for k, mid in list(self.state["pushed"].items()):
            if k in ours:
                continue
            mid = have.get(k) or mid
            if mid and k in have:
                self._send(f"/api/v1/memories/{mid}", None, "DELETE")
                removed += 1
            del self.state["pushed"][k]
        self._save()
        return added, removed
