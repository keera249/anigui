#!/bin/sh
set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
ROOT_DIR="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"
VERSION="2.1.0"
ARCH="amd64"
PKG_DIR="$SCRIPT_DIR/pkg"
OUT_DEB="$SCRIPT_DIR/ani-gui_${VERSION}_${ARCH}.deb"

echo "Building Linux release binary..."
cargo build --release --manifest-path "$ROOT_DIR/Cargo.toml"

rm -rf "$PKG_DIR"
mkdir -p \
    "$PKG_DIR/DEBIAN" \
    "$PKG_DIR/usr/bin" \
    "$PKG_DIR/usr/share/applications" \
    "$PKG_DIR/usr/share/icons/hicolor/256x256/apps"

install -Dm755 "$ROOT_DIR/target/release/ani-gui" "$PKG_DIR/usr/bin/ani-gui"

ICON_NAME="multimedia-video-player"
if [ -f "$ROOT_DIR/assets/ema_logo.png" ] && python3 -c "from PIL import Image; Image.open('$ROOT_DIR/assets/ema_logo.png').resize((256, 256)).save('$PKG_DIR/usr/share/icons/hicolor/256x256/apps/ani-gui.png')" 2>/dev/null; then
    chmod 644 "$PKG_DIR/usr/share/icons/hicolor/256x256/apps/ani-gui.png"
    ICON_NAME="ani-gui"
elif python3 -c "from PIL import Image; Image.open('$ROOT_DIR/assets/ani-gui.ico').save('$PKG_DIR/usr/share/icons/hicolor/256x256/apps/ani-gui.png')" 2>/dev/null; then
    chmod 644 "$PKG_DIR/usr/share/icons/hicolor/256x256/apps/ani-gui.png"
    ICON_NAME="ani-gui"
else
    rmdir -p "$PKG_DIR/usr/share/icons/hicolor/256x256/apps" 2>/dev/null || true
fi

for THEME_ID in crimson cyan purple gold emerald; do
    SRC_PNG="$ROOT_DIR/assets/ema_logo_${THEME_ID}.png"
    DST_PNG="$PKG_DIR/usr/share/icons/hicolor/256x256/apps/ani-gui-${THEME_ID}.png"
    if [ -f "$SRC_PNG" ] && python3 -c "from PIL import Image; Image.open('$SRC_PNG').resize((256, 256)).save('$DST_PNG')" 2>/dev/null; then
        chmod 644 "$DST_PNG"
    fi
done

sed -e "s|Exec=ani-gui|Exec=/usr/bin/ani-gui|" \
    -e "s|Icon=multimedia-video-player|Icon=${ICON_NAME}|" \
    "$ROOT_DIR/assets/ani-gui.desktop" > "$PKG_DIR/usr/share/applications/ani-gui.desktop"
chmod 644 "$PKG_DIR/usr/share/applications/ani-gui.desktop"

INSTALLED_KB="$(du -sk "$PKG_DIR/usr" | cut -f1)"
cat > "$PKG_DIR/DEBIAN/control" <<EOF
Package: ani-gui
Version: ${VERSION}
Section: video
Priority: optional
Architecture: ${ARCH}
Installed-Size: ${INSTALLED_KB}
Maintainer: Keera <keera249@users.noreply.github.com>
Depends: libc6, mpv, ffmpeg
Recommends: yt-dlp
Description: Native Desktop Anime Streamer & Downloader
 Desktop GUI for Miruro streaming, offline episode downloads with
 pause/resume telemetry, Watch Order & Related browser, cross-device
 cloud profile sync, and built-in Arabic subtitle search & auto-sync.
EOF

find "$PKG_DIR" -type d -exec chmod 755 {} +
chmod 644 "$PKG_DIR/DEBIAN/control"
dpkg-deb --build --root-owner-group "$PKG_DIR" "$OUT_DEB"
rm -rf "$PKG_DIR"
echo "Done: $OUT_DEB"
