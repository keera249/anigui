#!/bin/sh
set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
ROOT_DIR="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"

echo "Building Windows release binary (x86_64-pc-windows-gnu)..."
cargo build --release --target x86_64-pc-windows-gnu --manifest-path "$ROOT_DIR/Cargo.toml"

mkdir -p "$SCRIPT_DIR/bundle"
cp "$ROOT_DIR/target/x86_64-pc-windows-gnu/release/ani-gui.exe" "$SCRIPT_DIR/bundle/ani-gui.exe"

echo "Packaging NSIS installer..."
makensis "$SCRIPT_DIR/ani-gui.nsi"
echo "Done: $SCRIPT_DIR/Ani-GUI-Setup-5.2.0.exe"
