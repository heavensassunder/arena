#!/usr/bin/env bash
set -euo pipefail

APP_ID="arena-ai"
INSTALL_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/arena-ai"
BIN_FILE="$HOME/.local/bin/arena-ai"
APP_DESKTOP_FILE="${XDG_DATA_HOME:-$HOME/.local/share}/applications/${APP_ID}.desktop"
ICONS_BASE="${XDG_DATA_HOME:-$HOME/.local/share}/icons/hicolor"
PIXMAP_FILE="${XDG_DATA_HOME:-$HOME/.local/share}/pixmaps/${APP_ID}.png"
CONFIG_DIR="${XDG_CONFIG_HOME:-$HOME/.config}/arena-ai"

PURGE=0
if [ "${1:-}" = "--purge" ]; then
  PURGE=1
fi

echo "==> Uninstalling Arena AI..."

rm -rf "$INSTALL_DIR"
rm -f "$BIN_FILE" "$APP_DESKTOP_FILE" "$PIXMAP_FILE"

for size in 16 24 32 48 64 128 256 512; do
  rm -f "$ICONS_BASE/${size}x${size}/apps/${APP_ID}.png"
done
rm -f "$ICONS_BASE/scalable/apps/${APP_ID}.svg"

if command -v xdg-user-dir >/dev/null 2>&1; then
  DESKTOP_DIR="$(xdg-user-dir DESKTOP 2>/dev/null || echo "$HOME/Desktop")"
else
  DESKTOP_DIR="$HOME/Desktop"
fi
[ "$DESKTOP_DIR" = "$HOME" ] && DESKTOP_DIR="$HOME/Desktop"
rm -f "$DESKTOP_DIR/${APP_ID}.desktop"

if [ "$PURGE" -eq 1 ]; then
  rm -rf "$CONFIG_DIR"
  echo "==> Removed user session & settings ($CONFIG_DIR)."
fi

if command -v gtk-update-icon-cache >/dev/null 2>&1; then
  gtk-update-icon-cache -f -t "$ICONS_BASE" >/dev/null 2>&1 || true
fi
if command -v update-desktop-database >/dev/null 2>&1; then
  update-desktop-database "${XDG_DATA_HOME:-$HOME/.local/share}/applications" >/dev/null 2>&1 || true
fi

echo "==> Arena AI has been uninstalled."
