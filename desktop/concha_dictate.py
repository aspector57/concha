#!/usr/bin/env python3
"""Concha for Mac: hold a key, talk, let go, get clean text typed where your cursor is.

This file holds the dictation "engine" (recording, speech-to-text, cleanup, typing)
and a plain Terminal version of the app:

    .venv/bin/python desktop/concha_dictate.py

The menu-bar version (concha_menubar.py) reuses the same engine.

Sounds so you know what is happening (no need to watch the screen):
    Tink  = started listening      Pop   = stopped listening, working on it
    Glass = done, text has been typed
"""

import argparse
import os
import re
import subprocess
import sys
import threading
import time
from pathlib import Path

import numpy as np
from dotenv import load_dotenv

# Two ways to run: from the project folder, or from inside a packaged Concha.app.
FROZEN = getattr(sys, "frozen", False)
if FROZEN:
    ROOT = Path(os.environ.get("RESOURCEPATH", "."))  # the app's Resources folder
else:
    ROOT = Path(__file__).resolve().parent.parent
SUPPORT_DIR = Path.home() / "Library" / "Application Support" / "Concha"


def env_file() -> Path:
    """Where the settings file (.env, holding the API key) lives."""
    return SUPPORT_DIR / ".env" if FROZEN else ROOT / ".env"
sys.path.insert(0, str(ROOT / "core"))  # reuse the speech + cleanup code
import concha_clean as core  # noqa: E402
import concha_settings as cs  # noqa: E402

SAMPLE_RATE = 16000  # Whisper wants 16,000 samples per second, mono
MIN_SECONDS = 0.4  # ignore accidental taps shorter than this
MAX_SECONDS = 120  # safety limit for one recording


# ---------------------------------------------------------------- small helpers


def play(sound: str) -> None:
    """Play a built-in Mac sound without waiting for it to finish."""
    subprocess.Popen(
        ["afplay", f"/System/Library/Sounds/{sound}.aiff"],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )


def front_app_bundle_id():
    """The internal name (bundle id) of the app you are typing in, or None. Only the name,
    never what is on screen."""
    try:
        from AppKit import NSWorkspace
        app = NSWorkspace.sharedWorkspace().frontmostApplication()
        return str(app.bundleIdentifier()) if app else None
    except Exception:
        return None


def front_window_title():
    """The title of the front window of the front app, or None. Needs the Accessibility
    permission (the one Concha already needs for typing). Used only to spot webmail in a
    browser; the title is matched on this Mac and never sent anywhere."""
    try:
        from AppKit import NSWorkspace
        from ApplicationServices import (
            AXUIElementCopyAttributeValue,
            AXUIElementCreateApplication,
            kAXFocusedWindowAttribute,
            kAXTitleAttribute,
        )
        app = NSWorkspace.sharedWorkspace().frontmostApplication()
        if app is None:
            return None
        element = AXUIElementCreateApplication(app.processIdentifier())
        err, window = AXUIElementCopyAttributeValue(element, kAXFocusedWindowAttribute, None)
        if err != 0 or window is None:
            return None
        err, title = AXUIElementCopyAttributeValue(window, kAXTitleAttribute, None)
        return str(title) if err == 0 and title else None
    except Exception:
        return None


def copy_to_clipboard(text: str) -> None:
    subprocess.run(["pbcopy"], input=text.encode("utf-8"), check=True)


def accessibility_allowed() -> bool:
    """Can this app press keys for us? macOS asks the user the first time we check."""
    from ApplicationServices import (
        AXIsProcessTrustedWithOptions,
        kAXTrustedCheckOptionPrompt,
    )

    return bool(AXIsProcessTrustedWithOptions({kAXTrustedCheckOptionPrompt: True}))


def type_text(text: str) -> None:
    """Put `text` where the cursor is by pasting it (Cmd+V), then restore the clipboard.

    Pasting is the most reliable way to insert text into any app. We remember
    whatever was on the clipboard (text, images, files...) and put it back after.
    """
    import Quartz
    from AppKit import NSPasteboard, NSPasteboardItem

    board = NSPasteboard.generalPasteboard()

    # 1. Remember what was on the clipboard.
    saved = []
    for item in board.pasteboardItems() or []:
        parts = {}
        for kind in item.types():
            data = item.dataForType_(kind)
            if data is not None:
                parts[kind] = data
        saved.append(parts)

    # 2. Put our text on the clipboard and press Cmd+V.
    board.clearContents()
    board.setString_forType_(text, "public.utf8-plain-text")
    V_KEY = 9  # the physical "V" key on a standard US keyboard
    for key_down in (True, False):
        event = Quartz.CGEventCreateKeyboardEvent(None, V_KEY, key_down)
        Quartz.CGEventSetFlags(event, Quartz.kCGEventFlagMaskCommand)
        Quartz.CGEventPost(Quartz.kCGHIDEventTap, event)

    # 3. Give the app a moment to read the clipboard, then put the old contents back.
    time.sleep(0.3)
    board.clearContents()
    restored = []
    for parts in saved:
        item = NSPasteboardItem.alloc().init()
        for kind, data in parts.items():
            item.setData_forType_(data, kind)
        restored.append(item)
    if restored:
        board.writeObjects_(restored)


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


