#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIBS_DIR="$ROOT_DIR/app/libs"
TARGET="$LIBS_DIR/sherpa-onnx-2.0.3.aar"
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar"

mkdir -p "$LIBS_DIR"

if [ -f "$TARGET" ]; then
  echo "Already present: $TARGET"
  exit 0
fi

echo "Downloading sherpa-onnx-2.0.3.aar (~51 MB)..."
curl -L --fail -o "$TARGET" "$URL"
echo "Saved to $TARGET"
