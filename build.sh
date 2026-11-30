#!/usr/bin/env bash
set -euo pipefail

REPO_DIR="$(cd -P "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VERSION="$(node -p "require('$REPO_DIR/package.json').version")"
APP_ID="arena-ai"
OUT_DIR="$REPO_DIR/dist"
STAGE_DIR="$OUT_DIR/deb-staging/${APP_ID}_${VERSION}_all"

BUILD_ELECTRON_BUNDLE=0
for arg in "$@"; do
  case "$arg" in
    --electron|--full)
      BUILD_ELECTRON_BUNDLE=1
      ;;
  esac
done

echo "==> Building Arena AI v${VERSION}..."

if [ -d "$REPO_DIR/node_modules/@resvg/resvg-js" ]; then
  node "$REPO_DIR/scripts/generate-icons.js"
fi

rm -rf "$STAGE_DIR"
mkdir -p \
  "$STAGE_DIR/DEBIAN" \
  "$STAGE_DIR/opt/arena-ai" \
  "$STAGE_DIR/usr/bin" \
  "$STAGE_DIR/usr/share/applications" \
  "$STAGE_DIR/usr/share/pixmaps"

# Copy application payload
cp -r "$REPO_DIR/src" "$REPO_DIR/assets" "$REPO_DIR/bin" "$REPO_DIR/desktop" "$STAGE_DIR/opt/arena-ai/"
cp "$REPO_DIR/package.json" "$STAGE_DIR/opt/arena-ai/package.json"
chmod 755 "$STAGE_DIR/opt/arena-ai/bin/arena-ai"

# Create /usr/bin symlink
ln -sf /opt/arena-ai/bin/arena-ai "$STAGE_DIR/usr/bin/arena-ai"

# Install system-wide icons
for size in 16 24 32 48 64 128 256 512; do
  ICON_DIR="$STAGE_DIR/usr/share/icons/hicolor/${size}x${size}/apps"
  mkdir -p "$ICON_DIR"
  cp "$REPO_DIR/assets/icons/${size}x${size}.png" "$ICON_DIR/${APP_ID}.png"
done
mkdir -p "$STAGE_DIR/usr/share/icons/hicolor/scalable/apps"
cp "$REPO_DIR/assets/icons/arena-ai.svg" "$STAGE_DIR/usr/share/icons/hicolor/scalable/apps/${APP_ID}.svg"
cp "$REPO_DIR/assets/icons/256x256.png" "$STAGE_DIR/usr/share/pixmaps/${APP_ID}.png"

# Generate system .desktop file
sed \
  -e "s|@EXEC_PATH@|/usr/bin/arena-ai|g" \
  -e "s|@ICON_VALUE@|${APP_ID}|g" \
  "$REPO_DIR/desktop/arena-ai.desktop.in" > "$STAGE_DIR/usr/share/applications/${APP_ID}.desktop"
chmod 644 "$STAGE_DIR/usr/share/applications/${APP_ID}.desktop"

INSTALLED_KB="$(du -sk "$STAGE_DIR" | awk '{print $1}')"

cat > "$STAGE_DIR/DEBIAN/control" <<EOF
Package: ${APP_ID}
Version: ${VERSION}
Section: web
Priority: optional
Architecture: all
Installed-Size: ${INSTALLED_KB}
Recommends: google-chrome-stable | chromium | chromium-browser | brave-browser | firefox | firefox-esr
Maintainer: Arena Desktop Contributors <support@arena.ai>
Homepage: https://arena.ai
Description: Dedicated Linux desktop application for Arena.ai
 Launches Arena.ai in a standalone desktop window with persistent login,
 custom desktop & dock icons, keyboard shortcuts, and native OS integration.
EOF

cat > "$STAGE_DIR/DEBIAN/postinst" <<'EOF'
#!/usr/bin/env bash
set -e

if command -v gtk-update-icon-cache >/dev/null 2>&1; then
  gtk-update-icon-cache -f -t /usr/share/icons/hicolor >/dev/null 2>&1 || true
fi
if command -v update-desktop-database >/dev/null 2>&1; then
  update-desktop-database /usr/share/applications >/dev/null 2>&1 || true
fi

# Place Desktop front page icon for the installing user if ~/Desktop exists
TARGET_USER="${SUDO_USER:-}"
if [ -n "$TARGET_USER" ] && [ "$TARGET_USER" != "root" ]; then
  USER_HOME="$(getent passwd "$TARGET_USER" | cut -d: -f6)"
  if [ -n "$USER_HOME" ] && [ -d "$USER_HOME/Desktop" ]; then
    DESKTOP_SHORTCUT="$USER_HOME/Desktop/arena-ai.desktop"
    sed \
      -e "s|^Icon=arena-ai$|Icon=/opt/arena-ai/assets/icons/512x512.png|" \
      /usr/share/applications/arena-ai.desktop > "$DESKTOP_SHORTCUT"
    chown "$TARGET_USER:$TARGET_USER" "$DESKTOP_SHORTCUT"
    chmod 755 "$DESKTOP_SHORTCUT"
  fi
fi
EOF
chmod 755 "$STAGE_DIR/DEBIAN/postinst"

cat > "$STAGE_DIR/DEBIAN/postrm" <<'EOF'
#!/usr/bin/env bash
set -e
if [ "${1:-}" = "remove" ] || [ "${1:-}" = "purge" ]; then
  TARGET_USER="${SUDO_USER:-}"
  if [ -n "$TARGET_USER" ] && [ "$TARGET_USER" != "root" ]; then
    USER_HOME="$(getent passwd "$TARGET_USER" | cut -d: -f6)"
    rm -f "$USER_HOME/Desktop/arena-ai.desktop" 2>/dev/null || true
  fi
fi
EOF
chmod 755 "$STAGE_DIR/DEBIAN/postrm"

DEB_OUT="$OUT_DIR/${APP_ID}_${VERSION}_all.deb"
dpkg-deb --build --root-owner-group "$STAGE_DIR" "$DEB_OUT" >/dev/null
rm -rf "$OUT_DIR/deb-staging"
echo "==> Built Debian package: $DEB_OUT ($(du -h "$DEB_OUT" | awk '{print $1}'))"

if [ "$BUILD_ELECTRON_BUNDLE" -eq 1 ]; then
  echo "==> Building standalone Electron bundle (deb + AppImage)..."
  (cd "$REPO_DIR" && npx electron-builder --linux deb AppImage)
fi

echo "==> Build complete!"
