"""What the AI server (Ollama, here or on another machine such as ff4) has, kept fresh in the background.

Why this exists:
* The phone's link check (/phone/status) gives up after 1.5 s over USB. Asking Ollama for its model list on
  every check could take up to 3 s when the server is busy or across a tunnel, so the phone saw "offline" while
  everything was fine. A background thread now refreshes the list every few seconds, and /phone/status only
  reads that copy: it answers in milliseconds.
* Ollama reloads a model whenever a request asks for a different context size than the loaded copy has. One
  global num_ctx meant switching models (or sharing a server with Open WebUI, which sends each model's own size)
  reloaded from disk: 40-150 s on a hard drive. ctx_for() asks each model for its own size instead.
* Picking a model by task (quick / everyday / deep) without ever evicting what's loaded by surprise.
* The numbers the phone shows: which server answered, how fast, whether a model is warming up.
"""
from __future__ import annotations

import re
import threading
import time
from typing import Callable

DEFAULT_CTX = 8192
REFRESH_S = 8.0

# The user asked for a slower, more careful answer. Only the request itself counts (see pick_model).
DEEP_RE = re.compile(r"\b(think (?:hard|harder|carefully|it through)|deep ?dive|in (?:great )?depth|step[- ]by[- ]step|"
                     r"use (?:the |your )?(?:big|biggest|best|smartest) (?:model|brain)|big brain)\b", re.I)


def norm(name: str) -> str:
    return name if ":" in name else name + ":latest"


def same(a: str, b: str) -> bool:
    return bool(a) and bool(b) and norm(a) == norm(b)


def parse_ctx(parameters: str) -> int | None:
    """num_ctx from /api/show's "parameters" text ("num_ctx    16384\\nstop ...")."""
    m = re.search(r"^\s*num_ctx\s+(\d+)\s*$", parameters or "", re.M)
    return int(m.group(1)) if m else None


