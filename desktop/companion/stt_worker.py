#!/usr/bin/env python3
"""Live speech-to-text worker for BlackLab Desktop voice conversations (runs inside the Whisper venv).

    stt_worker.py [model]

Loads the Whisper model once and keeps it in memory, so each spoken turn transcribes in well under a
second on the GPU. The companion talks to it over stdin/stdout, one JSON object per line:

    in:  {"audio": "/path/to/clip.webm", "hints": "Trane, RTU-4"}
    out: {"text": "...", "ms": 640, "device": "cuda"}   (or {"error": "..."})

It prints {"ready": true, ...} once the model is loaded. Nothing leaves the computer.
"""
import json
import os
import sys
import time

import transcribe  # noqa: F401  re-execs this process with the CUDA libraries on the loader path
from transcribe import load


def emit(**kw):
    print(json.dumps(kw), flush=True)


def main():
    name = sys.argv[1] if len(sys.argv) > 1 else "large-v3-turbo"
    model, device = load(name)
    emit(ready=True, model=name, device=device)
    for line in sys.stdin:
        try:
            req = json.loads(line)
        except ValueError:
            continue
        t = time.time()
        opts = {"vad_filter": True, "beam_size": 5, "language": req.get("language") or "en", "condition_on_previous_text": False}
        if req.get("hints"):
            opts["initial_prompt"] = str(req["hints"])[:600]
        try:
            segments, _ = model.transcribe(req["audio"], **opts)
            text = " ".join(s.text.strip() for s in segments).strip()
        except Exception as e:  # a GPU hiccup: carry on with the CPU model
            if device == "cuda" and isinstance(e, RuntimeError):
                from faster_whisper import WhisperModel
                model, device = WhisperModel(name, device="cpu", compute_type="int8", cpu_threads=os.cpu_count() or 4), "cpu"
                try:
                    segments, _ = model.transcribe(req["audio"], **opts)
                    text = " ".join(s.text.strip() for s in segments).strip()
                except Exception as e2:
                    emit(error=str(e2)[:300])
                    continue
            else:
                emit(error=str(e)[:300])
                continue
        emit(text=text, ms=int((time.time() - t) * 1000), device=device)
    return 0


if __name__ == "__main__":
    sys.exit(main())
