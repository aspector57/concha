#!/usr/bin/env python3
"""Concha for Mac, milestone 1: hold a key, talk, let go, get clean text.

How to use:
    .venv/bin/python desktop/concha_dictate.py

Hold the hotkey (the Fn / Globe key by default) while you talk. When you let go, Concha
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


def watch_fn_key(on_down, on_up) -> None:
    """Watch the Fn / Globe key. Runs until Ctrl+C.

    On a Mac the Fn key is not a normal key: it only shows up as a "modifier flag"
    on keyboard events, so ordinary key listeners cannot see it. We ask macOS for
    those flag changes directly. (Needs the Input Monitoring permission.)
    """
    import Quartz

    fn_is_down = {"value": False}

    def callback(proxy, event_type, event, refcon):
        if event_type in (
            Quartz.kCGEventTapDisabledByTimeout,
            Quartz.kCGEventTapDisabledByUserInput,
        ):
            Quartz.CGEventTapEnable(tap, True)  # macOS switched us off; switch back on
            return event
        pressed = bool(Quartz.CGEventGetFlags(event) & Quartz.kCGEventFlagMaskSecondaryFn)
        if pressed and not fn_is_down["value"]:
            fn_is_down["value"] = True
            on_down()
        elif not pressed and fn_is_down["value"]:
            fn_is_down["value"] = False
            on_up()
        return event

    tap = Quartz.CGEventTapCreate(
        Quartz.kCGSessionEventTap,
        Quartz.kCGHeadInsertEventTap,
        Quartz.kCGEventTapOptionListenOnly,  # we only watch; we never block or change keys
        Quartz.CGEventMaskBit(Quartz.kCGEventFlagsChanged),
        callback,
        None,
    )
    if tap is None:
        sys.exit(
            "macOS would not let me watch the keyboard.\n"
            "Fix: System Settings > Privacy & Security > Input Monitoring, turn on "
            "Terminal, then quit Terminal completely and run this again.\n"
            "Or use another key for now: --hotkey alt_r"
        )
    source = Quartz.CFMachPortCreateRunLoopSource(None, tap, 0)
    Quartz.CFRunLoopAddSource(
        Quartz.CFRunLoopGetCurrent(), source, Quartz.kCFRunLoopCommonModes
    )
    Quartz.CGEventTapEnable(tap, True)
    # Run in short slices so Ctrl+C is noticed quickly.
    while True:
        Quartz.CFRunLoopRunInMode(Quartz.kCFRunLoopDefaultMode, 0.5, False)


def main() -> None:
    load_dotenv(ROOT / ".env")

    parser = argparse.ArgumentParser(description="Hold a key, talk, get clean text.")
    parser.add_argument(
        "--hotkey",
        default=os.environ.get("CONCHA_HOTKEY", "fn"),
        help="key to hold while talking: fn (default), or alt_r, alt_l, ctrl_r, cmd_r, f13...",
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

    use_fn = args.hotkey == "fn"
    if not use_fn:
        # Imported here so --help works even if the keyboard library has problems.
        from pynput import keyboard

        hotkey = getattr(keyboard.Key, args.hotkey, None)
        if hotkey is None:
            sys.exit(
                f"I don't know a key called '{args.hotkey}'. "
                "Try fn, alt_r, alt_l, ctrl_r, cmd_r, f13..."
            )

    # Load everything once, up front, so each dictation is fast.
    print("Loading the speech model (a few seconds)...")
    backend = core.pick_backend(args.speech_backend, args.whisper_model)
    transcribe = core.load_whisper(args.whisper_model, backend)
    client = core.make_client()
    recorder = Recorder()
    print(f"Ready. Speech engine: {backend} / {args.whisper_model}. Cleanup: {args.cleanup_model}")
    print(f"Hold [{args.hotkey}] and talk. Release to get your text. Ctrl+C to quit.")
    if use_fn:
        print(
            "Tip: set System Settings > Keyboard > 'Press \U0001F310 key to' > Do Nothing, "
            "so tapping Fn doesn't open the emoji picker or Apple dictation."
        )
    print()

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

    def key_down() -> None:
        if not state["recording"] and not state["busy"]:
            state["recording"] = True
            try:
                recorder.start()
            except Exception as e:
                state["recording"] = False
                print(f"Could not start the microphone: {e}\n")
                return
            play("Tink")

    def key_up() -> None:
        if state["recording"]:
            state["recording"] = False
            audio = recorder.stop()
            state["busy"] = True
            play("Pop")
            threading.Thread(target=process, args=(audio,), daemon=True).start()

    try:
        if use_fn:
            watch_fn_key(key_down, key_up)
        else:
            with keyboard.Listener(
                on_press=lambda k: key_down() if k == hotkey else None,
                on_release=lambda k: key_up() if k == hotkey else None,
            ) as listener:
                listener.join()
    except KeyboardInterrupt:
        print("\nBye!")


if __name__ == "__main__":
    main()
