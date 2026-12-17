#!/usr/bin/env python3
"""Concha for Mac, menu-bar version.

    .venv/bin/python desktop/concha_menubar.py

Puts the Concha ear-and-microphone icon in your menu bar (top right of the screen).
Hold the hotkey (Fn by default) and talk; the icon turns red while it listens, and the
cleaned text is typed where your cursor is. Use the icon's menu to turn auto-typing
on/off, copy the last dictation, or quit.

For now, keep the Terminal window you started it from open (you can minimize it).
"""

import argparse
import sys
import threading
from pathlib import Path

import rumps
from AppKit import NSApplication, NSApplicationActivationPolicyAccessory
from dotenv import load_dotenv
from PyObjCTools import AppHelper

import concha_dictate as d  # same folder
import concha_settings as cs
import concha_settings_window as settings_window

SETTINGS_FILE = d.SUPPORT_DIR / "settings.json"

ASSETS = d.ROOT / "assets"
ICON_IDLE = str(ASSETS / "menubar_idle.png")  # black "template" icon: macOS recolors it
ICON_RECORDING = str(ASSETS / "menubar_recording.png")  # red

STATUS_TEXT = {
    "loading": "Loading the speech model...",
    "idle": "Ready: hold {key} and talk",
    "recording": "Listening...",
    "working": "Working...",
}


class ConchaApp(rumps.App):
    def __init__(self, args: argparse.Namespace) -> None:
        super().__init__("Concha", icon=ICON_IDLE, template=True, quit_button=None)
        self.key_name = args.hotkey
        self.shown_state = None

        self.status_item = rumps.MenuItem("Starting...")  # no callback = greyed-out label
        self.autotype_item = rumps.MenuItem(
            "Type text where my cursor is", callback=self.toggle_autotype
        )
        self.copy_item = rumps.MenuItem("Copy last dictation", callback=self.copy_last)
        self.settings_item = rumps.MenuItem("Settings...", callback=self.open_settings)
        self.menu = [
            self.status_item,
            None,
            self.autotype_item,
            self.copy_item,
            self.settings_item,
            None,
            rumps.MenuItem("Quit Concha", callback=self.quit),
        ]

        autotype = not args.no_autotype
        if autotype and not d.accessibility_allowed():
            print(
                "Auto-typing needs the Accessibility permission: turn on Concha (or Terminal, "
                "if you started me from Terminal) in System Settings > Privacy & Security > "
                "Accessibility, then quit and start me again. Copying to the clipboard instead."
            )
            autotype = False
        self.autotype_item.state = 1 if autotype else 0

        self.problem = ""  # last thing that went wrong, shown in the menu until the next try
        self.engine = d.Dictation(
            args.whisper_model, args.speech_backend, args.cleanup_model, autotype,
            on_state=self.on_state, log=self.on_message,
        )

        self.engine.apply_settings(cs.load_settings(SETTINGS_FILE))

        # Start watching the hotkey now (this must happen on the main thread)...
        try:
            self._hotkey_handle, _ = d.start_hotkey(
                args.hotkey, self.engine.key_down, self.engine.key_up
            )
        except SystemExit as e:
            rumps.alert("Concha can't watch the keyboard", str(e))
            raise
        # ...and load the slow speech model in the background so the menu appears at once.
        threading.Thread(target=self._load, daemon=True).start()

    # -- loading ---------------------------------------------------------------
    def _load(self) -> None:
        try:
            self.engine.load()
            print(f"Ready. Speech engine: {self.engine.backend}. Hold [{self.key_name}] and talk.")
        except SystemExit as e:
            self._show_status(f"Problem: {e}".splitlines()[0])
            print(f"Problem: {e}")
        except Exception as e:
            self._show_status(f"Problem: {e}"[:80])
            print(f"Problem: {e}")

    # -- showing what is going on ---------------------------------------------
    def on_message(self, text: str) -> None:
        """Messages from the engine: print them (they go to the log) and remember problems."""
        print(text, flush=True)
        if text.startswith(("Problem:", "Something went wrong", "Could not")):
            self.problem = text.strip().splitlines()[0][:70]

    def on_state(self, state: str) -> None:
        """Called from any thread; hop to the main thread to touch the menu bar."""
        AppHelper.callAfter(self._apply_state, state)

    def _apply_state(self, state: str) -> None:
        if state == self.shown_state:
            return
        self.shown_state = state
        if state == "recording":
            self.problem = ""  # a new try: forget the old problem
            self.template = None  # color icon, not a template
            self.icon = ICON_RECORDING
        else:
            self.template = True
            self.icon = ICON_IDLE
        text = STATUS_TEXT[state].format(key=self.key_name)
        if state == "idle" and self.problem:
            text = f"Last try failed: {self.problem}"
        self._show_status(text)

    def _show_status(self, text: str) -> None:
        AppHelper.callAfter(setattr, self.status_item, "title", text)

    # -- menu actions ----------------------------------------------------------
    def toggle_autotype(self, sender) -> None:
        if sender.state:  # turning off
            sender.state = 0
            self.engine.autotype = False
        elif d.accessibility_allowed():  # turning on
            sender.state = 1
            self.engine.autotype = True
        else:
            rumps.alert(
                "Accessibility permission needed",
                "Turn on Concha (or Terminal, if you started it from Terminal) in System "
                "Settings > Privacy & Security > Accessibility, then quit and start Concha again.",
            )

    def open_settings(self, _sender) -> None:
        app_path = None
        if d.FROZEN:  # "open at login" needs the installed .app to point at
            from Foundation import NSBundle

            app_path = str(NSBundle.mainBundle().bundlePath())
        settings_window.show_settings(
            SETTINGS_FILE, app_path, self.engine.apply_settings, teacher=self.engine
        )

    def copy_last(self, _sender) -> None:
        if self.engine.last_text:
            d.copy_to_clipboard(self.engine.last_text)

    def quit(self, _sender) -> None:
        rumps.quit_application()


