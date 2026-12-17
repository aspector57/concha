#!/bin/bash
# Builds Concha.app (the double-clickable launcher) on a Mac.
#
#   bash desktop/build_launcher.sh            # makes dist/Concha.app
#   bash desktop/build_launcher.sh ~/Applications   # or put it somewhere else
#
# The app is a small launcher: it runs the Python code in THIS project folder, so do
# not move or delete the project folder (rebuild the app if you do).
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
PROJECT="$(cd "$HERE/.." && pwd)"
OUT="${1:-$PROJECT/dist}"
APP="$OUT/Concha.app"

rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"

# 1. The launcher program
clang -O2 -o "$APP/Contents/MacOS/Concha" "$HERE/launcher/launcher.c"
echo "$PROJECT" > "$APP/Contents/Resources/project_path"

# 2. The icon (macOS wants a set of sizes packed into an .icns file)
ICONSET="$(mktemp -d)/Concha.iconset"
mkdir -p "$ICONSET"
SRC="$PROJECT/assets/app_icon_1024.png"
for size in 16 32 128 256 512; do
  sips -z "$size" "$size" "$SRC" --out "$ICONSET/icon_${size}x${size}.png" >/dev/null
  double=$((size * 2))
  sips -z "$double" "$double" "$SRC" --out "$ICONSET/icon_${size}x${size}@2x.png" >/dev/null
done
iconutil -c icns "$ICONSET" -o "$APP/Contents/Resources/Concha.icns"

# 3. The app's information card
cat > "$APP/Contents/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>Concha</string>
  <key>CFBundleDisplayName</key><string>Concha</string>
  <key>CFBundleIdentifier</key><string>com.concha.dictation</string>
  <key>CFBundleExecutable</key><string>Concha</string>
  <key>CFBundleIconFile</key><string>Concha</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleVersion</key><string>1</string>
  <key>CFBundleShortVersionString</key><string>0.1</string>
  <key>LSUIElement</key><true/>
  <key>NSMicrophoneUsageDescription</key>
  <string>Concha listens to your microphone only while you hold the dictation key.</string>
</dict>
</plist>
PLIST

# 4. Sign it (just "ad hoc", for this Mac only) so macOS remembers its permissions
codesign --force --deep --sign - "$APP"

echo "Built: $APP"
