#!/bin/sh
set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
BIN_SRC="$SCRIPT_DIR/target/release/ani-gui"

echo "Building Linux release binary..."
cargo build --release --manifest-path "$SCRIPT_DIR/Cargo.toml"

mkdir -p "$HOME/.local/bin" "$HOME/.local/share/applications"
install -Dm755 "$BIN_SRC" "$HOME/.local/bin/ani-gui"
sed "s|Exec=ani-gui|Exec=$HOME/.local/bin/ani-gui|" \
    "$SCRIPT_DIR/assets/ani-gui.desktop" > "$HOME/.local/share/applications/ani-gui.desktop"

echo "Installed $HOME/.local/bin/ani-gui and $HOME/.local/share/applications/ani-gui.desktop"
