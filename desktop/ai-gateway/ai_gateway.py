#!/usr/bin/env python3
"""BlackLab AI gateway — lets the phone use a home AI server (e.g. ff4) directly when the BlackLab computer is away.

It runs on the AI server, in front of its Ollama and Kokoro (both stay on 127.0.0.1), and speaks the same
/phone/* wire format as the BlackLab Desktop companion, but only three calls:

  GET  /phone/status    which models it has, what's loaded, who it is
  POST /phone/generate  one reply ({"prompt", "temperature", "max_tokens", "stream"}), streamed as JSON lines
  POST /phone/tts       Kokoro speech for a reply (MP3)

No files, tools, vault or shell: it only thinks and speaks. It listens on the server's Tailscale address only
(WireGuard-encrypted, tailnet members only) and every call needs the gateway's own key (not the desktop's), so a
lost phone is cut off by deleting one file here. Python standard library only.

Config: ~/.config/blacklab-ai-gateway/config.json
  {"bind": "100.x.y.z", "port": 8771, "ollama": "http://127.0.0.1:11434", "kokoro": "http://127.0.0.1:8880",
   "kokoro_voice": "am_michael", "name": "ff4", "label": "Alienware Area-51 R5", "model": "ff4-chat:latest",
   "model_routes": {"quick": "ff4-fast:latest", "deep": "ff4-big:latest"}}
Key:    ~/.config/blacklab-ai-gateway/key  (made on first start, mode 600; give it to the phone with install.sh --pair)
"""
from __future__ import annotations

import hmac
import json
import os
import re
import secrets
import sys
import time
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HERE = Path(__file__).resolve().parent
for p in (HERE, HERE.parent / "companion"):  # ollama_state.py: next to this file once installed, ../companion in the repo
    if (p / "ollama_state.py").exists():
        sys.path.insert(0, str(p))
        break
import ollama_state  # noqa: E402

VERSION = "1.0.0"
CONF_DIR = Path(os.environ.get("BLACKLAB_GATEWAY_DIR", "~/.config/blacklab-ai-gateway")).expanduser()
MAX_BODY = 200_000


def load_config() -> dict:
    try:
        return json.loads((CONF_DIR / "config.json").read_text())
    except (OSError, ValueError):
        return {}


def load_key() -> str:
    f = CONF_DIR / "key"
    if not f.exists():
        CONF_DIR.mkdir(parents=True, exist_ok=True)
        f.write_text(secrets.token_urlsafe(32))
        os.chmod(f, 0o600)
    return f.read_text().strip()


def http_json(url: str, body=None, timeout=30):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method="POST" if data else "GET", headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode() or "{}")


def authorized(header: str | None, key: str, origin: str | None) -> bool:
    """Bearer <key>, compared in constant time; browsers (anything sending Origin) are never let in."""
    if origin or not key or not header or not header.startswith("Bearer "):
        return False
    return hmac.compare_digest(header[7:].strip().encode(), key.encode())


def visible_text(raw: str) -> str:
    t = re.sub(r"<think>.*?</think>", "", raw, flags=re.S)
    if "<think>" in t:
        t = t.split("<think>", 1)[0]
    return t.lstrip()


def request_of(body: dict) -> str:
    prompt = str(body.get("prompt", ""))
    return str(body.get("request") or (prompt.rsplit("\nUser: ", 1)[-1] if "\nUser: " in prompt else ""))[:2000]