# ------------------------------------------------------------------ the hotkey


def install_fn_watcher(on_down, on_up):
    """Start watching the Fn / Globe key. Returns handles that must be kept alive.

    On a Mac the Fn key is not a normal key: it only shows up as a "modifier flag"
    on keyboard events, so ordinary key listeners cannot see it. We ask macOS for
    those flag changes directly. (Needs the Input Monitoring permission.)
    This only registers the watcher; the caller must keep a macOS run loop going
    (the menu-bar app does that by itself; the Terminal version loops below).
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
    return tap, source


def start_hotkey(name: str, on_down, on_up):
    """Start listening for the hotkey. Returns (handle, is_fn)."""
    if name == "fn":
        return install_fn_watcher(on_down, on_up), True

    from pynput import keyboard

    wanted = getattr(keyboard.Key, name, None)
    if wanted is None:
        sys.exit(
            f"I don't know a key called '{name}'. "
            "Try fn, alt_r, alt_l, ctrl_r, cmd_r, f13..."
        )
    listener = keyboard.Listener(
        on_press=lambda k: on_down() if k == wanted else None,
        on_release=lambda k: on_up() if k == wanted else None,
    )
    listener.start()
    return listener, False


# ------------------------------------------- guards against "words from nothing"
# Whisper sometimes invents text ("Thank you.", "you") when it is handed silence or
# faint background noise, and a word list can make it repeat the list. These checks run
# so that nothing gets typed unless real speech was really there.

LOUD_WINDOW = 0.012      # a 50 ms slice this loud (RMS) counts as "someone is talking"
MIN_LOUD_WINDOWS = 4     # speech needs at least ~0.2 s of such slices
QUIET_PEAK = 0.05        # below this loudest-slice level, phantom phrases are dropped
PHANTOMS = {
    "you", "thank you", "thanks", "thanks for watching", "thank you for watching",
    "bye", "bye bye", "okay", "ok", "so", "uh", "um", "hmm", "mm", "the",
}


def slice_loudness(audio: np.ndarray) -> np.ndarray:
    """Loudness (RMS) of each 50 ms slice of the recording."""
    win = SAMPLE_RATE // 20
    n = len(audio) // win
    if n == 0:
        return np.zeros(1)
    return np.sqrt((audio[: n * win].astype(np.float64).reshape(n, win) ** 2).mean(axis=1))


def has_speech(audio: np.ndarray) -> bool:
    """False for silence and faint hiss: no need to even ask Whisper."""
    return int((slice_loudness(audio) > LOUD_WINDOW).sum()) >= MIN_LOUD_WINDOWS


def _plain_words(text: str) -> list:
    import re

    return re.findall(r"[a-z0-9']+", text.lower())


def looks_invented(raw: str, vocabulary, audio: np.ndarray) -> bool:
    """True if the transcript is probably something Whisper made up."""
    # 0. Only a marker like [BLANK_AUDIO] or (silence): not words anyone said.
    if not re.sub(r"\[[^\]]*\]?|\([^)]*\)?", "", raw).strip(" .,!?;:\"'"):
        return True
    words = _plain_words(raw)
    if not words:
        return True
    # 1. It only repeats the user's own word list (what an echoed hint looks like).
    listed = set(_plain_words(" ".join(vocabulary or [])) + ["vocabulary"])
    if all(w in listed for w in words):
        return True
    # 2. A stock phantom phrase, and the recording was quiet anyway.
    if " ".join(words) in PHANTOMS and slice_loudness(audio).max() < QUIET_PEAK:
        return True
    return False


# ------------------------------------------------------------------ the engine


class Dictation:
    """Everything that happens between pressing the key and the text appearing.

    `on_state(state)` is called when things change. States: "loading", "idle",
    "recording", "working". `log(text)` is for messages (printed in Terminal).
    """

    def __init__(self, whisper_model, speech_backend, cleanup_model, autotype,
                 on_state=None, log=print):
        self.whisper_model = whisper_model
        self.speech_backend = speech_backend
        self.cleanup_model = cleanup_model
        self.autotype = autotype
        self.on_state = on_state or (lambda state: None)
        self.log = log
        self.ready = False
        self.recording = False
        self.busy = False
        self.last_text = ""
        self.backend = None
        self.language = None  # set by apply_settings()
        self.vocabulary = []
        self.corrections = []
        self.email_mode = True
        self.tighten = False
        self.drop_period = True
        self.period_off = []
        self.front_app = None  # noted when you press the key, so it is the app you are in
        self.front_title = None  # the window title, only noted for browsers (to spot webmail)
        self.teaching = False

    def load(self) -> None:
        """Load the speech model and connect to Claude. Slow, so done once."""
        self.on_state("loading")
        self.backend = core.pick_backend(self.speech_backend, self.whisper_model)
        self.transcribe = core.load_whisper(self.whisper_model, self.backend)
        self._push_speech_settings()
        self.client = core.make_client()
        self.recorder = Recorder()
        self.ready = True
        self.on_state("idle")

    def apply_settings(self, settings: dict) -> None:
        """Use the user's settings (word list, language). Safe to call any time."""
        self.language = cs.whisper_language(settings)
        self.vocabulary = cs.all_spellings(settings)
        self.corrections = list(settings.get("corrections", []))
        self.email_mode = bool(settings.get("email_mode", True))
        self.tighten = bool(settings.get("tighten", False))
        self.drop_period = bool(settings.get("drop_period", True))
        self.period_off = list(settings.get("period_off", []))
        self.hint = cs.whisper_hint(self.vocabulary)
        if self.ready:
            self._push_speech_settings()

    def _push_speech_settings(self) -> None:
        if hasattr(self, "transcribe"):
            self.transcribe.language = self.language
            self.transcribe.hint = getattr(self, "hint", None)

    # -- "teach Concha a word": record one word from the settings window ----------
    def teach_start(self):
        """Start listening. Returns None if it started, or a message saying why not."""
        if not self.ready:
            return "Concha is still loading the speech model. Try again in a moment."
        if self.recording or self.busy:
            return "Concha is busy right now. Try again in a moment."
        try:
            self.recorder.start()
        except Exception as e:
            return f"Could not start the microphone: {e}"
        self.busy = True  # so the Fn key is ignored while teaching
        play("Tink")
        return None

    def teach_stop(self, callback) -> None:
        """Stop listening and work out what was said. `callback(text)` is called from a
        background thread with the text ("" if nothing was heard)."""
        audio = self.recorder.stop()
        play("Pop")

        def work():
            text = ""
            try:
                if has_speech(audio):
                    heard = self.transcribe(audio)
                    if heard and not looks_invented(heard, self.vocabulary, audio):
                        text = heard.strip(" .,!?;:\"'")
            except Exception as e:
                self.log(f"Something went wrong while teaching a word: {e}")
            finally:
                self.busy = False
            callback(text)

        threading.Thread(target=work, daemon=True).start()

    def key_down(self) -> None:
        if not self.ready or self.recording or self.busy:
            return
        self.recording = True
        self.front_app = front_app_bundle_id()
        self.front_title = (
            front_window_title()
            if (self.email_mode or self.drop_period) and cs.is_browser(self.front_app) else None)
        try:
            self.recorder.start()
        except Exception as e:
            self.recording = False
            self.log(f"Could not start the microphone: {e}\n")
            return
        play("Tink")
        self.on_state("recording")

    def key_up(self) -> None:
        if not self.recording:
            return
        self.recording = False
        audio = self.recorder.stop()
        self.busy = True
        play("Pop")
        self.on_state("working")
        threading.Thread(target=self._process, args=(audio,), daemon=True).start()

    def _process(self, audio: np.ndarray) -> None:
        """Runs in the background after you let go of the key."""
        try:
            seconds = len(audio) / SAMPLE_RATE
            if seconds < MIN_SECONDS:
                self.log("(too short, ignored)")
                return
            if not has_speech(audio):
                self.log("(no speech heard)")  # silence or hiss: never sent to Whisper
                return
            start = time.perf_counter()
            raw = self.transcribe(audio)
            t_stt = time.perf_counter() - start
            if not raw or looks_invented(raw, self.vocabulary, audio):
                self.log("(no speech heard)")
                return
            mid = time.perf_counter()
            email_app = None
            if self.email_mode:
                email_app = (cs.email_app_name(self.front_app)
                             or (cs.webmail_name(self.front_title) if self.front_title else None))
            cleaned = core.clean(self.client, raw, self.cleanup_model, self.vocabulary,
                                 email_app=email_app, tighten=self.tighten)
            t_clean = time.perf_counter() - mid
            cleaned = cs.apply_corrections(cleaned, self.corrections)
            if self.drop_period:  # texting apps: no period at the very end of a message
                texting = cs.texting_app_id(self.front_app, self.front_title)
                if (texting and texting not in self.period_off
                        and not core.said_period_at_end(raw)):  # said "period": keep it
                    cleaned = core.drop_final_period(cleaned)
            self.last_text = cleaned
            if self.autotype:
                type_text(cleaned)
            else:
                copy_to_clipboard(cleaned)
            play("Glass")
            self.log(f"RAW:     {raw}")
            self.log(f"CLEANED: {cleaned}")
            self.log(
                f"         ({seconds:.0f}s of speech -> speech-to-text {t_stt:.1f}s "
                f"+ cleanup {t_clean:.1f}s = {t_stt + t_clean:.1f}s)\n"
            )
        except SystemExit as e:  # core.clean() reports problems this way
            self.log(f"Problem: {e}\n")
        except Exception as e:
            self.log(f"Something went wrong: {e}\n")
        finally:
            self.busy = False
            self.on_state("idle")


