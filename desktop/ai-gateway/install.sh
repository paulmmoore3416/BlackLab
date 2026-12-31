#!/usr/bin/env bash
# Puts the BlackLab AI gateway on a home AI server and gives the plugged-in phone its key.
# Run on the BlackLab computer:
#   desktop/ai-gateway/install.sh user@server [--name ff4] [--label "Alienware Area-51 R5"] [--model ff4-chat:latest]
#   desktop/ai-gateway/install.sh user@server --pair-only     # just (re)send the key and address to the phone
#   desktop/ai-gateway/install.sh user@server --new-key       # replace the key (cuts off any phone that had it)
# The server needs Tailscale up, Ollama on 127.0.0.1:11434, python3 and systemd user services (lingering on).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
TARGET="${1:?usage: install.sh user@server [--name N] [--label L] [--model M] [--pair-only] [--new-key]}"; shift
NAME=""; LABEL=""; MODEL=""; PAIR_ONLY=0; NEW_KEY=0; PORT=8771
while [ $# -gt 0 ]; do
  case "$1" in
    --name) NAME="$2"; shift 2 ;;
    --label) LABEL="$2"; shift 2 ;;
    --model) MODEL="$2"; shift 2 ;;
    --pair-only) PAIR_ONLY=1; shift ;;
    --new-key) NEW_KEY=1; shift ;;
    *) echo "unknown option $1" >&2; exit 2 ;;
  esac
done
ADB="${ADB:-$(command -v adb || echo "$HOME/Android/Sdk/platform-tools/adb")}"
SSH=(ssh -o BatchMode=yes "$TARGET")

TS_IP="$("${SSH[@]}" 'tailscale ip -4 2>/dev/null | head -1')"
[ -n "$TS_IP" ] || { echo "The server has no Tailscale address — run 'sudo tailscale up' there first." >&2; exit 1; }

if [ "$PAIR_ONLY" = 0 ]; then
  "${SSH[@]}" 'mkdir -p ~/.local/share/blacklab-ai-gateway ~/.config/blacklab-ai-gateway ~/.config/systemd/user && chmod 700 ~/.config/blacklab-ai-gateway'
  scp -q -o BatchMode=yes "$HERE/ai_gateway.py" "$HERE/../companion/ollama_state.py" "$TARGET:.local/share/blacklab-ai-gateway/"
  # config: written once (edit it on the server afterwards); the bind address follows Tailscale
  # ssh joins its arguments into one remote command line: quote each one for the remote shell
  "${SSH[@]}" "python3 - $(printf '%q ' "$TS_IP" "$PORT" "$NAME" "$LABEL" "$MODEL")" <<'PY'
import json, os, sys
ip, port, name, label, model = sys.argv[1:6]
p = os.path.expanduser("~/.config/blacklab-ai-gateway/config.json")
c = json.load(open(p)) if os.path.exists(p) else {
    "ollama": "http://127.0.0.1:11434", "kokoro": "http://127.0.0.1:8880", "kokoro_voice": "am_michael",
    "model_routes": {"quick": "ff4-fast:latest", "deep": "ff4-big:latest"}}
c.update(bind=ip, port=int(port))
c.update({k: v for k, v in (("name", name), ("label", label), ("model", model)) if v})
c.setdefault("name", os.uname().nodename)
json.dump(c, open(p, "w"), indent=2)
print("config:", p)
PY
  "${SSH[@]}" 'cat > ~/.config/systemd/user/blacklab-ai-gateway.service' <<'UNIT'
[Unit]
Description=BlackLab AI gateway (the phone's direct line to this AI server, Tailscale only)
After=network-online.target tailscaled.service
Wants=network-online.target

[Service]
ExecStart=/usr/bin/python3 %h/.local/share/blacklab-ai-gateway/ai_gateway.py
Restart=always
RestartSec=10
NoNewPrivileges=yes
PrivateTmp=yes

[Install]
WantedBy=default.target
UNIT
  [ "$NEW_KEY" = 1 ] && "${SSH[@]}" 'rm -f ~/.config/blacklab-ai-gateway/key'
  "${SSH[@]}" 'loginctl show-user "$USER" -p Linger | grep -q yes || echo "WARNING: lingering is off — the gateway stops when you log out (sudo loginctl enable-linger $USER)"
               systemctl --user daemon-reload && systemctl --user enable --now blacklab-ai-gateway.service && systemctl --user restart blacklab-ai-gateway.service'
  sleep 2
fi

KEY="$("${SSH[@]}" 'for i in 1 2 3 4 5; do [ -s ~/.config/blacklab-ai-gateway/key ] && break; sleep 1; done; cat ~/.config/blacklab-ai-gateway/key')"
[ -n "$KEY" ] || { echo "The gateway didn't make its key — check: ssh $TARGET journalctl --user -u blacklab-ai-gateway" >&2; exit 1; }
if printf 'Authorization: Bearer %s\n' "$KEY" | curl -fsS -m 5 -H @- "http://$TS_IP:$PORT/phone/status" >/dev/null; then
  echo "✓ Gateway answers at http://$TS_IP:$PORT (Tailscale)"
else
  echo "! The gateway doesn't answer at http://$TS_IP:$PORT from here — check the server's firewall allows tailscale0" >&2
fi

PHONES="$("$ADB" devices 2>/dev/null | awk 'NR>1 && $2=="device"{print $1}')"
for p in $PHONES; do
  "$ADB" -s "$p" shell pm path com.blacklab.app >/dev/null 2>&1 || continue
  TMP="$(mktemp)"; chmod 600 "$TMP"
  GW_KEY="$KEY" GW_URL="http://$TS_IP:$PORT" python3 -c 'import json,os; print(json.dumps({"ai_server": os.environ["GW_KEY"], "ai_server_url": os.environ["GW_URL"]}))' > "$TMP"
  "$ADB" -s "$p" shell mkdir -p /sdcard/BlackLab/.provision >/dev/null 2>&1
  if "$ADB" -s "$p" push "$TMP" /sdcard/BlackLab/.provision/keys.json >/dev/null 2>&1; then
    echo "✓ Sent the gateway's key to $p — open BlackLab once to finish (needs BlackLab 5.21+)"
  else echo "! Couldn't send the key to $p" >&2; fi
  shred -u "$TMP" 2>/dev/null || rm -f "$TMP"
done
[ -n "$PHONES" ] || echo "No phone on USB: plug it in and run again with --pair-only."