def prepare_settings_file() -> None:
    """Packaged app only: make sure a settings file exists, and help the user add their key."""
    if not d.FROZEN:
        return
    import os
    import shutil
    import subprocess

    d.SUPPORT_DIR.mkdir(parents=True, exist_ok=True)
    env = d.env_file()
    if not env.exists():
        shutil.copy(d.ROOT / ".env.example", env)
    load_dotenv(env)
    if not os.environ.get("ANTHROPIC_API_KEY"):
        rumps.alert(
            "Welcome to Concha",
            "Concha needs your Claude API key to clean up text. I'll open the settings "
            "file now: paste your key after ANTHROPIC_API_KEY=, save it, then open Concha again.",
        )
        subprocess.run(["open", "-t", str(env)])
        sys.exit(0)


def single_instance_lock():
    """Make sure only one Concha runs at a time (two would fight over the hotkey)."""
    import fcntl

    folder = Path.home() / "Library" / "Application Support" / "Concha"
    folder.mkdir(parents=True, exist_ok=True)
    handle = open(folder / "concha.lock", "w")
    try:
        fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        sys.exit("Concha is already running (look for its icon in the menu bar).")
    return handle  # keep this alive for as long as the app runs


def log_to_file_when_packaged() -> None:
    """A packaged app has no Terminal, so keep its messages in ~/Library/Logs/Concha.log."""
    if not d.FROZEN:
        return
    log = open(Path.home() / "Library" / "Logs" / "Concha.log", "a", buffering=1)
    sys.stdout = sys.stderr = log


def main() -> None:
    log_to_file_when_packaged()
    lock = single_instance_lock()  # noqa: F841  (must stay referenced)
    prepare_settings_file()
    load_dotenv(d.env_file())
    parser = argparse.ArgumentParser(description="Concha menu-bar app.")
    d.add_common_args(parser)
    args = parser.parse_args()

    # Be a background app: no Dock icon, just the menu-bar icon.
    NSApplication.sharedApplication().setActivationPolicy_(
        NSApplicationActivationPolicyAccessory
    )
    try:
        app = ConchaApp(args)
    except SystemExit as e:
        sys.exit(e)
    app.run()


if __name__ == "__main__":
    main()
