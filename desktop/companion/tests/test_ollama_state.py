"""ollama_state: the phone's link check never waits on the AI server; each model keeps its own context size; models by task."""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import ollama_state  # noqa: E402

ALL = ["ff4-chat:latest", "ff4-fast:latest", "ff4-big:latest", "nomic-embed-text:latest", "qwen3:8b"]


class FakeServer:
    def __init__(self, models=ALL, loaded=("ff4-chat:latest", "ff4-fast:latest"), up=True, ctx=None):
        self.models, self.loaded, self.up = list(models), list(loaded), up
        self.ctx = ctx or {"ff4-chat:latest": 16384, "ff4-fast:latest": 8192}
        self.calls = []

    def __call__(self, url, body=None, timeout=0):
        self.calls.append(url.rsplit("/", 1)[-1])
        if not self.up:
            raise OSError("connection refused")
        if url.endswith("/api/tags"):
            return {"models": [{"name": n} for n in self.models]}
        if url.endswith("/api/ps"):
            return {"models": [{"name": n, "size_vram": 6e9, "size": 6e9, "context_length": self.ctx.get(n, 0)} for n in self.loaded]}
        if url.endswith("/api/show"):
            n = ollama_state.norm(body["model"])
            params = f"num_ctx                        {self.ctx[n]}\nstop \"<|im_end|>\"" if n in self.ctx else "stop \"<|im_end|>\""
            return {"parameters": params}
        raise AssertionError(url)


class Clock:
    def __init__(self):
        self.t = 1000.0

    def __call__(self):
        return self.t


def state(server=None, cfg=None, clock=None):
    return ollama_state.OllamaState(server or FakeServer(), lambda: "http://ff4", cfg if cfg is not None else {}, clock or Clock())


class Cache(unittest.TestCase):
    def test_models_come_from_the_copy_while_it_is_fresh(self):
        srv, clock = FakeServer(), Clock()
        st = state(srv, clock=clock)
        st.refresh()
        n = len(srv.calls)
        clock.t += 5
        self.assertEqual(st.models(), ["ff4-chat:latest", "ff4-fast:latest", "ff4-big:latest", "qwen3:8b"])
        self.assertEqual(len(srv.calls), n, "a fresh copy must not touch the network")

    def test_status_reads_never_refresh(self):
        srv, clock = FakeServer(), Clock()
        st = state(srv, clock=clock)
        st.refresh()
        clock.t += 3600
        n = len(srv.calls)
        st.models(max_age=float("inf"))
        self.assertEqual(len(srv.calls), n)

    def test_stale_copy_refreshes(self):
        srv, clock = FakeServer(), Clock()
        st = state(srv, clock=clock)
        st.refresh()
        srv.models.append("new:latest")
        clock.t += 60
        self.assertIn("new:latest", st.models())

    def test_server_down_means_no_models_and_an_error(self):
        st = state(FakeServer(up=False))
        st.refresh()
        self.assertEqual(st.models(max_age=float("inf")), [])
        self.assertFalse(st.server()["ok"])
        self.assertIn("refused", st.server()["error"])

    def test_embed_models_only_on_request(self):
        st = state()
        st.refresh()
        self.assertNotIn("nomic-embed-text:latest", st.models())
        self.assertIn("nomic-embed-text:latest", st.models(include_embed=True))


class Context(unittest.TestCase):
    def test_each_model_gets_its_own_size(self):
        st = state(cfg={"num_ctx": 8192})
        self.assertEqual(st.ctx_for("ff4-chat"), 16384)
        self.assertEqual(st.ctx_for("ff4-fast:latest"), 8192)

    def test_model_without_a_size_gets_the_default(self):
        self.assertEqual(state(cfg={"num_ctx": 4096}).ctx_for("qwen3:8b"), 4096)
        self.assertEqual(state(cfg={}).ctx_for("qwen3:8b"), ollama_state.DEFAULT_CTX)
        self.assertEqual(state(cfg={"num_ctx": 4096}).ctx_for(None), 4096)

    def test_config_override_wins(self):
        st = state(cfg={"num_ctx_by_model": {"ff4-chat:latest": 12288}})
        self.assertEqual(st.ctx_for("ff4-chat"), 12288)

    def test_asked_once_per_model(self):
        srv = FakeServer()
        st = state(srv)
        st.ctx_for("ff4-chat")
        st.ctx_for("ff4-chat:latest")
        self.assertEqual(srv.calls.count("show"), 1)

    def test_failure_is_not_cached(self):
        srv = FakeServer(up=False)
        st = state(srv, cfg={"num_ctx": 8192})
        self.assertEqual(st.ctx_for("ff4-chat"), 8192)
        srv.up = True
        self.assertEqual(st.ctx_for("ff4-chat"), 16384)

    def test_parse(self):
        self.assertEqual(ollama_state.parse_ctx("num_ctx 2048\nstop x"), 2048)
        self.assertIsNone(ollama_state.parse_ctx("temperature 0.6"))


