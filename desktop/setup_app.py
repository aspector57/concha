"""Recipe for the self-contained Concha.app (milestone 4, option B), built with py2app.

Do not run this directly; use:  bash desktop/build_standalone.sh
"""
import os
import sys

from setuptools import setup

# The microphone library (PortAudio) must sit in the app's Frameworks folder: macOS cannot
# load a library from inside the zip file that py2app packs Python code into.
import _sounddevice_data
PORTAUDIO = os.path.join(
    list(_sounddevice_data.__path__)[0], "portaudio-binaries", "libportaudio.dylib")
assert os.path.exists(PORTAUDIO), PORTAUDIO

ASSETS = [
    "assets/menubar_idle.png",
    "assets/menubar_idle_1x.png",
    "assets/menubar_recording.png",
    "assets/menubar_recording_1x.png",
    "assets/logo.png",
]

OPTIONS = {
    "argv_emulation": False,
    "iconfile": "build/Concha.icns",
    "frameworks": [PORTAUDIO],
    # mlx is a "namespace" package, so its parts are listed one by one.
    "includes": ["concha_clean", "concha_dictate", "mlx", "mlx.core", "mlx.nn", "mlx.utils",
                 "mlx._reprlib_fix", "mlx.extension", "mlx.optimizers"],
    # Whole packages whose data files (speech tables, GPU code...) must come along.
    "packages": [
        "mlx_whisper", "faster_whisper", "ctranslate2", "onnxruntime",
        "anthropic", "httpx2", "pydantic", "numpy", "sounddevice", "rumps", "pynput",
        "dotenv", "huggingface_hub", "tiktoken", "av", "tqdm",
    ],
    # Big things we do not use at runtime. (scipy IS needed by mlx_whisper.)
    "excludes": ["torch", "tkinter", "matplotlib", "IPython", "pytest"],
    "plist": {
        "CFBundleName": "Concha",
        "CFBundleDisplayName": "Concha",
        "CFBundleIdentifier": "com.concha.dictation.standalone",
        "CFBundleShortVersionString": "0.1",
        "LSUIElement": True,
        "NSMicrophoneUsageDescription":
            "Concha listens to your microphone only while you hold the dictation key.",
    },
}

setup(
    app=["desktop/concha_menubar.py"],
    data_files=[("assets", ASSETS), ("", [".env.example"])],
    options={"py2app": OPTIONS},
    setup_requires=["py2app"],
)
