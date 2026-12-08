#!/bin/sh
set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
BIN_SRC="$SCRIPT_DIR/target/release/ani-gui"

echo "Building Linux release binary..."
cargo build --release --manifest-path "$SCRIPT_DIR/Cargo.toml"

mkdir -p "$HOME/.local/bin" "$HOME/.local/share/applications" "$HOME/.local/share/ani-gui/icons"
install -Dm755 "$BIN_SRC" "$HOME/.local/bin/ani-gui"
ICON_PATH="$HOME/.local/share/ani-gui/icons/ani-gui-crimson.png"
install -Dm644 "$SCRIPT_DIR/assets/ema_logo_crimson.png" "$ICON_PATH"
sed -e "s|Exec=ani-gui|Exec=$HOME/.local/bin/ani-gui|" \
    -e "s|Icon=multimedia-video-player|Icon=$ICON_PATH|" \
    "$SCRIPT_DIR/assets/ani-gui.desktop" > "$HOME/.local/share/applications/ani-gui.desktop"

echo "Installed $HOME/.local/bin/ani-gui and $HOME/.local/share/applications/ani-gui.desktop"