ROUTES = {"model_routes": {"quick": "ff4-fast:latest", "deep": "ff4-big:latest"}}


class Routing(unittest.TestCase):
    def pick(self, request="hello", max_tokens=320, requested="", loaded=("ff4-chat:latest", "ff4-fast:latest"), cfg=ROUTES, allow_cold=False):
        st = state(FakeServer(loaded=loaded), cfg=cfg)
        st.refresh()
        return st.pick_model("ff4-chat:latest", request, max_tokens, requested, allow_cold)

    def test_everyday(self):
        self.assertEqual(self.pick(), ("ff4-chat:latest", "default"))

    def test_quick_job_goes_to_the_quick_model_when_loaded(self):
        self.assertEqual(self.pick(max_tokens=64), ("ff4-fast:latest", "quick"))

    def test_quick_never_loads_a_model(self):
        self.assertEqual(self.pick(max_tokens=64, loaded=("ff4-chat:latest",)), ("ff4-chat:latest", "default"))

    def test_quick_not_when_it_pushed_the_everyday_model_out(self):
        # one GPU: the two models evict each other, so keep using the everyday one
        self.assertEqual(self.pick(max_tokens=64, loaded=("ff4-fast:latest",)), ("ff4-chat:latest", "default"))

    def test_deep_when_asked_and_loaded(self):
        self.assertEqual(self.pick("think hard about my budget", loaded=("ff4-big:latest", "ff4-chat:latest")), ("ff4-big:latest", "deep"))

    def test_deep_cold_only_when_the_caller_can_wait(self):
        self.assertEqual(self.pick("deep dive on HVAC"), ("ff4-chat:latest", "deep model not loaded"))
        self.assertEqual(self.pick("deep dive on HVAC", allow_cold=True), ("ff4-big:latest", "deep"))

    def test_picked_model_wins(self):
        self.assertEqual(self.pick("think hard", requested="qwen3:8b"), ("qwen3:8b", "picked"))

    def test_unknown_pick_falls_back(self):
        self.assertEqual(self.pick(requested="nope:1b"), ("ff4-chat:latest", "default"))

    def test_no_routes_configured(self):
        self.assertEqual(self.pick("think hard", max_tokens=10, cfg={}), ("ff4-chat:latest", "default"))

    def test_deep_words(self):
        for t in ("Think it through", "explain step by step", "use the big model", "in depth please"):
            self.assertTrue(ollama_state.DEEP_RE.search(t), t)
        for t in ("what's deep fried", "think of a name", "step on it"):
            self.assertFalse(ollama_state.DEEP_RE.search(t), t)


class Numbers(unittest.TestCase):
    def test_speed_and_cold_load(self):
        st = state(cfg={"ai_server": {"name": "ff4", "label": "Alienware Area-51 R5"}})
        stats = st.record("ff4-chat:latest", {"eval_count": 60, "eval_duration": 2_000_000_000, "load_duration": 38e9}, 40.2)
        self.assertEqual(stats["tok_s"], 30.0)
        self.assertTrue(stats["cold"])
        srv = st.server()
        self.assertEqual((srv["name"], srv["label"], srv["remote"]), ("ff4", "Alienware Area-51 R5", True))
        self.assertEqual(srv["last"]["tok_s"], 30.0)

    def test_missing_numbers(self):
        self.assertEqual(state().record("m", {}, 1.0)["tok_s"], 0.0)
        self.assertEqual(state().server()["name"], "this computer")


if __name__ == "__main__":
    unittest.main()
