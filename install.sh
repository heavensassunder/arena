#!/usr/bin/env bash
set -euo pipefail

REPO_DIR="$(cd -P "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_ID="arena-ai"
INSTALL_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/arena-ai"
BIN_DIR="$HOME/.local/bin"
APPS_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
ICONS_BASE="${XDG_DATA_HOME:-$HOME/.local/share}/icons/hicolor"
PIXMAPS_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/pixmaps"

LIGHTWEIGHT_ONLY=0
CREATE_DESKTOP_ICON=1

for arg in "$@"; do
  case "$arg" in
    --lightweight|--browser)
      LIGHTWEIGHT_ONLY=1
      ;;
    --no-desktop-icon)
      CREATE_DESKTOP_ICON=0
      ;;
    -h|--help)
      cat <<'EOF'
Usage: ./install.sh [OPTIONS]

Installs Arena AI as a standalone Linux desktop application with an icon on
your Desktop front page and in your system application launcher.

Options:
  --lightweight       Skip Electron download and use chromeless native browser app mode
  --no-desktop-icon   Do not place a shortcut icon on ~/Desktop
  -h, --help          Show this help message
EOF
      exit 0
      ;;
  esac
done

echo "==> Installing Arena AI Desktop App..."

# 1. Copy application files to ~/.local/share/arena-ai
mkdir -p "$INSTALL_DIR" "$BIN_DIR" "$APPS_DIR" "$PIXMAPS_DIR"
rm -rf "$INSTALL_DIR/src" "$INSTALL_DIR/assets" "$INSTALL_DIR/bin" "$INSTALL_DIR/desktop"
cp -r "$REPO_DIR/src" "$REPO_DIR/assets" "$REPO_DIR/bin" "$REPO_DIR/desktop" "$INSTALL_DIR/"
cp "$REPO_DIR/package.json" "$INSTALL_DIR/package.json"
chmod +x "$INSTALL_DIR/bin/arena-ai"

# 2. Install standalone Electron runtime (unless --lightweight requested)
if [ "$LIGHTWEIGHT_ONLY" -eq 0 ]; then
  if [ -x "$REPO_DIR/node_modules/electron/dist/electron" ] && [ ! -x "$INSTALL_DIR/node_modules/electron/dist/electron" ]; then
    echo "==> Copying local Electron runtime..."
    mkdir -p "$INSTALL_DIR/node_modules"
    cp -a "$REPO_DIR/node_modules/electron" "$INSTALL_DIR/node_modules/"
    mkdir -p "$INSTALL_DIR/node_modules/.bin"
    ln -sf ../electron/cli.js "$INSTALL_DIR/node_modules/.bin/electron"
  elif [ ! -x "$INSTALL_DIR/node_modules/electron/dist/electron" ]; then
    if command -v npm >/dev/null 2>&1; then
      echo "==> Downloading standalone Electron runtime for Arena AI..."
      (
        cd "$INSTALL_DIR"
        npm install --no-save --no-audit --no-fund electron@^33.3.1
      ) || {
        echo "Warning: Electron download failed; falling back to lightweight chromeless app mode." >&2
      }
    else
      echo "==> npm not found; configuring lightweight chromeless app mode."
    fi
  fi
else
  echo "==> Lightweight mode selected (chromeless app engine)."
fi

# 3. Create CLI symlink in ~/.local/bin/arena-ai
ln -sf "$INSTALL_DIR/bin/arena-ai" "$BIN_DIR/arena-ai"

# 4. Install multi-resolution freedesktop hicolor icons
for size in 16 24 32 48 64 128 256 512; do
  TARGET_ICON_DIR="$ICONS_BASE/${size}x${size}/apps"
  mkdir -p "$TARGET_ICON_DIR"
  cp "$INSTALL_DIR/assets/icons/${size}x${size}.png" "$TARGET_ICON_DIR/${APP_ID}.png"
done

mkdir -p "$ICONS_BASE/scalable/apps"
cp "$INSTALL_DIR/assets/icons/arena-ai.svg" "$ICONS_BASE/scalable/apps/${APP_ID}.svg"
cp "$INSTALL_DIR/assets/icons/256x256.png" "$PIXMAPS_DIR/${APP_ID}.png"

