#!/bin/sh
set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
ROOT_DIR="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"

echo "Building Windows release binary (x86_64-pc-windows-gnu)..."
cargo build --release --target x86_64-pc-windows-gnu --manifest-path "$ROOT_DIR/Cargo.toml"

mkdir -p "$SCRIPT_DIR/bundle"
cp "$ROOT_DIR/target/x86_64-pc-windows-gnu/release/e-ma.exe" "$SCRIPT_DIR/bundle/e-ma.exe"

echo "Packaging NSIS installer..."
makensis "$SCRIPT_DIR/e-ma.nsi"
echo "Done: $SCRIPT_DIR/E-MA-Setup-2.2.0.exe"
