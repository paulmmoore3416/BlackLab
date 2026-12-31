# BlackLab AI gateway

The phone's direct line to a home AI server (for example ff4), for when the BlackLab computer is away.

```
Phone ──Tailscale──▶ ai_gateway.py (server's Tailscale IP :8771) ──▶ Ollama 127.0.0.1:11434
                                                                └──▶ Kokoro 127.0.0.1:8880
```

- **Only thinks and speaks:** `GET /phone/status`, `POST /phone/generate` (streamed JSON lines), `POST /phone/tts`. No files, tools, vault or shell.
- **Tailscale only:** it binds the server's Tailscale address, so nothing new is opened on the LAN or the internet.
- **Its own key:** separate from the desktop's, compared in constant time. Requests from browsers are refused. To cut off a lost phone, use `install.sh … --new-key`.
- **No logs of what you ask.** Python standard library only. It shares `ollama_state.py` with the companion: each model's own context size, models by task, and speed numbers.

## Install (from the BlackLab computer)

```bash
desktop/ai-gateway/install.sh user@server --name ff4 --label "Alienware Area-51 R5" --model ff4-chat:latest
desktop/ai-gateway/install.sh user@server --pair-only   # resend the key to the phone on USB (BlackLab 5.21+)
```

The server needs Tailscale up, lingering on for its user (`loginctl enable-linger`), and its firewall to allow `tailscale0`. Edit the settings in `~/.config/blacklab-ai-gateway/config.json` on the server, then run `systemctl --user restart blacklab-ai-gateway`.

## Tests

`python3 -m unittest discover -s desktop/ai-gateway/tests`
