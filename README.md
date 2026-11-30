# Arena AI — Linux Desktop App

A dedicated standalone Linux desktop application for **[arena.ai](https://arena.ai)** with a custom Desktop front-page icon, system launcher integration, persistent sessions, and native desktop controls.

<p align="center">
  <img src="assets/icons/256x256.png" width="128" height="128" alt="Arena AI Desktop Icon" />
</p>

## Features

- **Desktop Front-Page & App Launcher Icon**: Places a trusted, double-clickable **Arena AI** icon directly on your Linux Desktop (`~/Desktop/arena-ai.desktop`) and in your system application menu (`StartupWMClass=arena-ai` for proper dock/taskbar grouping).
- **True Standalone App Experience**:
  - No browser address bar, tab clutter, or bookmarks bar.
  - Remembers window size, screen position, maximized state, zoom level, and last visited Arena session across restarts.
  - **System Tray** icon with quick Show/Hide, New Chat, Always-on-Top pin, and Minimize-to-Tray on close.
  - **Global Summon Shortcut** (`Ctrl+Shift+A`) to bring Arena AI to the front or hide it from anywhere.
  - **Built-in Find in Page** (`Ctrl+F`) floating search bar.
  - **Offline Auto-Recovery**: Displays a native dark reconnection screen if Wi-Fi drops and automatically reloads `arena.ai` once back online.
- **Seamless Sign-In & External Links**:
  - Uses a clean Linux Chrome User-Agent and persistent isolated session (`persist:arena`) so Google OAuth, GitHub OAuth, and Cloudflare verification work smoothly.
  - External links clicked inside chats open automatically in your default system browser.
- **Wayland & X11 Native**: Automatic Ozone/Wayland window decoration and PipeWire support for crisp HiDPI rendering.
- **Dual-Engine Fallback**: Uses the standalone Electron runtime by default, and automatically falls back to a chromeless isolated app window (Chrome / Chromium / Brave / Edge / Firefox SSB profile) if installed with `--lightweight` or without Node.js.

## Quick Install (Desktop Icon + App Menu)

Clone the repository and run the installer:

```bash
chmod +x install.sh
./install.sh
```

Want a zero-download instant install using an isolated chromeless app window?

```bash
./install.sh --lightweight
```

## Build a `.deb` / AppImage Package

Build a portable Debian/Ubuntu/Mint `.deb` package into `dist/`:

```bash
./build.sh
sudo dpkg -i dist/arena-ai_1.0.0_all.deb
```

To bundle a full self-contained Electron `.deb` and `.AppImage`:

```bash
./build.sh --electron
```

## Keyboard Shortcuts

| Shortcut | Action |
| :--- | :--- |
| `Ctrl + Shift + A` | Summon / Hide Arena AI globally |
| `Ctrl + N` | New Chat (`https://arena.ai`) |
| `Ctrl + F` | Find in Page |
| `Ctrl + Shift + T` | Toggle Always on Top |
| `Alt + Left` / `Alt + Right` | Navigate Back / Forward |
| `Ctrl + R` / `Ctrl + Shift + R` | Reload / Hard Reload |
| `Ctrl + =` / `Ctrl + -` / `Ctrl + 0` | Zoom In / Out / Reset |
| `F11` | Toggle Fullscreen |
| `Ctrl + Q` | Quit Arena AI |

## Uninstall

```bash
./uninstall.sh
# Or remove saved login session & settings as well:
./uninstall.sh --purge
```