# Ensure hicolor index.theme exists so gtk-update-icon-cache succeeds
if [ ! -f "$ICONS_BASE/index.theme" ] && [ -f /usr/share/icons/hicolor/index.theme ]; then
  cp /usr/share/icons/hicolor/index.theme "$ICONS_BASE/index.theme"
fi

# 5. Generate Application Menu .desktop launcher
EXEC_BIN="$BIN_DIR/arena-ai"
ICON_PNG="$INSTALL_DIR/assets/icons/512x512.png"
APP_DESKTOP_FILE="$APPS_DIR/${APP_ID}.desktop"

sed \
  -e "s|@EXEC_PATH@|$EXEC_BIN|g" \
  -e "s|@ICON_VALUE@|$APP_ID|g" \
  "$INSTALL_DIR/desktop/arena-ai.desktop.in" > "$APP_DESKTOP_FILE"
chmod 755 "$APP_DESKTOP_FILE"

# 6. Place Desktop Front Page Icon (~/Desktop/arena-ai.desktop)
if [ "$CREATE_DESKTOP_ICON" -eq 1 ]; then
  if command -v xdg-user-dir >/dev/null 2>&1; then
    DESKTOP_DIR="$(xdg-user-dir DESKTOP 2>/dev/null || echo "$HOME/Desktop")"
  else
    DESKTOP_DIR="$HOME/Desktop"
  fi

  # Fallback if xdg-user-dir points to $HOME itself when Desktop isn't configured
  if [ "$DESKTOP_DIR" = "$HOME" ]; then
    DESKTOP_DIR="$HOME/Desktop"
  fi

  mkdir -p "$DESKTOP_DIR"
  FRONT_DESKTOP_FILE="$DESKTOP_DIR/${APP_ID}.desktop"

  # Use absolute PNG path on the Desktop shortcut so GNOME/KDE/XFCE/Cinnamon
  # render the crisp icon immediately without waiting for icon cache reload
  sed \
    -e "s|@EXEC_PATH@|$EXEC_BIN|g" \
    -e "s|@ICON_VALUE@|$ICON_PNG|g" \
    "$INSTALL_DIR/desktop/arena-ai.desktop.in" > "$FRONT_DESKTOP_FILE"
  chmod 755 "$FRONT_DESKTOP_FILE"

  # Mark desktop launcher as trusted on GNOME / Ubuntu / XFCE so double-click works immediately
  if command -v gio >/dev/null 2>&1; then
    gio set "$FRONT_DESKTOP_FILE" metadata::trusted true >/dev/null 2>&1 || true
    gio set "$FRONT_DESKTOP_FILE" metadata::trusted yes >/dev/null 2>&1 || true
    if command -v sha256sum >/dev/null 2>&1; then
      CHECKSUM="$(sha256sum "$FRONT_DESKTOP_FILE" | awk '{print $1}')"
      gio set -t string "$FRONT_DESKTOP_FILE" metadata::xfce-exe-checksum "$CHECKSUM" >/dev/null 2>&1 || true
    fi
  fi

  echo "==> Desktop front page icon created at: $FRONT_DESKTOP_FILE"
fi

# 7. Refresh Linux desktop & icon databases and register arena:// protocol
if command -v gtk-update-icon-cache >/dev/null 2>&1; then
  gtk-update-icon-cache -f -t "$ICONS_BASE" >/dev/null 2>&1 || true
fi
if command -v update-desktop-database >/dev/null 2>&1; then
  update-desktop-database "$APPS_DIR" >/dev/null 2>&1 || true
fi
if command -v xdg-mime >/dev/null 2>&1; then
  xdg-mime default "${APP_ID}.desktop" x-scheme-handler/arena >/dev/null 2>&1 || true
fi

echo "==> Arena AI installed successfully!"
echo "    • Launch from your Desktop front page icon: Arena AI"
echo "    • Launch from your App Menu / Super key:    Arena AI"
echo "    • Launch from terminal:                     $EXEC_BIN"
