#!/usr/bin/env python3
"""Concha for Mac, milestone 1: hold a key, talk, let go, get clean text.

How to use:
    .venv/bin/python desktop/concha_dictate.py

Hold the hotkey (Right Option by default) while you talk. When you let go, Concha
turns your speech into text, cleans it up, copies it to the clipboard, and prints it.
Paste it anywhere with Cmd+V. Press Ctrl+C in this window to quit.

Sounds so you know what is happening (no need to watch the screen):
    Tink  = started listening      Pop   = stopped listening, working on it
    Glass = done, text is on the clipboard
"""

import argparse
import os
import subprocess
import sys
import threading
import time
from pathlib import Path

import numpy as np
from dotenv import load_dotenv

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "core"))  # reuse the speech + cleanup code
import concha_clean as core  # noqa: E402

SAMPLE_RATE = 16000  # Whisper wants 16,000 samples per second, mono
MIN_SECONDS = 0.4  # ignore accidental taps shorter than this
MAX_SECONDS = 120  # safety limit for one recording


def play(sound: str) -> None:
    """Play a built-in Mac sound without waiting for it to finish."""
    subprocess.Popen(
        ["afplay", f"/System/Library/Sounds/{sound}.aiff"],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )


def copy_to_clipboard(text: str) -> None:
    subprocess.run(["pbcopy"], input=text.encode("utf-8"), check=True)


class Recorder:
    """Records from the microphone while you hold the key."""

    def __init__(self) -> None:
        import sounddevice as sd

        self._sd = sd
        self._chunks: list[np.ndarray] = []
        self._frames = 0
        self._stream = None

    def start(self) -> None:
        self._chunks = []
        self._frames = 0
        self._stream = self._sd.InputStream(
            samplerate=SAMPLE_RATE, channels=1, dtype="float32", callback=self._on_audio
        )
        self._stream.start()

    def _on_audio(self, indata, frames, time_info, status) -> None:
        if self._frames < MAX_SECONDS * SAMPLE_RATE:
            self._chunks.append(indata.copy())
            self._frames += frames

    def stop(self) -> np.ndarray:
        self._stream.stop()
        self._stream.close()
        self._stream = None
        if not self._chunks:
            return np.zeros(0, dtype=np.float32)
        return np.concatenate(self._chunks)[:, 0]


def main() -> None:
    load_dotenv(ROOT / ".env")

    parser = argparse.ArgumentParser(description="Hold a key, talk, get clean text.")
    parser.add_argument(
        "--hotkey",
        default=os.environ.get("CONCHA_HOTKEY", "alt_r"),
        help="key to hold while talking (default: alt_r = Right Option)",
    )
    parser.add_argument(
        "--whisper-model",
        default=os.environ.get("CONCHA_WHISPER_MODEL", "small"),
    )
    parser.add_argument(
        "--speech-backend",
        choices=["auto", "mlx", "faster-whisper"],
        default=os.environ.get("CONCHA_SPEECH_BACKEND", "auto"),
    )
    parser.add_argument(
        "--cleanup-model",
        default=os.environ.get("CONCHA_CLEANUP_MODEL", "claude-haiku-5-5"),
    )
    args = parser.parse_args()

    # Imported here so --help works even if the keyboard library has problems.
    from pynput import keyboard

    hotkey = getattr(keyboard.Key, args.hotkey, None)
    if hotkey is None:
        sys.exit(f"I don't know a key called '{args.hotkey}'. Try alt_r, alt_l, ctrl_r, cmd_r, f13...")

    # Load everything once, up front, so each dictation is fast.
    print("Loading the speech model (a few seconds)...")
    backend = core.pick_backend(args.speech_backend, args.whisper_model)
    transcribe = core.load_whisper(args.whisper_model, backend)
    client = core.make_client()
    recorder = Recorder()
    print(f"Ready. Speech engine: {backend} / {args.whisper_model}. Cleanup: {args.cleanup_model}")
    print(f"Hold [{args.hotkey}] and talk. Release to get your text. Ctrl+C to quit.\n")

    state = {"recording": False, "busy": False}

    def process(audio: np.ndarray) -> None:
        """Runs in the background after you let go of the key."""
        try:
            seconds = len(audio) / SAMPLE_RATE
            if seconds < MIN_SECONDS:
                print("(too short, ignored)")
                return
            start = time.perf_counter()
            raw = transcribe(audio)
            t_stt = time.perf_counter() - start
            if not raw:
                print("(no speech heard)")
                return
            mid = time.perf_counter()
            cleaned = core.clean(client, raw, args.cleanup_model)
            t_clean = time.perf_counter() - mid
            copy_to_clipboard(cleaned)
            play("Glass")
            print(f"RAW:     {raw}")
            print(f"CLEANED: {cleaned}")
            print(
                f"         ({seconds:.0f}s of speech -> speech-to-text {t_stt:.1f}s "
                f"+ cleanup {t_clean:.1f}s = {t_stt + t_clean:.1f}s; copied to clipboard)\n"
            )
        except SystemExit as e:  # core.clean() reports problems this way
            print(f"Problem: {e}\n")
        except Exception as e:
            print(f"Something went wrong: {e}\n")
        finally:
            state["busy"] = False

    def on_press(key) -> None:
        if key == hotkey and not state["recording"] and not state["busy"]:
            state["recording"] = True
            try:
                recorder.start()
            except Exception as e:
                state["recording"] = False
                print(f"Could not start the microphone: {e}\n")
                return
            play("Tink")

    def on_release(key) -> None:
        if key == hotkey and state["recording"]:
            state["recording"] = False
            audio = recorder.stop()
            state["busy"] = True
            play("Pop")
            threading.Thread(target=process, args=(audio,), daemon=True).start()

    with keyboard.Listener(on_press=on_press, on_release=on_release) as listener:
        try:
            listener.join()
        except KeyboardInterrupt:
            print("\nBye!")


if __name__ == "__main__":
    main()
