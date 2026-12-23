#!/usr/bin/env bash
# Installs BlackLab for Omarchy for the current user:
#   * builds the native app (Qt Quick + WebEngine) and installs it to ~/.local, so it is in the
#     app launcher (Super + Space) as "BlackLab",
#   * a systemd --user service that keeps the companion running (phone link, sync, desktop AI),
#   * ~/.config/blacklab-desktop/ for settings and private keys (secrets.json, chmod 600),
#   * ~/daddyshome.
# Run it again after pulling: it rebuilds and restarts the companion on the new code.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
CONF="${HOME}/.config/blacklab-desktop"
PORT="${BLACKLAB_DESKTOP_PORT:-8770}"
step() { printf '\n\e[1m%s\e[0m\n' "$*"; }

step "Checking what the build needs"
missing=()
for p in cmake qt6-base qt6-declarative qt6-svg qt6-wayland qt6-webengine python; do pacman -Q "$p" >/dev/null 2>&1 || missing+=("$p"); done
if [ ${#missing[@]} -gt 0 ]; then
  echo "Missing: ${missing[*]}"
  echo "Install them with:  omarchy-pkg-add ${missing[*]}"
  exit 1
fi
command -v adb >/dev/null 2>&1 || [ -x "$HOME/Android/Sdk/platform-tools/adb" ] \
  || echo "  ! adb not found: the phone link needs Android platform-tools (omarchy-pkg-add android-tools)"

step "Settings in $CONF"
mkdir -p "$CONF"
[ -f "$CONF/secrets.json" ] || printf '{\n  "elevenlabs": "",\n  "developer_knowledge": ""\n}\n' > "$CONF/secrets.json"
[ -f "$CONF/config.json" ] || printf '{\n  "model": "qwen3:8b",\n  "voice": { "voice_id": "CwhRBWXzGAHq8TQ4Fs17", "model": "eleven_flash_v2_5" }\n}\n' > "$CONF/config.json"
chmod 700 "$CONF"; chmod 600 "$CONF/secrets.json" "$CONF/config.json"

# Ollama's port may belong to something else on this machine (a honeypot's fake Ollama, say).
# Then the companion must never talk to it: give it its own port, once, unless one is chosen.
holder="$(ss -Hltnp 'sport = :11434' 2>/dev/null | grep -o 'users:(("[^"]*"' | head -1 | cut -d'"' -f2 || true)"
has_host="$(python3 -c "import json;print(bool(json.load(open('$CONF/config.json')).get('ollama_host')))")"
if [ -n "$holder" ] && [[ "$holder" != ollama* ]] && [ "$has_host" = False ]; then
  python3 - "$CONF/config.json" <<'PY'
import json, sys
p = sys.argv[1]; d = json.load(open(p)); d["ollama_host"] = "127.0.0.1:11435"; open(p, "w").write(json.dumps(d, indent=2) + "\n")
PY
  echo "  Port 11434 belongs to \"$holder\", not Ollama: the desktop AI uses 127.0.0.1:11435 (config.json \"ollama_host\")"
fi

step "Building the app"
"$HERE/bin/build" >/dev/null
cmake --install "$HERE/build" --prefix "$HOME/.local" >/dev/null
echo "  Installed $HOME/.local/bin/blacklab"

step "Companion service"
mkdir -p "${HOME}/.config/systemd/user"
cat > "${HOME}/.config/systemd/user/blacklab-desktop.service" <<UNIT
[Unit]
Description=BlackLab Desktop companion (local UI, phone link, offline assistant)
After=network.target

[Service]
ExecStart=/usr/bin/env python3 ${ROOT}/desktop/companion/blacklab_desktop.py
Environment=BLACKLAB_DESKTOP_PORT=${PORT}
# always: the desktop AI stays up until ./daddyshome --stop or \`systemctl --user stop blacklab-desktop\`
Restart=always
RestartSec=3

[Install]
WantedBy=default.target
UNIT
systemctl --user daemon-reload
systemctl --user enable blacklab-desktop.service >/dev/null 2>&1
systemctl --user restart blacklab-desktop.service
for _ in $(seq 1 50); do curl -fs -m 2 -H 'X-BlackLab: 1' "http://127.0.0.1:${PORT}/local/status" >/dev/null 2>&1 && break; sleep 0.2; done
if curl -fs -m 2 -H 'X-BlackLab: 1' "http://127.0.0.1:${PORT}/local/status" >/dev/null 2>&1; then
  echo "  Companion answering on 127.0.0.1:${PORT}"
else
  echo "  ! The companion didn't answer yet: journalctl --user -u blacklab-desktop -n 50"
fi

# The browser-window launcher from desktop/install.sh would sit beside this one in the launcher.
rm -f "${HOME}/.local/share/applications/blacklab-desktop.desktop"
update-desktop-database "${HOME}/.local/share/applications" >/dev/null 2>&1 || true
gtk-update-icon-cache -q "${HOME}/.local/share/icons/hicolor" >/dev/null 2>&1 || true

ln -sf "$ROOT/daddyshome" "$HOME/daddyshome"

step "Done"
echo "  Open BlackLab from the app launcher (Super + Space), or run: blacklab"
echo "  Private keys: $CONF/secrets.json"
echo "  Wake the desktop AI and pair the phone: ~/daddyshome"
