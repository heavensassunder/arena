# Arena AI — Standalone Linux Personal Browser

A dedicated native Linux personal browser built exclusively for **[arena.ai](https://arena.ai)** — completely independent of Chrome, Firefox, or Electron, with its own WebKit2GTK browser engine, persistent login storage, custom dark UI, and a Desktop front-page icon.

<p align="center">
  <img src="assets/icons/256x256.png" width="128" height="128" alt="Arena AI Desktop Icon" />
</p>

## Features

- **Its Own Native Personal Browser Engine**:
  - Powered directly by Linux **GTK3 + WebKit2GTK** (with automatic **QtWebEngine** backup), requiring no external Chrome, Chromium, Firefox, or Node/Electron installation.
  - Works natively on both **`x86_64`** and **`aarch64` (ARM64)**, as a standard user or **`root@localhost`** (including PRoot / container / VNC / Wayland / X11 desktops).
  - Auto-installs its native WebKit2GTK engine automatically on first run if not yet present on your system.
- **Desktop Front-Page & App Menu Icon**:
  - Places an executable, trusted **Arena AI** icon directly on your Desktop (`~/Desktop/arena-ai.desktop` or `/root/Desktop/arena-ai.desktop`) and in your system application launcher (`StartupWMClass=arena-ai`).
- **App-Like Personal Browser Controls**:
  - Custom dark obsidian toolbar with Back, Forward, Reload, **Arena Home (`Ctrl+N`)**, route/URL bar (`Ctrl+L`), **Always-on-Top** pin (`Ctrl+Shift+T`), and **Immersive App-Only Mode (`Ctrl+Shift+B`)** to hide the toolbar completely.
  - Hidden tab bar when a single Arena session is open; automatically reveals sleek dark tabs when opening additional tabs (`Ctrl+T`) or OAuth sign-in popups (`window.opener` preserved for Google/GitHub sign-in).
  - Persistent SQLite cookies, `LocalStorage`, window size, zoom level, and last visited `arena.ai` page across restarts.
  - Built-in **Find in Page (`Ctrl+F`)**, file upload/download support (`~/Downloads`), and dark offline auto-reconnect screen.

## Quick Install & Run

```bash
git clone https://github.com/heavensassunder/arena.git
cd arena
./install.sh
arena-ai
```

*(You can also run `./bin/arena-ai` directly — on first launch it automatically installs the native WebKit2GTK runtime if missing and sets up your Desktop icon.)*

## Build a `.deb` Package

```bash
./build.sh
apt install ./dist/arena-ai_2.0.0_all.deb
```

## Keyboard Shortcuts

| Shortcut | Action |
| :--- | :--- |
| `Ctrl + N` | Arena Home / New Chat (`https://arena.ai`) |
| `Ctrl + T` / `Ctrl + W` | Open New Arena Tab / Close Tab |
| `Ctrl + Shift + B` | Toggle Immersive Borderless App View (hide/show toolbar) |
| `Ctrl + Shift + T` | Toggle Always on Top |
| `Ctrl + L` | Focus Address / Route Bar |
| `Ctrl + F` | Find in Page |
| `Alt + Left` / `Alt + Right` | Back / Forward |
| `Ctrl + R` / `Ctrl + Shift + R` | Reload / Hard Reload |
| `Ctrl + +` / `Ctrl + -` / `Ctrl + 0` | Zoom In / Out / Reset |
| `F11` | Toggle Fullscreen |
| `Ctrl + Q` | Quit Arena AI |

## Uninstall

```bash
./uninstall.sh
# Or remove saved login cookies & settings too:
./uninstall.sh --purge
```