class OllamaState:
    def __init__(self, http_json: Callable, base: Callable[[], str], config: dict, clock: Callable[[], float] = time.time):
        self._http = http_json
        self._base = base
        self._cfg = config
        self._clock = clock
        self._lock = threading.Lock()
        self._fetch = threading.Lock()  # one refresh at a time; others reuse its result
        self.all_models: list[str] = []
        self.loaded: list[dict] = []
        self.ok = False
        self.at = 0.0
        self.error = ""
        self._ctx: dict[str, int] = {}
        self.last: dict = {}
        self._thread: threading.Thread | None = None

    # ------------------------------------------------------------------ refresh
    def refresh(self) -> None:
        with self._fetch:
            try:
                tags = self._http(f"{self._base()}/api/tags", timeout=3)
                names = [m.get("name", "") for m in (tags or {}).get("models", []) if m.get("name")]
                try:
                    ps = self._http(f"{self._base()}/api/ps", timeout=3)
                    loaded = [{"name": m.get("name", ""), "vram_gb": round((m.get("size_vram") or 0) / 1e9, 1),
                               "size_gb": round((m.get("size") or 0) / 1e9, 1), "ctx": m.get("context_length") or 0}
                              for m in (ps or {}).get("models", [])]
                except Exception:  # noqa: BLE001 — the list of models is what matters; loaded is a bonus
                    loaded = self.loaded
                with self._lock:
                    self.all_models, self.loaded, self.ok, self.error = names, loaded, True, ""
                    self.at = self._clock()
            except Exception as e:  # noqa: BLE001
                with self._lock:
                    self.all_models, self.loaded, self.ok, self.error = [], [], False, str(e)[:200]
                    self.at = self._clock()

    def start(self, every: float = REFRESH_S) -> None:
        if self._thread:
            return

        def loop():
            while True:
                self.refresh()
                time.sleep(every)

        self._thread = threading.Thread(target=loop, name="ollama-state", daemon=True)
        self._thread.start()

    def models(self, include_embed: bool = False, max_age: float = 15.0) -> list[str]:
        """The installed models. Never waits on the network when the copy is recent (the background thread keeps it so)."""
        if self._clock() - self.at > max_age:
            self.refresh()
        with self._lock:
            names = list(self.all_models)
        return names if include_embed else [n for n in names if "embed" not in n]

    def is_loaded(self, model: str) -> bool:
        with self._lock:
            return any(same(m["name"], model) for m in self.loaded)

    # ------------------------------------------------------------------ context size
    def ctx_for(self, model: str | None) -> int:
        """The context size to send with [model]: config override, else the model's own (Modelfile), else the default.
        Sending each model's own size means the loaded copy is reused (no reload) — whoever else uses the server."""
        default = int(self._cfg.get("num_ctx", DEFAULT_CTX))
        if not model:
            return default
        over = self._cfg.get("num_ctx_by_model") or {}
        for k, v in over.items():
            if same(k, model):
                return int(v)
        key = norm(model)
        if key not in self._ctx:
            try:
                r = self._http(f"{self._base()}/api/show", {"model": model}, timeout=5)
                self._ctx[key] = parse_ctx((r or {}).get("parameters", "")) or default
            except Exception:  # noqa: BLE001 — don't cache a failure: ask again next time
                return default
        return self._ctx[key]

    # ------------------------------------------------------------------ routing by task
    def pick_model(self, default: str, request: str = "", max_tokens: int = 320, requested: str = "", allow_cold: bool = False) -> tuple[str, str]:
        """(model, why). [request] is what the user said (not the whole prompt); [requested] a model they picked.

        config "model_routes": {"quick": "ff4-fast:latest", "deep": "ff4-big:latest"}
        * quick: short structured jobs (≤ 120 tokens out) go to the quick model, but only while it's already loaded
          on its own GPU — never evict the everyday model for a small job.
        * deep: "think hard", "deep dive", "step by step", "use the big model"… go to the deep model. It loads only
          when [allow_cold] (callers that can wait minutes); otherwise the everyday model answers.
        """
        models = self.models()
        if requested:
            hit = next((m for m in models if same(m, requested)), None)
            if hit:
                return hit, "picked"
        routes = self._cfg.get("model_routes") or {}
        deep = next((m for m in models if same(m, routes.get("deep", ""))), None)
        if deep and request and DEEP_RE.search(request):
            if self.is_loaded(deep) or allow_cold:
                return deep, "deep"
            return default, "deep model not loaded"
        quick = next((m for m in models if same(m, routes.get("quick", ""))), None)
        if quick and max_tokens <= 120 and self.is_loaded(quick) and self.is_loaded(default):
            return quick, "quick"
        return default, "default"

    # ------------------------------------------------------------------ numbers for the phone
    def record(self, model: str, r: dict, wall_s: float) -> dict:
        """Keep the speed of the last reply from an Ollama response (eval_count / eval_duration are in ns)."""
        n, d = int(r.get("eval_count") or 0), int(r.get("eval_duration") or 0)
        load = int(r.get("load_duration") or 0) / 1e9
        stats = {"model": model, "tok_s": round(n / (d / 1e9), 1) if n and d else 0.0, "tokens": n,
                 "load_s": round(load, 1), "cold": load > 3.0, "seconds": round(wall_s, 1), "at": int(self._clock())}
        with self._lock:
            self.last = stats
        return stats

    def server(self) -> dict:
        """Who the AI server is, from config "ai_server" ({"name": "ff4", "label": "Alienware Area-51 R5"})."""
        s = self._cfg.get("ai_server") or {}
        with self._lock:
            return {"name": str(s.get("name") or "this computer"), "label": str(s.get("label") or ""),
                    "remote": bool(s.get("name")), "ok": self.ok, "checked": int(self.at), "error": self.error,
                    "loaded": [dict(m) for m in self.loaded], "last": dict(self.last)}