def add_common_args(parser: argparse.ArgumentParser) -> None:
    parser.add_argument(
        "--hotkey",
        default=os.environ.get("CONCHA_HOTKEY", "fn"),
        help="key to hold while talking: fn (default), or alt_r, alt_l, ctrl_r, cmd_r, f13...",
    )
    parser.add_argument("--whisper-model", default=os.environ.get("CONCHA_WHISPER_MODEL", "small"))
    parser.add_argument(
        "--speech-backend",
        choices=["auto", "mlx", "faster-whisper"],
        default=os.environ.get("CONCHA_SPEECH_BACKEND", "auto"),
    )
    parser.add_argument(
        "--cleanup-model", default=os.environ.get("CONCHA_CLEANUP_MODEL", "claude-haiku-5-5")
    )
    parser.add_argument(
        "--no-autotype",
        action="store_true",
        default=os.environ.get("CONCHA_AUTOTYPE", "1") == "0",
        help="only copy the text to the clipboard; do not paste it for me",
    )


# ------------------------------------------------------------ Terminal version


def main() -> None:
    load_dotenv(env_file())
    parser = argparse.ArgumentParser(description="Hold a key, talk, get clean text.")
    add_common_args(parser)
    args = parser.parse_args()

    autotype = not args.no_autotype
    if autotype and not accessibility_allowed():
        print(
            "Auto-typing needs the Accessibility permission. A macOS window may have "
            "just appeared: turn on Terminal (the app you started me from) in\nSystem Settings > Privacy & Security > "
            "Accessibility, then quit Terminal (Cmd+Q) and run me again.\n"
            "Until then I will only copy to the clipboard.\n"
        )
        autotype = False

    app = Dictation(args.whisper_model, args.speech_backend, args.cleanup_model, autotype)
    import concha_settings as cs

    app.apply_settings(cs.load_settings(SUPPORT_DIR / "settings.json"))
    print("Loading the speech model (a few seconds)...")
    app.load()
    print(f"Ready. Speech engine: {app.backend} / {args.whisper_model}. Cleanup: {args.cleanup_model}")
    print(f"Hold [{args.hotkey}] and talk. Release to get your text. Ctrl+C to quit.")
    if args.hotkey == "fn":
        print(
            "Tip: set System Settings > Keyboard > 'Press \U0001F310 key to' > Do Nothing, "
            "so tapping Fn doesn't open the emoji picker or Apple dictation."
        )
    print("Mode:", "types the text where your cursor is" if autotype else "copies to clipboard only")
    print()

    handle, is_fn = start_hotkey(args.hotkey, app.key_down, app.key_up)
    try:
        if is_fn:
            import Quartz

            # Run in short slices so Ctrl+C is noticed quickly.
            while True:
                Quartz.CFRunLoopRunInMode(Quartz.kCFRunLoopDefaultMode, 0.5, False)
        else:
            handle.join()
    except KeyboardInterrupt:
        print("\nBye!")


if __name__ == "__main__":
    main()
