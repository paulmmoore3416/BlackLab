"""ai_gateway: only the phone's key gets in, replies stream as JSON lines, and the voice can't be pointed anywhere else."""
import io
import json
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import ai_gateway  # noqa: E402

KEY = "k" * 43


class FakeResp(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False


def fake_http(url, body=None, timeout=0):
    if url.endswith("/api/tags"):
        return {"models": [{"name": "ff4-chat:latest"}, {"name": "ff4-fast:latest"}, {"name": "nomic-embed-text:latest"}]}
    if url.endswith("/api/ps"):
        return {"models": [{"name": "ff4-chat:latest", "size_vram": 6e9, "size": 6e9}]}
    if url.endswith("/api/show"):
        return {"parameters": "num_ctx 16384"}
    if url.endswith("/api/generate"):
        assert body["options"]["num_ctx"] == 16384, body
        return {"response": "<think></think>ANSWER: hi", "eval_count": 30, "eval_duration": 1e9}
    raise AssertionError(url)


def fake_open(req, timeout=0):
    if req.full_url.endswith("/api/generate"):
        lines = [{"response": "ANSWER:"}, {"response": " Hello"}, {"response": " there", "done": True, "eval_count": 3, "eval_duration": 1e8}]
        return FakeResp(b"".join(json.dumps(x).encode() + b"\n" for x in lines))
    if req.full_url.endswith("/v1/audio/speech"):
        sent = json.loads(req.data)
        return FakeResp(b"ID3" + sent["voice"].encode() * 100)
    raise AssertionError(req.full_url)


def gateway(**cfg):
    gw = ai_gateway.Gateway({"name": "ff4", "label": "Alienware", "model": "ff4-chat", "kokoro": "http://127.0.0.1:8880", **cfg}, KEY, fake_http, fake_open)
    gw.state.refresh()
    return gw


class Auth(unittest.TestCase):
    def test_key(self):
        self.assertTrue(ai_gateway.authorized("Bearer " + KEY, KEY, None))
        self.assertFalse(ai_gateway.authorized("Bearer wrong", KEY, None))
        self.assertFalse(ai_gateway.authorized(KEY, KEY, None))
        self.assertFalse(ai_gateway.authorized(None, KEY, None))
        self.assertFalse(ai_gateway.authorized("Bearer ", "", None))

    def test_browsers_never(self):
        self.assertFalse(ai_gateway.authorized("Bearer " + KEY, KEY, "https://evil.example"))


class Replies(unittest.TestCase):
    def test_status(self):
        st = gateway().status()
        self.assertTrue(st["ollama"])
        self.assertEqual(st["model"], "ff4-chat:latest")
        self.assertNotIn("nomic-embed-text:latest", st["models"])
        self.assertEqual(st["server"]["name"], "ff4")

    def test_generate_uses_the_models_own_context_and_hides_thinking(self):
        r = gateway().generate({"prompt": "x\nUser: hi"})
        self.assertEqual(r["text"], "ANSWER: hi")
        self.assertEqual((r["server"], r["tok_s"]), ("ff4", 30.0))

    def test_stream(self):
        items = list(gateway().generate_stream({"prompt": "User: hi", "stream": True}))
        self.assertEqual(items[0], {"model": "ff4-chat:latest", "route": "default", "loading": False})
        self.assertEqual("".join(i.get("delta", "") for i in items), "ANSWER: Hello there")
        self.assertTrue(items[-1]["done"])
        self.assertEqual(items[-1]["text"], "ANSWER: Hello there")

    def test_request_is_the_users_words(self):
        self.assertEqual(ai_gateway.request_of({"prompt": "persona\nUser: think hard"}), "think hard")
        self.assertEqual(ai_gateway.request_of({"prompt": "no user line"}), "")


class Voice(unittest.TestCase):
    def test_speech(self):
        self.assertTrue(gateway().speech({"text": "hello"}).startswith(b"ID3am_michael"))
        self.assertTrue(gateway().speech({"text": "hello", "voice": "af_heart"}).startswith(b"ID3af_heart"))

    def test_no_odd_voice_names_or_empty_text(self):
        self.assertIsNone(gateway().speech({"text": "hello", "voice": "../../etc"}))
        self.assertIsNone(gateway().speech({"text": "   "}))
        self.assertIsNone(gateway(kokoro="").speech({"text": "hello"}))


if __name__ == "__main__":
    unittest.main()