class Gateway:
    def __init__(self, cfg: dict, key: str, http=http_json, opener=urllib.request.urlopen):
        self.cfg, self.key, self.http, self.open = cfg, key, http, opener
        self.ollama = str(cfg.get("ollama") or "http://127.0.0.1:11434").rstrip("/")
        self.state = ollama_state.OllamaState(lambda u, b=None, timeout=30: self.http(u, b, timeout=timeout), lambda: self.ollama,
                                              {"ai_server": {"name": cfg.get("name") or os.uname().nodename, "label": cfg.get("label", "")},
                                               "model_routes": cfg.get("model_routes") or {}, "num_ctx": cfg.get("num_ctx", 8192)})

    def default_model(self, models: list[str]) -> str:
        want = str(self.cfg.get("model") or "")
        return next((m for m in models if ollama_state.same(m, want)), models[0] if models else "")

    def status(self) -> dict:
        models = self.state.models(max_age=float("inf"))
        return {"ok": True, "ollama": bool(models), "model": self.default_model(models), "models": models, "version": VERSION,
                "gateway": True, "server": self.state.server(), "routes": self.cfg.get("model_routes") or {},
                "voice": bool(self.cfg.get("kokoro"))}

    def _body(self, body: dict, model: str, stream: bool) -> dict:
        return {"model": model, "prompt": str(body.get("prompt", ""))[:24000], "stream": stream, "think": False, "keep_alive": -1,
                "options": {"temperature": float(body.get("temperature", 0.3)), "num_predict": min(int(body.get("max_tokens", 320)), 4096),
                            "num_ctx": self.state.ctx_for(model)}}

    def _pick(self, body: dict) -> tuple[str, str]:
        models = self.state.models()
        if not models:
            raise RuntimeError("Ollama isn't running on the AI server")
        return self.state.pick_model(self.default_model(models), request_of(body), int(body.get("max_tokens", 320)), "", allow_cold=False)

    def _extra(self, model: str, why: str, stats: dict) -> dict:
        srv = self.state.server()
        return {"model": model, "server": srv["name"], "server_label": srv["label"], "route": why, "tok_s": stats.get("tok_s", 0.0),
                "load_s": stats.get("load_s", 0.0), "cold": stats.get("cold", False), "seconds": stats.get("seconds", 0.0)}

    def generate(self, body: dict) -> dict:
        model, why = self._pick(body)
        t0 = time.time()
        r = self.http(f"{self.ollama}/api/generate", self._body(body, model, False), timeout=170)
        stats = self.state.record(model, r, time.time() - t0)
        return {"text": visible_text(r.get("response", "")).strip(), **self._extra(model, why, stats)}

    def generate_stream(self, body: dict):
        model, why = self._pick(body)
        yield {"model": model, "route": why, "loading": not self.state.is_loaded(model)}
        t0 = time.time()
        req = urllib.request.Request(f"{self.ollama}/api/generate", data=json.dumps(self._body(body, model, True)).encode(),
                                     headers={"Content-Type": "application/json"}, method="POST")
        raw, sent, final = "", 0, {}
        with self.open(req, timeout=170) as resp:
            for line in resp:
                if not line.strip():
                    continue
                j = json.loads(line)
                if j.get("error"):
                    raise RuntimeError(j["error"])
                raw += j.get("response", "")
                shown = visible_text(raw)
                if len(shown) > sent:
                    yield {"delta": shown[sent:]}
                    sent = len(shown)
                if j.get("done"):
                    final = j
                    break
        stats = self.state.record(model, final, time.time() - t0)
        yield {"done": True, "text": visible_text(raw).strip(), **self._extra(model, why, stats)}

    def speech(self, body: dict) -> bytes | None:
        base = str(self.cfg.get("kokoro") or "").rstrip("/")
        text = re.sub(r"\s+", " ", str(body.get("text", ""))).strip()[:1500]
        if not base or not text:
            return None
        voice = str(body.get("voice") or self.cfg.get("kokoro_voice") or "am_michael")
        if not re.fullmatch(r"[a-z0-9_]{2,40}", voice):
            return None
        req = urllib.request.Request(base + "/v1/audio/speech", method="POST", headers={"Content-Type": "application/json"},
                                     data=json.dumps({"model": "kokoro", "input": text, "voice": voice, "response_format": "mp3"}).encode())
        try:
            with self.open(req, timeout=30) as r:
                data = r.read()
        except OSError:
            return None
        return data if len(data) > 200 else None


def make_handler(gw: Gateway):
    class Handler(BaseHTTPRequestHandler):
        server_version = "BlackLabAIGateway/" + VERSION
        sys_version = ""

        def log_message(self, fmt, *args):  # no request log: prompts are private
            pass

        def send(self, code: int, obj=None, raw: bytes | None = None, ctype="application/json"):
            data = raw if raw is not None else json.dumps(obj).encode()
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(data)

        def ok(self) -> bool:
            if authorized(self.headers.get("Authorization"), gw.key, self.headers.get("Origin")):
                return True
            self.send(401, {"error": "unauthorized"})
            return False

        def body(self) -> dict:
            n = int(self.headers.get("Content-Length") or 0)
            if n > MAX_BODY:
                raise ValueError("request too large")
            return json.loads(self.rfile.read(n) or b"{}")

        def do_GET(self):
            if self.path != "/phone/status":
                return self.send(404, {"error": "not found"})
            if self.ok():
                self.send(200, gw.status())

        def do_POST(self):
            if self.path not in ("/phone/generate", "/phone/tts"):
                return self.send(404, {"error": "not found"})
            if not self.ok():
                return
            try:
                body = self.body()
            except ValueError as e:
                return self.send(400, {"error": str(e)})
            if self.path == "/phone/tts":
                data = gw.speech(body)
                return self.send(200, raw=data, ctype="audio/mpeg") if data else self.send(204, raw=b"", ctype="audio/mpeg")
            if not body.get("stream"):
                try:
                    return self.send(200, gw.generate(body))
                except Exception as e:  # noqa: BLE001
                    return self.send(502, {"error": str(e)[:300]})
            self.send_response(200)
            self.send_header("Content-Type", "application/x-ndjson")
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            try:
                for item in gw.generate_stream(body):
                    self.wfile.write((json.dumps(item) + "\n").encode())
                    self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError):
                return
            except Exception as e:  # noqa: BLE001
                try:
                    self.wfile.write((json.dumps({"error": str(e)[:300]}) + "\n").encode())
                except OSError:
                    pass

    return Handler


def main():
    cfg = load_config()
    bind = str(cfg.get("bind") or "")
    if not bind:
        sys.exit("Set \"bind\" (the server's Tailscale address) in " + str(CONF_DIR / "config.json"))
    gw = Gateway(cfg, load_key())
    gw.state.start()
    srv = ThreadingHTTPServer((bind, int(cfg.get("port", 8771))), make_handler(gw))
    print(f"BlackLab AI gateway {VERSION} on http://{bind}:{cfg.get('port', 8771)} → {gw.ollama}", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
