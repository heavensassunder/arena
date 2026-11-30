#!/usr/bin/env bash
set -euo pipefail

APP_ID="arena-ai"
PURGE=0
if [ "${1:-}" = "--purge" ]; then
  PURGE=1
fi

echo "==> Uninstalling Arena AI Personal Browser..."

if [ "$(id -u)" -eq 0 ]; then
  rm -rf "/opt/arena-ai"
  rm -f "/usr/local/bin/arena-ai" "/usr/bin/arena-ai"
  rm -f "/usr/share/applications/${APP_ID}.desktop" "/usr/share/pixmaps/${APP_ID}.png"
  for size in 16 24 32 48 64 128 256 512; do
    rm -f "/usr/share/icons/hicolor/${size}x${size}/apps/${APP_ID}.png"
  done
  rm -f "/usr/share/icons/hicolor/scalable/apps/${APP_ID}.svg"
fi

INSTALL_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/arena-ai"
ICONS_BASE="${XDG_DATA_HOME:-$HOME/.local/share}/icons/hicolor"
CONFIG_DIR="${XDG_CONFIG_HOME:-$HOME/.config}/arena-ai"

rm -rf "$INSTALL_DIR"
rm -f "$HOME/.local/bin/arena-ai"
rm -f "${XDG_DATA_HOME:-$HOME/.local/share}/applications/${APP_ID}.desktop"
rm -f "${XDG_DATA_HOME:-$HOME/.local/share}/pixmaps/${APP_ID}.png"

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
rm -f "$DESKTOP_DIR/${APP_ID}.desktop" "$HOME/Desktop/${APP_ID}.desktop"

if [ "$PURGE" -eq 1 ]; then
  rm -rf "$CONFIG_DIR"
  echo "==> Removed saved browser profile & settings."
fi

echo "==> Arena AI Personal Browser has been uninstalled."
