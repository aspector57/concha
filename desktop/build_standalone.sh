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
# The scanner needs a very large "depth" and stack to read the big libraries, so we
# start it from a small wrapper that raises both limits.
PYTHONPATH="$PROJECT/core:$PROJECT/desktop" "$PY" - <<'PYEOF'
import runpy, sys, threading, traceback
sys.setrecursionlimit(60000)
threading.stack_size(512 * 1024 * 1024)
sys.argv = ["desktop/setup_app.py", "py2app", "--dist-dir", "dist/standalone",
            "--bdist-base", "build/py2app"]
result = {"code": 0}
def go():
    try:
        runpy.run_path("desktop/setup_app.py", run_name="__main__")
    except SystemExit as e:
        result["code"] = e.code or 0
    except BaseException:
        traceback.print_exc()
        result["code"] = 1
t = threading.Thread(target=go)
t.start()
t.join()
sys.exit(result["code"])
PYEOF

# 3b. py2app leaves out the Apple-chip engine's own support files (its shared library and
# GPU code). They must sit in a "lib" folder next to mlx's core.so.
MLX_SRC="$("$PY" -c 'import mlx, os; print(list(mlx.__path__)[0])')"
MLX_DST="dist/standalone/Concha.app/Contents/Resources/lib/python3.13/lib-dynload/mlx"
if [ -d "$MLX_SRC/lib" ] && [ -d "$MLX_DST" ]; then
  rm -rf "$MLX_DST/lib"
  cp -R "$MLX_SRC/lib" "$MLX_DST/lib"
  rm -rf "$MLX_DST/lib/cmake"
  # ...and a few small helper files that mlx's core.so imports by name. These must go
  # inside the zip file where py2app keeps the rest of mlx's Python code.
  "$PY" - "$MLX_SRC" "dist/standalone/Concha.app/Contents/Resources/lib/python313.zip" <<'ZEOF'
import os, sys, zipfile
src, zpath = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(zpath, "a") as z:
    have = set(z.namelist())
    for name in sorted(os.listdir(src)):
        # every top-level helper file, except ones py2app already packed or does not need
        if name.endswith(".py") and name not in ("__init__.py", "__main__.py", "utils.py"):
            if "mlx/" + name not in have:
                z.write(os.path.join(src, name), "mlx/" + name)
ZEOF
fi

# 4. sign it for this Mac only
codesign --force --deep --sign - dist/standalone/Concha.app
du -sh dist/standalone/Concha.app
echo "Built: $PROJECT/dist/standalone/Concha.app"
