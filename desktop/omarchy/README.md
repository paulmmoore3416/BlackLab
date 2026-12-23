# BlackLab for Omarchy

BlackLab Desktop as a native Omarchy app. It is one window that keeps the BlackLab companion running and shows how the phone and the desktop AI are doing, with the whole BlackLab Desktop UI (dashboard, assistant, Talk, To-Do, Schedule, Brainstorm, Facility, Obsidian vault…) below. The UI takes on the Omarchy theme live: its palette, light or dark, and Hyprland's corners.

```
┌ ● BlackLab ─────────────── ● Companion 1.17.0  ● Pixel 10 Pro XL linked  ● Claude   Link phone  ? ┐
│                                                                                                  │
│                         the BlackLab Desktop UI, in your Omarchy colors                          │
└──────────────────────────────────────────────────────────────────────────────────────────────────┘
```

## Install

```bash
desktop/omarchy/install.sh
```

The installer:

- builds the app and installs it to `~/.local`, so **BlackLab** is in the app launcher (Super + Space),
- installs and starts the `blacklab-desktop` systemd user service (the companion, which restarts on any exit),
- creates `~/.config/blacklab-desktop/` (`config.json`, and `secrets.json` at mode 600) and links `~/daddyshome`,
- if port 11434 belongs to something other than Ollama, sets `"ollama_host": "127.0.0.1:11435"` in `config.json`, so the desktop AI never talks to it. On this machine the MIRAGE honeypot's fake Ollama holds 11434.

Run it again after pulling to rebuild and restart on the new code. It needs `cmake qt6-base qt6-declarative qt6-svg qt6-wayland qt6-webengine python`, and says which of them are missing.

## What the window does

- **Starts the companion** if it isn't answering: through the systemd service, or directly with `python3` when there is no service. If it can't, the window says why (the script is missing, python won't run, or the companion never answered, with the log to read) and offers **Try again**.
- **Status bar.** The companion's version. The phone: *linked* once BlackLab on the phone has checked in, *on USB* when adb sees it, *Allow USB debugging on the phone*, or *No phone*. The desktop AI: the local Ollama model, Claude through the subscription CLI, or *No desktop AI*. It refreshes every 5 seconds, and only while the window is in front.
- **Link phone** forwards the ports both ways (`adb forward tcp:8765` and `adb reverse tcp:8770`), the same as the companion's own link.
- **The page** runs in its own persistent browser profile. Links that leave BlackLab (Google sign-in, docs, Teams) open in your browser. Only BlackLab's own page may use the microphone (Talk, dictation).

## Shortcuts

| Key | Action |
|---|---|
| Ctrl+L | Link the phone over USB |
| Ctrl+R, F5 | Reload the page |
| Ctrl+Shift+R | Restart the companion |
| Ctrl+B | Open BlackLab in the web browser |
| Ctrl+K | Search BlackLab (the page's command palette) |
| F1, Ctrl+? | Show or hide the shortcuts |
| Ctrl+Q | Quit |

The page takes typing, so every shortcut uses a modifier or a function key.

## Command line

```bash
blacklab                    # open the window
blacklab --print-web-theme  # the CSS that lays the current Omarchy theme over the page
blacklab --version
```

`BLACKLAB_ROOT` runs the companion from another checkout (by default, the checkout the app was built from). `BLACKLAB_DESKTOP_PORT` changes the companion's port.

## Develop

```bash
cd desktop/omarchy
bin/build      # cmake into build/
bin/test       # build, then run the tests offscreen
omarchy agent look app -- ./build/blacklab   # look at the window (the web page doesn't draw offscreen)
```

The code is split like this:

- `src/companion.{h,cpp}` starts and watches the companion, reads `/local/status`, and runs Link phone.
- `src/webtheme.{h,cpp}` turns the Omarchy palette into the page's CSS variables.
- `src/Main.qml` is the window and its keys.
- `src/CompanionView.qml` is the web view. It is loaded only once the companion answers, so the window opens immediately and the tests need no browser engine.
- `src/theme`, `src/translator` and `bin/` are the shared Omarchy app templates (see `NOTICE`).

Every string is in `src/i18n/en.json`, with a Danish catalog beside it. The tests fail when a string is missing from a catalog.
