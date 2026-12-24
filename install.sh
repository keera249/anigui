#!/bin/sh
set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
BIN_SRC="$SCRIPT_DIR/target/release/e-ma"

echo "Building Linux release binary..."
cargo build --release --manifest-path "$SCRIPT_DIR/Cargo.toml"

mkdir -p "$HOME/.local/bin" "$HOME/.local/share/applications" "$HOME/.local/share/e-ma/icons"
install -Dm755 "$BIN_SRC" "$HOME/.local/bin/e-ma"
ICON_PATH="$HOME/.local/share/e-ma/icons/e-ma-obsidian.png"
install -Dm644 "$SCRIPT_DIR/assets/ema_logo_obsidian.png" "$ICON_PATH"
sed -e "s|Exec=e-ma|Exec=$HOME/.local/bin/e-ma|" \
    -e "s|Icon=multimedia-video-player|Icon=$ICON_PATH|" \
    "$SCRIPT_DIR/assets/e-ma.desktop" > "$HOME/.local/share/applications/e-ma.desktop"
rm -f "$HOME/.local/share/applications/ani-gui.desktop"

echo "Installed $HOME/.local/bin/e-ma and $HOME/.local/share/applications/e-ma.desktop"
