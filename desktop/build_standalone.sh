#!/bin/bash
# Builds a self-contained Concha.app (option B): Python and all libraries inside the app.
#
#   bash desktop/build_standalone.sh        # makes dist/standalone/Concha.app
#
# Experimental. Built on an Apple-chip Mac, it only runs on Apple-chip Macs.
# Your API key goes in ~/Library/Application Support/Concha/.env (the app helps you).
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
PROJECT="$(cd "$HERE/.." && pwd)"
cd "$PROJECT"
PY="$PROJECT/.venv/bin/python"

# 1. the build tool (installed into this project's own environment only)
"$HOME/.local/bin/uv" pip install --python "$PY" py2app

# 2. the icon
mkdir -p build
ICONSET="$(mktemp -d)/Concha.iconset"
mkdir -p "$ICONSET"
for size in 16 32 128 256 512; do
  sips -z "$size" "$size" assets/app_icon_1024.png --out "$ICONSET/icon_${size}x${size}.png" >/dev/null
  double=$((size * 2))
  sips -z "$double" "$double" assets/app_icon_1024.png --out "$ICONSET/icon_${size}x${size}@2x.png" >/dev/null
done
iconutil -c icns "$ICONSET" -o build/Concha.icns

# 3. build (PYTHONPATH lets the builder find our own modules)
rm -rf build/py2app dist/standalone
PYTHONPATH="$PROJECT/core:$PROJECT/desktop" "$PY" desktop/setup_app.py py2app \
  --dist-dir dist/standalone --bdist-base build/py2app

# 4. sign it for this Mac only
codesign --force --deep --sign - dist/standalone/Concha.app
du -sh dist/standalone/Concha.app
echo "Built: $PROJECT/dist/standalone/Concha.app"
